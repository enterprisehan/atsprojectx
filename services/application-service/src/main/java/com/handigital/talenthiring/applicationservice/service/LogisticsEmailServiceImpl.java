package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.CandidateAccountProvisioningClient;
import com.handigital.talenthiring.applicationservice.dto.LogisticsSubmitRequest;
import com.handigital.talenthiring.applicationservice.entity.Application;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Service
public class LogisticsEmailServiceImpl implements LogisticsEmailService {

  private static final Logger log = LoggerFactory.getLogger(LogisticsEmailServiceImpl.class);
  private static final ZoneId PROJECT_ZONE = ZoneId.of("Asia/Kolkata");
  private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy, hh:mm a");

  private final JavaMailSender mailSender;
  private final CandidateAccountProvisioningClient provisioningClient;

  @Value("${application.mail.from:no-reply@talent-hiring.local}")
  private String fromEmail = "no-reply@talent-hiring.local";

  @Value("${application.mail.hr-admin:hradmin@gmail.com}")
  private String hrAdminEmail = "hradmin@gmail.com";

  @Value("${application.mail.enabled:true}")
  private boolean enabled = true;

  @Autowired
  public LogisticsEmailServiceImpl(
      @Autowired(required = false) JavaMailSender mailSender,
      @Autowired(required = false) CandidateAccountProvisioningClient provisioningClient) {
    this.mailSender = mailSender;
    this.provisioningClient = provisioningClient;
  }

  public LogisticsEmailServiceImpl(
      JavaMailSender mailSender,
      CandidateAccountProvisioningClient provisioningClient,
      String fromEmail,
      String hrAdminEmail,
      boolean enabled) {
    this.mailSender = mailSender;
    this.provisioningClient = provisioningClient;
    this.fromEmail = fromEmail != null ? fromEmail : "no-reply@talent-hiring.local";
    this.hrAdminEmail = hrAdminEmail != null ? hrAdminEmail : "hradmin@gmail.com";
    this.enabled = enabled;
  }

  @Override
  public void sendLogisticsSubmittedEmails(Application application, LogisticsSubmitRequest request) {
    if (!enabled) {
      log.info("Logistics email dispatch is disabled by configuration");
      return;
    }

    if (mailSender == null) {
      log.warn("JavaMailSender is not configured; skipping logistics email dispatch for application {}",
          application.getId());
      return;
    }

    String candidateName = application.getCandidateName() != null && !application.getCandidateName().isBlank()
        ? application.getCandidateName().trim()
        : "Candidate";
    String candidateEmail = null;

    // Try to fetch candidate email from candidate-service
    if (provisioningClient != null && application.getCandidateId() != null) {
      try {
        var contactOpt = provisioningClient.findContact(
            UUID.randomUUID(),
            application.getTenantId() != null ? application.getTenantId() : "default",
            application.getCandidateId());
        if (contactOpt.isPresent()) {
          candidateEmail = contactOpt.get().email();
          if (contactOpt.get().name() != null && !contactOpt.get().name().isBlank()) {
            candidateName = contactOpt.get().name().trim();
          }
        }
      } catch (Exception ex) {
        log.warn("Could not lookup candidate contact for application {}: {}", application.getId(), ex.getMessage());
      }
    }

    String jobTitle = application.getJobTitle() != null && !application.getJobTitle().isBlank()
        ? application.getJobTitle().trim()
        : "Job Role";
    String submittedAtStr = OffsetDateTime.now(PROJECT_ZONE).format(DATE_TIME_FMT) + " IST";

    // 1. Dispatch candidate confirmation email (if email is known)
    if (candidateEmail != null && !candidateEmail.isBlank() && candidateEmail.contains("@")) {
      sendCandidateConfirmation(candidateEmail.trim(), candidateName, jobTitle, submittedAtStr, request);
    } else {
      log.info("Candidate email unknown for application {}; skipping candidate receipt email", application.getId());
    }

    // 2. Dispatch HR Admin notification email
    if (hrAdminEmail != null && !hrAdminEmail.isBlank()) {
      sendHrAdminNotification(hrAdminEmail.trim(), candidateName, candidateEmail, jobTitle, submittedAtStr, application,
          request);
    }
  }

