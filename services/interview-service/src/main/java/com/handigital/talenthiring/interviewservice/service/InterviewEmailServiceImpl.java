package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class InterviewEmailServiceImpl implements InterviewEmailService {

    private static final Logger log = LoggerFactory.getLogger(InterviewEmailServiceImpl.class);

    private static final ZoneId PROJECT_ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd-MM-yyyy (EEEE)");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private final JavaMailSender mailSender;
    private final String fromEmail;
    private final boolean enabled;

    public InterviewEmailServiceImpl(
            @Autowired(required = false) JavaMailSender mailSender,
            @Value("${interview.mail.from:no-reply@talent-hiring.local}") String fromEmail,
            @Value("${interview.mail.enabled:true}") boolean enabled
    ) {
        this.mailSender = mailSender;
        this.fromEmail = fromEmail;
        this.enabled = enabled;
    }

    @Override
    public void sendInterviewScheduledEmail(
            Interview interview,
            String candidateEmail,
            String candidateName,
            String jobTitle,
            Collection<String> ccEmails
    ) {
        if (!enabled) {
            log.info("Interview mail dispatch is disabled by configuration");
            return;
        }

        if (mailSender == null) {
            log.warn("JavaMailSender is not configured; skipping email dispatch for interview {}", interview.getId());
            return;
        }

        if (candidateEmail == null || candidateEmail.isBlank()) {
            log.warn("No candidate email available for interview {}; skipping email dispatch", interview.getId());
            return;
        }

        String targetCandidateEmail = candidateEmail.trim();
        String cName = (candidateName != null && !candidateName.isBlank()) ? candidateName.trim() : "Candidate";
        String position = (jobTitle != null && !jobTitle.isBlank()) ? jobTitle.trim() : interview.getSubject();

        // Format dates & times in Asia/Kolkata
        String dateStr = interview.getScheduledAt().atZoneSameInstant(PROJECT_ZONE).format(DATE_FMT);
        String startTimeStr = interview.getScheduledAt().atZoneSameInstant(PROJECT_ZONE).format(TIME_FMT);
        String endTimeStr = interview.getEndAt().atZoneSameInstant(PROJECT_ZONE).format(TIME_FMT);
        String timeStr = startTimeStr + " – " + endTimeStr + " IST";

        // Filter and sanitize CC emails (exclude candidate email, deduplicate)
        Set<String> cleanCc = new LinkedHashSet<>();
        if (ccEmails != null) {
            for (String email : ccEmails) {
                if (email != null && !email.isBlank()) {
                    String trimmed = email.trim().toLowerCase(Locale.ROOT);
                    if (!trimmed.equalsIgnoreCase(targetCandidateEmail) && trimmed.contains("@")) {
                        cleanCc.add(trimmed);
                    }
                }
            }
        }

        String subject = "Interview Scheduled: " + interview.getRound() + " — " + position;

        String plainText = buildPlainText(interview, cName, position, dateStr, timeStr, cleanCc);
        String htmlContent = buildHtml(interview, cName, position, dateStr, timeStr, cleanCc);

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromEmail, "Talent Hiring");
            helper.setTo(targetCandidateEmail);

            if (!cleanCc.isEmpty()) {
                helper.setCc(cleanCc.toArray(new String[0]));
            }

            helper.setSubject(subject);
            helper.setText(plainText, htmlContent);

            mailSender.send(message);

            log.info("Interview invitation email sent successfully: interviewId={} to={} cc={}",
                    interview.getId(), targetCandidateEmail, cleanCc);
        } catch (Exception ex) {
            log.error("Failed to send interview invitation email for interview {}: {}",
                    interview.getId(), ex.getMessage(), ex);
        }
    }

    @Override
    public void sendInterviewRescheduledEmail(
            Interview interview,
            String candidateEmail,
            String candidateName,
            String jobTitle,
            Collection<String> ccEmails,
            String reason
    ) {
        if (!enabled) {
            log.info("Interview mail dispatch is disabled by configuration");
            return;
        }

        if (mailSender == null) {
            log.warn("JavaMailSender is not configured; skipping email dispatch for rescheduled interview {}", interview.getId());
            return;
        }

        if (candidateEmail == null || candidateEmail.isBlank()) {
            log.warn("No candidate email available for interview {}; skipping email dispatch", interview.getId());
            return;
        }

        String targetCandidateEmail = candidateEmail.trim();
        String cName = (candidateName != null && !candidateName.isBlank()) ? candidateName.trim() : "Candidate";
        String position = (jobTitle != null && !jobTitle.isBlank()) ? jobTitle.trim() : interview.getSubject();

        // Format dates & times in Asia/Kolkata
        String dateStr = interview.getScheduledAt().atZoneSameInstant(PROJECT_ZONE).format(DATE_FMT);
        String startTimeStr = interview.getScheduledAt().atZoneSameInstant(PROJECT_ZONE).format(TIME_FMT);
        String endTimeStr = interview.getEndAt().atZoneSameInstant(PROJECT_ZONE).format(TIME_FMT);
        String timeStr = startTimeStr + " – " + endTimeStr + " IST";

        // Filter and sanitize CC emails
        Set<String> cleanCc = new LinkedHashSet<>();
        if (ccEmails != null) {
            for (String email : ccEmails) {
                if (email != null && !email.isBlank()) {
                    String trimmed = email.trim().toLowerCase(Locale.ROOT);
                    if (!trimmed.equalsIgnoreCase(targetCandidateEmail) && trimmed.contains("@")) {
                        cleanCc.add(trimmed);
                    }
                }
            }
        }

        String subject = "Interview Rescheduled: " + interview.getRound() + " — " + position;

        StringBuilder plain = new StringBuilder();
        plain.append("Hello ").append(cName).append(",\n\n");
        plain.append("Your interview has been rescheduled. Below are your updated details:\n\n");
        plain.append("• Position / Subject: ").append(position).append("\n");
        plain.append("• Interview Round: ").append(interview.getRound()).append("\n");
        plain.append("• New Date: ").append(dateStr).append("\n");
        plain.append("• New Time: ").append(timeStr).append("\n");
        if (interview.getMode() == InterviewMode.ONLINE) {
            plain.append("• Mode: Online Video\n");
            if (interview.getJoinUrl() != null) {
                plain.append("• Meeting Link: ").append(interview.getJoinUrl()).append("\n");
            }
        } else {
            plain.append("• Mode: In-Person / On-Site\n");
            if (interview.getLocation() != null) {
                plain.append("• Venue / Location: ").append(interview.getLocation()).append("\n");
            }
        }
        if (reason != null && !reason.isBlank()) {
            plain.append("• Reason: ").append(reason.trim()).append("\n");
        }
        if (interview.getInstructions() != null && !interview.getInstructions().isBlank()) {
            plain.append("\nInstructions:\n").append(interview.getInstructions().trim()).append("\n");
        }
        plain.append("\nBest regards,\nTalent Acquisition Team\n");

        String htmlContent = buildHtml(interview, cName, position, dateStr, timeStr, cleanCc);

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromEmail, "Talent Hiring");
            helper.setTo(targetCandidateEmail);

            if (!cleanCc.isEmpty()) {
                helper.setCc(cleanCc.toArray(new String[0]));
            }

            helper.setSubject(subject);
            helper.setText(plain.toString(), htmlContent);

            mailSender.send(message);

            log.info("Interview reschedule notification sent successfully: interviewId={} to={} cc={}",
                    interview.getId(), targetCandidateEmail, cleanCc);
        } catch (Exception ex) {
            log.error("Failed to send interview reschedule email for interview {}: {}",
                    interview.getId(), ex.getMessage(), ex);
        }
    }

    @Override
    public void sendInterviewCancelledEmail(
            Interview interview,
            String candidateEmail,
            String candidateName,
            String jobTitle,
            Collection<String> ccEmails,
            String reason
    ) {
        if (!enabled) {
            log.info("Interview mail dispatch is disabled by configuration");
            return;
        }

        if (mailSender == null) {
            log.warn("JavaMailSender is not configured; skipping email dispatch for cancelled interview {}", interview.getId());
            return;
        }

        if (candidateEmail == null || candidateEmail.isBlank()) {
            log.warn("No candidate email available for interview {}; skipping email dispatch", interview.getId());
            return;
        }

        String targetCandidateEmail = candidateEmail.trim();
        String cName = (candidateName != null && !candidateName.isBlank()) ? candidateName.trim() : "Candidate";
        String position = (jobTitle != null && !jobTitle.isBlank()) ? jobTitle.trim() : interview.getSubject();

        // Format dates & times in Asia/Kolkata
        String dateStr = interview.getScheduledAt().atZoneSameInstant(PROJECT_ZONE).format(DATE_FMT);
        String startTimeStr = interview.getScheduledAt().atZoneSameInstant(PROJECT_ZONE).format(TIME_FMT);
        String endTimeStr = interview.getEndAt().atZoneSameInstant(PROJECT_ZONE).format(TIME_FMT);
        String timeStr = startTimeStr + " – " + endTimeStr + " IST";

        // Filter and sanitize CC emails
        Set<String> cleanCc = new LinkedHashSet<>();
        if (ccEmails != null) {
            for (String email : ccEmails) {
                if (email != null && !email.isBlank()) {
                    String trimmed = email.trim().toLowerCase(Locale.ROOT);
                    if (!trimmed.equalsIgnoreCase(targetCandidateEmail) && trimmed.contains("@")) {
                        cleanCc.add(trimmed);
                    }
                }
            }
        }

        String subject = "Interview Cancelled: " + interview.getRound() + " — " + position;

        StringBuilder plain = new StringBuilder();
        plain.append("Hello ").append(cName).append(",\n\n");
        plain.append("Your scheduled interview session has been cancelled. Below are the details:\n\n");
        plain.append("• Position / Subject: ").append(position).append("\n");
        plain.append("• Interview Round: ").append(interview.getRound()).append("\n");
        plain.append("• Scheduled Date: ").append(dateStr).append("\n");
        plain.append("• Scheduled Time: ").append(timeStr).append("\n");
        if (reason != null && !reason.isBlank()) {
            plain.append("• Reason for Cancellation: ").append(reason.trim()).append("\n");
        }
        plain.append("\nIf you have any questions or wish to reschedule, please reach out directly to your recruiter or the hiring team.\n\n");
        plain.append("Best regards,\nTalent Acquisition Team\n");

        String htmlContent = buildCancelledHtml(interview, cName, position, dateStr, timeStr, cleanCc, reason);

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromEmail, "Talent Hiring");
            helper.setTo(targetCandidateEmail);

            if (!cleanCc.isEmpty()) {
                helper.setCc(cleanCc.toArray(new String[0]));
            }

            helper.setSubject(subject);
            helper.setText(plain.toString(), htmlContent);

            mailSender.send(message);

            log.info("Interview cancellation notification sent successfully: interviewId={} to={} cc={}",
                    interview.getId(), targetCandidateEmail, cleanCc);
        } catch (Exception ex) {
            log.error("Failed to send interview cancellation email for interview {}: {}",
                    interview.getId(), ex.getMessage(), ex);
        }
    }

    private String buildPlainText(
            Interview interview,
            String candidateName,
            String jobTitle,
            String dateStr,
            String timeStr,
            Set<String> ccEmails
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("Hello ").append(candidateName).append(",\n\n");
        sb.append("Your interview has been scheduled. Below are the details:\n\n");
        sb.append("• Position / Subject: ").append(jobTitle).append("\n");
        sb.append("• Interview Round: ").append(interview.getRound()).append("\n");
        sb.append("• Date: ").append(dateStr).append("\n");
        sb.append("• Time: ").append(timeStr).append("\n");
        sb.append("• Mode: ").append(interview.getMode() == InterviewMode.ONLINE ? "Online Video Call" : "In-Person").append("\n");

        if (interview.getMode() == InterviewMode.ONLINE && interview.getJoinUrl() != null) {
            sb.append("• Meeting Link: ").append(interview.getJoinUrl()).append("\n");
        } else if (interview.getMode() == InterviewMode.OFFLINE && interview.getLocation() != null) {
            sb.append("• Location / Venue: ").append(interview.getLocation()).append("\n");
        }

        if (!ccEmails.isEmpty()) {
            sb.append("• Attendees / Panel: ").append(String.join(", ", ccEmails)).append("\n");
        }

        if (interview.getInstructions() != null && !interview.getInstructions().isBlank()) {
            sb.append("\nInstructions:\n").append(interview.getInstructions().trim()).append("\n");
        }

        sb.append("\nPlease make sure to join on time. If you have any questions or need to reschedule, please reach out to your recruiter.\n\n");
        sb.append("Best regards,\nTalent Hiring Team");
        return sb.toString();
    }

    private String buildHtml(
            Interview interview,
            String candidateName,
            String jobTitle,
            String dateStr,
            String timeStr,
            Set<String> ccEmails
    ) {
        String position = (jobTitle != null && !jobTitle.isBlank()) ? jobTitle : "Open Position";
        boolean isOnline = interview.getMode() == InterviewMode.ONLINE;
        String modeLabel = isOnline ? "Online Video Call" : "In-Person";
        String linkOrLocation = isOnline
                ? (interview.getJoinUrl() != null
                ? "<a href=\"" + escapeHtml(interview.getJoinUrl()) + "\" style=\"color: #4f46e5; font-weight: bold; text-decoration: underline;\">" + escapeHtml(interview.getJoinUrl()) + "</a>"
                : "Link will be shared shortly")
                : (interview.getLocation() != null ? escapeHtml(interview.getLocation()) : "To be decided");

        String attendeesHtml = ccEmails.isEmpty()
                ? "Panel / Interview Team"
                : escapeHtml(String.join(", ", ccEmails));

        String instructionsSection = "";
        if (interview.getInstructions() != null && !interview.getInstructions().isBlank()) {
            instructionsSection = """
                <div style="margin-top: 20px; padding: 14px 18px; background-color: #f8fafc; border-left: 4px solid #6366f1; border-radius: 6px;">
                    <div style="font-size: 13px; font-weight: 600; color: #1e293b; margin-bottom: 4px;">Preparation & Instructions:</div>
                    <div style="font-size: 13px; color: #475569; line-height: 1.5;">%s</div>
                </div>
            """.formatted(escapeHtml(interview.getInstructions().trim()));
        }

        String actionButton = "";
        if (isOnline && interview.getJoinUrl() != null) {
            actionButton = """
                <div style="margin-top: 24px; text-align: center;">
                    <a href="%s" style="display: inline-block; background-color: #4f46e5; color: #ffffff; padding: 11px 26px; font-size: 14px; font-weight: 600; text-decoration: none; border-radius: 8px; box-shadow: 0 1px 3px rgba(0,0,0,0.1);">Join Video Call</a>
                </div>
            """.formatted(escapeHtml(interview.getJoinUrl()));
        }

        return """
            <!DOCTYPE html>
            <html>
            <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
            </head>
            <body style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif; background-color: #f1f5f9; margin: 0; padding: 24px; color: #1e293b;">
                <div style="max-width: 600px; margin: 0 auto; background-color: #ffffff; border-radius: 12px; overflow: hidden; border: 1px solid #e2e8f0; box-shadow: 0 4px 6px -1px rgba(0, 0, 0, 0.05);">
                    <!-- Header -->
                    <div style="background: linear-gradient(135deg, #4f46e5, #6366f1); padding: 24px 30px; color: #ffffff;">
                        <h2 style="margin: 0; font-size: 20px; font-weight: 700; letter-spacing: -0.02em;">Interview Scheduled</h2>
                        <div style="font-size: 13px; opacity: 0.9; margin-top: 4px;">%s · %s</div>
                    </div>

                    <!-- Body -->
                    <div style="padding: 28px 30px;">
                        <p style="font-size: 15px; margin-top: 0; line-height: 1.5;">Hello <strong>%s</strong>,</p>
                        <p style="font-size: 14px; color: #475569; margin-bottom: 20px; line-height: 1.5;">Your interview session has been scheduled. Please find the complete details below:</p>

                        <table style="width: 100%%; border-collapse: collapse; font-size: 13px;">
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500; width: 140px;">Position / Role</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 600;">%s</td>
                            </tr>
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">Interview Round</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 600;"><span style="display: inline-block; background-color: #e0e7ff; color: #3730a3; padding: 2px 8px; border-radius: 4px; font-size: 12px;">%s</span></td>
                            </tr>
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">Date</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 600;">%s</td>
                            </tr>
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">Time</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 600;">%s</td>
                            </tr>
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">Interview Mode</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 600;">%s</td>
                            </tr>
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">%s</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 500;">%s</td>
                            </tr>
                            <tr>
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">Panel & Attendees</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 500;">%s</td>
                            </tr>
                        </table>

                        %s
                        %s

                        <hr style="border: 0; border-top: 1px solid #e2e8f0; margin: 28px 0 20px;">
                        <p style="font-size: 12px; color: #94a3b8; line-height: 1.5; margin-bottom: 0;">
                            Please arrive or join 5 minutes early. If you need to reschedule or have any queries, please reply directly or get in touch with your hiring team.<br><br>
                            Warm regards,<br>
                            <strong>Talent Hiring Team</strong>
                        </p>
                    </div>
                </div>
            </body>
            </html>
        """.formatted(
                escapeHtml(interview.getRound()),
                escapeHtml(position),
                escapeHtml(candidateName),
                escapeHtml(position),
                escapeHtml(interview.getRound()),
                escapeHtml(dateStr),
                escapeHtml(timeStr),
                escapeHtml(modeLabel),
                isOnline ? "Meeting Link" : "Venue / Location",
                linkOrLocation,
                attendeesHtml,
                instructionsSection,
                actionButton
        );
    }

    private String buildCancelledHtml(
            Interview interview,
            String candidateName,
            String jobTitle,
            String dateStr,
            String timeStr,
            Set<String> ccEmails,
            String reason
    ) {
        String position = (jobTitle != null && !jobTitle.isBlank()) ? jobTitle : "Open Position";
        String attendeesHtml = ccEmails.isEmpty()
                ? "Panel / Interview Team"
                : escapeHtml(String.join(", ", ccEmails));

        String reasonSection = "";
        if (reason != null && !reason.isBlank()) {
            reasonSection = """
                <div style="margin-top: 20px; padding: 14px 18px; background-color: #fff1f2; border-left: 4px solid #e11d48; border-radius: 6px;">
                    <div style="font-size: 13px; font-weight: 600; color: #9f1239; margin-bottom: 4px;">Reason for Cancellation:</div>
                    <div style="font-size: 13px; color: #881337; line-height: 1.5;">%s</div>
                </div>
            """.formatted(escapeHtml(reason.trim()));
        }

        return """
            <!DOCTYPE html>
            <html>
            <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
            </head>
            <body style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif; background-color: #f1f5f9; margin: 0; padding: 24px; color: #1e293b;">
                <div style="max-width: 600px; margin: 0 auto; background-color: #ffffff; border-radius: 12px; overflow: hidden; border: 1px solid #e2e8f0; box-shadow: 0 4px 6px -1px rgba(0, 0, 0, 0.05);">
                    <!-- Header -->
                    <div style="background: linear-gradient(135deg, #e11d48, #be123c); padding: 24px 30px; color: #ffffff;">
                        <h2 style="margin: 0; font-size: 20px; font-weight: 700; letter-spacing: -0.02em;">Interview Cancelled</h2>
                        <div style="font-size: 13px; opacity: 0.9; margin-top: 4px;">%s · %s</div>
                    </div>

                    <!-- Body -->
                    <div style="padding: 28px 30px;">
                        <p style="font-size: 15px; margin-top: 0; line-height: 1.5;">Hello <strong>%s</strong>,</p>
                        <p style="font-size: 14px; color: #475569; margin-bottom: 20px; line-height: 1.5;">Your scheduled interview round has been cancelled. Below are the details:</p>

                        <table style="width: 100%%; border-collapse: collapse; font-size: 13px;">
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500; width: 140px;">Position / Role</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 600;">%s</td>
                            </tr>
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">Interview Round</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 600;"><span style="display: inline-block; background-color: #ffe4e6; color: #9f1239; padding: 2px 8px; border-radius: 4px; font-size: 12px;">%s</span></td>
                            </tr>
                            <tr style="border-bottom: 1px solid #f1f5f9;">
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">Originally Scheduled</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 600;">%s (%s)</td>
                            </tr>
                            <tr>
                                <td style="padding: 10px 0; color: #64748b; font-weight: 500;">Panel & Attendees</td>
                                <td style="padding: 10px 0; color: #0f172a; font-weight: 500;">%s</td>
                            </tr>
                        </table>

                        %s

                        <hr style="border: 0; border-top: 1px solid #e2e8f0; margin: 28px 0 20px;">
                        <p style="font-size: 12px; color: #94a3b8; line-height: 1.5; margin-bottom: 0;">
                            If you have questions regarding rescheduling or next steps, please feel free to reach out to your recruiter or reply to this email.<br><br>
                            Warm regards,<br>
                            <strong>Talent Hiring Team</strong>
                        </p>
                    </div>
                </div>
            </body>
            </html>
        """.formatted(
                escapeHtml(interview.getRound()),
                escapeHtml(position),
                escapeHtml(candidateName),
                escapeHtml(position),
                escapeHtml(interview.getRound()),
                escapeHtml(dateStr),
                escapeHtml(timeStr),
                attendeesHtml,
                reasonSection
        );
    }

    private static String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
