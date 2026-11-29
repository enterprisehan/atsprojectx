package com.handigital.talenthiring.candidateservice.repository;

import com.handigital.talenthiring.candidateservice.dto.export.CandidateExportProjection;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class CandidateRepositoryImpl implements CandidateRepositoryCustom {

    @PersistenceContext
    private EntityManager entityManager;

    private record CandidateIdSearchResult(
            List<Integer> candidateIds,
            long total
    ) {
    }

    @Override
    public Page<Candidate> search(
            String tenantId,
            String q,
            String recruiter,
            String client,
            Collection<Integer> ids,
            Double experienceMin,
            Double experienceMax,
            boolean experienceMinExclusive,
            Pageable pageable
    ) {
        CandidateIdSearchResult idResult = queryCandidateIds(
                tenantId,
                q,
                recruiter,
                client,
                ids,
                experienceMin,
                experienceMax,
                experienceMinExclusive,
                pageable
        );

        if (idResult.candidateIds().isEmpty()) {
            return new PageImpl<>(
                    List.of(),
                    pageable,
                    idResult.total()
            );
        }

        List<Candidate> candidates = entityManager.createQuery(
                        """
                        SELECT c
                        FROM Candidate c
                        WHERE c.tenantId = :tenantId
                          AND c.id IN :ids
                        """,
                        Candidate.class
                )
                .setParameter("tenantId", tenantId)
                .setParameter("ids", idResult.candidateIds())
                .getResultList();

        Map<Integer, Candidate> candidatesById = new HashMap<>();
        for (Candidate candidate : candidates) {
            candidatesById.put(candidate.getId(), candidate);
        }

        List<Candidate> orderedCandidates = new ArrayList<>(idResult.candidateIds().size());
        for (Integer candidateId : idResult.candidateIds()) {
            Candidate candidate = candidatesById.get(candidateId);
            if (candidate != null) {
                orderedCandidates.add(candidate);
            }
        }

        return new PageImpl<>(
                orderedCandidates,
                pageable,
                idResult.total()
        );
    }

    @Override
    public Page<CandidateExportProjection> searchForExport(
            String tenantId,
            String q,
            String recruiter,
            String client,
            Collection<Integer> ids,
            Double experienceMin,
            Double experienceMax,
            boolean experienceMinExclusive,
            Pageable pageable
    ) {
        CandidateIdSearchResult idResult = queryCandidateIds(
                tenantId,
                q,
                recruiter,
                client,
                ids,
                experienceMin,
                experienceMax,
                experienceMinExclusive,
                pageable
        );

        if (idResult.candidateIds().isEmpty()) {
            return new PageImpl<>(
                    List.of(),
                    pageable,
                    idResult.total()
            );
        }

        /*
         * Specifically instantiates CandidateExportProjection selecting only the 9 CSV
         * columns (plus management for fallback).
         * Does NOT select candidate resume blobs or other unneeded profile columns.
         */
        List<CandidateExportProjection> projections = entityManager.createQuery(
                        """
                        SELECT new com.handigital.talenthiring.candidateservice.dto.export.CandidateExportProjection(
                            c.id,
                            c.name,
                            c.email,
                            c.mobile,
                            c.experience,
                            c.client,
                            c.position,
                            c.recruiter,
                            c.management,
                            c.dateCreated
                        )
                        FROM Candidate c
                        WHERE c.tenantId = :tenantId
                          AND c.id IN :ids
                        """,
                        CandidateExportProjection.class
                )
                .setParameter("tenantId", tenantId)
                .setParameter("ids", idResult.candidateIds())
                .getResultList();

        Map<Integer, CandidateExportProjection> projectionsById = new HashMap<>();
        for (CandidateExportProjection projection : projections) {
            projectionsById.put(projection.id(), projection);
        }

        List<CandidateExportProjection> orderedProjections = new ArrayList<>(idResult.candidateIds().size());
        for (Integer candidateId : idResult.candidateIds()) {
            CandidateExportProjection projection = projectionsById.get(candidateId);
            if (projection != null) {
                orderedProjections.add(projection);
            }
        }

        return new PageImpl<>(
                orderedProjections,
                pageable,
                idResult.total()
        );
    }

    private CandidateIdSearchResult queryCandidateIds(
            String tenantId,
            String q,
            String recruiter,
            String client,
            Collection<Integer> ids,
            Double experienceMin,
            Double experienceMax,
            boolean experienceMinExclusive,
            Pageable pageable
    ) {
        StringBuilder sql = new StringBuilder("""
            SELECT c.id
            FROM candidates c
            WHERE c.tenant_id = :tenantId
            """);

        StringBuilder countSql = new StringBuilder("""
            SELECT COUNT(*)
            FROM candidates c
            WHERE c.tenant_id = :tenantId
            """);

        List<String> conditions = new ArrayList<>();

        if (q != null && !q.isBlank()) {
            conditions.add("""
                (
                       LOWER(c.name) LIKE LOWER(:query)
                    OR LOWER(c.email) LIKE LOWER(:query)
                    OR LOWER(c.skills) LIKE LOWER(:query)
                    OR LOWER(c.position) LIKE LOWER(:query)
                    OR LOWER(c.client) LIKE LOWER(:query)
                )
                """);
        }

        if (recruiter != null && !recruiter.isBlank()) {
            conditions.add("c.recruiter = :recruiter");
        }

        if (client != null && !client.isBlank()) {
            conditions.add("c.client = :client");
        }

        if (ids != null && !ids.isEmpty()) {
            conditions.add("c.id IN (:ids)");
        }

        if (experienceMin != null) {
            String operator = experienceMinExclusive ? ">" : ">=";
            conditions.add("""
                CASE
                    WHEN TRIM(c.experience) ~ '^[0-9]+(\\.[0-9]+)?$'
                    THEN CAST(TRIM(c.experience) AS DOUBLE PRECISION)
                    ELSE NULL
                END
                """ + operator + " :experienceMin");
        }

        if (experienceMax != null) {
            conditions.add("""
                CASE
                    WHEN TRIM(c.experience) ~ '^[0-9]+(\\.[0-9]+)?$'
                    THEN CAST(TRIM(c.experience) AS DOUBLE PRECISION)
                    ELSE NULL
                END <= :experienceMax
                """);
        }

        for (String condition : conditions) {
            sql.append(" AND ").append(condition);
            countSql.append(" AND ").append(condition);
        }

        sql.append(" ORDER BY c.id DESC");

        Query query = entityManager.createNativeQuery(sql.toString());
        Query countQuery = entityManager.createNativeQuery(countSql.toString());

        query.setParameter("tenantId", tenantId);
        countQuery.setParameter("tenantId", tenantId);

        if (q != null && !q.isBlank()) {
            String searchValue = "%" + q.trim() + "%";
            query.setParameter("query", searchValue);
            countQuery.setParameter("query", searchValue);
        }

        if (recruiter != null && !recruiter.isBlank()) {
            query.setParameter("recruiter", recruiter);
            countQuery.setParameter("recruiter", recruiter);
        }

        if (client != null && !client.isBlank()) {
            query.setParameter("client", client);
            countQuery.setParameter("client", client);
        }

        if (ids != null && !ids.isEmpty()) {
            query.setParameter("ids", ids);
            countQuery.setParameter("ids", ids);
        }

        if (experienceMin != null) {
            query.setParameter("experienceMin", experienceMin);
            countQuery.setParameter("experienceMin", experienceMin);
        }

        if (experienceMax != null) {
            query.setParameter("experienceMax", experienceMax);
            countQuery.setParameter("experienceMax", experienceMax);
        }

        Number total = (Number) countQuery.getSingleResult();

        query.setFirstResult((int) pageable.getOffset());
        query.setMaxResults(pageable.getPageSize());

        @SuppressWarnings("unchecked")
        List<Number> idResults = query.getResultList();

        List<Integer> candidateIds = idResults.stream()
                .map(Number::intValue)
                .toList();

        return new CandidateIdSearchResult(candidateIds, total.longValue());
    }
}