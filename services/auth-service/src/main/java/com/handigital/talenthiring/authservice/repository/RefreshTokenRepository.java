package com.handigital.talenthiring.authservice.repository;

import com.handigital.talenthiring.authservice.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface RefreshTokenRepository
        extends JpaRepository<RefreshToken, Long> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    List<RefreshToken> findByUserIdAndRevokedAtIsNull(Integer userId);

    @Modifying
    @Transactional
    @Query("UPDATE RefreshToken r SET r.replacedByTokenId = NULL WHERE r.userId = :userId")
    void clearReplacedByReferences(@Param("userId") Integer userId);

    @Modifying
    @Transactional
    @Query("DELETE FROM RefreshToken r WHERE r.userId = :userId")
    void deleteByUserId(Integer userId);
}