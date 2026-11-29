package com.handigital.talenthiring.applicationservice.config;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Whether a key or secret bundled with the code may be used: the DEV/TEST keys
 * under {@code resources/keys/} and the {@code local-development-...} defaults in
 * application.yaml. Those values are publicly known (they are in the Git
 * history), so never under a production profile ({@code prod} or
 * {@code production}).
 *
 * <p>Production is read from the Environment's active profiles, however they were
 * activated ({@code spring.profiles.active}, {@code SPRING_PROFILES_ACTIVE},
 * profile groups or includes, programmatically), never by matching the property
 * text. A {@code null} Environment means a plain construction outside Spring
 * (unit tests) and is never production.
 */
public final class BundledKeyPolicy {

    public static final Profiles PRODUCTION = Profiles.of("prod", "production");

    /** Prefix of every development default secret in application.yaml. */
    public static final String DEVELOPMENT_SECRET_PREFIX = "local-development-";

    private BundledKeyPolicy() {
    }

    public static boolean isProduction(Environment environment) {
        return environment != null && environment.acceptsProfiles(PRODUCTION);
    }

    /**
     * Call right before falling back to a bundled key. Fails under a production
     * profile; {@code setting} is the environment variable that must be set
     * instead, {@code bundled} the fallback that was refused.
     */
    public static void rejectBundledInProduction(Environment environment, String setting, String bundled) {
        if (isProduction(environment)) {
            throw new IllegalStateException("Production mode requires " + setting + " to be configured. "
                    + "Fallback to bundled development key is strictly prohibited in production: "
                    + bundled + " is publicly known.");
        }
    }

    /**
     * Fails under a production profile when {@code value} is still the
     * development default of {@code setting}. Never echoes the value.
     */
    public static void rejectDevelopmentSecretInProduction(Environment environment, String setting, String value) {
        if (value != null && value.startsWith(DEVELOPMENT_SECRET_PREFIX)) {
            rejectBundledInProduction(environment, setting, "the " + DEVELOPMENT_SECRET_PREFIX + "... default");
        }
    }
}
