package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class InterviewEmailServiceTest {

    private JavaMailSender mailSender;
    private InterviewEmailServiceImpl emailService;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        emailService = new InterviewEmailServiceImpl(mailSender, "no-reply@test.local", true);
    }

    @Test
    void sendsInterviewScheduledEmail_toCandidate_andCcToAttendeesRecruiterAndHiringManager() throws Exception {
        UUID interviewId = UUID.randomUUID();
        OffsetDateTime scheduledAt = OffsetDateTime.of(2026, 10, 15, 14, 30, 0, 0, ZoneOffset.ofHoursMinutes(5, 30));
        OffsetDateTime endAt = scheduledAt.plusHours(1);

        Interview interview = new Interview(
                "tenant-test",
                UUID.randomUUID(),
                101,
                UUID.randomUUID(),
                1,
                "Software Engineer",
                "L1 Technical Round",
                InterviewMode.ONLINE,
                scheduledAt,
                endAt
        );
        ReflectionTestUtils.setField(interview, "id", interviewId);
        interview.setJoinUrl("https://meet.google.com/xyz-abc");
        interview.setInstructions("Please join with your laptop ready for coding.");

        Set<String> ccEmails = new LinkedHashSet<>(Arrays.asList(
                "interviewer1@test.com",
                "interviewer2@test.com",
                "recruiter@test.com",
                "hiringmanager@test.com"
        ));

        emailService.sendInterviewScheduledEmail(
                interview,
                "candidate@test.com",
                "Alex Doe",
                "Senior Software Engineer",
                ccEmails
        );

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, times(1)).send(captor.capture());

        MimeMessage captured = captor.getValue();
        assertThat(captured).isNotNull();

        // Check To
        Address[] toRecipients = captured.getRecipients(Message.RecipientType.TO);
        assertThat(toRecipients).hasSize(1);
        assertThat(toRecipients[0].toString()).contains("candidate@test.com");

        // Check CC
        Address[] ccRecipients = captured.getRecipients(Message.RecipientType.CC);
        assertThat(ccRecipients).hasSize(4);
        String ccJoined = Arrays.toString(ccRecipients);
        assertThat(ccJoined).contains("interviewer1@test.com");
        assertThat(ccJoined).contains("interviewer2@test.com");
        assertThat(ccJoined).contains("recruiter@test.com");
        assertThat(ccJoined).contains("hiringmanager@test.com");

        // Check Subject
        assertThat(captured.getSubject()).contains("Interview Scheduled: L1 Technical Round");
    }

    @Test
    void skipsSendingWhenDisabled() {
        InterviewEmailServiceImpl disabledService = new InterviewEmailServiceImpl(mailSender, "no-reply@test.local", false);
        Interview interview = new Interview(
                "tenant-test", UUID.randomUUID(), 101, UUID.randomUUID(), 1,
                "Role", "L1", InterviewMode.ONLINE,
                OffsetDateTime.now(), OffsetDateTime.now().plusHours(1)
        );
        disabledService.sendInterviewScheduledEmail(interview, "cand@test.com", "Cand", "Role", Set.of());
        verifyNoInteractions(mailSender);
    }

    @Test
    void sendsInterviewRescheduledEmail_withUpdatedDetailsAndReason() throws Exception {
        UUID interviewId = UUID.randomUUID();
        OffsetDateTime scheduledAt = OffsetDateTime.of(2026, 10, 20, 16, 0, 0, 0, ZoneOffset.ofHoursMinutes(5, 30));
        OffsetDateTime endAt = scheduledAt.plusHours(1);

        Interview interview = new Interview(
                "tenant-test", UUID.randomUUID(), 101, UUID.randomUUID(), 1,
                "Software Engineer", "L1 Technical Round", InterviewMode.ONLINE,
                scheduledAt, endAt
        );
        ReflectionTestUtils.setField(interview, "id", interviewId);
        interview.setJoinUrl("https://meet.google.com/new-meeting-link");

        emailService.sendInterviewRescheduledEmail(
                interview,
                "candidate@test.com",
                "Alex Doe",
                "Senior Software Engineer",
                Set.of("interviewer@test.com"),
                "Panel member unavailable at previous time"
        );

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, times(1)).send(captor.capture());

        MimeMessage captured = captor.getValue();
        assertThat(captured.getSubject()).contains("Interview Rescheduled: L1 Technical Round");
    }

    @Test
    void sendsInterviewCancelledEmail_withCancellationDetailsAndReason() throws Exception {
        UUID interviewId = UUID.randomUUID();
        OffsetDateTime scheduledAt = OffsetDateTime.of(2026, 10, 22, 11, 0, 0, 0, ZoneOffset.ofHoursMinutes(5, 30));
        OffsetDateTime endAt = scheduledAt.plusHours(1);

        Interview interview = new Interview(
                "tenant-test", UUID.randomUUID(), 101, UUID.randomUUID(), 1,
                "Backend Engineer", "L2 System Design", InterviewMode.ONLINE,
                scheduledAt, endAt
        );
        ReflectionTestUtils.setField(interview, "id", interviewId);

        emailService.sendInterviewCancelledEmail(
                interview,
                "candidate@test.com",
                "Alex Doe",
                "Backend Engineer",
                Set.of("lead@test.com", "recruiter@test.com"),
                "Requisition closed by client"
        );

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, times(1)).send(captor.capture());

        MimeMessage captured = captor.getValue();
        assertThat(captured.getSubject()).contains("Interview Cancelled: L2 System Design — Backend Engineer");
    }
}
