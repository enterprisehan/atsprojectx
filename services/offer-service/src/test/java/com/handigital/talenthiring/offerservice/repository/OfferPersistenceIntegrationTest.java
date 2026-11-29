package com.handigital.talenthiring.offerservice.repository;

import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Persistence round-trips against the Testcontainers PostgreSQL database
 * (TestDatabaseIsolation), migrated by the real Flyway V1 and validated by
 * Hibernate ddl-auto=validate on context start. Each test rolls back.
 */
@SpringBootTest
@Transactional
class OfferPersistenceIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime EXPIRES_AT = OffsetDateTime.of(2026, 10, 20, 18, 30, 0, 0, IST);

    private static final List<String> REQUIRED_COLUMNS = List.of(
            "id", "tenant_id", "application_id", "candidate_id", "job_id", "creator_user_id",
            "candidate_name", "job_title", "employment_type", "salary", "currency", "status",
            "created_at", "updated_at");

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Flyway flyway;

    @Autowired
    private Environment environment;

    // --- database / migration ---------------------------------------------

    @Test
    void runsAgainstTestcontainersPostgres17_neverLocalOfferDb() {
        String url = environment.getProperty("spring.datasource.url");
        assertTrue(url.startsWith("jdbc:tc:postgresql:17-alpine:///offer_test_db"), url);

        assertEquals("offer_test_db", jdbcTemplate.queryForObject("select current_database()", String.class));
        assertEquals(17, jdbcTemplate.queryForObject("show server_version_num", Integer.class) / 10000);
    }

    @Test
    void flywayMigrations_applyInOrder() {
        MigrationInfo[] applied = flyway.info().applied();

        assertEquals(14, applied.length);
        assertEquals("1", applied[0].getVersion().getVersion());
        assertEquals("create offers", applied[0].getDescription());
        assertEquals("2", applied[1].getVersion().getVersion());
        assertEquals("one pending offer per application", applied[1].getDescription());
        assertEquals("3", applied[2].getVersion().getVersion());
        assertEquals("create offer outbox", applied[2].getDescription());
        assertEquals("4", applied[3].getVersion().getVersion());
        assertEquals("create offer review link refs", applied[3].getDescription());
        assertEquals("5", applied[4].getVersion().getVersion());
        assertEquals("create offer notification outbox", applied[4].getDescription());
        assertEquals("6", applied[5].getVersion().getVersion());
        assertEquals("add offer decline reason", applied[5].getDescription());
        assertEquals("7", applied[6].getVersion().getVersion());
        assertEquals("add consultant employment type", applied[6].getDescription());
        assertEquals("8", applied[7].getVersion().getVersion());
        assertEquals("create rate cards", applied[7].getDescription());
        assertEquals("9", applied[8].getVersion().getVersion());
        assertEquals("split rate card uniqueness", applied[8].getDescription());
        assertEquals("10", applied[9].getVersion().getVersion());
        assertEquals("allow rate card outcome events", applied[9].getDescription());
        assertEquals("11", applied[10].getVersion().getVersion());
        assertEquals("create audit outbox", applied[10].getDescription());
        assertEquals("12", applied[11].getVersion().getVersion());
        assertEquals("create rate card versions", applied[11].getDescription());
        assertEquals("13", applied[12].getVersion().getVersion());
        assertEquals("freelancer rate card per application", applied[12].getDescription());
        assertEquals("14", applied[13].getVersion().getVersion());
        assertEquals("add audit outbox claim token", applied[13].getDescription());
        for (MigrationInfo migration : applied) {
            assertTrue(migration.getState().isApplied(), migration.getDescription());
        }
    }

    @Test
    void hibernateValidatesTheFlywaySchema() {
        // The context only starts if ddl-auto=validate accepted V1, so reaching
        // here with Offer in the metamodel is the validation passing.
        assertEquals("validate", environment.getProperty("spring.jpa.hibernate.ddl-auto"));
        assertNotNull(entityManager.getMetamodel().entity(Offer.class));
    }

    // --- insert / read / tenant scoping -----------------------------------

    @Test
    void insertAndReadByTenantAndId() {
        Offer saved = persist(newOffer(TENANT_A));

        Offer found = offerRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();

        assertEquals(TENANT_A, found.getTenantId());
        assertEquals(saved.getApplicationId(), found.getApplicationId());
        assertEquals(Integer.valueOf(501), found.getCandidateId());
        assertEquals(saved.getJobId(), found.getJobId());
        assertEquals(Integer.valueOf(9), found.getCreatorUserId());
        assertEquals("Riya Recruiter", found.getCreatedByName());
        assertEquals("Asha Candidate", found.getCandidateName());
        assertEquals("Backend Engineer", found.getJobTitle());
        assertEquals(EmploymentType.FULL_TIME, found.getEmploymentType());
        assertEquals(0, new BigDecimal("2400000.00").compareTo(found.getSalary()));
        assertEquals("INR", found.getCurrency());
        assertEquals(OfferStatus.PENDING, found.getStatus());
        assertTrue(EXPIRES_AT.isEqual(found.getExpiresAt()));
        assertNull(found.getAcceptedAt());
        assertNull(found.getDeclinedAt());
        assertNull(found.getWithdrawnAt());
        assertNull(found.getPublicTokenJti());
        assertTrue(offerRepository.existsByTenantIdAndId(TENANT_A, saved.getId()));
    }

    @Test
    void otherTenant_cannotReadOrSeeTheOffer() {
        Offer saved = persist(newOffer(TENANT_A));

        assertTrue(offerRepository.findByTenantIdAndId(TENANT_B, saved.getId()).isEmpty());
        assertFalse(offerRepository.existsByTenantIdAndId(TENANT_B, saved.getId()));
    }

    @Test
    void publicTokenJtiLookup_isTenantScoped() {
        Offer offer = newOffer(TENANT_A);
        offer.setPublicTokenJti("jti-123");
        Offer saved = persist(offer);

        assertEquals(saved.getId(),
                offerRepository.findByTenantIdAndPublicTokenJti(TENANT_A, "jti-123").orElseThrow().getId());
        assertTrue(offerRepository.findByTenantIdAndPublicTokenJti(TENANT_B, "jti-123").isEmpty());
    }

    @Test
    void search_onlyReturnsTheCallersTenant() {
        Offer a1 = persist(newOffer(TENANT_A));
        Offer a2 = persist(newOffer(TENANT_A));
        persist(newOffer(TENANT_B));

        Page<Offer> page = offerRepository.search(TENANT_A, null, null, null, null, null, PageRequest.of(0, 10));

        assertEquals(2, page.getTotalElements());
        assertEquals(Set.of(a1.getId(), a2.getId()), idSet(page.getContent()));
    }

    @Test
    void search_filtersStayInsideTheTenant() {
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Offer match = persist(newOffer(TENANT_A, applicationId, 777, jobId, 42));
        // Same application/candidate/job/creator in another tenant — must never leak.
        persist(newOffer(TENANT_B, applicationId, 777, jobId, 42));
        persist(newOffer(TENANT_A, UUID.randomUUID(), 501, UUID.randomUUID(), 9));

        PageRequest page = PageRequest.of(0, 10);
        assertEquals(Set.of(match.getId()),
                idSet(offerRepository.search(TENANT_A, applicationId, null, null, null, null, page).getContent()));
        assertEquals(Set.of(match.getId()),
                idSet(offerRepository.search(TENANT_A, null, 777, null, null, null, page).getContent()));
        assertEquals(Set.of(match.getId()),
                idSet(offerRepository.search(TENANT_A, null, null, jobId, null, null, page).getContent()));
        assertEquals(Set.of(match.getId()),
                idSet(offerRepository.search(TENANT_A, null, null, null, null, 42, page).getContent()));
    }

    @Test
    void search_filtersByStatusAndHonoursPageableSortAndPaging() {
        Offer low = newOffer(TENANT_A);
        low.setSalary(new BigDecimal("100.00"));
        persist(low);
        Offer high = newOffer(TENANT_A);
        high.setSalary(new BigDecimal("300.00"));
        persist(high);
        Offer withdrawn = newOffer(TENANT_A);
        withdrawn.setStatus(OfferStatus.WITHDRAWN);
        withdrawn.setWithdrawnAt(EXPIRES_AT);
        persist(withdrawn);

        Page<Offer> pending = offerRepository.search(TENANT_A, null, null, null, OfferStatus.PENDING, null,
                PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "salary")));

        assertEquals(2, pending.getTotalElements());
        assertEquals(2, pending.getTotalPages());
        assertEquals(List.of(high.getId()), pending.getContent().stream().map(Offer::getId).toList());
        assertEquals(Set.of(withdrawn.getId()), idSet(offerRepository.search(TENANT_A, null, null, null,
                OfferStatus.WITHDRAWN, null, PageRequest.of(0, 10)).getContent()));
    }

    // --- enums, UUIDs, timestamps, money ----------------------------------

    @ParameterizedTest
    @EnumSource(OfferStatus.class)
    void everyStatus_persistsAsItsName(OfferStatus status) {
        Offer offer = newOffer(TENANT_A);
        offer.setStatus(status);
        Offer saved = persist(offer);

        assertEquals(status.name(), rawColumn("status", saved.getId()));
        assertEquals(status, offerRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow().getStatus());
    }

    @ParameterizedTest
    @EnumSource(EmploymentType.class)
    void everyEmploymentType_persistsAsItsName(EmploymentType type) {
        Offer offer = newOffer(TENANT_A);
        offer.setEmploymentType(type);
        Offer saved = persist(offer);

        assertEquals(type.name(), rawColumn("employment_type", saved.getId()));
        assertEquals(type,
                offerRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow().getEmploymentType());
    }

    @Test
    void enumsMatchTheDatabaseCheckConstraintsExactly() {
        assertEquals(Set.of("PENDING", "ACCEPTED", "DECLINED", "WITHDRAWN"),
                Set.of(OfferStatus.values()).stream().map(Enum::name).collect(Collectors.toSet()));
        String statusCheck = checkDefinition("ck_offers_status");
        for (OfferStatus status : OfferStatus.values()) {
            assertTrue(statusCheck.contains("'" + status.name() + "'"), statusCheck);
        }
        String typeCheck = checkDefinition("ck_offers_employment_type");
        for (EmploymentType type : EmploymentType.values()) {
            assertTrue(typeCheck.contains("'" + type.name() + "'"), typeCheck);
        }
    }

    @Test
    void uuidIds_areGeneratedOnSaveAndStoredAsUuid() {
        Offer first = persist(newOffer(TENANT_A));
        Offer second = persist(newOffer(TENANT_A));

        assertNotNull(first.getId());
        assertNotNull(second.getId());
        assertNotEquals(first.getId(), second.getId());
        assertEquals("uuid", columnType("id"));
        assertEquals(first.getId(),
                jdbcTemplate.queryForObject("select id from offers where id = ?", UUID.class, first.getId()));
    }

    @Test
    void timestamptzColumns_preserveTheInstant() {
        OffsetDateTime acceptedAt = OffsetDateTime.of(2026, 10, 15, 9, 15, 30, 123_456_000, IST);
        Offer offer = newOffer(TENANT_A);
        offer.setStatus(OfferStatus.ACCEPTED);
        offer.setAcceptedAt(acceptedAt);
        Offer saved = persist(offer);

        Offer found = offerRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();
        assertTrue(EXPIRES_AT.isEqual(found.getExpiresAt()));
        assertTrue(acceptedAt.isEqual(found.getAcceptedAt()));
        assertEquals("2026-10-15 03:45:30.123456", jdbcTemplate.queryForObject(
                "select to_char(accepted_at at time zone 'UTC', 'YYYY-MM-DD HH24:MI:SS.US') from offers where id = ?",
                String.class, saved.getId()));

        for (String column : List.of("expires_at", "accepted_at", "declined_at", "withdrawn_at",
                "created_at", "updated_at")) {
            assertEquals("timestamp with time zone", columnType(column), column);
        }
    }

    @Test
    void createdAndUpdatedAt_arePopulatedAndUpdatedAtMovesOnUpdate() {
        Offer saved = persist(newOffer(TENANT_A));

        // Read the stored values back: PostgreSQL keeps microseconds, the JVM clock may have more.
        Offer found = offerRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();
        OffsetDateTime createdAt = found.getCreatedAt();
        OffsetDateTime firstUpdatedAt = found.getUpdatedAt();
        assertNotNull(createdAt);
        assertTrue(createdAt.isEqual(firstUpdatedAt));

        found.setJobTitle("Senior Backend Engineer");
        flushAndClear();

        Offer reloaded = offerRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();
        assertTrue(createdAt.isEqual(reloaded.getCreatedAt()));
        assertTrue(reloaded.getUpdatedAt().isAfter(firstUpdatedAt));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "0.01", "2400000.50", "9999999999999.99"})
    void salary_isStoredExactlyToTwoDecimals(String amount) {
        Offer offer = newOffer(TENANT_A);
        offer.setSalary(new BigDecimal(amount));
        Offer saved = persist(offer);

        BigDecimal stored = offerRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow().getSalary();
        assertEquals(new BigDecimal(amount), stored);
        assertEquals(2, stored.scale());
    }

    @Test
    void salaryColumn_isNumeric15Scale2() {
        Map<String, Object> column = jdbcTemplate.queryForMap("""
                select data_type, numeric_precision, numeric_scale from information_schema.columns
                where table_name = 'offers' and column_name = 'salary'""");

        assertEquals("numeric", column.get("data_type"));
        assertEquals(15, ((Number) column.get("numeric_precision")).intValue());
        assertEquals(2, ((Number) column.get("numeric_scale")).intValue());
    }

    @Test
    void negativeSalary_isRejected() {
        Offer offer = newOffer(TENANT_A);
        offer.setSalary(new BigDecimal("-0.01"));
        offerRepository.save(offer);

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    @Test
    void salaryBeyondPrecision_isRejected() {
        Offer offer = newOffer(TENANT_A);
        offer.setSalary(new BigDecimal("10000000000000.00"));
        offerRepository.save(offer);

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    // --- constraints ------------------------------------------------------

    @Test
    void requiredColumns_areNotNullInTheSchema() {
        List<String> notNull = jdbcTemplate.queryForList("""
                select column_name from information_schema.columns
                where table_name = 'offers' and is_nullable = 'NO'""", String.class);

        assertEquals(Set.copyOf(REQUIRED_COLUMNS), Set.copyOf(notNull));
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenant_id", "application_id", "candidate_id", "job_id", "creator_user_id",
            "candidate_name", "job_title", "employment_type", "salary", "currency", "status",
            "created_at", "updated_at"})
    void nullRequiredColumn_isRejectedByDatabase(String column) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(column, null));
    }

    @Test
    void validRawRow_isAccepted() {
        // Guards the constraint tests below: the baseline row they mutate is itself valid.
        assertEquals(1, insertRow("currency", "USD"));
    }

    @Test
    void nullRequiredField_isRejectedThroughJpaToo() {
        Offer offer = newOffer(TENANT_A);
        offer.setCandidateName(null);

        assertThrows(PersistenceException.class, () -> {
            offerRepository.save(offer);
            entityManager.flush();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenant_id", "candidate_name", "job_title", "created_by_name", "public_token_jti"})
    void blankText_isRejectedByDatabase(String column) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(column, "   "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "inr", "RUPEE", "IN"})
    void invalidCurrency_isRejectedByDatabase(String currency) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow("currency", currency));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Pending", "EXPIRED", "SENT", "DRAFT"})
    void unknownStatus_isRejectedByDatabase(String status) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow("status", status));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Full-time", "CONSULTANCY", "INTERN", "Freelancer"})
    void unknownEmploymentType_isRejectedByDatabase(String type) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow("employment_type", type));
    }

    @Test
    void duplicatePublicTokenJti_isRejected() {
        Offer first = newOffer(TENANT_A);
        first.setPublicTokenJti("jti-dup");
        persist(first);
        Offer second = newOffer(TENANT_B);
        second.setPublicTokenJti("jti-dup");
        offerRepository.save(second);

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    @Test
    void secondPendingOfferForSameApplication_isRejectedByDatabase() {
        UUID applicationId = UUID.randomUUID();
        persist(newOffer(TENANT_A, applicationId, 501, UUID.randomUUID(), 9));
        offerRepository.save(newOffer(TENANT_A, applicationId, 501, UUID.randomUUID(), 9));

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    @Test
    void historicOffers_doNotBlockANewPendingOffer_andTenantsAreIndependent() {
        UUID applicationId = UUID.randomUUID();
        for (OfferStatus status : List.of(OfferStatus.WITHDRAWN, OfferStatus.DECLINED, OfferStatus.ACCEPTED)) {
            Offer historic = newOffer(TENANT_A, applicationId, 501, UUID.randomUUID(), 9);
            historic.setStatus(status);
            persist(historic);
        }
        persist(newOffer(TENANT_A, applicationId, 501, UUID.randomUUID(), 9));
        persist(newOffer(TENANT_B, applicationId, 501, UUID.randomUUID(), 9));

        assertTrue(offerRepository.existsByTenantIdAndApplicationIdAndStatus(TENANT_A, applicationId, OfferStatus.PENDING));
        assertTrue(offerRepository.existsByTenantIdAndApplicationIdAndStatus(TENANT_B, applicationId, OfferStatus.PENDING));
    }

    @Test
    void manyOffersWithoutPublicToken_areAllowed() {
        persist(newOffer(TENANT_A));
        persist(newOffer(TENANT_A));

        assertEquals(2, offerRepository.search(TENANT_A, null, null, null, null, null, PageRequest.of(0, 10))
                .getTotalElements());
    }

    @Test
    void indexesAndConstraintsExistInPostgres() {
        Set<String> indexes = Set.copyOf(jdbcTemplate.queryForList(
                "select indexname from pg_indexes where tablename = 'offers'", String.class));
        assertEquals(Set.of(
                "offers_pkey",
                "uq_offers_public_token_jti",
                "ix_offers_tenant_created_at",
                "ix_offers_tenant_application",
                "ix_offers_tenant_candidate",
                "ix_offers_tenant_job",
                "ix_offers_tenant_creator",
                "ix_offers_tenant_status_created_at",
                "uq_offers_tenant_application_pending"), indexes);

        Set<String> constraints = Set.copyOf(jdbcTemplate.queryForList(
                "select conname from pg_constraint where conrelid = 'offers'::regclass", String.class));
        assertTrue(constraints.containsAll(Set.of(
                "offers_pkey",
                "uq_offers_public_token_jti",
                "ck_offers_status",
                "ck_offers_employment_type",
                "ck_offers_salary_not_negative",
                "ck_offers_currency_iso",
                "ck_offers_tenant_not_blank",
                "ck_offers_candidate_name_not_blank",
                "ck_offers_job_title_not_blank",
                "ck_offers_created_by_name_not_blank",
                "ck_offers_public_token_jti_not_blank")), constraints::toString);
    }

    @Test
    void noForeignKeysToOtherServices() {
        Integer foreignKeys = jdbcTemplate.queryForObject(
                "select count(*) from pg_constraint where conrelid = 'offers'::regclass and contype = 'f'",
                Integer.class);

        assertEquals(0, foreignKeys);
    }

    // --- helpers ----------------------------------------------------------

    private Offer newOffer(String tenantId) {
        return newOffer(tenantId, UUID.randomUUID(), 501, UUID.randomUUID(), 9);
    }

    private Offer newOffer(String tenantId, UUID applicationId, Integer candidateId, UUID jobId,
                           Integer creatorUserId) {
        Offer offer = new Offer(tenantId, applicationId, candidateId, jobId, creatorUserId, "Riya Recruiter",
                "Asha Candidate", "Backend Engineer", EmploymentType.FULL_TIME,
                new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(EXPIRES_AT);
        return offer;
    }

    private Offer persist(Offer offer) {
        Offer saved = offerRepository.save(offer);
        flushAndClear();
        return saved;
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    /** Inserts a valid row straight through JDBC with one column overridden. */
    private int insertRow(String column, Object value) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("tenant_id", TENANT_A);
        row.put("application_id", UUID.randomUUID());
        row.put("candidate_id", 501);
        row.put("job_id", UUID.randomUUID());
        row.put("creator_user_id", 9);
        row.put("created_by_name", "Riya Recruiter");
        row.put("candidate_name", "Asha Candidate");
        row.put("job_title", "Backend Engineer");
        row.put("employment_type", "FULL_TIME");
        row.put("salary", new BigDecimal("2400000.00"));
        row.put("currency", "INR");
        row.put("status", "PENDING");
        row.put("public_token_jti", null);
        row.put("created_at", OffsetDateTime.now());
        row.put("updated_at", OffsetDateTime.now());
        row.put(column, value);

        String columns = String.join(", ", row.keySet());
        String placeholders = row.keySet().stream().map(c -> "?").collect(Collectors.joining(", "));
        return jdbcTemplate.update("insert into offers (" + columns + ") values (" + placeholders + ")",
                row.values().toArray());
    }

    private String rawColumn(String column, UUID id) {
        return jdbcTemplate.queryForObject("select " + column + " from offers where id = ?", String.class, id);
    }

    private String columnType(String column) {
        return jdbcTemplate.queryForObject(
                "select data_type from information_schema.columns where table_name = 'offers' and column_name = ?",
                String.class, column);
    }

    private String checkDefinition(String constraintName) {
        return jdbcTemplate.queryForObject(
                "select pg_get_constraintdef(oid) from pg_constraint where conname = ?",
                String.class, constraintName);
    }

    private static Set<UUID> idSet(List<Offer> offers) {
        return offers.stream().map(Offer::getId).collect(Collectors.toSet());
    }
}
