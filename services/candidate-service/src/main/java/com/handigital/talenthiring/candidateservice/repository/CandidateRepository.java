package com.handigital.talenthiring.candidateservice.repository;

import com.handigital.talenthiring.candidateservice.entity.Candidate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CandidateRepository
        extends JpaRepository<Candidate, Integer>, CandidateRepositoryCustom {

    Optional<Candidate> findByIdAndTenantId(
            Integer id,
            String tenantId
    );

    List<Candidate> findAllByTenantIdOrderByIdAsc(
            String tenantId
    );

    Page<Candidate> findAllByTenantIdOrderByIdAsc(
            String tenantId,
            Pageable pageable
    );

    List<Candidate> findAllByTenantIdAndRecruiterOrderByIdDesc(
            String tenantId,
            String recruiter
    );

    Page<Candidate> findAllByTenantIdAndRecruiterOrderByIdDesc(
            String tenantId,
            String recruiter,
            Pageable pageable
    );

    List<Candidate> findAllByTenantIdAndIdIn(
            String tenantId,
            Collection<Integer> ids
    );

    @Query("""
        SELECT c
        FROM Candidate c
        WHERE c.tenantId = :tenantId
          AND c.id IN :ids
        """)
    List<Candidate> findAllByTenantIdAndIdsWithResume(
            @Param("tenantId") String tenantId,
            @Param("ids") Collection<Integer> ids
    );

    @Query("""
        SELECT c
        FROM Candidate c
        WHERE c.tenantId = :tenantId
          AND LOWER(TRIM(c.email)) = LOWER(TRIM(:email))
        ORDER BY c.id ASC
        """)
    Optional<Candidate> findFirstByTenantIdAndEmail(
            @Param("tenantId") String tenantId,
            @Param("email") String email
    );

    @Query("""
        SELECT CASE WHEN COUNT(c) > 0 THEN TRUE ELSE FALSE END
        FROM Candidate c
        WHERE c.tenantId = :tenantId
          AND LOWER(TRIM(c.email)) = LOWER(TRIM(:email))
        """)
    boolean existsByTenantIdAndEmail(
            @Param("tenantId") String tenantId,
            @Param("email") String email
    );

    @Query("""
        SELECT CASE WHEN COUNT(c) > 0 THEN TRUE ELSE FALSE END
        FROM Candidate c
        WHERE c.tenantId = :tenantId
          AND LOWER(TRIM(c.email)) = LOWER(TRIM(:email))
          AND c.id <> :id
        """)
    boolean existsByTenantIdAndEmailAndIdNot(
            @Param("tenantId") String tenantId,
            @Param("email") String email,
            @Param("id") Integer id
    );

    boolean existsByIdAndTenantId(
            Integer id,
            String tenantId
    );

    List<Candidate> findAllByTenantIdAndClientOrderByIdDesc(
            String tenantId,
            String client
    );

    long countByTenantIdAndClient(
            String tenantId,
            String client
    );

    long countByTenantIdAndRecruiter(
            String tenantId,
            String recruiter
    );

    @Modifying
    @Query("""
        UPDATE Candidate c
        SET c.recruiter = :toRecruiter
        WHERE c.tenantId = :tenantId
          AND c.recruiter = :fromRecruiter
          AND c.id IN :ids
        """)
    int transferRecruiter(
            @Param("tenantId") String tenantId,
            @Param("fromRecruiter") String fromRecruiter,
            @Param("toRecruiter") String toRecruiter,
            @Param("ids") Collection<Integer> ids
    );

    @Modifying
    @Query("""
        UPDATE Candidate c
        SET c.recruiter = :toRecruiter
        WHERE c.tenantId = :tenantId
          AND c.recruiter = :fromRecruiter
        """)
    int transferAllRecruiter(
            @Param("tenantId") String tenantId,
            @Param("fromRecruiter") String fromRecruiter,
            @Param("toRecruiter") String toRecruiter
    );

    /**
     * Candidates still on the legacy resume path: BYTEA present, never
     * uploaded to Document Service. Used only by
     * {@code CandidateResumeMigrationService}, one small page at a time so a
     * migration run never processes the whole tenant in a single query.
     */
    List<Candidate> findByTenantIdAndResumeDocumentIdIsNullAndResumeIsNotNullOrderByIdAsc(
            String tenantId,
            Pageable pageable
    );
}