  private void sendCandidateConfirmation(
      String candidateEmail,
      String candidateName,
      String jobTitle,
      String submittedAtStr,
      LogisticsSubmitRequest request) {
    String subject = "Onboarding & Logistics Details Confirmed — " + jobTitle + " - Han Digital";
    try {
      MimeMessage message = mailSender.createMimeMessage();
      MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

      helper.setFrom(fromEmail, "Talent Hiring");
      helper.setTo(candidateEmail);
      helper.setSubject(subject);

      String engagement = formatEngagement(request.getEngagementType());
      String workMode = formatWorkMode(request.getWorkMode());
      String availability = request.getAvailabilityHoursPerWeek() != null
          ? request.getAvailabilityHoursPerWeek() + " hrs/week"
          : "Standard";
      String hasLaptop = Boolean.TRUE.equals(request.getHasLaptop()) ? "Yes (Personal device confirmed)"
          : "Company laptop required";

      String plainText = String.format(
          """
              Hello %s,

              Thank you for submitting your onboarding and logistics details for %s.

              Submission Summary:
              • Submission Time: %s
              • Engagement Type: %s
              • Work Mode: %s
              • Weekly Availability: %s
              • Equipment: %s

              Next Steps:
              Our Talent Onboarding and HR team is reviewing your profile and hardware readiness. We will reach out shortly with your joining kit, NDA documentation, and orientation schedule.

              If you have questions, reply directly to this email.

              Best regards,
              Talent Onboarding Team
              Han Digital
              """,
          candidateName, jobTitle, submittedAtStr, engagement, workMode, availability, hasLaptop);

      String html = String.format(
          """
              <!DOCTYPE html>
              <html>
              <head>
                <meta charset="utf-8">
                <style>
                  body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif; line-height: 1.6; color: #1e293b; background: #f8fafc; margin: 0; padding: 20px; }
                  .card { max-width: 580px; margin: 0 auto; background: #ffffff; border-radius: 12px; border: 1px solid #e2e8f0; overflow: hidden; box-shadow: 0 4px 6px -1px rgba(0,0,0,0.05); }
                  .header { background: linear-gradient(135deg, #059669 0%%, #0d9488 100%%); color: #ffffff; padding: 24px; text-align: left; }
                  .header h2 { margin: 0; font-size: 20px; font-weight: 700; }
                  .header p { margin: 4px 0 0; font-size: 13px; opacity: 0.9; }
                  .content { padding: 24px; }
                  .info-table { width: 100%%; border-collapse: collapse; margin: 16px 0; background: #f1f5f9; border-radius: 8px; overflow: hidden; }
                  .info-table td { padding: 10px 14px; font-size: 13px; border-bottom: 1px solid #e2e8f0; }
                  .info-table td.label { font-weight: 600; color: #64748b; width: 40%%; }
                  .info-table td.value { font-weight: 500; color: #0f172a; }
                  .footer { padding: 16px 24px; background: #f8fafc; font-size: 12px; color: #64748b; border-top: 1px solid #e2e8f0; text-align: center; }
                </style>
              </head>
              <body>
                <div class="card">
                  <div class="header">
                    <h2>Onboarding Details Confirmed</h2>
                    <p>%s · Han Digital</p>
                  </div>
                  <div class="content">
                    <p>Hello <strong>%s</strong>,</p>
                    <p>Thank you for submitting your joining and onboarding logistics details. We have received your setup information successfully.</p>

                    <table class="info-table">
                      <tr><td class="label">Job Position</td><td class="value">%s</td></tr>
                      <tr><td class="label">Engagement Type</td><td class="value">%s</td></tr>
                      <tr><td class="label">Work Mode</td><td class="value">%s</td></tr>
                      <tr><td class="label">Availability</td><td class="value">%s</td></tr>
                      <tr><td class="label">Device / Laptop</td><td class="value">%s</td></tr>
                      <tr><td class="label">Submitted At</td><td class="value">%s</td></tr>
                    </table>

                    <p style="font-size: 13px; color: #475569;"><strong>What happens next?</strong><br>
                    Our HR Onboarding specialist is reviewing your paperwork and equipment readiness. You will receive your pre-joining orientation guide and agreement sign-off link shortly.</p>
                  </div>
                  <div class="footer">
                    &copy; Han Digital Talent Hiring Portal &middot; Automatic Notification
                  </div>
                </div>
              </body>
              </html>
              """,
          jobTitle, candidateName, jobTitle, engagement, workMode, availability, hasLaptop, submittedAtStr);

      helper.setText(plainText, html);
      mailSender.send(message);
      log.info("Sent onboarding confirmation email to candidate {} for job {}", candidateEmail, jobTitle);
    } catch (Exception e) {
      log.error("Failed to send onboarding confirmation email to candidate {}: {}", candidateEmail, e.getMessage(), e);
    }
  }

