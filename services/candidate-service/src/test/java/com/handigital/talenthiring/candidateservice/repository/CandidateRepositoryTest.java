package com.handigital.talenthiring.candidateservice.repository;

import com.handigital.talenthiring.candidateservice.dto.export.CandidateExportProjection;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.BeanUtils;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.BeanUtils;

import jakarta.persistence.Basic;
import jakarta.persistence.FetchType;
import jakarta.persistence.Lob;

@DataJpaTest
class CandidateRepositoryTest {

    @Autowired
    private CandidateRepository candidateRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        candidateRepository.deleteAll();

        Candidate candidate1 = createCandidate(
                "tenant-a",
                "Alice",
                "alice@example.com",
                "Recruiter-A",
                "Client-A",
                "5"
        );

        Candidate candidate2 = createCandidate(
                "tenant-a",
                "Bob",
                "bob@example.com",
                "Recruiter-A",
                "Client-A",
                "3"
        );

        Candidate candidate3 = createCandidate(
                "tenant-a",
                "Charlie",
                "charlie@example.com",
                "Recruiter-B",
                "Client-B",
                "1"
        );

        Candidate candidate4 = createCandidate(
                "tenant-b",
                "David",
                "david@example.com",
                "Recruiter-A",
                "Client-A",
                "7"
        );

