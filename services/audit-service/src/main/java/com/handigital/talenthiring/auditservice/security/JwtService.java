package com.handigital.talenthiring.auditservice.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.security.PublicKey;
import java.util.List;

@Service
public class JwtService {

    private final List<PublicKey> publicKeys;

    public JwtService(PublicKey publicKey) {
        this(publicKey != null ? List.of(publicKey) : List.of());
    }

    @Autowired
    public JwtService(@Qualifier("jwtPublicKeys") List<PublicKey> publicKeys) {
        this.publicKeys = (publicKeys != null && !publicKeys.isEmpty()) ? publicKeys : List.of();
    }

    public Claims validateAccessToken(String token) {
        JwtException lastException = null;
        for (PublicKey key : publicKeys) {
            try {
                return Jwts.parser()
                        .verifyWith(key)
                        .build()
                        .parseSignedClaims(token)
                        .getPayload();
            } catch (JwtException ex) {
                lastException = ex;
            }
        }
        throw lastException != null ? lastException : new JwtException("Token signature verification failed");
    }
}