  private void sendHrAdminNotification(
      String hrAdminEmail,
      String candidateName,
      String candidateEmail,
      String jobTitle,
      String submittedAtStr,
      Application application,
      LogisticsSubmitRequest request) {
    String subject = "Candidate Submitted Onboarding Logistics: " + candidateName + " — " + jobTitle;
    try {
      MimeMessage message = mailSender.createMimeMessage();
      MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

      helper.setFrom(fromEmail, "Talent Hiring ATS");
      helper.setTo(hrAdminEmail);
      helper.setSubject(subject);

      String engagement = formatEngagement(request.getEngagementType());
      String workMode = formatWorkMode(request.getWorkMode());
      String availability = request.getAvailabilityHoursPerWeek() != null
          ? request.getAvailabilityHoursPerWeek() + " hrs/week"
          : "Standard";
      String hasLaptop = Boolean.TRUE.equals(request.getHasLaptop()) ? "Yes (Personal device)"
          : "No (Needs provisioning)";
      String notes = request.getNotes() != null && !request.getNotes().isBlank() ? request.getNotes().trim()
          : "None provided";
      String wifi = request.getWifiBandwidthMbps() != null ? request.getWifiBandwidthMbps() + " Mbps" : "N/A";

      String plainText = String.format("""
          Hello HR Team,

          Candidate %s has submitted their onboarding logistics details for %s.

          Submission Details:
          • Candidate: %s (%s)
          • Job Title: %s
          • Engagement: %s
          • Work Mode: %s
          • Weekly Availability: %s
          • Hardware Setup: %s
          • WiFi Bandwidth: %s
          • Additional Notes: %s
          • Submitted At: %s

          Please open the ATS portal to review the candidate profile and proceed with official joining kit delivery.

          Han Digital ATS
          """, candidateName, jobTitle, candidateName, candidateEmail != null ? candidateEmail : "Email on profile",
          jobTitle, engagement, workMode, availability, hasLaptop, wifi, notes, submittedAtStr);

      String html = String.format(
          """
              <!DOCTYPE html>
              <html>
              <head>
                <meta charset="utf-8">
                <style>
                  body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif; line-height: 1.6; color: #1e293b; background: #f8fafc; margin: 0; padding: 20px; }
                  .card { max-width: 580px; margin: 0 auto; background: #ffffff; border-radius: 12px; border: 1px solid #e2e8f0; overflow: hidden; box-shadow: 0 4px 6px -1px rgba(0,0,0,0.05); }
                  .header { background: linear-gradient(135deg, #4338ca 0%%, #6366f1 100%%); color: #ffffff; padding: 24px; text-align: left; }
                  .header h2 { margin: 0; font-size: 20px; font-weight: 700; }
                  .header p { margin: 4px 0 0; font-size: 13px; opacity: 0.9; }
                  .content { padding: 24px; }
                  .info-table { width: 100%%; border-collapse: collapse; margin: 16px 0; background: #f8fafc; border-radius: 8px; overflow: hidden; border: 1px solid #e2e8f0; }
                  .info-table td { padding: 10px 14px; font-size: 13px; border-bottom: 1px solid #e2e8f0; }
                  .info-table td.label { font-weight: 600; color: #64748b; width: 40%%; }
                  .info-table td.value { font-weight: 500; color: #0f172a; }
                  .notes-box { background: #fefce8; border: 1px solid #fef08a; padding: 12px; border-radius: 8px; font-size: 12px; color: #854d0e; margin-top: 14px; }
                  .footer { padding: 16px 24px; background: #f8fafc; font-size: 12px; color: #64748b; border-top: 1px solid #e2e8f0; text-align: center; }
                </style>
              </head>
              <body>
                <div class="card">
                  <div class="header">
                    <h2>Onboarding Logistics Received</h2>
                    <p>Candidate: %s &middot; %s</p>
                  </div>
                  <div class="content">
                    <p>Hello HR Operations Team,</p>
                    <p><strong>%s</strong> has completed their Stage 6 Onboarding / Logistics details submission.</p>

                    <table class="info-table">
                      <tr><td class="label">Candidate Name</td><td class="value">%s</td></tr>
                      <tr><td class="label">Candidate Email</td><td class="value">%s</td></tr>
                      <tr><td class="label">Role</td><td class="value">%s</td></tr>
                      <tr><td class="label">Engagement Type</td><td class="value">%s</td></tr>
                      <tr><td class="label">Work Mode</td><td class="value">%s</td></tr>
                      <tr><td class="label">Weekly Availability</td><td class="value">%s</td></tr>
                      <tr><td class="label">Hardware Setup</td><td class="value">%s</td></tr>
                      <tr><td class="label">WiFi Bandwidth</td><td class="value">%s</td></tr>
                      <tr><td class="label">Submitted At</td><td class="value">%s</td></tr>
                    </table>

                    <div class="notes-box">
                      <strong>Candidate Notes / Preferences:</strong><br>%s
                    </div>

                    <p style="margin-top: 20px; font-size: 13px; color: #475569;">
                      Please review these details in the ATS Portal to confirm IT provisioning and issue the pre-boarding welcome package.
                    </p>
                  </div>
                  <div class="footer">
                    &copy; Han Digital Talent Hiring Portal &middot; HR Admin Alert
                  </div>
                </div>
              </body>
              </html>
              """,
          candidateName, jobTitle, candidateName, candidateName,
          candidateEmail != null ? candidateEmail : "On candidate profile",
          jobTitle, engagement, workMode, availability, hasLaptop, wifi, submittedAtStr, notes);

      helper.setText(plainText, html);
      mailSender.send(message);
      log.info("Sent onboarding HR alert email to {} for candidate {}", hrAdminEmail, candidateName);
    } catch (Exception e) {
      log.error("Failed to send onboarding HR alert email to {}: {}", hrAdminEmail, e.getMessage(), e);
    }
  }

  private static String formatEngagement(String eng) {
    if (eng == null)
      return "Standard";
    if ("full_time".equalsIgnoreCase(eng))
      return "Full-time Employment";
    if ("freelance".equalsIgnoreCase(eng))
      return "Freelance / Consulting";
    return eng;
  }

  private static String formatWorkMode(String mode) {
    if (mode == null)
      return "Standard";
    if ("wfh".equalsIgnoreCase(mode))
      return "Work from home (Remote)";
    if ("hybrid".equalsIgnoreCase(mode))
      return "Hybrid";
    if ("office".equalsIgnoreCase(mode))
      return "On-site / Office";
    return mode;
  }
}
