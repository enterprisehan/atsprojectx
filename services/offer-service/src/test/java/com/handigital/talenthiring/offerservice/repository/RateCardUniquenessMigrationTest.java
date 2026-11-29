package com.handigital.talenthiring.offerservice.repository;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V9 replaces the candidate-wide live-card index. It must refuse to run, and
 * change nothing, when rows already break either replacement index. Each case
 * migrates a scratch schema of the Testcontainers database to V8, seeds rows
 * and then attempts V9; the application's own schema is not touched.
 */
@SpringBootTest
class RateCardUniquenessMigrationTest {

    private static final String SCHEMA = "v9_guard_check";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    @AfterEach
    void dropScratchSchema() {
        jdbcTemplate.execute("drop schema if exists " + SCHEMA + " cascade");
    }

    @Test
    void appliesWhenNoRowsConflict_rehireAndWithdrawnRowsAllowed() {
        flyway("8").migrate();
        UUID first = offer(1);
        UUID second = offer(1);
        card(first, 1, "ACCEPTED");
        card(second, 1, "WITHDRAWN");
        card(offer(1), 2, "DRAFT");

        flyway("11").migrate(); // V9 is under test; V12 has its own preflight (RateCardVersionTriggerTest)

        assertEquals(List.of("uq_rate_cards_tenant_candidate_negotiating", "uq_rate_cards_tenant_offer_live"),
                uniqueIndexes());
        assertEquals(3, cardCount());
    }

    @Test
    void refusesWhenAnOfferHasTwoLiveCards_andChangesNothing() {
        flyway("8").migrate();
        // V8's candidate-wide index is stricter than both of V9's, so these rows can
        // only exist if it was bypassed. Set it aside to seed them, then put a
        // same-named placeholder back so only V9's guard can make the run fail.
        jdbcTemplate.execute("drop index " + SCHEMA + ".uq_rate_cards_tenant_candidate_live");
        UUID offer = offer(1);
        card(offer, 1, "ACCEPTED");
        card(offer, 1, "WITHDRAWN");
        card(offer, 1, "DRAFT");
        jdbcTemplate.execute("create index uq_rate_cards_tenant_candidate_live on " + SCHEMA + ".rate_cards (id)");

        FlywayException failure = assertThrows(FlywayException.class, () -> flyway(null).migrate());

        assertTrue(failure.getMessage().contains("1 offer(s) with more than one live card"), failure.getMessage());
        assertTrue(failure.getMessage().contains("0 candidate(s)"), failure.getMessage());
        assertUnchanged(3);
    }

    @Test
    void refusesWhenACandidateHasTwoNegotiatingCards_andChangesNothing() {
        flyway("8").migrate();
        jdbcTemplate.execute("drop index " + SCHEMA + ".uq_rate_cards_tenant_candidate_live");
        card(offer(1), 1, "SENT");
        card(offer(1), 1, "REVISION_REQUESTED");
        jdbcTemplate.execute("create index uq_rate_cards_tenant_candidate_live on " + SCHEMA + ".rate_cards (id)");

        FlywayException failure = assertThrows(FlywayException.class, () -> flyway(null).migrate());

        assertTrue(failure.getMessage().contains("0 offer(s)"), failure.getMessage());
        assertTrue(failure.getMessage().contains("1 candidate(s) with more than one card under negotiation"),
                failure.getMessage());
        assertUnchanged(2);
    }

    private void assertUnchanged(int cards) {
        assertEquals(cards, cardCount());
        assertEquals(List.of("uq_rate_cards_tenant_candidate_live"), uniqueOrLegacyIndexes());
        assertEquals(8, jdbcTemplate.queryForObject("select max(version::int) from " + SCHEMA
                + ".flyway_schema_history where success", Integer.class));
    }

    private Flyway flyway(String target) {
        var configuration = Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .createSchemas(true)
                .locations("classpath:db/migration");
        if (target != null) {
            configuration.target(target);
        }
        return configuration.load();
    }

    private UUID offer(int candidateId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("insert into " + SCHEMA + ".offers (id, tenant_id, application_id, candidate_id, job_id,"
                        + " creator_user_id, candidate_name, job_title, employment_type, salary, currency, status)"
                        + " values (?, 'tenant-a', ?, ?, ?, 1, 'Candidate', 'Role', 'FULL_TIME', 1, 'INR', 'PENDING')",
                id, UUID.randomUUID(), candidateId, UUID.randomUUID());
        return id;
    }

    private void card(UUID offerId, int candidateId, String status) {
        jdbcTemplate.update("insert into " + SCHEMA + ".rate_cards (id, tenant_id, offer_id, application_id,"
                        + " candidate_id, job_id, employment_type, billing_type, currency, rate, status,"
                        + " created_by_user_id)"
                        + " values (?, 'tenant-a', ?, ?, ?, ?, 'FULL_TIME', 'FIXED', 'INR', 1, ?, 1)",
                UUID.randomUUID(), offerId, UUID.randomUUID(), candidateId, UUID.randomUUID(), status);
    }

    private int cardCount() {
        return jdbcTemplate.queryForObject("select count(*) from " + SCHEMA + ".rate_cards", Integer.class);
    }

    private List<String> uniqueIndexes() {
        return jdbcTemplate.queryForList("select indexname from pg_indexes where schemaname = ?"
                + " and tablename = 'rate_cards' and indexdef like 'CREATE UNIQUE%'"
                + " and indexname <> 'rate_cards_pkey' order by indexname", String.class, SCHEMA);
    }

    private List<String> uniqueOrLegacyIndexes() {
        return jdbcTemplate.queryForList("select indexname from pg_indexes where schemaname = ?"
                + " and tablename = 'rate_cards' and indexname like 'uq%' order by indexname", String.class, SCHEMA);
    }
}
