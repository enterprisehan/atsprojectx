package com.handigital.talenthiring.authservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Per-(client IP, route) sliding-window rate limiter, applied only to POSTs to
 * the credential/OTP endpoints — direct port of Python's {@code app/core/ratelimit.py}
 * (8 requests / 60s by default, matching the reference's {@code _throttle} list
 * in {@code api/v1/auth.py}).
 *
 * In-memory only: no Redis dependency exists in this repo yet, and the ticket
 * asks for "configurable and production-safe", not distributed (documented in
 * the plan as a follow-up for horizontal scaling). {@code X-Forwarded-For} is
 * honoured only when the direct socket peer is a configured trusted proxy
 * ({@link TrustedProxies}: exact addresses or CIDR ranges) — otherwise a caller
 * could spoof it to defeat both rate limiting and audit logging.
 *
 * <p>Memory is bounded: at most {@code auth.rate-limit.max-buckets} (50,000 by
 * default) client/path buckets exist at once. A slot is reserved before a
 * bucket is added and freed only by the one thread that removes it, so the map
 * never holds more. When every slot is taken, buckets whose hits have all left
 * the window are retired to make room; if none has, the new client is refused
 * with the same 429 as a limited one (fail closed: an untracked client would be
 * an unlimited one).
 *
 * <p>A retired bucket is marked under its own lock before it is removed, and a
 * request records its hit only under that lock in a bucket not yet retired, so
 * a hit can never land in a bucket that is being thrown away; the request
 * retries with a fresh bucket instead. Removal is by key and bucket, so a sweep
 * never removes the replacement. No lock is held while taking another: bucket
 * locks guard only the bucket, and the capacity count is a lock-free atomic.
 *
 * <p>Only the exact AuthController routes below are throttled, matched after the
 * path is normalised (path parameters, empty segments, a trailing slash and
 * percent-escapes, which Spring MVC also strips or decodes when routing), so
 * {@code /api/v1/auth/log%69n} is limited as {@code /api/v1/auth/login}. The
 * bucket key is the matched route, never the request's own path: each client
 * has at most one bucket per route, and paths that merely end like a route
 * (e.g. {@code /api/v1/auth/x1/auth/login}, which no handler serves) are not
 * throttled and allocate nothing. The API gateway forwards these paths
 * unchanged. Every route is POST-only; other methods (CORS preflights
 * included) can never reach a handler there and are not counted.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    static final String AUTH_BASE_PATH = "/api/v1/auth";

    /** The credential/OTP {@code @PostMapping}s of AuthController, as full paths. */
    static final Set<String> THROTTLED_ROUTES = Set.of(
            AUTH_BASE_PATH + "/login", AUTH_BASE_PATH + "/login/recruiter", AUTH_BASE_PATH + "/login/management",
            AUTH_BASE_PATH + "/refresh", AUTH_BASE_PATH + "/signup", AUTH_BASE_PATH + "/signup-onetime",
            AUTH_BASE_PATH + "/generate_otp", AUTH_BASE_PATH + "/reset_password",
            AUTH_BASE_PATH + "/change_password", AUTH_BASE_PATH + "/candidate/activate");

    static final int DEFAULT_MAX_BUCKETS = 50_000;
    static final int MAX_LIMIT = 10_000;
    static final long MAX_WINDOW_SECONDS = TimeUnit.DAYS.toSeconds(1);
    static final int MAX_MAX_BUCKETS = 1_000_000;

    private final int limit;
    private final long windowSeconds;
    private final long windowMillis;
    private final int maxBuckets;
    private final TrustedProxies trustedProxies;
    private final LongSupplier clock;
    private final RaceHooks hooks;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    /** Slots held by buckets in, or being added to, the map; never above {@link #maxBuckets}. */
    private final AtomicInteger reservedSlots = new AtomicInteger();
    /** One sweep at a time; a flag, not a lock, so nothing ever waits on it. */
    private final AtomicBoolean sweeping = new AtomicBoolean();
    /** No bucket can expire before this time, so an earlier sweep would free nothing. */
    private volatile long nextUsefulSweep = Long.MIN_VALUE;
    private final AtomicLong nextCapacityWarning = new AtomicLong(Long.MIN_VALUE);

    @Autowired
    public RateLimitFilter(
            @Value("${auth.rate-limit.limit:8}") int limit,
            @Value("${auth.rate-limit.window-seconds:60}") long windowSeconds,
            @Value("${auth.rate-limit.max-buckets:" + DEFAULT_MAX_BUCKETS + "}") int maxBuckets,
            TrustedProxies trustedProxies) {
        this(limit, windowSeconds, maxBuckets, trustedProxies, RateLimitFilter::monotonicMillis, RaceHooks.NONE);
    }

    RateLimitFilter(int limit, long windowSeconds, TrustedProxies trustedProxies) {
        this(limit, windowSeconds, DEFAULT_MAX_BUCKETS, trustedProxies);
    }

    RateLimitFilter(int limit, long windowSeconds, int maxBuckets, TrustedProxies trustedProxies,
                    LongSupplier clock, RaceHooks hooks) {
        this.limit = (int) requireInRange("auth.rate-limit.limit", limit, 1, MAX_LIMIT);
        this.windowSeconds = requireInRange("auth.rate-limit.window-seconds", windowSeconds, 1, MAX_WINDOW_SECONDS);
        this.windowMillis = Math.multiplyExact(this.windowSeconds, 1000L);
        this.maxBuckets = (int) requireInRange("auth.rate-limit.max-buckets", maxBuckets, 1, MAX_MAX_BUCKETS);
        this.trustedProxies = trustedProxies;
        this.clock = clock;
        this.hooks = hooks;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {

        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        String route = normalizedPath(request);
        if (!THROTTLED_ROUTES.contains(route)) {
            filterChain.doFilter(request, response);
            return;
        }

        String key = trustedProxies.resolveClientIp(request) + ":" + route;
        Decision decision = admit(key);
        if (decision != Decision.ALLOWED) {
            if (decision == Decision.AT_CAPACITY) {
                warnAtCapacity();
            }
            // Capacity exhaustion answers exactly like a limited client.
            response.setStatus(429);
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(windowSeconds));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(
                    "{\"status\":429,\"error\":\"RATE_LIMITED\","
                            + "\"message\":\"Too many requests. Please wait a moment and try again.\","
                            + "\"path\":\"" + route + "\",\"details\":[]}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    enum Decision { ALLOWED, LIMITED, AT_CAPACITY }

    Decision admit(String key) {
        long now = clock.getAsLong();
        while (true) {
            Bucket bucket = buckets.get(key);
            if (bucket == null) {
                if (!reserveSlot(now)) {
                    return Decision.AT_CAPACITY;
                }
                Bucket created = new Bucket(now);
                hooks.beforeBucketInsert(key);
                bucket = buckets.putIfAbsent(key, created);
                if (bucket == null) {
                    bucket = created;
                } else {
                    reservedSlots.decrementAndGet();
                }
            }
            hooks.beforeBucketLock(key);
            synchronized (bucket) {
                if (!bucket.retired) {
                    return bucket.record(now, now - windowMillis, limit) ? Decision.ALLOWED : Decision.LIMITED;
                }
            }
            // A sweep retired it after the lookup: help remove it, then start over.
            removeRetired(key, bucket);
        }
    }

    private boolean reserveSlot(long now) {
        if (tryReserveSlot()) {
            return true;
        }
        if (now < nextUsefulSweep || !sweeping.compareAndSet(false, true)) {
            return false;
        }
        try {
            sweep(now);
        } finally {
            sweeping.set(false);
        }
        return tryReserveSlot();
    }

    private boolean tryReserveSlot() {
        int current;
        do {
            current = reservedSlots.get();
            if (current >= maxBuckets) {
                return false;
            }
            hooks.beforeSlotReserve();
        } while (!reservedSlots.compareAndSet(current, current + 1));
        return true;
    }

    /** Retires and removes every bucket with no activity inside the window. */
    private void sweep(long now) {
        long cutoff = now - windowMillis;
        long earliestExpiry = Long.MAX_VALUE;
        for (Map.Entry<String, Bucket> entry : buckets.entrySet()) {
            Bucket bucket = entry.getValue();
            boolean remove;
            synchronized (bucket) {
                if (!bucket.retired && bucket.lastActivity < cutoff) {
                    bucket.retired = true;
                }
                remove = bucket.retired;
                if (!remove) {
                    earliestExpiry = Math.min(earliestExpiry, bucket.lastActivity + windowMillis + 1);
                }
            }
            if (remove) {
                hooks.afterRetire(entry.getKey());
                removeRetired(entry.getKey(), bucket);
            }
        }
        nextUsefulSweep = earliestExpiry == Long.MAX_VALUE ? now : earliestExpiry;
    }

    /** Only the thread whose removal succeeds frees the slot, so it is freed exactly once. */
    private void removeRetired(String key, Bucket bucket) {
        if (buckets.remove(key, bucket)) {
            reservedSlots.decrementAndGet();
        }
    }

    private void warnAtCapacity() {
        long now = clock.getAsLong();
        long next = nextCapacityWarning.get();
        if (now >= next && nextCapacityWarning.compareAndSet(next, now + windowMillis)) {
            log.warn("Rate limiter is at capacity ({} active client buckets); refusing new clients "
                    + "until a bucket's window passes", maxBuckets);
        }
    }

    int bucketCount() {
        return buckets.size();
    }

    int reservedSlotCount() {
        return reservedSlots.get();
    }

    int maxBuckets() {
        return maxBuckets;
    }

    long windowMillis() {
        return windowMillis;
    }

    /**
     * The request path within the application as Spring MVC routes it: path
     * parameters ({@code ;jsessionid=...}) and empty segments dropped, each
     * segment percent-decoded, no trailing slash.
     */
    static String normalizedPath(HttpServletRequest request) {
        String uri = request.getRequestURI() == null ? "" : request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        StringBuilder path = new StringBuilder();
        for (String segment : uri.split("/")) {
            int semicolon = segment.indexOf(';');
            String value = decode(semicolon < 0 ? segment : segment.substring(0, semicolon));
            if (!value.isEmpty()) {
                path.append('/').append(value);
            }
        }
        return path.isEmpty() ? "/" : path.toString();
    }

    private static String decode(String segment) {
        if (segment.indexOf('%') < 0) {
            return segment;
        }
        try {
            return UriUtils.decode(segment, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return segment;
        }
    }

    private static long requireInRange(String property, long value, long min, long max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(
                    "Invalid " + property + " " + value + ": must be between " + min + " and " + max);
        }
        return value;
    }

    private static long monotonicMillis() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    /** One client/path window. Every field is guarded by the bucket's own monitor. */
    private static final class Bucket {
        private final ArrayDeque<Long> hits = new ArrayDeque<>();
        private long lastActivity;
        private boolean retired;

        Bucket(long createdAt) {
            this.lastActivity = createdAt;
        }

        boolean record(long now, long cutoff, int limit) {
            while (!hits.isEmpty() && hits.peekFirst() < cutoff) {
                hits.pollFirst();
            }
            if (hits.size() >= limit) {
                return false;
            }
            hits.addLast(now);
            lastActivity = now;
            return true;
        }
    }

    /** Test seams at the points where concurrent requests and sweeps interleave. No-ops in production. */
    interface RaceHooks {
        RaceHooks NONE = new RaceHooks() {
        };

        /** A request has read the slot count, found room, and is about to claim a slot. */
        default void beforeSlotReserve() {
        }

        /** A request holds a slot for a new bucket and is about to add it to the map. */
        default void beforeBucketInsert(String key) {
        }

        /** A request has looked its bucket up and is about to lock it. */
        default void beforeBucketLock(String key) {
        }

        /** A sweep has retired the bucket for {@code key} and is about to remove it. */
        default void afterRetire(String key) {
        }
    }
}
