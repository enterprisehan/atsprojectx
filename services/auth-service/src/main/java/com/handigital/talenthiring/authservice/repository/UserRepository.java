package com.handigital.talenthiring.authservice.repository;

import com.handigital.talenthiring.authservice.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Integer> {

    // Login resolves by username alone, matching Python's contract exactly —
    // the account's own tenantId (not a caller-supplied one) becomes the JWT's
    // trusted tenant claim. See plan §7: username stays globally unique, same as
    // the Python reference; tenant_id scopes management/listing operations.
    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    Optional<User> findByUsernameAndUserType(String username, String userType);

    Optional<User> findByUsernameAndEmail(String username, String email);

    @Query("select u from User u where u.username = :username or u.email = :email or u.name = :name")
    Optional<User> findFirstByUsernameOrEmailOrName(@Param("username") String username,
                                                      @Param("email") String email,
                                                      @Param("name") String name);

    Optional<User> findFirstByRegistrationCompleted(String registrationCompleted);

    boolean existsByTenantId(String tenantId);

    List<User> findByTenantIdAndUserTypeOrderById(String tenantId, String userType);

    Page<User> findByTenantIdAndUserTypeNotOrderById(String tenantId, String userType, Pageable pageable);

    List<User> findByTenantIdAndUserTypeNotOrderById(String tenantId, String userType);

    Page<User> findByTenantIdOrderById(String tenantId, Pageable pageable);

    List<User> findByTenantIdOrderById(String tenantId);

    // Tenant-scoped lookup by id — used everywhere a caller acts on a specific
    // account, so a request scoped to tenant A can never resolve tenant B's row
    // (ticket §14 isolation requirement).
    Optional<User> findByIdAndTenantId(Integer id, String tenantId);

    // Batch form of the same tenant-scoped lookup (GET /users/names): ids that
    // belong to another tenant simply do not match.
    List<User> findByTenantIdAndIdIn(String tenantId, Collection<Integer> ids);

    Optional<User> findByUsernameAndTenantId(String username, String tenantId);

    Optional<User> findByTenantIdAndEmail(String tenantId, String email);

    // Candidate provisioning: every account in the tenant sharing this email,
    // so a staff account with the same address can never be mistaken for (or
    // hidden behind) a candidate match.
    List<User> findAllByTenantIdAndEmailIgnoreCase(String tenantId, String email);

    // The account already bound to this candidate in the tenant (unique per V7).
    Optional<User> findByTenantIdAndCandidateId(String tenantId, Integer candidateId);

    /**
     * Serializes candidate provisioning for one key (tenant + normalized email)
     * until the current transaction ends (PostgreSQL transaction-scoped
     * advisory lock). Two concurrent provisionings of the same new candidate
     * then run one after the other — the second finds the first's account —
     * instead of racing to insert the same username. Locks nothing else and
     * reads no data.
     */
    @Query(value = "select count(*) from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) as acquired",
            nativeQuery = true)
    Long lockCandidateProvisioning(@Param("key") String key);
}
