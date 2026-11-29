package com.handigital.talenthiring.applicationservice.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Service;

import java.security.PublicKey;

@Service
public class JwtService {

    private final PublicKey publicKey;

    public JwtService(PublicKey publicKey) {
        this.publicKey = publicKey;
    }

    public Claims validateAccessToken(String token) {

        try {

            Claims claims = Jwts.parser()
                    .verifyWith(publicKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String tokenType =
                    claims.get("type", String.class);

            if (!"access".equals(tokenType)) {
                throw new IllegalArgumentException(
                        "Invalid token type"
                );
            }

            return claims;

        } catch (ExpiredJwtException exception) {

            throw new IllegalArgumentException(
                    "Token has expired",
                    exception
            );

        } catch (JwtException | IllegalArgumentException exception) {

            throw new IllegalArgumentException(
                    "Invalid authentication token",
                    exception
            );
        }
    }
}