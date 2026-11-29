package com.handigital.talenthiring.jobservice.migration;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards against two versioned Flyway migrations resolving to the same version
 * (Stage A1 / audit finding EUX-P0-01: two {@code V19__} files were merged
 * together, which makes Flyway refuse to start).
 *
 * <p>Flyway compares versions numerically per dot-separated part and treats a
 * missing part as zero, and the file-name version accepts {@code _} as a part
 * separator. So {@code V19}, {@code V19.0}, {@code V19_0} and {@code V019} are
 * all the same version. This test normalises file names the same way and
 * cross-checks the normalisation against Flyway's own {@link MigrationVersion}.
 *
 * <p>No database is used. The real migrations are read from
 * {@code classpath:db/migration} (the location job-service configures); the
 * deliberately broken fixtures live under {@code flyway-version-fixtures/},
 * which is not a Flyway location and is never executed.
 */
class FlywayMigrationVersionUniquenessTest {

    /** Flyway defaults: prefix {@code V}, separator {@code __}, suffix {@code .sql}. */
    private static final Pattern VERSIONED = Pattern.compile("^V(\\d+(?:[._]\\d+)*)__(.+)\\.sql$");

    private static final String MIGRATION_LOCATION = "db/migration";
    private static final String FIXTURE_ROOT = "flyway-version-fixtures/";

    // ---------------------------------------------------------------- the real migrations

    @Test
    void jobServiceMigrations_haveNoDuplicateVersions() throws Exception {
        List<String> files = sqlFileNames(MIGRATION_LOCATION);

        assertThat(files).as("job-service migrations on the classpath").isNotEmpty();
        assertThat(malformedVersionedNames(files))
                .as("files that start with V but are not valid Flyway versioned migration names")
                .isEmpty();
        assertThat(duplicateVersions(files))
                .as("Flyway migration versions used by more than one file in classpath:%s", MIGRATION_LOCATION)
                .isEmpty();
    }

    @Test
    void claimTokenMigrationIsV21_andFreelancerMigrationKeepsV19() throws Exception {
        List<String> files = sqlFileNames(MIGRATION_LOCATION);

        assertThat(files)
                .contains("V19__freelancer_engagement_and_job_options.sql",
                        "V20__requirement_reference_options_and_milestone_rules.sql",
                        "V21__add_audit_outbox_claim_token.sql")
                .doesNotContain("V19__add_audit_outbox_claim_token.sql");
    }

    // ---------------------------------------------------------------- deliberately duplicated fixtures

    @ParameterizedTest(name = "{0} is detected as duplicate version {1}")
    @CsvSource({
            "exact-duplicate,        1",
            "trailing-zero,          2",
            "underscore-separator,   3.1",
            "leading-zeros,          4",
            "three-way,              5"
    })
    void duplicatedFixture_isDetected(String fixture, String expectedVersion) throws Exception {
        List<String> files = sqlFileNames(FIXTURE_ROOT + fixture);

        Map<String, List<String>> duplicates = duplicateVersions(files);

        assertThat(duplicates).containsOnlyKeys(expectedVersion);
        assertThat(duplicates.get(expectedVersion)).hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    void validFixture_withDistinctVersionsRepeatableAndUndoFiles_passes() throws Exception {
        List<String> files = sqlFileNames(FIXTURE_ROOT + "valid");

        assertThat(files).hasSizeGreaterThanOrEqualTo(5);
        assertThat(malformedVersionedNames(files)).isEmpty();
        assertThat(duplicateVersions(files)).isEmpty();
    }

    @Test
    void malformedVersionedName_isReported() {
        assertThat(malformedVersionedNames(List.of("V19_add_thing.sql", "V__no_version.sql", "V20__ok.sql",
                "R__repeatable.sql", "notes.sql")))
                .containsExactlyInAnyOrder("V19_add_thing.sql", "V__no_version.sql");
    }

    // ---------------------------------------------------------------- agreement with Flyway

    @ParameterizedTest(name = "{0} and {1} are equal: {2}")
    @CsvSource({
            "19,     19.0,    true",
            "19,     19_0,    true",
            "19,     019,     true",
            "3_1,    3.1,     true",
            "3.1,    3.1.0,   true",
            "1.10,   1.1,     false",
            "19,     20,      false",
            "21,     2.1,     false"
    })
    void normalisation_agreesWithFlywayMigrationVersion(String a, String b, boolean equal) {
        boolean flywayEqual = MigrationVersion.fromVersion(a.replace('_', '.'))
                .compareTo(MigrationVersion.fromVersion(b.replace('_', '.'))) == 0;

        assertThat(flywayEqual).as("Flyway's own comparison of %s and %s", a, b).isEqualTo(equal);
        assertThat(normalise(a).equals(normalise(b))).as("this test's normalisation of %s and %s", a, b)
                .isEqualTo(equal);
    }

    // ---------------------------------------------------------------- helpers

    /** Normalised version → the file names that resolve to it, for every version used more than once. */
    static Map<String, List<String>> duplicateVersions(List<String> fileNames) {
        Map<String, List<String>> byVersion = new TreeMap<>();
        for (String name : fileNames) {
            Matcher m = VERSIONED.matcher(name);
            if (m.matches()) {
                byVersion.computeIfAbsent(normalise(m.group(1)), v -> new ArrayList<>()).add(name);
            }
        }
        byVersion.values().removeIf(names -> names.size() < 2);
        return byVersion;
    }

    /** Files that look versioned (start with {@code V}) but that Flyway could not parse as such. */
    static List<String> malformedVersionedNames(List<String> fileNames) {
        return fileNames.stream()
                .filter(n -> n.startsWith("V") && n.endsWith(".sql"))
                .filter(n -> !VERSIONED.matcher(n).matches())
                .collect(Collectors.toList());
    }

    /** {@code 019_0} → {@code 19}; {@code 3_1} → {@code 3.1}; {@code 1.10} stays {@code 1.10}. */
    static String normalise(String rawVersion) {
        List<BigInteger> parts = Stream.of(rawVersion.split("[._]"))
                .map(BigInteger::new)
                .collect(Collectors.toCollection(ArrayList::new));
        while (parts.size() > 1 && parts.get(parts.size() - 1).signum() == 0) {
            parts.remove(parts.size() - 1);
        }
        return parts.stream().map(BigInteger::toString).collect(Collectors.joining("."));
    }

    /** Names of the {@code .sql} files directly in a classpath directory (test classpath is exploded). */
    private static List<String> sqlFileNames(String classpathDir) throws IOException, URISyntaxException {
        URL url = FlywayMigrationVersionUniquenessTest.class.getClassLoader().getResource(classpathDir);
        assertThat(url).as("classpath directory %s", classpathDir).isNotNull();
        assertThat(url.getProtocol()).as("classpath directory %s must be on the file system", classpathDir)
                .isEqualTo("file");
        try (Stream<Path> entries = Files.list(Path.of(url.toURI()))) {
            return entries.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".sql"))
                    .sorted()
                    .collect(Collectors.toList());
        }
    }
}
