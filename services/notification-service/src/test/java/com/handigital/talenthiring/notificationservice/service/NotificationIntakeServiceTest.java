package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest;
import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest.Recipient;
import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import com.handigital.talenthiring.notificationservice.exception.NotificationIdempotencyConflictException;
import com.handigital.talenthiring.notificationservice.exception.ServiceTokenBindingException;
import com.handigital.talenthiring.notificationservice.repository.NotificationRepository;
import com.handigital.talenthiring.notificationservice.security.ServicePrincipal;
import com.handigital.talenthiring.notificationservice.service.NotificationIntakeService.IntakeResult;
import com.handigital.talenthiring.notificationservice.validation.NotificationRequestValidator;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The insert-race path, driven deterministically: the pre-check sees no row,
 * the insert then loses to a concurrent winner, and the answer comes from the
 * winner's row.
 */
class NotificationIntakeServiceTest {

    private static final UUID EVENT = UUID.randomUUID();
    private static final ServicePrincipal CALLER =
            new ServicePrincipal("offer-service", Set.of("notification.notifications:write"), "tenant-a", EVENT);

    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final NotificationIntakeService service = new NotificationIntakeService(
            repository, new NotificationRequestValidator("INTAKE_TEST"::equals));

    @Test
    void lostInsertRace_withTheSameContent_isAnIdempotentReplay() {
        Notification winner = stored(fingerprintOf(request()));
        when(repository.findByIdempotencyKey(any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.empty(), Optional.of(winner));
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        IntakeResult result = service.accept(CALLER, request());

        assertFalse(result.created());
        assertEquals(winner.getId(), result.notificationId());
    }

    @Test
    void lostInsertRace_withDifferentContent_isAConflict() {
        Notification winner = stored("f".repeat(64));
        when(repository.findByIdempotencyKey(any(), any(), any(), any(), any(), any()))
                .thenReturn(Optional.empty(), Optional.of(winner));
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThrows(NotificationIdempotencyConflictException.class, () -> service.accept(CALLER, request()));
    }

    @Test
    void integrityFailureWithNoWinningRow_isRethrown() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("check constraint");
        when(repository.findByIdempotencyKey(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class, () -> service.accept(CALLER, request())));
    }

    @Test
    void bindingMismatches_areRefusedBeforeTheDatabaseIsTouched() {
        NotificationIntakeRequest otherEvent = new NotificationIntakeRequest(UUID.randomUUID(), "offer-service",
                "INTAKE_TEST", null, request().recipient(), Map.of(), null, null, "2026-10-07T09:15:30+05:30");
        NotificationIntakeRequest otherSource = new NotificationIntakeRequest(EVENT, "application-service",
                "INTAKE_TEST", null, request().recipient(), Map.of(), null, null, "2026-10-07T09:15:30+05:30");

        assertThrows(ServiceTokenBindingException.class, () -> service.accept(CALLER, otherEvent));
        assertThrows(ServiceTokenBindingException.class, () -> service.accept(CALLER, otherSource));
        verifyNoInteractions(repository);
    }

    @Test
    void existingRowFoundByThePreCheck_skipsTheInsert() {
        Notification existing = stored(fingerprintOf(request()));
        when(repository.findByIdempotencyKey(any(), any(), any(), any(), any(), any())).thenReturn(Optional.of(existing));

        assertFalse(service.accept(CALLER, request()).created());
        verify(repository, never()).saveAndFlush(any());
    }

    // ================================================================ helpers

    private static NotificationIntakeRequest request() {
        return new NotificationIntakeRequest(EVENT, "offer-service", "INTAKE_TEST", null,
                new Recipient(RecipientType.CANDIDATE, "501", "a@example.com", null),
                Map.of("name", "Asha"), null, null, "2026-10-07T09:15:30+05:30");
    }

    private static String fingerprintOf(NotificationIntakeRequest request) {
        NotificationRequestValidator validator = new NotificationRequestValidator("INTAKE_TEST"::equals);
        return RequestFingerprint.of("offer-service", request, validator.validate(request, "offer-service"));
    }

    private static Notification stored(String fingerprint) {
        Notification notification = spy(new Notification("tenant-a", "offer-service", EVENT, "INTAKE_TEST", null,
                RecipientType.CANDIDATE, "501", "a@example.com", null, "{}", null, null,
                OffsetDateTime.now(), fingerprint));
        when(notification.getId()).thenReturn(UUID.randomUUID());
        return notification;
    }
}
