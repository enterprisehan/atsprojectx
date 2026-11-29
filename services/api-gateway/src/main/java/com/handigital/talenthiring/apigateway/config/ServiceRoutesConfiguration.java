package com.handigital.talenthiring.apigateway.config;

import com.handigital.talenthiring.apigateway.discovery.DiscoveredUpstreams;
import com.handigital.talenthiring.apigateway.error.UpstreamFailureResponses;
import com.handigital.talenthiring.apigateway.filter.CsrfProtection;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.net.URI;

import static com.handigital.talenthiring.apigateway.route.OfferRoutePredicates.hasQueryParam;
import static com.handigital.talenthiring.apigateway.route.OfferRoutePredicates.headerEqualsIgnoreCase;
import static com.handigital.talenthiring.apigateway.route.OfferRoutePredicates.offerIdIsUuid;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.preserveHostHeader;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.web.servlet.function.RequestPredicates.GET;
import static org.springframework.web.servlet.function.RequestPredicates.POST;
import static org.springframework.web.servlet.function.RequestPredicates.path;

/**
 * Public routes to the Java services.
 *
 * <p>Every route forwards the request path and query unchanged (no prefix
 * stripping: the auth cookies are scoped to {@code /api} and
 * {@code /api/v1/auth/refresh}) and keeps the browser's {@code Host} header, so
 * downstream CORS checks see a same-origin request â€” the behaviour of the Vite
 * proxy's {@code changeOrigin: false}. Cookies, {@code Authorization},
 * {@code X-CSRF-Token} and {@code X-Tenant-Id} pass through untouched; each
 * service still authenticates and authorizes the request itself.
 *
 * <p>Upstreams: by default each route goes to its static
 * {@code gateway.services.*} URL. With {@code gateway.discovery.enabled=true}
 * each Java route instead resolves an allowlisted instance of its service from
 * the Eureka registry on every request ({@link DiscoveredUpstreams}); the
 * legacy route always keeps its static URL (the legacy backend is not
 * registered). Paths, predicates, CSRF, Host and error handling are the same
 * in both modes.
 *
 * <p>Anything not matched here falls through to
 * {@link com.handigital.talenthiring.apigateway.fallback.GatewayFallbackRoutes}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GatewayServicesProperties.class)
public class ServiceRoutesConfiguration {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public RouterFunction<ServerResponse> serviceRoutes(GatewayServicesProperties services,
                                                        ObjectProvider<DiscoveredUpstreams> discovery) {
        DiscoveredUpstreams discovered = discovery.getIfAvailable();
        // CSRF: Auth Service checks its own routes (with its credential-endpoint
        // exemptions); the business services are checked here (CsrfProtection);
        // the legacy routes are public and use the legacy backend's own session.
        return proxy("auth", upstream(discovered, "auth", services.auth()), Csrf.CHECKED_BY_SERVICE,
                path("/api/v1/auth/**").or(path("/api/v1/users/**")).or(path("/api/v1/roles/**")))
                // Job Service hosts only the requirements report; the rest of
                // /analytics is not migrated.
                .and(proxy("job", upstream(discovered, "job", services.job()), Csrf.GATEWAY,
                        path("/api/v1/jobs/**").or(path("/api/v1/analytics/requirements-report"))))
                .and(proxy("candidate", upstream(discovered, "candidate", services.candidate()), Csrf.GATEWAY,
                        path("/api/v1/candidates/**")))
                .and(proxy("application", upstream(discovered, "application", services.application()), Csrf.GATEWAY,
                        path("/api/v1/applications/**")
                                .or(path("/api/v1/jd-confirmation/**"))
                                .or(path("/api/v1/application-logistics/**"))))
                .and(proxy("document", upstream(discovered, "document", services.document()), Csrf.GATEWAY,
                        path("/api/v1/documents/**")))
                .and(proxy("interview", upstream(discovered, "interview", services.interview()), Csrf.GATEWAY,
                        path("/api/v1/interviews/**")))
                .and(proxy("offer", upstream(discovered, "offer", services.offer()), Csrf.GATEWAY,
                        offerServiceRoutes()))
                .and(proxy("ai", new Upstream.Fixed(services.ai()), Csrf.GATEWAY,
                        path("/api/v1/ai/**")))
                .and(proxy("audit", upstream(discovered, "audit", services.audit()), Csrf.GATEWAY,
                        GET("/api/v1/audit").or(GET("/api/v1/audit/**"))))
                // Never discovered: the legacy backend is not registered with Eureka.
                .and(proxy("legacy", new Upstream.Fixed(services.legacy()), Csrf.NOT_APPLICABLE,
                        legacyPublicRoutes()));
    }

    /** Where a route sends its requests: a fixed URL, or an instance resolved per request. */
    private sealed interface Upstream {
        record Fixed(URI uri) implements Upstream {
        }

        record Discovered(HandlerFilterFunction<ServerResponse, ServerResponse> resolver) implements Upstream {
        }
    }

    private static Upstream upstream(DiscoveredUpstreams discovered, String routeId, URI fixed) {
        return discovered == null ? new Upstream.Fixed(fixed) : new Upstream.Discovered(discovered.resolver(routeId));
    }

    /**
     * The legacy Python APIs the frontend still calls that work without a
     * session: the public careers page and the token-gated candidate rate-card
     * response (staff rate cards are Offer Service's since Batch 2). Each is listed by method and exact path, as defined in the legacy
     * backend's routers ({@code careers.py}, {@code rate_cards.py public_router}).
     *
     * <p>Legacy APIs that need a logged-in user (settings, search, audit,
     * legacy offers, analytics overview) are deliberately not
     * routed: the legacy backend only accepts its own session cookie, so a Java
     * session gets a 401 there, which the frontend treats as an expired session
     * and logs the user out. They keep the gateway's ENDPOINT_NOT_MIGRATED 404.
     */
    private static RequestPredicate legacyPublicRoutes() {
        return GET("/api/v1/careers/jobs")
                .or(POST("/api/v1/careers/apply"))
                .or(GET("/api/v1/rate-card-response/{token}"))
                .or(POST("/api/v1/rate-card-response/{token}/accept"))
                .or(POST("/api/v1/rate-card-response/{token}/request-revision"));
    }

    private static RequestPredicate offerServiceRoutes() {
        return path("/api/v1/offers/my-offers/**")
                .or(path("/api/v1/offers/public/**"))
                .or(offerIdIsUuid())
                // Staff rate cards (migration plan Batch 2). Distinct from the
                // legacy candidate route /api/v1/rate-card-response/**, which
                // keeps going to the legacy backend.
                .or(path("/api/v1/rate-cards/**"))
                .or(GET("/api/v1/offers/employment-types"))
                // Staff list of a candidate's offers: camelCase candidateId only.
                .or(GET("/api/v1/offers").and(hasQueryParam("candidateId")))
                // Create: same method and path as the legacy Make Offer, so only
                // requests marked X-Offer-Api: java go to Offer Service.
                .or(POST("/api/v1/offers").and(headerEqualsIgnoreCase("X-Offer-Api", "java")));
    }

    /**
     * A failure to get a response from the service becomes a gateway 502/504
     * ({@link UpstreamFailureResponses}). A response the service sent â€” any
     * status â€” is not an exception here and passes through unchanged.
     */
    /** Where a route's cookie-authenticated unsafe requests get their CSRF check. */
    private enum Csrf { GATEWAY, CHECKED_BY_SERVICE, NOT_APPLICABLE }

    /**
     * Filters run in the order they are added (the first added is outermost).
     * The upstream step sits where the fixed route's {@code uri()} always sat:
     * after the CSRF check, so a request the gateway rejects never selects, let
     * alone reaches, a discovered instance. A fixed route's chain is exactly what
     * it was before discovery existed.
     */
    private static RouterFunction<ServerResponse> proxy(String routeId, Upstream upstream, Csrf csrf,
                                                        RequestPredicate predicate) {
        var builder = route(routeId).route(predicate, http());
        if (csrf == Csrf.GATEWAY) {
            builder = builder.filter(CsrfProtection.doubleSubmit(routeId));
        }
        builder = switch (upstream) {
            case Upstream.Fixed fixed -> builder.before(uri(fixed.uri()));
            case Upstream.Discovered discovered -> builder.filter(discovered.resolver());
        };
        return builder
                .before(preserveHostHeader())
                .onError(ResourceAccessException.class,
                        (failure, request) -> UpstreamFailureResponses.from(routeId, failure, request))
                .build();
    }
}
