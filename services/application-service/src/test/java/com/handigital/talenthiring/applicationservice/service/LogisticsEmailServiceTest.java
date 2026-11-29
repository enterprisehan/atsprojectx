package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.CandidateAccountProvisioningClient;
import com.handigital.talenthiring.applicationservice.dto.LogisticsSubmitRequest;
import com.handigital.talenthiring.applicationservice.entity.Application;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LogisticsEmailServiceTest {

    static class StubMailSender implements JavaMailSender {
        final List<MimeMessage> sentMessages = new ArrayList<>();

        @Override
        public MimeMessage createMimeMessage() {
            return new MimeMessage(Session.getInstance(new Properties()));
        }

        @Override
        public MimeMessage createMimeMessage(InputStream contentStream) throws MailException {
            return createMimeMessage();
        }

        @Override
        public void send(MimeMessage mimeMessage) throws MailException {
            sentMessages.add(mimeMessage);
        }

        @Override
        public void send(MimeMessage... mimeMessages) throws MailException {
            if (mimeMessages != null) {
                for (MimeMessage msg : mimeMessages) {
                    sentMessages.add(msg);
                }
            }
        }

        @Override
        public void send(SimpleMailMessage simpleMessage) throws MailException {
        }

        @Override
        public void send(SimpleMailMessage... simpleMessages) throws MailException {
        }
    }

    private StubMailSender mailSender;
    private CandidateAccountProvisioningClient provisioningClient;
    private LogisticsEmailServiceImpl emailService;

    @BeforeEach
    void setUp() {
        mailSender = new StubMailSender();
        provisioningClient = new CandidateAccountProvisioningClient(null, null, null) {
            @Override
            public Optional<Contact> findContact(UUID eventId, String tenantId, Integer candidateId) {
                if (Integer.valueOf(101).equals(candidateId)) {
                    return Optional.of(new Contact(candidateId, "Jane Doe", "jane.doe@example.com"));
                }
                return Optional.empty();
            }
        };

        emailService = new LogisticsEmailServiceImpl(
                mailSender,
                provisioningClient,
                "no-reply@talent-hiring.local",
                "hradmin@gmail.com",
                true
        );
    }

    @Test
    void sendsCandidateConfirmationAndHrAlertOnLogisticsSubmission() throws Exception {
        UUID applicationId = UUID.randomUUID();
        Integer candidateId = 101;

        Application application = new Application();
        ReflectionTestUtils.setField(application, "id", applicationId);
        ReflectionTestUtils.setField(application, "tenantId", "default");
        ReflectionTestUtils.setField(application, "candidateId", candidateId);
        ReflectionTestUtils.setField(application, "candidateName", "Jane Doe");
        ReflectionTestUtils.setField(application, "jobTitle", "Senior Full-Stack Engineer");

        LogisticsSubmitRequest request = new LogisticsSubmitRequest();
        request.setHasLaptop(true);
        request.setEngagementType("full_time");
        request.setAvailabilityHoursPerWeek(40);
        request.setWorkMode("hybrid");
        request.setConnectivityConfirmed(true);
        request.setWifiBandwidthMbps(100);
        request.setPowerBackupAvailable(true);
        request.setDedicatedWorkspace(true);
        request.setLaptopRamGb(16);
        request.setLaptopOs("macOS");
        request.setNotes("Ready to start immediately");

        emailService.sendLogisticsSubmittedEmails(application, request);

        assertThat(mailSender.sentMessages).hasSize(2);

        // One message to candidate
        MimeMessage candidateMsg = mailSender.sentMessages.stream()
                .filter(m -> {
                    try {
                        return m.getAllRecipients()[0].toString().contains("jane.doe@example.com");
                    } catch (Exception e) {
                        return false;
                    }
                })
                .findFirst().orElseThrow();
        assertThat(candidateMsg.getSubject()).contains("Onboarding & Logistics Details Confirmed");

        // One message to HR Admin
        MimeMessage hrMsg = mailSender.sentMessages.stream()
                .filter(m -> {
                    try {
                        return m.getAllRecipients()[0].toString().contains("hradmin@gmail.com");
                    } catch (Exception e) {
                        return false;
                    }
                })
                .findFirst().orElseThrow();
        assertThat(hrMsg.getSubject()).contains("Candidate Submitted Onboarding Logistics: Jane Doe");
    }

    @Test
    void sendsOnlyHrAlertWhenCandidateEmailCannotBeResolved() throws Exception {
        UUID applicationId = UUID.randomUUID();

        Application application = new Application();
        ReflectionTestUtils.setField(application, "id", applicationId);
        ReflectionTestUtils.setField(application, "tenantId", "default");
        ReflectionTestUtils.setField(application, "candidateId", null);
        ReflectionTestUtils.setField(application, "candidateName", "Unknown Candidate");
        ReflectionTestUtils.setField(application, "jobTitle", "Backend Specialist");

        LogisticsSubmitRequest request = new LogisticsSubmitRequest();
        request.setHasLaptop(false);
        request.setEngagementType("freelance");
        request.setAvailabilityHoursPerWeek(20);
        request.setWorkMode("remote");
        request.setConnectivityConfirmed(true);

        emailService.sendLogisticsSubmittedEmails(application, request);

        assertThat(mailSender.sentMessages).hasSize(1);

        MimeMessage hrMsg = mailSender.sentMessages.get(0);
        assertThat(hrMsg.getAllRecipients()[0].toString()).contains("hradmin@gmail.com");
        assertThat(hrMsg.getSubject()).contains("Candidate Submitted Onboarding Logistics: Unknown Candidate");
    }
}
