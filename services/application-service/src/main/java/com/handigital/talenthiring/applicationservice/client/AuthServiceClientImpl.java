package com.handigital.talenthiring.applicationservice.client;

import com.handigital.talenthiring.applicationservice.exception.ExternalServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Optional;

@Component
public class AuthServiceClientImpl implements AuthServiceClient {

    // auth-service's MeResponse: { user: { name, ... }, role, permissions, ... }
    private record MeUser(String name) {
    }

    private record Me(MeUser user) {
    }

    private final RestClient restClient;

    public AuthServiceClientImpl(RestClient authServiceRestClient) {
        this.restClient = authServiceRestClient;
    }

    @Override
    public Optional<String> currentUserName(String authorization) {
        try {
            Me me = restClient
                    .get()
                    .uri("/api/v1/users/me")
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(Me.class);
            return Optional.ofNullable(me)
                    .map(Me::user)
                    .map(MeUser::name);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "auth-service is unavailable while resolving the current user", exception);
        }
    }
}