        candidateRepository.saveAll(
                List.of(
                        candidate1,
                        candidate2,
                        candidate3,
                        candidate4
                )
        );
    }


    @Test
    void shouldStoreAndRetrieveResume() {

        Candidate candidate =
                BeanUtils.instantiateClass(Candidate.class);

        byte[] resumeBytes =
                "test-resume-content".getBytes();

        candidate.setTenantId("tenant-resume");
        candidate.setName("Resume Candidate");
        candidate.setMobile("9999999999");
        candidate.setEmail("resume@example.com");
        candidate.setClient("Client-A");
        candidate.setResume(resumeBytes);
        candidate.setResumePresent(true);

        Candidate saved =
                candidateRepository.save(candidate);

        entityManager.flush();
        entityManager.clear();

        Candidate loaded =
                candidateRepository.findByIdAndTenantId(
                        saved.getId(),
                        "tenant-resume"
                ).orElseThrow();

        assertThat(loaded.getResume())
                .isEqualTo(resumeBytes);

        assertThat(loaded.getResumePresent())
                .isTrue();
    }

    @Test
    void shouldLoadResumeUsingExplicitResumeQuery() {

        Candidate candidate =
                BeanUtils.instantiateClass(Candidate.class);

        byte[] resumeBytes =
                "resume-for-ai-matching".getBytes();

        candidate.setTenantId("tenant-resume");
        candidate.setName("AI Candidate");
        candidate.setMobile("8888888888");
        candidate.setEmail("ai@example.com");
        candidate.setClient("Client-A");
        candidate.setResume(resumeBytes);
        candidate.setResumePresent(true);

        Candidate saved =
                candidateRepository.save(candidate);

        entityManager.flush();
        entityManager.clear();

        List<Candidate> result =
                candidateRepository.findAllByTenantIdAndIdsWithResume(
                        "tenant-resume",
                        List.of(saved.getId())
                );

        assertThat(result)
                .hasSize(1);

        assertThat(result.get(0).getResume())
                .isEqualTo(resumeBytes);
    }

    @Test
    void resumeShouldBeMappedAsLazy() throws Exception {

        var resumeField =
                Candidate.class.getDeclaredField("resume");

        Basic basic =
                resumeField.getAnnotation(Basic.class);

        assertThat(basic)
                .isNotNull();

        assertThat(basic.fetch())
                .isEqualTo(FetchType.LAZY);

        assertThat(resumeField.isAnnotationPresent(Lob.class))
                .isTrue();
    }

    @Test
    void shouldFindCandidateByIdAndTenant() {

        Candidate candidate = candidateRepository
                .findAll()
                .stream()
                .filter(c -> "Alice".equals(c.getName()))
                .findFirst()
                .orElseThrow();

        assertThat(
                candidateRepository.findByIdAndTenantId(
                        candidate.getId(),
                        "tenant-a"
                )
        ).isPresent();

        assertThat(
                candidateRepository.findByIdAndTenantId(
                        candidate.getId(),
                        "tenant-b"
                )
        ).isEmpty();
    }

    @Test
    void shouldListCandidatesForTenantInAscendingIdOrder() {

        List<Candidate> candidates =
                candidateRepository
                        .findAllByTenantIdOrderByIdAsc("tenant-a");

        assertThat(candidates)
                .hasSize(3)
                .extracting(Candidate::getName)
                .containsExactly(
                        "Alice",
                        "Bob",
                        "Charlie"
                );
    }

    @Test
    void shouldListCandidatesByRecruiterInDescendingIdOrder() {

        List<Candidate> candidates =
                candidateRepository
                        .findAllByTenantIdAndRecruiterOrderByIdDesc(
                                "tenant-a",
                                "Recruiter-A"
                        );

        assertThat(candidates)
                .hasSize(2);

        assertThat(candidates.get(0).getId())
                .isGreaterThan(candidates.get(1).getId());
    }


    @Test
    void shouldListCandidatesByIds() {

        List<Candidate> tenantCandidates =
                candidateRepository
                        .findAllByTenantIdOrderByIdAsc("tenant-a");

        Integer firstId =
                tenantCandidates.get(0).getId();

        Integer secondId =
                tenantCandidates.get(1).getId();

        List<Candidate> candidates =
                candidateRepository.findAllByTenantIdAndIdIn(
                        "tenant-a",
                        List.of(firstId, secondId)
                );

        assertThat(candidates)
                .hasSize(2)
                .extracting(Candidate::getName)
                .containsExactlyInAnyOrder(
                        "Alice",
                        "Bob"
                );
    }

    @Test
    void shouldNotReturnIdsBelongingToAnotherTenant() {

        List<Candidate> tenantBCandidates =
                candidateRepository
                        .findAllByTenantIdOrderByIdAsc("tenant-b");

        Integer tenantBId =
                tenantBCandidates.get(0).getId();

        List<Candidate> result =
                candidateRepository.findAllByTenantIdAndIdIn(
                        "tenant-a",
                        List.of(tenantBId)
                );

        assertThat(result).isEmpty();
    }

    @Test
    void shouldFindCandidateByEmailWithinTenant() {

        assertThat(
                candidateRepository.findFirstByTenantIdAndEmail(
                        "tenant-a",
                        "alice@example.com"
                )
        )
                .isPresent()
                .get()
                .extracting(Candidate::getName)
                .isEqualTo("Alice");
    }

    @Test
    void shouldNotFindEmailFromAnotherTenant() {

        assertThat(
                candidateRepository.findFirstByTenantIdAndEmail(
                        "tenant-a",
                        "david@example.com"
                )
        ).isEmpty();
    }

    @Test
    void shouldCheckEmailExistenceWithinTenant() {

        assertThat(
                candidateRepository.existsByTenantIdAndEmail(
                        "tenant-a",
                        "alice@example.com"
                )
        ).isTrue();

        assertThat(
                candidateRepository.existsByTenantIdAndEmail(
                        "tenant-a",
                        "unknown@example.com"
                )
        ).isFalse();
    }


    @Test
    void shouldFindCandidatesByClient() {

        List<Candidate> candidates =
                candidateRepository
                        .findAllByTenantIdAndClientOrderByIdDesc(
                                "tenant-a",
                                "Client-A"
                        );

        assertThat(candidates)
                .hasSize(2);
    }

    @Test
    void shouldCountCandidatesByClient() {

        long count =
                candidateRepository.countByTenantIdAndClient(
                        "tenant-a",
                        "Client-A"
                );

        assertThat(count).isEqualTo(2);
    }

    @Test
    void shouldTransferRecruiterWithinTenant() {

        List<Candidate> before =
                candidateRepository
                        .findAllByTenantIdAndRecruiterOrderByIdDesc(
                                "tenant-a",
                                "Recruiter-A"
                        );

        assertThat(before).hasSize(2);

        List<Integer> ids =
                before.stream()
                        .map(Candidate::getId)
                        .toList();

        int updated =
                candidateRepository.transferRecruiter(
                        "tenant-a",
                        "Recruiter-A",
                        "Recruiter-C",
                        ids
                );

        assertThat(updated).isEqualTo(2);

        List<Candidate> after =
                candidateRepository
                        .findAllByTenantIdAndRecruiterOrderByIdDesc(
                                "tenant-a",
                                "Recruiter-C"
                        );

        assertThat(after).hasSize(2);
    }

    @Test
    void shouldNotTransferCandidatesFromAnotherTenant() {

        List<Candidate> tenantBCandidates =
                candidateRepository
                        .findAllByTenantIdAndRecruiterOrderByIdDesc(
                                "tenant-b",
                                "Recruiter-A"
                        );

        Integer tenantBId =
                tenantBCandidates.get(0).getId();

        int updated =
                candidateRepository.transferRecruiter(
                        "tenant-a",
                        "Recruiter-A",
                        "Recruiter-C",
                        List.of(tenantBId)
                );

        assertThat(updated).isZero();

        Candidate candidate =
                candidateRepository.findById(tenantBId)
                        .orElseThrow();

        assertThat(candidate.getRecruiter())
                .isEqualTo("Recruiter-A");
    }

    @Test
    void searchForExport_shouldReturnProjectionsAndExcludeOtherTenants() {
        Page<CandidateExportProjection> page = candidateRepository.searchForExport(
                "tenant-a",
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 10)
        );

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent())
                .extracting(CandidateExportProjection::getName)
                .containsExactlyInAnyOrder("Alice", "Bob", "Charlie");

        // Verify fields are populated
        CandidateExportProjection alice = page.getContent().stream()
                .filter(p -> "Alice".equals(p.getName()))
                .findFirst()
                .orElseThrow();

        assertThat(alice.getEmail()).isEqualTo("alice@example.com");
        assertThat(alice.getMobile()).isEqualTo("9999999999");
        assertThat(alice.getRecruiter()).isEqualTo("Recruiter-A");
        assertThat(alice.getClient()).isEqualTo("Client-A");
        assertThat(alice.getExperience()).isEqualTo("5");
    }

    @Test
    void searchForExport_shouldFilterByRecruiterAndClient() {
        Page<CandidateExportProjection> page = candidateRepository.searchForExport(
                "tenant-a",
                null,
                "Recruiter-B",
                "Client-B",
                null,
                null,
                null,
                false,
                PageRequest.of(0, 10)
        );

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).getName()).isEqualTo("Charlie");
    }

    @Test
    void searchForExport_shouldFilterByExperienceRange() {
        Page<CandidateExportProjection> page = candidateRepository.searchForExport(
                "tenant-a",
                null,
                null,
                null,
                null,
                2.0,
                4.0,
                false,
                PageRequest.of(0, 10)
        );

        // Bob has experience "3", Alice has "5", Charlie has "1"
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).getName()).isEqualTo("Bob");
    }

    @Test
    void existsByTenantIdAndEmail_shouldMatchCaseInsensitivelyAndTrimmed() {
        // "alice@example.com" was saved in setUp for "tenant-a"
        assertThat(candidateRepository.existsByTenantIdAndEmail("tenant-a", "alice@example.com")).isTrue();
        assertThat(candidateRepository.existsByTenantIdAndEmail("tenant-a", "  ALICE@EXAMPLE.COM  ")).isTrue();
        assertThat(candidateRepository.existsByTenantIdAndEmail("tenant-a", "Alice@Example.com")).isTrue();
        assertThat(candidateRepository.existsByTenantIdAndEmail("tenant-a", "nonexistent@example.com")).isFalse();
    }

    @Test
    void existsByTenantIdAndEmail_shouldRespectTenantIsolation() {
        // "david@example.com" exists in "tenant-b", not in "tenant-a"
        assertThat(candidateRepository.existsByTenantIdAndEmail("tenant-b", "david@example.com")).isTrue();
        assertThat(candidateRepository.existsByTenantIdAndEmail("tenant-a", "david@example.com")).isFalse();
    }

    @Test
    void existsByTenantIdAndEmailAndIdNot_shouldExcludeOwnId() {
        Candidate alice = candidateRepository.findFirstByTenantIdAndEmail("tenant-a", "alice@example.com").orElseThrow();

        // Own ID excluded: returns false
        assertThat(candidateRepository.existsByTenantIdAndEmailAndIdNot("tenant-a", "alice@example.com", alice.getId())).isFalse();
        assertThat(candidateRepository.existsByTenantIdAndEmailAndIdNot("tenant-a", "  ALICE@EXAMPLE.COM  ", alice.getId())).isFalse();
    }

    @Test
    void existsByTenantIdAndEmailAndIdNot_shouldDetectCollisionWithOtherCandidate() {
        Candidate alice = candidateRepository.findFirstByTenantIdAndEmail("tenant-a", "alice@example.com").orElseThrow();
        Candidate bob = candidateRepository.findFirstByTenantIdAndEmail("tenant-a", "bob@example.com").orElseThrow();

        // Bob attempting to use Alice's email: returns true (collision!)
        assertThat(candidateRepository.existsByTenantIdAndEmailAndIdNot("tenant-a", "alice@example.com", bob.getId())).isTrue();
        assertThat(candidateRepository.existsByTenantIdAndEmailAndIdNot("tenant-a", "  ALICE@EXAMPLE.COM  ", bob.getId())).isTrue();
    }

    @Test
    void uniqueConstraint_shouldPreventDuplicateEmailWithinSameTenant() {
        Candidate duplicate = createCandidate(
                "tenant-a",
                "Alice Clone",
                "alice@example.com",
                "Recruiter-A",
                "Client-A",
                "2"
        );

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> {
            candidateRepository.saveAndFlush(duplicate);
        }).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void findByIdAndTenantId_shouldEnforceTenantIsolation() {
        Candidate david = candidateRepository.findFirstByTenantIdAndEmail("tenant-b", "david@example.com").orElseThrow();

        // Looking up Tenant B candidate with Tenant A returns empty
        assertThat(candidateRepository.findByIdAndTenantId(david.getId(), "tenant-a")).isEmpty();

        // Looking up Tenant B candidate with Tenant B returns the candidate
        assertThat(candidateRepository.findByIdAndTenantId(david.getId(), "tenant-b")).isPresent();
    }

    @Test
    void findAllByTenantIdOrderByIdAsc_shouldReturnOnlyTenantCandidates() {
        List<Candidate> tenantACandidates = candidateRepository.findAllByTenantIdOrderByIdAsc("tenant-a");
        List<Candidate> tenantBCandidates = candidateRepository.findAllByTenantIdOrderByIdAsc("tenant-b");

        assertThat(tenantACandidates).hasSize(3)
                .allMatch(c -> "tenant-a".equals(c.getTenantId()));
        assertThat(tenantBCandidates).hasSize(1)
                .allMatch(c -> "tenant-b".equals(c.getTenantId()));
    }

    @Test
    void findAllByTenantIdAndRecruiter_shouldNotLeakCrossTenantCandidatesWithSameRecruiter() {
        // Alice, Bob (tenant-a) and David (tenant-b) all have recruiter "Recruiter-A"
        List<Candidate> tenantARecruiterA = candidateRepository
                .findAllByTenantIdAndRecruiterOrderByIdDesc("tenant-a", "Recruiter-A");
        List<Candidate> tenantBRecruiterA = candidateRepository
                .findAllByTenantIdAndRecruiterOrderByIdDesc("tenant-b", "Recruiter-A");

        assertThat(tenantARecruiterA).hasSize(2)
                .extracting(Candidate::getName)
                .containsExactlyInAnyOrder("Alice", "Bob");

        assertThat(tenantBRecruiterA).hasSize(1)
                .extracting(Candidate::getName)
                .containsExactly("David");
    }

    @Test
    void findAllByTenantIdAndIdIn_shouldFilterOutCrossTenantIds() {
        Candidate alice = candidateRepository.findFirstByTenantIdAndEmail("tenant-a", "alice@example.com").orElseThrow();
        Candidate david = candidateRepository.findFirstByTenantIdAndEmail("tenant-b", "david@example.com").orElseThrow();

        List<Candidate> result = candidateRepository.findAllByTenantIdAndIdIn("tenant-a", List.of(alice.getId(), david.getId()));

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getName()).isEqualTo("Alice");
    }

    @Test
    void transferRecruiter_shouldNeverAffectCandidatesOfAnotherTenant() {
        Candidate alice = candidateRepository.findFirstByTenantIdAndEmail("tenant-a", "alice@example.com").orElseThrow();
        Candidate david = candidateRepository.findFirstByTenantIdAndEmail("tenant-b", "david@example.com").orElseThrow();

        // Both Alice (tenant-a) and David (tenant-b) have recruiter "Recruiter-A"
        // Attempting transfer under tenant-a for both IDs
        int affected = candidateRepository.transferRecruiter(
                "tenant-a",
                "Recruiter-A",
                "Recruiter-Transferred",
                List.of(alice.getId(), david.getId())
        );

        // Only Alice is affected
        assertThat(affected).isEqualTo(1);

        entityManager.clear();

        Candidate reloadedAlice = candidateRepository.findById(alice.getId()).orElseThrow();
        Candidate reloadedDavid = candidateRepository.findById(david.getId()).orElseThrow();

        assertThat(reloadedAlice.getRecruiter()).isEqualTo("Recruiter-Transferred");
        // David in tenant-b MUST remain unchanged
        assertThat(reloadedDavid.getRecruiter()).isEqualTo("Recruiter-A");
    }

    @Test
    void delete_candidateWithResume_cleansUpRowAndResumeData() {
        Candidate candidate = createCandidate(
                "tenant-clean",
                "Resume Target",
                "target@example.com",
                "Recruiter-C",
                "Client-C",
                "4"
        );
        candidate.setResume("sample-binary-resume".getBytes());
        candidate.setResumePresent(true);

        candidate = candidateRepository.saveAndFlush(candidate);
        Integer id = candidate.getId();

        assertThat(candidateRepository.findByIdAndTenantId(id, "tenant-clean")).isPresent();
        assertThat(candidateRepository.findByIdAndTenantId(id, "tenant-clean").get().getResume()).isNotNull();

        candidateRepository.delete(candidate);
        candidateRepository.flush();

        // Verify row and in-table resume bytea data are completely dropped
        assertThat(candidateRepository.findByIdAndTenantId(id, "tenant-clean")).isEmpty();
        assertThat(candidateRepository.existsByIdAndTenantId(id, "tenant-clean")).isFalse();
    }

    private Candidate createCandidate(
            String tenantId,
            String name,
            String email,
            String recruiter,
            String client,
            String experience
    ) {

        Candidate candidate =
                BeanUtils.instantiateClass(Candidate.class);

        candidate.setTenantId(tenantId);
        candidate.setName(name);
        candidate.setEmail(email);
        candidate.setMobile("9999999999");
        candidate.setRecruiter(recruiter);
        candidate.setClient(client);
        candidate.setExperience(experience);

        return candidate;
    }
}