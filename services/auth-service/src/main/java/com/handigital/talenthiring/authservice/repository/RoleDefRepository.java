package com.handigital.talenthiring.authservice.repository;

import com.handigital.talenthiring.authservice.entity.RoleDef;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RoleDefRepository extends JpaRepository<RoleDef, Long> {

    List<RoleDef> findByTenantIdOrderById(String tenantId);

    Optional<RoleDef> findByTenantIdAndName(String tenantId, String name);

    boolean existsByTenantId(String tenantId);
}
