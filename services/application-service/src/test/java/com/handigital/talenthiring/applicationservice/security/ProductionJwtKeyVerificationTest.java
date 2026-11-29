package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Unlike {@link ApplicationSecurityIntegrationTest}, this test does NOT
 * override the {@code PublicKey} bean with a freshly generated test key
 * pair. It exercises the real {@code JwtConfig.jwtPublicKey()} bean (the
 * bundled {@code src/main/resources/keys/public_key.pem}) and signs the
 * token with auth-service's actual bundled dev private key, so a genuine
 * cross-service key mismatch — which a generated test key pair would
 * silently mask — would show up here as a 401 instead of 200.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProductionJwtKeyVerificationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ApplicationRepository applicationRepository;

    @Test
    void tokenSignedByAuthServicePrivateKey_isAcceptedByApplicationServiceBundledPublicKey() throws Exception {
        when(applicationRepository.findAllByTenantId("tenant-a")).thenReturn(List.of());

        PrivateKey authServicePrivateKey = loadAuthServicePrivateKey();

        String token = Jwts.builder()
                .subject("100")
                .claim("username", "test.user")
                .claim("userType", "RECRUITER")
                .claim("tenantId", "tenant-a")
                .claim("permissions", List.of("candidate.view"))
                .claim("type", "access")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 5 * 60 * 1000))
                .signWith(authServicePrivateKey, Jwts.SIG.RS256)
                .compact();

        mockMvc.perform(get("/api/v1/applications")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private PrivateKey loadAuthServicePrivateKey() throws Exception {
        Path path = Path.of("../auth-service/src/main/resources/keys/private_key.pem");
        String pem = Files.readString(path, StandardCharsets.UTF_8)
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] decoded = Base64.getDecoder().decode(pem);
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(decoded));
    }
}
