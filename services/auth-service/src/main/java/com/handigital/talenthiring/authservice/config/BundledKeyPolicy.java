package com.handigital.talenthiring.authservice.config;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.Locale;

/**
 * Whether publicly known development credentials may be used: the DEV/TEST keypairs
 * kept in the repository (never packaged into the jar, see pom.xml), the
 * {@code local-development-...} defaults in application.yaml, and any configured key
 * whose fingerprint is on {@link KeyMaterial}'s list of keys exposed in Git history.
 *
 * <p><b>Fail closed, no profile-name inference.</b> They are allowed only when the
 * deployment explicitly opts in with {@code AUTH_INSECURE_DEVELOPMENT_MODE=true}
 * ({@value #DEVELOPMENT_MODE_PROPERTY}); local-dev scripts and the test profile do that.
 * Every other deployment, whatever its profiles are called ({@code staging}, {@code k8s},
 * {@code eu-live}, none at all), must configure real keys and secrets or it does not start.
 * Earlier versions inferred "development" from the absence of a {@code prod}/{@code production}
 * profile, so a custom production profile silently signed tokens with the committed keys.
 *
 * <p>The production profiles are still consulted, but only to refuse: development mode
 * together with {@code prod}/{@code production} is a contradictory configuration and
 * stops startup. The opt-in must be exactly {@code true} or {@code false}; anything else
 * (for example {@code yes}) stops startup rather than being guessed.
 *
 * <p>A {@code null} Environment (plain construction outside Spring) is never development mode.
 */
public final class BundledKeyPolicy {

    public static final String DEVELOPMENT_MODE_PROPERTY = "auth.insecure-development-mode";
    public static final String DEVELOPMENT_MODE_ENV = "AUTH_INSECURE_DEVELOPMENT_MODE";

    public static final Profiles PRODUCTION = Profiles.of("prod", "production");

    /** Prefix of every development default secret in application.yaml. */
    public static final String DEVELOPMENT_SECRET_PREFIX = "local-development-";

    private BundledKeyPolicy() {
    }

    /**
     * True only when {@value #DEVELOPMENT_MODE_ENV} is explicitly {@code true}.
     *
     * @throws IllegalStateException when the value is not a boolean, or when it is
     *                               combined with a production profile
     */
    public static boolean developmentModeEnabled(Environment environment) {
        if (environment == null) {
            return false;
        }
        String raw = environment.getProperty(DEVELOPMENT_MODE_PROPERTY);
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (!value.equals("true") && !value.equals("false")) {
            throw new IllegalStateException(DEVELOPMENT_MODE_ENV + " must be exactly true or false.");
        }
        boolean enabled = value.equals("true");
        if (enabled && environment.acceptsProfiles(PRODUCTION)) {
            throw new IllegalStateException(DEVELOPMENT_MODE_ENV + "=true cannot be combined with a "
                    + "production profile (prod/production): development credentials are publicly known.");
        }
        return enabled;
    }

    /**
     * Whether a production profile is active. Kept only for the one-time signup gate
     * in AuthController, which is outside this remediation's scope; key, secret and
     * cookie decisions use {@link #developmentModeEnabled(Environment)} instead.
     */
    public static boolean isProduction(Environment environment) {
        return environment != null && environment.acceptsProfiles(PRODUCTION);
    }

    /**
     * Call right before falling back to a bundled development key: fails unless
     * development mode is explicitly enabled. {@code setting} is the environment
     * variable that must be configured instead, {@code bundled} the refused fallback.
     */
    public static void requireDevelopmentModeForBundledKey(Environment environment, String setting, String bundled) {
        if (!developmentModeEnabled(environment)) {
            throw new IllegalStateException(setting + " is not configured. The bundled development key ("
                    + bundled + ") is publicly known and is only usable with " + DEVELOPMENT_MODE_ENV
                    + "=true (local development and tests). Configure " + setting
                    + " as inline PEM or a file path from the secret store.");
        }
    }

    /**
     * Fails when {@code value} is still the development default of {@code setting}
     * and development mode is not enabled. Never echoes the value.
     */
    public static void rejectDevelopmentSecretOutsideDevelopment(Environment environment, String setting, String value) {
        if (value != null && value.startsWith(DEVELOPMENT_SECRET_PREFIX) && !developmentModeEnabled(environment)) {
            throw new IllegalStateException(setting + " is still the " + DEVELOPMENT_SECRET_PREFIX
                    + "... default, which is publicly known. Configure it from the secret store "
                    + "(it is only accepted with " + DEVELOPMENT_MODE_ENV + "=true).");
        }
    }
}
