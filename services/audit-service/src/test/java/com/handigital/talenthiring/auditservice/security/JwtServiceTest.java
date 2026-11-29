package com.handigital.talenthiring.auditservice.security;

import com.handigital.talenthiring.auditservice.config.JwtConfig;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.PublicKey;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private JwtService jwtService;

    @BeforeEach
    void setUp() throws Exception {
        JwtConfig jwtConfig = new JwtConfig("");
        List<PublicKey> keys = jwtConfig.jwtPublicKeys();
        jwtService = new JwtService(keys);
    }

    @Test
    @DisplayName("Validates token signed with default test key")
    void validatesTestKeyToken() {
        String token = TestJwtIssuer.accessToken(1, "admin", "SYSTEM_ADMIN", "default", Set.of("audit.view"));
        Claims claims = jwtService.validateAccessToken(token);

        assertThat(claims.getSubject()).isEqualTo("1");
        assertThat(claims.get("username", String.class)).isEqualTo("admin");
        assertThat(claims.get("userType", String.class)).isEqualTo("SYSTEM_ADMIN");
        assertThat(claims.get("tenantId", String.class)).isEqualTo("default");
    }

    @Test
    @DisplayName("Rejects tampered token")
    void rejectsTamperedToken() {
        String token = TestJwtIssuer.accessToken(1, "admin", "SYSTEM_ADMIN", "default", Set.of("audit.view"));
        String tampered = token.substring(0, token.length() - 5) + "abcde";

        assertThatThrownBy(() -> jwtService.validateAccessToken(tampered))
                .isInstanceOf(JwtException.class);
    }
}
