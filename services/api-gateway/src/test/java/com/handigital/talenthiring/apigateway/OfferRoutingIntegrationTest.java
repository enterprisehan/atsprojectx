package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Offer Service owns only the offer routes the frontend has migrated (the
 * rules in frontend/vite.config.js). Every legacy offer call must stay off
 * Offer Service and get the gateway's "not migrated" 404.
 */
class OfferRoutingIntegrationTest extends GatewayIntegrationTest {

    private static final String UUID = "3f2b8c1e-9a4d-4e7b-8c2f-1a2b3c4d5e6f";
    private static final Map<String, String> NO_HEADERS = Map.of();

    static Stream<Arguments> offerServiceRoutes() {
        return Stream.of(
                Arguments.of("GET", "/api/v1/offers/my-offers/by-application/" + UUID, NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers/my-offers/by-application/" + UUID + "/respond", NO_HEADERS),
                Arguments.of("GET", "/api/v1/offers/public/review?token=opaque", NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers/public/respond", NO_HEADERS),
                Arguments.of("GET", "/api/v1/offers/" + UUID, NO_HEADERS),
                Arguments.of("GET", "/api/v1/offers/" + UUID.toUpperCase(), NO_HEADERS),
                Arguments.of("PATCH", "/api/v1/offers/" + UUID + "/withdraw", NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers/" + UUID + "/public-link", NO_HEADERS),
                Arguments.of("GET", "/api/v1/offers?candidateId=12", NO_HEADERS),
                Arguments.of("GET", "/api/v1/offers?status=PENDING&candidateId=12", NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers", Map.of("X-Offer-Api", "java")),
                Arguments.of("POST", "/api/v1/offers", Map.of("X-Offer-Api", "JAVA")),
                Arguments.of("GET", "/api/v1/offers/employment-types", NO_HEADERS),
                Arguments.of("GET", "/api/v1/rate-cards?candidateId=12", NO_HEADERS),
                Arguments.of("GET", "/api/v1/rate-cards", NO_HEADERS),
                Arguments.of("GET", "/api/v1/rate-cards/card-rules", NO_HEADERS),
                Arguments.of("GET", "/api/v1/rate-cards/billing-types?employmentType=FREELANCER", NO_HEADERS),
                Arguments.of("POST", "/api/v1/rate-cards", NO_HEADERS),
                Arguments.of("GET", "/api/v1/rate-cards/" + UUID, NO_HEADERS),
                Arguments.of("PUT", "/api/v1/rate-cards/" + UUID, NO_HEADERS),
                Arguments.of("POST", "/api/v1/rate-cards/" + UUID + "/send", NO_HEADERS),
                Arguments.of("POST", "/api/v1/rate-cards/" + UUID + "/withdraw", NO_HEADERS),
                Arguments.of("POST", "/api/v1/rate-cards/" + UUID + "/accept-on-behalf", NO_HEADERS),
                Arguments.of("POST", "/api/v1/rate-cards/" + UUID + "/request-revision-on-behalf", NO_HEADERS));
    }

    @ParameterizedTest(name = "{0} {1} {2} -> offer")
    @MethodSource("offerServiceRoutes")
    void routesMigratedOfferCallsToOfferService(String method, String pathAndQuery, Map<String, String> headers) {
        HttpResponse<String> response = send(method, pathAndQuery, headers, method.equals("GET") ? null : "{}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("offer");
        assertThat(OFFER.onlyRequest().rawPathAndQuery()).isEqualTo(pathAndQuery);
    }

    static Stream<Arguments> legacyOfferCalls() {
        return Stream.of(
                Arguments.of("GET", "/api/v1/offers/42", NO_HEADERS),
                Arguments.of("PATCH", "/api/v1/offers/42/status", NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers/42/onboard", NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers/employment-types", NO_HEADERS),
                Arguments.of("GET", "/api/v1/offers?candidate_id=12", NO_HEADERS),
                Arguments.of("GET", "/api/v1/offers", NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers", NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers?candidateId=12", NO_HEADERS),
                Arguments.of("POST", "/api/v1/offers", Map.of("X-Offer-Api", "javascript")),
                Arguments.of("POST", "/api/v1/offers", Map.of("X-Offer-Api", "legacy")),
                Arguments.of("GET", "/api/v1/offers/not-a-uuid-3f2b8c1e", NO_HEADERS));
    }

    @ParameterizedTest(name = "{0} {1} {2} -> not migrated")
    @MethodSource("legacyOfferCalls")
    void keepsLegacyOfferCallsOffOfferService(String method, String pathAndQuery, Map<String, String> headers) {
        HttpResponse<String> response = send(method, pathAndQuery, headers, method.equals("GET") ? null : "{}");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(json(response).get("error").asString()).isEqualTo("ENDPOINT_NOT_MIGRATED");
        assertThat(upstreamsHit()).isEmpty();
    }
}
