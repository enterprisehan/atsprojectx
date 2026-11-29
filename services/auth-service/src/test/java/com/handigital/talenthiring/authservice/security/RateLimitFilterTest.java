package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.controller.AuthController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.*;

class RateLimitFilterTest {

    @Test
    void throttledPath_allowsUpToLimit_thenRejects() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(3, 60, new TrustedProxies("127.0.0.1"));

        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
            request.setRemoteAddr("10.20.30.40");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            assertEquals(200, response.getStatus(), "request " + i + " should be within the limit");
        }

        MockHttpServletRequest fourth = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        fourth.setRemoteAddr("10.20.30.40");
        MockHttpServletResponse fourthResponse = new MockHttpServletResponse();
        filter.doFilter(fourth, fourthResponse, new MockFilterChain());

        assertEquals(429, fourthResponse.getStatus());
        assertTrue(fourthResponse.getContentAsString().contains("RATE_LIMITED"));
    }

    @Test
    void nonThrottledPath_isNeverLimited() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/users/me");
            request.setRemoteAddr("10.20.30.41");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            assertEquals(200, response.getStatus());
        }
    }

    @Test
    void separateClientIps_haveIndependentBuckets() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        MockHttpServletRequest first = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        first.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse firstResponse = new MockHttpServletResponse();
        filter.doFilter(first, firstResponse, new MockFilterChain());
        assertEquals(200, firstResponse.getStatus());

        MockHttpServletRequest second = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        second.setRemoteAddr("10.0.0.2");
        MockHttpServletResponse secondResponse = new MockHttpServletResponse();
        filter.doFilter(second, secondResponse, new MockFilterChain());
        assertEquals(200, secondResponse.getStatus(), "a different client IP must have its own bucket");
    }

    @Test
    void forwardedForHeader_isOnlyTrustedFromATrustedProxyPeer() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        // Peer is NOT in the trusted-proxy list -> X-Forwarded-For is ignored,
        // so both requests are attributed to the same (untrusted) socket peer.
        MockHttpServletRequest first = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        first.setRemoteAddr("203.0.113.5");
        first.addHeader("X-Forwarded-For", "1.1.1.1");
        MockHttpServletResponse firstResponse = new MockHttpServletResponse();
        filter.doFilter(first, firstResponse, new MockFilterChain());
        assertEquals(200, firstResponse.getStatus());

        MockHttpServletRequest second = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        second.setRemoteAddr("203.0.113.5");
        second.addHeader("X-Forwarded-For", "2.2.2.2");
        MockHttpServletResponse secondResponse = new MockHttpServletResponse();
        filter.doFilter(second, secondResponse, new MockFilterChain());
        assertEquals(429, secondResponse.getStatus(),
                "spoofed X-Forwarded-For from an untrusted peer must not bypass the limit");
    }

    @Test
    void composeGatewayExactAddress_isStillTrusted() throws Exception {
        // The Compose stack's AUTH_RATE_LIMIT_TRUSTED_PROXIES: the gateway's fixed address.
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("10.213.80.10"));

        assertEquals(200, login(filter, "10.213.80.10", "198.51.100.1").getStatus());
        assertEquals(200, login(filter, "10.213.80.10", "198.51.100.2").getStatus(),
                "clients forwarded by the gateway must have their own buckets");
        assertEquals(429, login(filter, "10.213.80.10", "198.51.100.1").getStatus());
    }

    @Test
    void gatewayInsideTrustedCidr_forwardedClientsHaveIndependentBuckets() throws Exception {
        // A pod network: the gateway's address changes, the range does not.
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("10.244.0.0/16"));

        assertEquals(200, login(filter, "10.244.1.17", "198.51.100.1").getStatus());
        assertEquals(200, login(filter, "10.244.2.33", "198.51.100.2").getStatus(),
                "a second client behind another gateway replica must not share the first client's bucket");
        assertEquals(429, login(filter, "10.244.2.33", "198.51.100.1").getStatus(),
                "the same forwarded client is limited across gateway replicas");
    }

    @Test
    void peerOutsideTrustedCidr_cannotChooseItsAddress() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("10.244.0.0/16"));

        assertEquals(200, login(filter, "10.245.0.9", "198.51.100.1").getStatus());
        assertEquals(429, login(filter, "10.245.0.9", "198.51.100.2").getStatus(),
                "a peer just outside the range is limited by its own address");
    }

    // ------------------------------------------------------------ 429 response

    @Test
    void limitedResponse_carriesRetryAfterTheWindow() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        assertEquals(200, login(filter, "10.0.0.9").getStatus());
        MockHttpServletResponse limited = login(filter, "10.0.0.9");

        assertEquals(429, limited.getStatus());
        assertEquals("60", limited.getHeader("Retry-After"));
        assertEquals("application/json;charset=UTF-8", limited.getContentType());
    }

    @Test
    void capacityExhaustion_answersExactlyLikeALimitedClient_andRecoversAfterTheWindow() throws Exception {
        ManualClock clock = new ManualClock();
        RateLimitFilter filter = filter(1, 3, clock, RateLimitFilter.RaceHooks.NONE);

        for (String client : List.of("10.1.0.1", "10.1.0.2", "10.1.0.3")) {
            assertEquals(200, login(filter, client).getStatus());
        }
        MockHttpServletResponse limited = login(filter, "10.1.0.1");
        MockHttpServletResponse atCapacity = login(filter, "10.1.0.4");

        assertEquals(429, atCapacity.getStatus());
        assertEquals(limited.getHeader("Retry-After"), atCapacity.getHeader("Retry-After"));
        assertEquals("60", atCapacity.getHeader("Retry-After"));
        assertEquals(limited.getContentType(), atCapacity.getContentType());
        assertEquals(limited.getContentAsString(), atCapacity.getContentAsString());
        assertEquals(3, filter.bucketCount());

        clock.advance(WINDOW_MILLIS + 1);
        assertEquals(200, login(filter, "10.1.0.4").getStatus(), "expired buckets make room again");
        assertTrue(filter.bucketCount() <= 3);
    }

    @Test
    void activeBucketsAreNeverRetiredToMakeRoom() throws Exception {
        ManualClock clock = new ManualClock();
        RateLimitFilter filter = filter(1, 2, clock, RateLimitFilter.RaceHooks.NONE);

        assertEquals(200, login(filter, "10.2.0.1").getStatus());   // will expire
        clock.advance(WINDOW_MILLIS / 2);
        assertEquals(200, login(filter, "10.2.0.2").getStatus());   // still active later
        clock.advance(WINDOW_MILLIS / 2 + 1);

        assertEquals(200, login(filter, "10.2.0.3").getStatus(), "takes the expired bucket's slot");
        assertEquals(429, login(filter, "10.2.0.2").getStatus(), "the active bucket and its hit were kept");
        assertEquals(2, filter.bucketCount());
    }

    // ------------------------------------------------------------ concurrency

    @Test
    void fullCapacity_cleanerCannotRemoveTheReplacementBucket() throws Exception {
        ManualClock clock = new ManualClock();
        CountDownLatch retired = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicBoolean armed = new AtomicBoolean();
        RateLimitFilter filter = filter(1, 1, clock, new RateLimitFilter.RaceHooks() {
            @Override
            public void afterRetire(String key) {
                if (key.startsWith("10.3.0.1:") && armed.compareAndSet(true, false)) {
                    retired.countDown();
                    await(resume, "the replacement bucket to be created");
                }
            }
        });

        assertEquals(200, login(filter, "10.3.0.1").getStatus());
        clock.advance(WINDOW_MILLIS + 1);
        armed.set(true);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // B finds the only slot taken, sweeps, retires A's expired bucket and
            // pauses before removing it.
            Future<MockHttpServletResponse> cleaner = pool.submit(() -> login(filter, "10.3.0.2"));
            await(retired, "the sweep to retire A's bucket");

            // A returns in that gap: it removes the retired bucket itself and
            // takes the freed slot with a replacement.
            assertEquals(200, login(filter, "10.3.0.1").getStatus());
            assertEquals(1, filter.bucketCount());

            resume.countDown();
            MockHttpServletResponse b = result(cleaner);
            assertEquals(429, b.getStatus(), "the only slot belongs to A's replacement");
            assertEquals("60", b.getHeader("Retry-After"));
        } finally {
            shutdown(pool);
        }

        assertEquals(1, filter.bucketCount());
        assertEquals(1, filter.reservedSlotCount());
        assertEquals(429, login(filter, "10.3.0.1").getStatus(),
                "the cleaner left A's replacement bucket, and the hit in it, in place");
    }

    @Test
    void bucketRetiredBetweenLookupAndLock_theRequestsHitIsNotLost() throws Exception {
        ManualClock clock = new ManualClock();
        CountDownLatch lookedUp = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicBoolean armed = new AtomicBoolean();
        RateLimitFilter filter = filter(1, 2, clock, new RateLimitFilter.RaceHooks() {
            @Override
            public void beforeBucketLock(String key) {
                if (key.startsWith("10.4.0.1:") && armed.compareAndSet(true, false)) {
                    lookedUp.countDown();
                    await(resume, "the sweep to retire the bucket");
                }
            }
        });

        assertEquals(200, login(filter, "10.4.0.1").getStatus());
        assertEquals(200, login(filter, "10.4.0.2").getStatus());
        clock.advance(WINDOW_MILLIS + 1);
        armed.set(true);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // A holds a reference to its old bucket but has not locked it yet.
            Future<MockHttpServletResponse> requester = pool.submit(() -> login(filter, "10.4.0.1"));
            await(lookedUp, "A to look up its bucket");

            // C finds the map full; its sweep retires and removes both expired buckets.
            assertEquals(200, login(filter, "10.4.0.3").getStatus());
            assertEquals(1, filter.bucketCount());

            resume.countDown();
            assertEquals(200, result(requester).getStatus());
        } finally {
            shutdown(pool);
        }

        assertEquals(2, filter.bucketCount());
        assertEquals(2, filter.reservedSlotCount());
        assertEquals(429, login(filter, "10.4.0.1").getStatus(),
                "A's hit went into a live bucket, not the retired one");
    }

    @Test
    void concurrentNewClients_neverPushTheMapPastItsCap() throws Exception {
        int maxBuckets = 64;
        int threads = 16;
        int clientsPerThread = 64;
        RateLimitFilter filter = filter(1, maxBuckets, new ManualClock(), RateLimitFilter.RaceHooks.NONE);

        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        AtomicInteger largestSeen = new AtomicInteger();
        AtomicBoolean done = new AtomicBoolean();
        CountDownLatch ready = new CountDownLatch(threads + 1);
        CountDownLatch go = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(threads + 1);
        try {
            Future<?> monitor = pool.submit(() -> {
                ready.countDown();
                await(go, "the start signal");
                while (!done.get()) {
                    largestSeen.accumulateAndGet(Math.max(filter.bucketCount(), filter.reservedSlotCount()), Math::max);
                    Thread.onSpinWait();
                }
                return null;
            });
            List<Future<?>> workers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int thread = t;
                workers.add(pool.submit(() -> {
                    ready.countDown();
                    await(go, "the start signal");
                    for (int c = 0; c < clientsPerThread; c++) {
                        MockHttpServletResponse response = login(filter, "10.5." + thread + "." + c);
                        if (response.getStatus() == 200) {
                            allowed.incrementAndGet();
                        } else {
                            assertEquals(429, response.getStatus());
                            assertEquals("60", response.getHeader("Retry-After"));
                            rejected.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            await(ready, "every thread to be ready");
            go.countDown();
            for (Future<?> worker : workers) {
                result(worker);
            }
            done.set(true);
            result(monitor);
        } finally {
            done.set(true);
            shutdown(pool);
        }

        assertEquals(maxBuckets, allowed.get(), "exactly one client per slot");
        assertEquals(threads * clientsPerThread - maxBuckets, rejected.get());
        assertEquals(maxBuckets, filter.bucketCount());
        assertEquals(maxBuckets, filter.reservedSlotCount());
        assertTrue(largestSeen.get() <= maxBuckets, "saw " + largestSeen.get() + " buckets");
    }

    @Test
    void sweepsRacingAnActiveClient_neitherRetireItNorLoseItsHits() throws Exception {
        int limit = 5;
        int maxBuckets = 4;
        ManualClock clock = new ManualClock();
        RateLimitFilter filter = filter(limit, maxBuckets, clock, RateLimitFilter.RaceHooks.NONE);

        for (String stale : List.of("10.6.1.1", "10.6.1.2", "10.6.1.3")) {
            assertEquals(200, login(filter, stale).getStatus());
        }
        clock.advance(WINDOW_MILLIS + 1);
        String active = "10.6.0.1";
        assertEquals(200, login(filter, active).getStatus());   // fills the last slot

        int activeThreads = 8;
        int requestsPerActiveThread = 5;
        int newClients = 8;
        AtomicInteger activeAllowed = new AtomicInteger(1);
        AtomicInteger newAllowed = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(activeThreads + newClients);
        CountDownLatch go = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(activeThreads + newClients);
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (int t = 0; t < activeThreads; t++) {
                tasks.add(pool.submit(() -> {
                    ready.countDown();
                    await(go, "the start signal");
                    for (int i = 0; i < requestsPerActiveThread; i++) {
                        if (login(filter, active).getStatus() == 200) {
                            activeAllowed.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            for (int n = 0; n < newClients; n++) {
                String client = "10.6.2." + n;
                tasks.add(pool.submit(() -> {
                    ready.countDown();
                    await(go, "the start signal");
                    // At capacity: each new client may sweep while the active one is hammering.
                    if (login(filter, client).getStatus() == 200) {
                        newAllowed.incrementAndGet();
                    }
                    return null;
                }));
            }
            await(ready, "every thread to be ready");
            go.countDown();
            for (Future<?> task : tasks) {
                result(task);
            }
        } finally {
            shutdown(pool);
        }

        assertEquals(limit, activeAllowed.get(), "no hit of the active client was lost or doubled");
        assertTrue(newAllowed.get() >= 1 && newAllowed.get() <= 3,
                "only the three expired slots can be reused, got " + newAllowed.get());
        assertEquals(1 + newAllowed.get(), filter.bucketCount());
        assertEquals(filter.bucketCount(), filter.reservedSlotCount());
        assertEquals(429, login(filter, active).getStatus(), "the active bucket was never retired");
    }

    // ------------------------------------------------------------ configuration

    @Test
    void productionDefaults_comeFromApplicationYaml() throws Exception {
        MutablePropertySources sources = new MutablePropertySources();
        for (PropertySource<?> source : new YamlPropertySourceLoader()
                .load("application.yaml", new ClassPathResource("application.yaml"))) {
            sources.addLast(source);
        }
        PropertySourcesPropertyResolver yaml = new PropertySourcesPropertyResolver(sources);

        assertEquals("50000", yaml.resolveRequiredPlaceholders("${auth.rate-limit.max-buckets}"));
        assertEquals("8", yaml.resolveRequiredPlaceholders("${auth.rate-limit.limit}"));
        assertEquals("60", yaml.resolveRequiredPlaceholders("${auth.rate-limit.window-seconds}"));
        assertEquals(50_000, RateLimitFilter.DEFAULT_MAX_BUCKETS);
        assertEquals(50_000, new RateLimitFilter(8, 60, new TrustedProxies("127.0.0.1")).maxBuckets());
    }

    @Test
    void largestAllowedSettings_areAcceptedWithoutOverflow() {
        RateLimitFilter filter = new RateLimitFilter(RateLimitFilter.MAX_LIMIT, RateLimitFilter.MAX_WINDOW_SECONDS,
                RateLimitFilter.MAX_MAX_BUCKETS, new TrustedProxies("127.0.0.1"));

        assertEquals(86_400_000L, filter.windowMillis());
        assertEquals(1_000_000, filter.maxBuckets());
        assertEquals(1, new RateLimitFilter(1, 1, 1, new TrustedProxies("127.0.0.1")).maxBuckets());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 10_001, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void invalidLimit_failsAtStartup(int limit) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new RateLimitFilter(limit, 60, 100, new TrustedProxies("127.0.0.1")));
        assertTrue(error.getMessage().contains("auth.rate-limit.limit"), error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 86_401, Long.MIN_VALUE, Long.MAX_VALUE, Long.MAX_VALUE / 1000 + 1})
    void invalidWindow_failsAtStartupInsteadOfOverflowing(long windowSeconds) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new RateLimitFilter(8, windowSeconds, 100, new TrustedProxies("127.0.0.1")));
        assertTrue(error.getMessage().contains("auth.rate-limit.window-seconds"), error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 1_000_001, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void invalidMaxBuckets_failsAtStartup(int maxBuckets) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new RateLimitFilter(8, 60, maxBuckets, new TrustedProxies("127.0.0.1")));
        assertTrue(error.getMessage().contains("auth.rate-limit.max-buckets"), error.getMessage());
    }

    // ------------------------------------------------------------ path and method

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/auth/login/", "/api/v1/auth//login", "/api/v1/auth/login;jsessionid=abc",
            "/api/v1/auth/log%69n", "/api/v1/auth/%6Cogin", "//api/v1/auth/login//"})
    void pathVariants_shareTheLoginBucket(String variant) throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        assertEquals(200, login(filter, "10.7.0.1").getStatus());
        assertEquals(429, send(filter, "POST", variant, "10.7.0.1").getStatus(),
                variant + " must not get a bucket of its own");
    }

    @Test
    void contextPath_isStrippedBeforeMatching() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/ctx/api/v1/auth/login");
        request.setContextPath("/ctx");
        request.setRemoteAddr("10.7.0.2");

        assertEquals(200, login(filter, "10.7.0.2").getStatus());
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertEquals(429, response.getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPTIONS", "GET", "HEAD", "PUT", "DELETE", "PATCH"})
    void nonPostRequests_areNeitherLimitedNorCounted(String method) throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        for (int i = 0; i < 3; i++) {
            assertEquals(200, send(filter, method, "/api/v1/auth/login", "10.7.0.3").getStatus());
        }
        assertEquals(200, login(filter, "10.7.0.3").getStatus(), method + " requests used up the POST limit");
        assertEquals(429, login(filter, "10.7.0.3").getStatus());
    }

    @Test
    void lowerCaseMethodName_isStillCounted() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        assertEquals(200, send(filter, "post", "/api/v1/auth/login", "10.7.0.4").getStatus());
        assertEquals(429, login(filter, "10.7.0.4").getStatus());
    }

    @Test
    void limitedBody_namesTheCanonicalRoute_notTheRequestPath() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        assertEquals(200, send(filter, "POST", "/api/v1/auth/login", "10.7.0.5").getStatus());
        String body = send(filter, "POST", "/api/v1/auth/log%69n;x=%22", "10.7.0.5").getContentAsString();

        assertTrue(body.contains("\"path\":\"/api/v1/auth/login\""), body);
    }

    // ------------------------------------------------------------ canonical routes

    @Test
    void throttledRoutes_areExactlyAuthControllersCredentialPostMappings() {
        String base = AuthController.class.getAnnotation(RequestMapping.class).value()[0];
        Set<String> postRoutes = new HashSet<>();
        for (Method method : AuthController.class.getDeclaredMethods()) {
            PostMapping post = method.getAnnotation(PostMapping.class);
            if (post != null) {
                for (String path : post.value().length > 0 ? post.value() : post.path()) {
                    postRoutes.add(base + path);
                }
            }
        }

        assertEquals(RateLimitFilter.AUTH_BASE_PATH, base);
        assertTrue(postRoutes.containsAll(RateLimitFilter.THROTTLED_ROUTES),
                "every throttled route is a real POST route: " + RateLimitFilter.THROTTLED_ROUTES);
        assertEquals(Set.of("/api/v1/auth/login", "/api/v1/auth/login/recruiter", "/api/v1/auth/login/management",
                        "/api/v1/auth/refresh", "/api/v1/auth/signup", "/api/v1/auth/signup-onetime",
                        "/api/v1/auth/generate_otp", "/api/v1/auth/reset_password", "/api/v1/auth/change_password",
                        "/api/v1/auth/candidate/activate"),
                RateLimitFilter.THROTTLED_ROUTES);
    }

    @Test
    void everyCanonicalRoute_isThrottledInItsOwnBucket() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        for (String route : RateLimitFilter.THROTTLED_ROUTES) {
            assertEquals(200, send(filter, "POST", route, "10.8.0.1").getStatus(), route);
            assertEquals(429, send(filter, "POST", route, "10.8.0.1").getStatus(), route);
        }
        assertEquals(RateLimitFilter.THROTTLED_ROUTES.size(), filter.bucketCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/auth/x1/auth/login", "/api/v1/auth/x2/auth/login", "/api/v1/users/auth/login",
            "/auth/login", "/x/api/v1/auth/login", "/api/v2/auth/login", "/api/v1/auth/loginx",
            "/api/v1/auth/login/x", "/api/v1/auth/x/auth/refresh", "/api/v1/auth/logout",
            "/api/v1/auth/candidate/provision", "/api/v1/auth/login/recruiter/x"})
    void pathsThatOnlyResembleARoute_areNotThrottledAndAllocateNothing(String path) throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 60, new TrustedProxies("127.0.0.1"));

        for (int i = 0; i < 3; i++) {
            assertEquals(200, send(filter, "POST", path, "10.8.0.2").getStatus());
        }
        assertEquals(0, filter.bucketCount());
        assertEquals(0, filter.reservedSlotCount());
    }

    @Test
    void oneClientsManyPathVariants_cannotFillTheCapAndLockOutALegitimateLogin() throws Exception {
        RateLimitFilter filter = filter(8, 2, new ManualClock(), RateLimitFilter.RaceHooks.NONE);
        String attacker = "198.51.100.66";

        for (int i = 0; i < 1_000; i++) {
            send(filter, "POST", "/api/v1/auth/x" + i + "/auth/login", attacker);
            send(filter, "POST", "/api/v1/auth/login/" + i, attacker);
            send(filter, "POST", "/api/v1/auth/log%69n", attacker);   // canonical login: one bucket, then 429
        }
        assertEquals(1, filter.bucketCount(), "the attacker holds only its own login bucket");

        assertEquals(200, login(filter, "203.0.113.200").getStatus(), "a new legitimate client still gets a bucket");
        assertEquals(2, filter.bucketCount());
        assertEquals(2, filter.reservedSlotCount());
    }

    // ------------------------------------------------------------ concurrency: creation and the last slot

    @Test
    void twoRequestsCreatingTheSameAbsentBucket_shareOneBucketAndOneSlot() throws Exception {
        CountDownLatch bothHoldASlot = new CountDownLatch(2);
        RateLimitFilter filter = filter(2, 2, new ManualClock(), new RateLimitFilter.RaceHooks() {
            @Override
            public void beforeBucketInsert(String key) {
                // Neither inserts until both have found no bucket and reserved a slot.
                bothHoldASlot.countDown();
                await(bothHoldASlot, "both requests to reserve a slot for the same new bucket");
            }
        });

        List<MockHttpServletResponse> responses = runTogether(
                () -> login(filter, "10.9.0.1"), () -> login(filter, "10.9.0.1"));

        assertEquals(200, responses.get(0).getStatus());
        assertEquals(200, responses.get(1).getStatus());
        assertEquals(1, filter.bucketCount(), "one canonical bucket");
        assertEquals(1, filter.reservedSlotCount(), "the losing insert returned its slot");
        assertEquals(429, login(filter, "10.9.0.1").getStatus(), "both hits were counted in that one bucket");

        assertEquals(200, login(filter, "10.9.0.2").getStatus(), "the returned slot is usable");
        assertEquals(429, login(filter, "10.9.0.3").getStatus(), "and the cap of 2 holds");
        assertEquals(2, filter.bucketCount());
        assertEquals(2, filter.reservedSlotCount());
    }

    @Test
    void twoNewClientsRacingForTheLastSlot_onlyOneGetsIt() throws Exception {
        ManualClock clock = new ManualClock();
        CountDownLatch bothSawRoom = new CountDownLatch(2);
        AtomicBoolean armed = new AtomicBoolean();
        RateLimitFilter filter = filter(1, 2, clock, new RateLimitFilter.RaceHooks() {
            @Override
            public void beforeSlotReserve() {
                if (armed.get()) {
                    // Both have read "1 of 2 used"; neither claims until both have. Later
                    // passes (the loser's retry) find the latch open and continue.
                    bothSawRoom.countDown();
                    await(bothSawRoom, "both requests to see the last free slot");
                }
            }
        });
        assertEquals(200, login(filter, "10.10.0.1").getStatus());
        armed.set(true);

        List<MockHttpServletResponse> responses = runTogether(
                () -> login(filter, "10.10.0.2"), () -> login(filter, "10.10.0.3"));
        armed.set(false);

        List<Integer> statuses = responses.stream().map(MockHttpServletResponse::getStatus).sorted().toList();
        assertEquals(List.of(200, 429), statuses, "exactly one of the two got the last slot");
        assertEquals(2, filter.bucketCount(), "the cap was not exceeded");
        assertEquals(2, filter.reservedSlotCount(), "no slot leaked or freed twice");

        // Every slot comes back exactly once when the buckets expire.
        clock.advance(WINDOW_MILLIS + 1);
        assertEquals(200, login(filter, "10.10.0.4").getStatus());
        assertEquals(1, filter.bucketCount());
        assertEquals(1, filter.reservedSlotCount());
        assertEquals(200, login(filter, "10.10.0.5").getStatus());
        assertEquals(429, login(filter, "10.10.0.6").getStatus());
        assertEquals(2, filter.reservedSlotCount());
    }

    // ------------------------------------------------------------ helpers

    private static final long WINDOW_MILLIS = 60_000;
    private static final long WAIT_SECONDS = 10;

    /** A clock that moves only when a test says so. */
    private static final class ManualClock implements LongSupplier {
        private final AtomicLong now = new AtomicLong(1_000_000);

        @Override
        public long getAsLong() {
            return now.get();
        }

        void advance(long millis) {
            now.addAndGet(millis);
        }
    }

    private static RateLimitFilter filter(int limit, int maxBuckets, LongSupplier clock,
                                          RateLimitFilter.RaceHooks hooks) {
        return new RateLimitFilter(limit, 60, maxBuckets, new TrustedProxies("127.0.0.1"), clock, hooks);
    }

    /** A bounded wait: a timeout or an interruption fails the test (on whichever thread waits). */
    private static void await(CountDownLatch latch, String what) {
        try {
            if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                fail("Timed out after " + WAIT_SECONDS + "s waiting for " + what);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail("Interrupted while waiting for " + what);
        }
    }

    /** The task's result; its failure, a timeout or an interruption fails the test. */
    private static <T> T result(Future<T> future) throws Exception {
        try {
            return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw (Exception) e.getCause();
        } catch (TimeoutException e) {
            future.cancel(true);
            return fail("Timed out after " + WAIT_SECONDS + "s waiting for a worker thread");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fail("Interrupted while waiting for a worker thread");
        }
    }

    /** Starts both tasks on their own threads at once and returns their results in order (bounded). */
    @SafeVarargs
    private static <T> List<T> runTogether(Callable<T>... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        CountDownLatch ready = new CountDownLatch(tasks.length);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    await(go, "the start signal");
                    return task.call();
                }));
            }
            await(ready, "every thread to be ready");
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(result(future));
            }
            return results;
        } finally {
            shutdown(pool);
        }
    }

    private static void shutdown(ExecutorService pool) throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS), "worker threads did not stop");
    }

    private static MockHttpServletResponse login(RateLimitFilter filter, String peer) throws Exception {
        return send(filter, "POST", "/api/v1/auth/login", peer);
    }

    private static MockHttpServletResponse send(RateLimitFilter filter, String method, String uri, String peer)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr(peer);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private static MockHttpServletResponse login(RateLimitFilter filter, String peer, String forwardedFor)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr(peer);
        request.addHeader("X-Forwarded-For", forwardedFor);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
