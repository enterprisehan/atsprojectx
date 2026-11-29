package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.entity.CandidateActivationOutboxEvent;
import com.handigital.talenthiring.authservice.entity.CandidateActivationToken;
import com.handigital.talenthiring.authservice.entity.NotificationOutboxStatus;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.BadRequestException;
import com.handigital.talenthiring.authservice.repository.CandidateActivationOutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The CANDIDATE_ACTIVATION intake payload: exactly the Notification contract,
 * display data only, and an opaque link reference — never the raw token, its
 * hash, its seed or any URL.
 */
@ExtendWith(MockitoExtension.class)
class CandidateActivationNotificationsTest {

    private static final String TENANT = "tenant-notify";

    @Mock
    private CandidateActivationOutboxRepository outboxRepository;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final ActivationTokenDeriver deriver =
            new ActivationTokenDeriver(CandidateActivationServiceTest.TEST_LINK_SECRET);
    private CandidateActivationNotifications notifications;

    @BeforeEach
    void setUp() {
        notifications = new CandidateActivationNotifications(outboxRepository, jsonMapper);
        lenient().when(outboxRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static User candidate(String name) {
        User user = new User();
        user.setId(7);
        user.setTenantId(TENANT);
        user.setUsername("asha@example.com");
        user.setEmail("asha@example.com");
        user.setName(name);
        user.setUserType("CANDIDATE");
        user.setCandidateId(501);
        return user;
    }

    private CandidateActivationToken token(String seed, String raw) {
        CandidateActivationToken token = new CandidateActivationToken();
        token.setId(UUID.randomUUID());
        token.setUserId(7);
        token.setTenantId(TENANT);
        token.setTokenSeed(seed);
        token.setLinkRef(deriver.newLinkRef());
        token.setTokenHash("hash-" + raw.substring(0, 10));
        token.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        token.setExpiresAt(token.getCreatedAt().plusHours(48));
        return token;
    }

    @Test
    @SuppressWarnings("unchecked")
    void payloadIsTheIntakeContractWithOnlyAnOpaqueReference() {
        String seed = deriver.newSeed();
        String raw = deriver.rawToken(seed);
        CandidateActivationToken token = token(seed, raw);

        CandidateActivationOutboxEvent event = notifications.enqueue(candidate("Asha Rao"), token, raw, 48);

        assertEquals(NotificationOutboxStatus.PENDING, event.getStatus());
        assertEquals(token.getId(), event.getActivationTokenId());
        assertEquals(token.getLinkRef(), event.getLinkRef());
        assertEquals(501, event.getCandidateId());
        assertEquals(TENANT, event.getTenantId());

        Map<String, Object> body = jsonMapper.readValue(event.getPayload(), Map.class);
        assertEquals(Set.of("eventId", "sourceService", "notificationType", "recipient", "variables",
                "secureLinks", "correlationId", "occurredAt"), body.keySet());
        assertEquals(event.getId().toString(), body.get("eventId"));
        assertEquals("auth-service", body.get("sourceService"));
        assertEquals("CANDIDATE_ACTIVATION", body.get("notificationType"));
        assertEquals(Map.of("type", "CANDIDATE", "id", "501", "email", "asha@example.com", "name", "Asha Rao"),
                body.get("recipient"));
        assertEquals(Map.of("candidateName", "Asha Rao", "activationExpiry", "48 hours"), body.get("variables"));
        assertEquals(Map.of("activation", Map.of("resolver", "auth-service", "linkRef", token.getLinkRef())),
                body.get("secureLinks"));

        String payload = event.getPayload();
        assertFalse(payload.contains(raw), "raw token in payload");
        assertFalse(payload.contains(token.getTokenHash()), "token hash in payload");
        assertFalse(payload.contains(seed), "token seed in payload");
        assertFalse(payload.contains("://"), "URL in payload");
        assertFalse(payload.toLowerCase().contains("token="), "token parameter in payload");
        assertFalse(payload.contains("activationLink"), "the link must never be a variable");
    }

    @Test
    void nameCarryingLinkMaterial_isRefusedAndNothingIsStored() {
        String seed = deriver.newSeed();
        String raw = deriver.rawToken(seed);

        assertThrows(BadRequestException.class, () ->
                notifications.enqueue(candidate("Asha https://evil.example"), token(seed, raw), raw, 48));
        assertThrows(BadRequestException.class, () ->
                notifications.enqueue(candidate("Asha " + raw), token(seed, raw), raw, 48));

        verify(outboxRepository, never()).saveAndFlush(any());
    }

    @Test
    void unboundAccountCannotBeNotified() {
        User unbound = candidate("Asha");
        unbound.setCandidateId(null);
        String seed = deriver.newSeed();

        assertThrows(IllegalStateException.class, () ->
                notifications.enqueue(unbound, token(seed, deriver.rawToken(seed)), "x", 48));
        verify(outboxRepository, never()).saveAndFlush(any());
    }
}
