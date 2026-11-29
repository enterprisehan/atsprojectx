package com.handigital.talenthiring.jobservice.client;

import com.handigital.talenthiring.jobservice.exception.DownstreamDataUnavailableException;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Component
public class AuthUserLookupClientImpl implements AuthUserLookupClient {

    /** Matches auth-service's per-request cap on {@code /users/names}. */
    static final int MAX_IDS_PER_REQUEST = 500;

    private static final ParameterizedTypeReference<List<UserName>> NAME_LIST =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient restClient;

    public AuthUserLookupClientImpl(RestClient authServiceRestClient) {
        this.restClient = authServiceRestClient;
    }

    @Override
    public Map<Integer, String> findNames(Collection<Integer> userIds, String authorization) {
        List<Integer> ids = userIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Integer, String> names = new HashMap<>();
        for (int from = 0; from < ids.size(); from += MAX_IDS_PER_REQUEST) {
            List<Integer> chunk = new ArrayList<>(ids.subList(from, Math.min(ids.size(), from + MAX_IDS_PER_REQUEST)));
            for (UserName user : fetch(chunk, authorization)) {
                if (user != null && user.id() != null && user.name() != null) {
                    names.put(user.id(), user.name());
                }
            }
        }
        return names;
    }

    private List<UserName> fetch(List<Integer> ids, String authorization) {
        String csv = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        List<UserName> body;
        try {
            body = restClient
                    .get()
                    .uri(uri -> uri.path("/api/v1/users/names").queryParam("ids", csv).build())
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(NAME_LIST);
        } catch (RestClientResponseException exception) {
            throw new DownstreamDataUnavailableException(
                    "auth-service returned HTTP " + exception.getStatusCode().value() + " for user names", exception);
        } catch (Exception exception) {
            throw new DownstreamDataUnavailableException("auth-service is unavailable for user names", exception);
        }
        if (body == null) {
            throw new DownstreamDataUnavailableException("auth-service returned no body for user names");
        }
        return body;
    }

    /** auth-service's {@code UserNameResponse}. */
    record UserName(Integer id, String name) {
    }
}
