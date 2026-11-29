package com.handigital.talenthiring.candidateservice.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.SecurityException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static KeyPair keyPair;
    private static KeyPair otherKeyPair;

    private JwtService jwtService;

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
        otherKeyPair = generator.generateKeyPair();
    }

    @BeforeEach
    void setUp() {
        jwtService = new JwtService(keyPair.getPublic());
    }

    private String buildToken(
            String subject,
            String username,
            String userType,
            String tenantId,
            String type,
            long expiresInSeconds,
            KeyPair signingKeyPair,
            Object permissions
    ) {
        Instant now = Instant.now();
        var builder = Jwts.builder()
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(expiresInSeconds)))
                .signWith(signingKeyPair.getPrivate());

        if (subject != null) builder.subject(subject);
        if (username != null) builder.claim("username", username);
        if (userType != null) builder.claim("userType", userType);
        if (tenantId != null) builder.claim("tenantId", tenantId);
        if (type != null) builder.claim("type", type);
        if (permissions != null) builder.claim("permissions", permissions);

        return builder.compact();
    }

    private String buildToken(
            String subject,
            String username,
            String userType,
            String tenantId,
            String type,
            long expiresInSeconds,
            KeyPair signingKeyPair
    ) {
        return buildToken(subject, username, userType, tenantId, type, expiresInSeconds, signingKeyPair, null);
    }

    private String buildValidAccessToken(String subject, String username, String userType, String tenantId) {
        return buildToken(subject, username, userType, tenantId, "access", 3600, keyPair);
    }

    private String buildValidAccessToken(
            String subject, String username, String userType, String tenantId, List<String> permissions
    ) {
        return buildToken(subject, username, userType, tenantId, "access", 3600, keyPair, permissions);
    }

    @Test
    void validateAndExtractUser_validRs256Token_returnsAuthenticatedUser() {
        String token = buildValidAccessToken("100", "manager1", "management", "tenant-a");

        AuthenticatedUser user = jwtService.validateAndExtractUser(token);

        assertThat(user).isNotNull();
        assertThat(user.userId()).isEqualTo(100);
        assertThat(user.username()).isEqualTo("manager1");
        assertThat(user.userType()).isEqualTo("management");
        assertThat(user.tenantId()).isEqualTo("tenant-a");
    }

    @Test
    void validateAndExtractUser_expiredToken_throwsSecurityException() {
        String token = buildToken("100", "manager1", "management", "tenant-a", "access", -3600, keyPair);

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(token))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void validateAndExtractUser_invalidSignature_throwsSecurityException() {
        // Signed with a different RSA private key
        String token = buildToken("100", "manager1", "management", "tenant-a", "access", 3600, otherKeyPair);

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(token))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void validateAndExtractUser_tamperedToken_throwsSecurityException() {
        String token = buildValidAccessToken("100", "manager1", "management", "tenant-a");
        String tampered = token.substring(0, token.length() - 5) + "XXXXX";

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(tampered))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void validateAndExtractUser_malformedJwt_throwsSecurityException() {
        assertThatThrownBy(() -> jwtService.validateAndExtractUser("not.a.valid.jwt"))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void validateAndExtractUser_missingSubject_throwsSecurityException() {
        String token = buildToken(null, "manager1", "management", "tenant-a", "access", 3600, keyPair);

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(token))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Required JWT claims are missing");
    }

    @Test
    void validateAndExtractUser_missingUsername_throwsSecurityException() {
        String token = buildToken("100", null, "management", "tenant-a", "access", 3600, keyPair);

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(token))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Required JWT claims are missing");
    }

    @Test
    void validateAndExtractUser_missingUserType_throwsSecurityException() {
        String token = buildToken("100", "manager1", null, "tenant-a", "access", 3600, keyPair);

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(token))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Required JWT claims are missing");
    }

    @Test
    void validateAndExtractUser_missingTenantId_throwsSecurityException() {
        String token = buildToken("100", "manager1", "management", null, "access", 3600, keyPair);

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(token))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Required JWT claims are missing");
    }

    @Test
    void validateAndExtractUser_wrongTokenTypeRefresh_throwsSecurityException() {
        String token = buildToken("100", "manager1", "management", "tenant-a", "refresh", 3600, keyPair);

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(token))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Invalid token type");
    }

    @Test
    void validateAndExtractUser_validTokenTypeAccess_accepted() {
        String token = buildToken("100", "manager1", "management", "tenant-a", "access", 3600, keyPair);

        AuthenticatedUser user = jwtService.validateAndExtractUser(token);

        assertThat(user).isNotNull();
        assertThat(user.userId()).isEqualTo(100);
    }

    @Test
    void validateAndExtractUser_nonNumericSubject_throwsSecurityException() {
        String token = buildValidAccessToken("abc", "manager1", "management", "tenant-a");

        assertThatThrownBy(() -> jwtService.validateAndExtractUser(token))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Invalid user ID in JWT");
    }

    @Test
    void validateAndExtractUser_claimsMappedCorrectly() {
        String token = buildValidAccessToken("42", "superadmin", "management", "tenant-xyz");

        AuthenticatedUser user = jwtService.validateAndExtractUser(token);

        assertThat(user.userId()).isEqualTo(42);
        assertThat(user.username()).isEqualTo("superadmin");
        assertThat(user.userType()).isEqualTo("management");
        assertThat(user.tenantId()).isEqualTo("tenant-xyz");
    }

    @Test
    void validateAndExtractUser_permissionsClaimPresent_populatesAuthenticatedUserPermissions() {
        String token = buildValidAccessToken(
                "100", "manager1", "management", "tenant-a",
                List.of("candidate.view", "candidate.create", "candidate.edit")
        );

        AuthenticatedUser user = jwtService.validateAndExtractUser(token);

        assertThat(user.permissions())
                .isEqualTo(Set.of("candidate.view", "candidate.create", "candidate.edit"));
        assertThat(user.hasPermission("candidate.view")).isTrue();
        assertThat(user.hasPermission("candidate.delete")).isFalse();
    }

    @Test
    void validateAndExtractUser_permissionsClaimMissing_returnsEmptyPermissions() {
        String token = buildValidAccessToken("100", "manager1", "management", "tenant-a");

        AuthenticatedUser user = jwtService.validateAndExtractUser(token);

        assertThat(user.permissions()).isEmpty();
    }

    @Test
    void validateAndExtractUser_permissionsClaimWithBlankAndNullEntries_filtersThemOut() {
        List<String> rawPermissions = new java.util.ArrayList<>();
        rawPermissions.add("candidate.view");
        rawPermissions.add("");
        rawPermissions.add("   ");
        rawPermissions.add(null);

        String token = buildValidAccessToken("100", "manager1", "management", "tenant-a", rawPermissions);

        AuthenticatedUser user = jwtService.validateAndExtractUser(token);

        assertThat(user.permissions()).containsExactly("candidate.view");
    }

    @Test
    void validateAndExtractUser_userTypeManagementButNoPermissionsClaim_grantsNoImplicitPermissions() {
        // CASE F groundwork: the old hard-coded table granted "management"
        // a large permission set purely from userType. JwtService itself
        // must not resurrect that behavior — an absent permissions claim
        // is always an empty set, regardless of userType.
        String token = buildValidAccessToken("100", "manager1", "management", "tenant-a");

        AuthenticatedUser user = jwtService.validateAndExtractUser(token);

        assertThat(user.userType()).isEqualTo("management");
        assertThat(user.permissions()).isEmpty();
    }

    @Test
    void defaultConstructor_loadsBundledDevPublicKey() {
        JwtService defaultService = new JwtService();
        assertThat(defaultService).isNotNull();
    }

    @Test
    void configurableConstructor_loadsClasspathPrefix() {
        JwtService configuredService = new JwtService("classpath:keys/public_key.pem");
        assertThat(configuredService).isNotNull();
    }
}
