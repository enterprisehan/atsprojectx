package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Documents how the gateway forwards query strings. It does NOT forward the raw
 * query byte for byte: Spring Cloud Gateway Server Web MVC 5.0.3 rebuilds it from
 * the decoded request parameters and re-encodes every name and value
 * ({@code ProxyExchangeHandlerFunction} via {@code MvcUtils.encodeQueryParams}).
 * The decoded values a Spring service sees are unchanged; these tests pin the
 * exact bytes so a gateway upgrade that changes them is noticed.
 */
class QueryStringForwardingIntegrationTest extends GatewayIntegrationTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            // Comma-separated IDs (Candidates.jsx, interviewApi.js): commas are percent-encoded.
            "/api/v1/candidates/search?ids=1,2,3 | /api/v1/candidates/search?ids=1%2C2%2C3",
            // Repeated parameter: kept, in order.
            "/api/v1/candidates/search?status=OPEN&status=HOLD | /api/v1/candidates/search?status=OPEN&status=HOLD",
            // Repeated parameter split by another: values are grouped under the first occurrence.
            "/api/v1/candidates/search?a=1&b=2&a=3 | /api/v1/candidates/search?a=1&a=3&b=2",
            // '+' means a space in a query and is re-encoded as %20.
            "/api/v1/candidates/search?q=a+b | /api/v1/candidates/search?q=a%20b",
            // An encoded plus stays an encoded plus.
            "/api/v1/candidates/search?q=a%2Bb | /api/v1/candidates/search?q=a%2Bb",
            // Valueless parameter gains an explicit empty value.
            "/api/v1/candidates/search?flag | /api/v1/candidates/search?flag=",
            "/api/v1/candidates/search?flag=&size=5 | /api/v1/candidates/search?flag=&size=5",
            // Already-canonical queries pass through as sent.
            "/api/v1/candidates/search?q=a%20b&size=5 | /api/v1/candidates/search?q=a%20b&size=5"
    })
    void forwardsReEncodedQuery(String sent, String receivedByUpstream) {
        assertThat(send("GET", sent).statusCode()).isEqualTo(200);

        assertThat(CANDIDATE.onlyRequest().rawPathAndQuery()).isEqualTo(receivedByUpstream);
    }
}
