package com.handigital.talenthiring.jobservice.repository;

import com.handigital.talenthiring.jobservice.entity.JobOption;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every query is tenant scoped. Options are never deleted (database trigger), only deactivated. */
public interface JobOptionRepository extends JpaRepository<JobOption, UUID> {

    List<JobOption> findByTenantIdAndCategoryCodeInOrderByCategoryCodeAscSortOrderAscCodeAsc(
            String tenantId, Collection<String> categoryCodes);

    Optional<JobOption> findByTenantIdAndCategoryCodeAndCode(String tenantId, String categoryCode, String code);

    List<JobOption> findByTenantIdAndCategoryCodeAndCodeIn(String tenantId, String categoryCode,
                                                          Collection<String> codes);

    boolean existsByTenantIdAndCategoryCodeAndCode(String tenantId, String categoryCode, String code);

    long countByTenantIdAndCategoryCodeAndActiveTrue(String tenantId, String categoryCode);
}
