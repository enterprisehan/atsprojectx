package com.handigital.talenthiring.documentservice.testsupport;

import io.jsonwebtoken.Jwts;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

/**
 * Builds Application Service service tokens for tests, in the exact shape
 * application-service's ServiceTokenIssuer produces. Every claim can be
 * changed or left out to exercise one rejection at a time. Keys are generated
 * per run; nothing reads a committed key.
 */
public final class ServiceTokens {

    public static final String ISSUER = "application-service";
    public static final String AUDIENCE = "document-service";
    public static final String SCOPE = "document.application-resume:write";

    private ServiceTokens() {
    }

    public static Builder builder(PrivateKey key, String tenantId, UUID applicationId) {
        return new Builder(key, tenantId, applicationId == null ? null : applicationId.toString());
    }

    public static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String pem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }

    public static final class Builder {

        private final PrivateKey key;
        private String issuer = ISSUER;
        private String subject = ISSUER;
        private String audience = AUDIENCE;
        private String type = "service";
        private String scope = SCOPE;
        private String tenantId;
        private String eventId;
        private String jti = UUID.randomUUID().toString();
        private Instant issuedAt = Instant.now();
        private Duration lifetime = Duration.ofSeconds(60);

        private Builder(PrivateKey key, String tenantId, String eventId) {
            this.key = key;
            this.tenantId = tenantId;
            this.eventId = eventId;
        }

        public Builder issuer(String value) { this.issuer = value; return this; }
        public Builder subject(String value) { this.subject = value; return this; }
        public Builder audience(String value) { this.audience = value; return this; }
        public Builder type(String value) { this.type = value; return this; }
        public Builder scope(String value) { this.scope = value; return this; }
        public Builder tenantId(String value) { this.tenantId = value; return this; }
        public Builder eventId(String value) { this.eventId = value; return this; }
        public Builder jti(String value) { this.jti = value; return this; }
        public Builder issuedAt(Instant value) { this.issuedAt = value; return this; }
        public Builder lifetime(Duration value) { this.lifetime = value; return this; }

        public String build() {
            var builder = Jwts.builder();
            if (issuer != null) builder.issuer(issuer);
            if (subject != null) builder.subject(subject);
            if (audience != null) builder.audience().add(audience).and();
            if (jti != null) builder.id(jti);
            if (type != null) builder.claim("type", type);
            if (scope != null) builder.claim("scope", scope);
            if (tenantId != null) builder.claim("tenantId", tenantId);
            if (eventId != null) builder.claim("eventId", eventId);
            if (issuedAt != null) builder.issuedAt(Date.from(issuedAt));
            if (issuedAt != null && lifetime != null) builder.expiration(Date.from(issuedAt.plus(lifetime)));
            return builder.signWith(key, Jwts.SIG.RS256).compact();
        }
    }
}
