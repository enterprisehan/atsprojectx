package com.handigital.talenthiring.candidateservice.integration;

import com.handigital.talenthiring.candidateservice.dto.export.ExportResult;
import com.handigital.talenthiring.candidateservice.dto.search.CandidateSearchCriteria;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.entity.DeletedCandidate;
import com.handigital.talenthiring.candidateservice.event.CandidateCreatedEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateDeletedEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateTransferredEvent;
import com.handigital.talenthiring.candidateservice.event.CandidateUpdatedEvent;
import com.handigital.talenthiring.candidateservice.exception.CandidateNotFoundException;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import com.handigital.talenthiring.candidateservice.repository.DeletedCandidateRepository;
import com.handigital.talenthiring.candidateservice.service.CandidateExportService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import com.handigital.talenthiring.candidateservice.testsupport.TestDatabaseIsolation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
// Real PostgreSQL + Flyway, but a throwaway Testcontainers database — never
// the developer's candidate_db (see TestDatabaseIsolation).
@TestPropertySource(properties = {
        "spring.datasource.url=" + TestDatabaseIsolation.TEST_DATASOURCE_URL,
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class CandidateServicePostgresIntegrationTest {

    @Autowired
    private CandidateService candidateService;

    @Autowired
    private CandidateExportService candidateExportService;

    @Autowired
    private CandidateRepository candidateRepository;

    @Autowired
    private DeletedCandidateRepository deletedCandidateRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestEventCollector eventCollector;

    @TestConfiguration
    static class EventConfig {
        @Bean
        public TestEventCollector testEventCollector() {
            return new TestEventCollector();
        }
    }

    static class TestEventCollector {
        final List<CandidateCreatedEvent> createdEvents = new ArrayList<>();
        final List<CandidateUpdatedEvent> updatedEvents = new ArrayList<>();
        final List<CandidateTransferredEvent> transferredEvents = new ArrayList<>();
        final List<CandidateDeletedEvent> deletedEvents = new ArrayList<>();

        @EventListener
        public void onCreated(CandidateCreatedEvent e) { createdEvents.add(e); }

        @EventListener
        public void onUpdated(CandidateUpdatedEvent e) { updatedEvents.add(e); }

        @EventListener
        public void onTransferred(CandidateTransferredEvent e) { transferredEvents.add(e); }

        @EventListener
        public void onDeleted(CandidateDeletedEvent e) { deletedEvents.add(e); }

        public void clear() {
            createdEvents.clear();
            updatedEvents.clear();
            transferredEvents.clear();
            deletedEvents.clear();
        }
    }

    @BeforeEach
    void cleanDatabase() {
        eventCollector.clear();
        candidateRepository.deleteAll();
        deletedCandidateRepository.deleteAll();
    }

    // -------------------------------------------------------------------------
    // 1. FLYWAY MIGRATION & POSTGRESQL SCHEMA VERIFICATION
    // -------------------------------------------------------------------------
    @Test
    void flyway_migrationsAppliedSuccessfullyInPostgres() {
        // Verify flyway_schema_history has all 4 migrations applied
        List<String> migrations = jdbcTemplate.query(
                "SELECT script FROM flyway_schema_history ORDER BY installed_rank",
                (rs, rowNum) -> rs.getString("script")
        );

        assertThat(migrations).contains(
                "V1__create_candidates.sql",
                "V2__create_deletedcandidate.sql",
                "V3__tenant_isolation_and_boundary_cleanup.sql",
                "V4__candidate_deduplication_unique_constraint.sql"
        );

        // Verify tables exist in public schema
        List<String> tables = jdbcTemplate.query(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'",
                (rs, rowNum) -> rs.getString("table_name")
        );

        assertThat(tables).contains("candidates", "deletedcandidate", "flyway_schema_history");
    }

    // -------------------------------------------------------------------------
    // 2. CRUD, RESUME STORAGE & ATOMIC CLEANUP IN POSTGRESQL
    // -------------------------------------------------------------------------
    @Test
    void crudAndResume_fullLifecycleInPostgres() {
        String tenant = "tenant-prod";
        byte[] pdfResume = "%PDF-1.4 sample resume content for testing".getBytes(StandardCharsets.UTF_8);

        // 1. CREATE
        Candidate candidate = new Candidate();
        candidate.setTenantId(tenant);
        candidate.setName("Alice Walker");
        candidate.setEmail("alice.walker@example.com");
        candidate.setMobile("9876543210");
        candidate.setClient("Acme Corp");
        candidate.setProfile("Lead Engineer");
        candidate.setRecruiter("Recruiter-1");
        candidate.setResume(pdfResume);
        candidate.setResumePresent(true);

        Candidate created = candidateService.create(candidate, null, null);
        assertThat(created.getId()).isNotNull();
        assertThat(created.getEmail()).isEqualTo("alice.walker@example.com");
        assertThat(eventCollector.createdEvents).hasSize(1);
        assertThat(eventCollector.createdEvents.get(0).candidateId()).isEqualTo(created.getId());

        // 2. READ
        Candidate fetched = candidateService.getById(created.getId(), tenant);
        assertThat(fetched.getName()).isEqualTo("Alice Walker");
        assertThat(fetched.getClient()).isEqualTo("Acme Corp");

        // 3. DOWNLOAD RESUME
        CandidateService.ResumeDownloadData resumeData = candidateService.getResume(created.getId(), tenant, null);
        assertThat(resumeData.data()).isEqualTo(pdfResume);
        assertThat(resumeData.mediaType()).isEqualTo("application/pdf");
        assertThat(resumeData.extension()).isEqualTo("pdf");
        assertThat(resumeData.filename()).isEqualTo("Alice_Walker_resume");

        // 4. UPDATE (REPLACE RESUME)
        byte[] newResume = "%PDF-1.5 updated resume version".getBytes(StandardCharsets.UTF_8);
        fetched.setResume(newResume);
        fetched.setProfile("Principal Engineer");
        Candidate updated = candidateService.update(fetched, tenant, null, null);

        assertThat(updated.getProfile()).isEqualTo("Principal Engineer");
        assertThat(updated.getResume()).isEqualTo(newResume);
        assertThat(eventCollector.updatedEvents).hasSize(1);

        // 5. DELETE & CLEANUP
        candidateService.delete(created.getId(), tenant, "admin_user", null);

        // Verify candidate row is removed from PostgreSQL
        assertThat(candidateRepository.findByIdAndTenantId(created.getId(), tenant)).isEmpty();
        assertThatThrownBy(() -> candidateService.getById(created.getId(), tenant))
                .isInstanceOf(CandidateNotFoundException.class);

        // Verify resume binary data is gone
        assertThatThrownBy(() -> candidateService.getResume(created.getId(), tenant, null))
                .isInstanceOf(CandidateNotFoundException.class);

        // Verify archival in deletedcandidate table has metadata only (no resume)
        List<DeletedCandidate> deletedList = deletedCandidateRepository.findAll();
        assertThat(deletedList).hasSize(1);
        DeletedCandidate archived = deletedList.get(0);
        assertThat(archived.getCandidateName()).isEqualTo("Alice Walker");
        assertThat(archived.getCandidateEmail()).isEqualTo("alice.walker@example.com");
        assertThat(archived.getTenantId()).isEqualTo(tenant);
        assertThat(archived.getUsername()).isEqualTo("admin_user");
        assertThat(archived.getStatus()).isEqualTo("DELETED");

        // Verify CandidateDeletedEvent emitted (no resume bytes!)
        assertThat(eventCollector.deletedEvents).hasSize(1);
        assertThat(eventCollector.deletedEvents.get(0).candidateId()).isEqualTo(created.getId());
        assertThat(eventCollector.deletedEvents.get(0).email()).isEqualTo("alice.walker@example.com");
    }

    // -------------------------------------------------------------------------
    // 3. DEDUPLICATION RUNTIME IN POSTGRESQL
    // -------------------------------------------------------------------------
    @Test
    void deduplication_caseWhitespaceAndReuseInPostgres() {
        String tenantA = "tenant-dedup-a";
        String tenantB = "tenant-dedup-b";

        Candidate c1 = new Candidate();
        c1.setTenantId(tenantA);
        c1.setName("John Doe");
        c1.setEmail("john.doe@example.com");
        c1.setMobile("9999999991");
        c1.setClient("Client-X");
        c1.setProfile("Backend Dev");
        candidateService.create(c1, null, null);

        // 1. Same tenant duplicate with mixed case and whitespace
        Candidate duplicate = new Candidate();
        duplicate.setTenantId(tenantA);
        duplicate.setName("John Clone");
        duplicate.setEmail("   JOHN.DOE@EXAMPLE.COM   ");
        duplicate.setMobile("9999999992");
        duplicate.setClient("Client-X");
        duplicate.setProfile("Backend Dev");

        assertThatThrownBy(() -> candidateService.create(duplicate, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Candidate already exists with email: john.doe@example.com");

        // 2. Different tenant with identical email IS allowed
        Candidate cTenantB = new Candidate();
        cTenantB.setTenantId(tenantB);
        cTenantB.setName("John In Tenant B");
        cTenantB.setEmail("john.doe@example.com");
        cTenantB.setMobile("9999999993");
        cTenantB.setClient("Client-Y");
        cTenantB.setProfile("Backend Dev");

        Candidate createdTenantB = candidateService.create(cTenantB, null, null);
        assertThat(createdTenantB.getId()).isNotNull();

        // 3. Delete candidate in Tenant A -> reuse of email is now allowed
        candidateService.delete(c1.getId(), tenantA, "manager", null);

        Candidate reused = new Candidate();
        reused.setTenantId(tenantA);
        reused.setName("Reused John");
        reused.setEmail("john.doe@example.com");
        reused.setMobile("9999999994");
        reused.setClient("Client-X");
        reused.setProfile("Backend Dev");

        Candidate recreated = candidateService.create(reused, null, null);
        assertThat(recreated.getId()).isNotNull();
        assertThat(recreated.getEmail()).isEqualTo("john.doe@example.com");
    }

    // -------------------------------------------------------------------------
    // 4. TENANT ISOLATION MATRIX IN POSTGRESQL
    // -------------------------------------------------------------------------
    @Test
    void tenantIsolation_completeMatrixInPostgres() {
        String tenantA = "tenant-alpha";
        String tenantB = "tenant-beta";

        // Candidate A1 in Tenant A
        Candidate a1 = new Candidate();
        a1.setTenantId(tenantA);
        a1.setName("Alpha Candidate");
        a1.setEmail("alpha@example.com");
        a1.setMobile("1111111111");
        a1.setClient("Alpha Corp");
        a1.setRecruiter("Recruiter-Common");
        a1.setProfile("Dev");
        a1.setExperience("4");
        a1.setResume("%PDF-1.4 Alpha Resume".getBytes(StandardCharsets.UTF_8));
        a1 = candidateService.create(a1, null, null);

        // Candidate B1 in Tenant B
        Candidate b1 = new Candidate();
        b1.setTenantId(tenantB);
        b1.setName("Beta Candidate");
        b1.setEmail("beta@example.com");
        b1.setMobile("2222222222");
        b1.setClient("Beta Corp");
        b1.setRecruiter("Recruiter-Common");
        b1.setProfile("Dev");
        b1.setExperience("5");
        b1.setResume("%PDF-1.4 Beta Resume".getBytes(StandardCharsets.UTF_8));
        b1 = candidateService.create(b1, null, null);

        Integer b1Id = b1.getId();

        // A) Read Isolation: Tenant A cannot read B1
        assertThatThrownBy(() -> candidateService.getById(b1Id, tenantA))
                .isInstanceOf(CandidateNotFoundException.class);

        // B) Resume Isolation: Tenant A cannot download B1 resume
        assertThatThrownBy(() -> candidateService.getResume(b1Id, tenantA, null))
                .isInstanceOf(CandidateNotFoundException.class);

        // C) Update Isolation: Tenant A cannot update B1
        Candidate maliciousUpdate = new Candidate();
        maliciousUpdate.setId(b1Id);
        maliciousUpdate.setName("Hacked Beta");
        assertThatThrownBy(() -> candidateService.update(maliciousUpdate, tenantA, null, null))
                .isInstanceOf(CandidateNotFoundException.class);

        // Verify B1 unchanged in Tenant B
        Candidate verifiedB1 = candidateService.getById(b1Id, tenantB);
        assertThat(verifiedB1.getName()).isEqualTo("Beta Candidate");

        // D) Delete Isolation: Tenant A cannot delete B1
        assertThatThrownBy(() -> candidateService.delete(b1Id, tenantA, "attacker", null))
                .isInstanceOf(CandidateNotFoundException.class);

        // Verify B1 still exists in Tenant B
        assertThat(candidateRepository.findByIdAndTenantId(b1Id, tenantB)).isPresent();

        // E) Search Isolation: Tenant A search returns only A1
        Page<Candidate> searchA = candidateService.search(
                tenantA, null, null, null, null, null, null, false, PageRequest.of(0, 10)
        );
        assertThat(searchA.getContent()).extracting(Candidate::getName).containsExactly("Alpha Candidate");

        // F) Recruiter Listing Isolation: Same recruiter name ("Recruiter-Common") does not leak
        List<Candidate> recruiterCandidatesA = candidateService.listByRecruiter(tenantA, "Recruiter-Common");
        assertThat(recruiterCandidatesA).extracting(Candidate::getName).containsExactly("Alpha Candidate");

        // G) Recruiter Transfer Isolation: Tenant A cannot transfer B1
        int affected = candidateService.transferRecruiter(
                tenantA, "Recruiter-Common", "Recruiter-New", List.of(a1.getId(), b1Id)
        );
        assertThat(affected).isEqualTo(1); // Only A1 transferred
        Candidate reloadedB1 = candidateService.getById(b1Id, tenantB);
        assertThat(reloadedB1.getRecruiter()).isEqualTo("Recruiter-Common"); // B1 untouched

        // H) Bulk Operations Isolation: Mixed IDs [A1, B1] in Tenant A bulk op
        Map<String, Object> bulkResult = candidateService.bulk(
                tenantA, "assign", List.of(a1.getId(), b1Id), "Recruiter-Assigned"
        );
        assertThat(bulkResult.get("affected")).isEqualTo(1);
        Candidate reloadedA1 = candidateService.getById(a1.getId(), tenantA);
        assertThat(reloadedA1.getRecruiter()).isEqualTo("Recruiter-Assigned");

        // I) Export Isolation: CSV export under Tenant A contains only A1
        CandidateSearchCriteria criteria = new CandidateSearchCriteria(
                null, null, null, List.of(a1.getId(), b1Id), null, null, null, false, 0, 10
        );
        ExportResult exportResult = candidateExportService.exportCsv(tenantA, criteria);
        String csv = new String(exportResult.data(), StandardCharsets.UTF_8);
        assertThat(csv).contains("Alpha Candidate");
        assertThat(csv).doesNotContain("Beta Candidate");
        assertThat(exportResult.missingIds()).containsExactly(b1Id); // B1 reported as missing from Tenant A
    }
}
