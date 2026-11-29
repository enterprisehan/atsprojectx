package com.handigital.talenthiring.documentservice.repository;

import com.handigital.talenthiring.documentservice.model.DocumentMetadata;
import com.handigital.talenthiring.documentservice.model.DocumentType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentMetadataRepository extends JpaRepository<DocumentMetadata, UUID> {

    Optional<DocumentMetadata> findByIdAndTenantId(UUID id, String tenantId);

    List<DocumentMetadata> findAllByTenantIdAndOwnerTypeAndOwnerId(
            String tenantId,
            String ownerType,
            String ownerId
    );

    boolean existsByIdAndTenantId(UUID id, String tenantId);

    void deleteByIdAndTenantId(UUID id, String tenantId);

    List<DocumentMetadata> findAllByTenantIdAndOwnerTypeIgnoreCaseAndOwnerIdAndDocumentType(
            String tenantId,
            String ownerType,
            String ownerId,
            DocumentType documentType
    );

    /**
     * Tries to take a PostgreSQL transaction-scoped advisory lock on
     * {@code lockKey} WITHOUT waiting: true if this transaction now holds it
     * (released only when the transaction commits or rolls back), false at
     * once if another transaction holds it. Never blocks, so a request that
     * cannot get the lock never sits on a pooled connection. Must be called
     * inside a transaction. The 64-bit key is a hash of the text, so two
     * different keys can collide; that only makes one of them report "busy",
     * it never lets two holders of the same key in at once.
     */
    @Query(value = "SELECT pg_try_advisory_xact_lock(hashtextextended(:lockKey, 0))", nativeQuery = true)
    boolean tryAcquireTransactionLock(@Param("lockKey") String lockKey);
}
