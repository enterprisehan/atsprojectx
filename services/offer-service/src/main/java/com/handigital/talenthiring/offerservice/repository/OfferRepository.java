package com.handigital.talenthiring.offerservice.repository;

import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import org.springframework.data.domain.Page;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Every read is tenant scoped. This extends the bare {@link Repository} rather
 * than JpaRepository on purpose, so no unscoped findById/findAll/delete is
 * exposed — offers are withdrawn, never hard-deleted.
 */
public interface OfferRepository extends Repository<Offer, UUID> {

    Offer save(Offer offer);

    /** Flushes so @PreUpdate timestamps and DB constraint violations surface inside the request. */
    Offer saveAndFlush(Offer offer);

    Optional<Offer> findByTenantIdAndId(
            String tenantId,
            UUID id
    );

    boolean existsByTenantIdAndId(
            String tenantId,
            UUID id
    );

    /**
     * Same tenant-scoped lookup, but takes a row lock (SELECT ... FOR UPDATE)
     * so concurrent status transitions on one offer run one after the other.
     * Must be called inside a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Offer o where o.tenantId = :tenantId and o.id = :id")
    Optional<Offer> findByTenantIdAndIdForUpdate(
            @Param("tenantId") String tenantId,
            @Param("id") UUID id
    );

    /** Duplicate guard: is there already an offer in this status for the application? */
    boolean existsByTenantIdAndApplicationIdAndStatus(
            String tenantId,
            UUID applicationId,
            OfferStatus status
    );

    /** Resolves a candidate's public offer link (its JWT ID) within the token's tenant. */
    Optional<Offer> findByTenantIdAndPublicTokenJti(
            String tenantId,
            String publicTokenJti
    );

    /** Same as {@link #findByTenantIdAndPublicTokenJti} with a row lock, for the candidate's response. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Offer o where o.tenantId = :tenantId and o.publicTokenJti = :publicTokenJti")
    Optional<Offer> findByTenantIdAndPublicTokenJtiForUpdate(
            @Param("tenantId") String tenantId,
            @Param("publicTokenJti") String publicTokenJti
    );

    Optional<Offer> findFirstByTenantIdAndApplicationIdOrderByCreatedAtDesc(
            String tenantId,
            UUID applicationId
    );

    java.util.List<Offer> findAllByTenantIdAndApplicationIdOrderByCreatedAtDesc(
            String tenantId,
            UUID applicationId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Offer o where o.tenantId = :tenantId and o.applicationId = :applicationId and o.status = :status")
    Optional<Offer> findFirstByTenantIdAndApplicationIdAndStatusForUpdate(
            @Param("tenantId") String tenantId,
            @Param("applicationId") UUID applicationId,
            @Param("status") OfferStatus status
    );

    /**
     * The list query: always tenant scoped, optional filters (null = not
     * filtered). Ordering comes from the Pageable's sort.
     */
    @Query("""
            select o from Offer o
            where o.tenantId = :tenantId
              and (:applicationId is null or o.applicationId = :applicationId)
              and (:candidateId is null or o.candidateId = :candidateId)
              and (:jobId is null or o.jobId = :jobId)
              and (:status is null or o.status = :status)
              and (:creatorUserId is null or o.creatorUserId = :creatorUserId)
            """)
    Page<Offer> search(
            @Param("tenantId") String tenantId,
            @Param("applicationId") UUID applicationId,
            @Param("candidateId") Integer candidateId,
            @Param("jobId") UUID jobId,
            @Param("status") OfferStatus status,
            @Param("creatorUserId") Integer creatorUserId,
            Pageable pageable
    );
}
