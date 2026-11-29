package com.handigital.talenthiring.offerservice.repository;

import com.handigital.talenthiring.offerservice.entity.RateCard;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/**
 * Every read is tenant scoped. Like OfferRepository this extends the bare
 * {@link Repository}: no unscoped findById/findAll/delete. Cards are withdrawn,
 * never deleted.
 */
public interface RateCardRepository extends Repository<RateCard, UUID> {

    RateCard save(RateCard card);

    /** Flushes so @PreUpdate timestamps and DB constraint violations surface inside the request. */
    RateCard saveAndFlush(RateCard card);

    Optional<RateCard> findByTenantIdAndId(String tenantId, UUID id);

    /** Row lock (SELECT ... FOR UPDATE): concurrent actions on one card run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RateCard r where r.tenantId = :tenantId and r.id = :id")
    Optional<RateCard> findByTenantIdAndIdForUpdate(@Param("tenantId") String tenantId, @Param("id") UUID id);

    boolean existsByTenantIdAndOfferIdAndStatusIn(String tenantId, UUID offerId, Collection<RateCardStatus> statuses);

    boolean existsByTenantIdAndCandidateIdAndStatusIn(String tenantId, Integer candidateId,
                                                     Collection<RateCardStatus> statuses);

    /** A live freelancer card (raised on the application, no offer) already exists for this application. */
    boolean existsByTenantIdAndApplicationIdAndOfferIdIsNullAndStatusIn(String tenantId, UUID applicationId,
                                                                       Collection<RateCardStatus> statuses);

    /**
     * The list query: tenant scoped, optional filters (null = not filtered).
     * {@code visibleTo} limits a non-tenant-wide caller to cards they raised or
     * cards under an offer they raised (null = tenant-wide). Freelancer cards
     * have no offer, hence the left join.
     */
    @Query("""
            select r from RateCard r left join Offer o on o.id = r.offerId and o.tenantId = :tenantId
            where r.tenantId = :tenantId
              and (r.offerId is null or o.id is not null)
              and (:candidateId is null or r.candidateId = :candidateId)
              and (:offerId is null or r.offerId = :offerId)
              and (:status is null or r.status = :status)
              and (:visibleTo is null or r.createdByUserId = :visibleTo or o.creatorUserId = :visibleTo)
            """)
    Page<RateCard> search(
            @Param("tenantId") String tenantId,
            @Param("candidateId") Integer candidateId,
            @Param("offerId") UUID offerId,
            @Param("status") RateCardStatus status,
            @Param("visibleTo") Integer visibleTo,
            Pageable pageable
    );

    java.util.List<RateCard> findAllByTenantIdAndApplicationIdOrderByCreatedAtDesc(String tenantId, java.util.UUID applicationId);

    java.util.List<RateCard> findAllByTenantIdAndApplicationIdOrderByUpdatedAtDescCreatedAtDesc(String tenantId, java.util.UUID applicationId);
}
