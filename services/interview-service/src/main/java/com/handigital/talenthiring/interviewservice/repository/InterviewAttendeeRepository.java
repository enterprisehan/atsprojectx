package com.handigital.talenthiring.interviewservice.repository;

import com.handigital.talenthiring.interviewservice.entity.InterviewAttendee;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/**
 * Read-only, tenant-scoped lookups of attendee rows — the "interviews I'm on
 * the panel for" side. Attendees are written through {@code Interview}'s
 * cascade, never on their own.
 */
public interface InterviewAttendeeRepository extends Repository<InterviewAttendee, UUID> {

    List<InterviewAttendee> findAllByTenantIdAndUserId(
            String tenantId,
            Integer userId
    );

    List<InterviewAttendee> findAllByTenantIdAndInterview_Id(
            String tenantId,
            UUID interviewId
    );

    /** {@code email} must already be normalized with {@link InterviewAttendee#normalizeEmail}. */
    boolean existsByTenantIdAndEmailAndUserIdIsNull(
            String tenantId,
            String email
    );

    /**
     * Fills in a row that has no user ID, and never replaces one: the condition is
     * checked by the update itself, so of several concurrent callers only one wins.
     * {@code email} must already be normalized.
     *
     * @return the number of rows bound, 0 or 1
     */
    @Modifying
    @Query("""
            update InterviewAttendee a
            set a.userId = :userId
            where a.id = :attendeeId
              and a.tenantId = :tenantId
              and a.userId is null
              and lower(a.email) = :email
            """)
    int bindUserId(
            @Param("attendeeId") UUID attendeeId,
            @Param("tenantId") String tenantId,
            @Param("email") String email,
            @Param("userId") Integer userId
    );

    /** {@code email} must already be normalized with {@link InterviewAttendee#normalizeEmail}. */
    List<InterviewAttendee> findAllByTenantIdAndEmail(
            String tenantId,
            String email
    );
}
