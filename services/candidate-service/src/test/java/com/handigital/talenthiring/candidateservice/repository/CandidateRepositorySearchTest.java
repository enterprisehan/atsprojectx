package com.handigital.talenthiring.candidateservice.repository;

import com.handigital.talenthiring.candidateservice.entity.Candidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class CandidateRepositorySearchTest {

    @Autowired
    private CandidateRepository candidateRepository;

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    @BeforeEach
    void setUp() {
        candidateRepository.deleteAll();

        candidateRepository.saveAll(List.of(
                candidate(
                        TENANT_A,
                        "Alice Johnson",
                        "alice@example.com",
                        "Client A",
                        "Java Developer",
                        "Java, Spring Boot, SQL",
                        "3",
                        "Recruiter A"
                ),
                candidate(
                        TENANT_A,
                        "Bob Smith",
                        "bob@example.com",
                        "Client B",
                        "Python Developer",
                        "Python, FastAPI, PostgreSQL",
                        "1",
                        "Recruiter B"
                ),
                candidate(
                        TENANT_A,
                        "Charlie Brown",
                        "charlie@example.com",
                        "Client A",
                        "Senior Java Developer",
                        "Java, Spring Boot, Kafka",
                        "6",
                        "Recruiter A"
                ),
                candidate(
                        TENANT_A,
                        "David Wilson",
                        "david@example.com",
                        "Client C",
                        "Engineering Manager",
                        "Java, AWS, Leadership",
                        "10",
                        "Recruiter C"
                ),
                candidate(
                        TENANT_A,
                        "Eva Thomas",
                        "eva@example.com",
                        "Client D",
                        "Architect",
                        "Java, AWS, Microservices",
                        "12",
                        "Recruiter A"
                ),
                candidate(
                        TENANT_B,
                        "Tenant B Candidate",
                        "tenantb@example.com",
                        "Client A",
                        "Java Developer",
                        "Java, Spring Boot",
                        "5",
                        "Recruiter A"
                )
        ));
    }

    @Test
    void search_shouldFilterByTenant() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).hasSize(5);
        assertThat(result.getContent())
                .allMatch(candidate -> TENANT_A.equals(candidate.getTenantId()));
    }

    @Test
    void search_shouldFilterByQuery() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                "Alice",
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getName())
                .isEqualTo("Alice Johnson");
    }

    @Test
    void search_shouldSearchAcrossConfiguredTextFields() {
        Page<Candidate> byEmail = candidateRepository.search(
                TENANT_A,
                "charlie@example.com",
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(byEmail.getContent())
                .extracting(Candidate::getName)
                .containsExactly("Charlie Brown");

        Page<Candidate> bySkills = candidateRepository.search(
                TENANT_A,
                "Kafka",
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(bySkills.getContent())
                .extracting(Candidate::getName)
                .containsExactly("Charlie Brown");

        Page<Candidate> byPosition = candidateRepository.search(
                TENANT_A,
                "Manager",
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(byPosition.getContent())
                .extracting(Candidate::getName)
                .containsExactly("David Wilson");

        Page<Candidate> byClient = candidateRepository.search(
                TENANT_A,
                "Client C",
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(byClient.getContent())
                .extracting(Candidate::getName)
                .containsExactly("David Wilson");
    }

    @Test
    void search_shouldFilterByRecruiter() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                "Recruiter A",
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).hasSize(3);
        assertThat(result.getContent())
                .allMatch(candidate -> "Recruiter A".equals(candidate.getRecruiter()));
    }

    @Test
    void search_shouldFilterByClient() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                null,
                "Client A",
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).hasSize(2);
        assertThat(result.getContent())
                .allMatch(candidate -> "Client A".equals(candidate.getClient()));
    }

    @Test
    void search_shouldFilterByCandidateIds() {
        Candidate alice = candidateRepository
                .findAllByTenantIdAndRecruiterOrderByIdDesc(TENANT_A, "Recruiter A")
                .stream()
                .filter(candidate -> candidate.getName().equals("Alice Johnson"))
                .findFirst()
                .orElseThrow();

        Candidate charlie = candidateRepository
                .findAllByTenantIdAndRecruiterOrderByIdDesc(TENANT_A, "Recruiter A")
                .stream()
                .filter(candidate -> candidate.getName().equals("Charlie Brown"))
                .findFirst()
                .orElseThrow();

        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                List.of(alice.getId(), charlie.getId()),
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent())
                .extracting(Candidate::getId)
                .containsExactly(charlie.getId(), alice.getId());
    }

    @Test
    void search_shouldApplyMinimumExperienceInclusive() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                null,
                5.0,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent())
                .extracting(Candidate::getExperience)
                .containsExactlyInAnyOrder("6", "10", "12");
    }

    @Test
    void search_shouldApplyMinimumExperienceExclusiveWhenRequested() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                null,
                5.0,
                null,
                true,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent())
                .extracting(Candidate::getExperience)
                .containsExactlyInAnyOrder("6", "10", "12");
    }

    @Test
    void search_shouldApplyMaximumExperienceInclusive() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                null,
                null,
                5.0,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent())
                .extracting(Candidate::getExperience)
                .containsExactlyInAnyOrder("1", "3");
    }

    @Test
    void search_shouldApplyExperienceRange() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                null,
                2.0,
                8.0,
                true,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent())
                .extracting(Candidate::getExperience)
                .containsExactlyInAnyOrder("3", "6");
    }

    @Test
    void search_shouldOrderByIdDescending() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        List<Integer> ids = result.getContent()
                .stream()
                .map(Candidate::getId)
                .toList();

        assertThat(ids)
                .isSortedAccordingTo((first, second) -> second.compareTo(first));
    }

    @Test
    void search_shouldSupportPagination() {
        Page<Candidate> firstPage = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 2)
        );

        Page<Candidate> secondPage = candidateRepository.search(
                TENANT_A,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(1, 2)
        );

        assertThat(firstPage.getContent()).hasSize(2);
        assertThat(secondPage.getContent()).hasSize(2);

        assertThat(firstPage.getTotalElements()).isEqualTo(5);
        assertThat(secondPage.getTotalElements()).isEqualTo(5);

        assertThat(firstPage.getContent().get(0).getId())
                .isNotEqualTo(secondPage.getContent().get(0).getId());
    }

    @Test
    void search_shouldReturnEmptyPageWhenNothingMatches() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                "does-not-exist",
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).isEmpty();
        assertThat(result.getTotalElements()).isZero();
    }

    @Test
    void search_shouldNotReturnOtherTenantCandidatesEvenWhenQueryMatches() {
        Page<Candidate> result = candidateRepository.search(
                TENANT_A,
                "Tenant B Candidate",
                null,
                null,
                null,
                null,
                null,
                false,
                PageRequest.of(0, 20)
        );

        assertThat(result.getContent()).isEmpty();
    }

    private Candidate candidate(
            String tenantId,
            String name,
            String email,
            String client,
            String position,
            String skills,
            String experience,
            String recruiter
    ) {
        Candidate candidate = new Candidate();

        candidate.setTenantId(tenantId);
        candidate.setName(name);
        candidate.setMobile("9876543210");
        candidate.setEmail(email);
        candidate.setClient(client);
        candidate.setPosition(position);
        candidate.setSkills(skills);
        candidate.setExperience(experience);
        candidate.setRecruiter(recruiter);
        candidate.setDateCreated(LocalDate.now());
        candidate.setResumePresent(false);

        return candidate;
    }
}