package com.handigital.talenthiring.authservice.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * SMTP-backed email delivery, gated by {@code auth.mail.suppress-send} (default
 * {@code true}, matching Python's {@code mail_suppress_send} default) so tests
 * and local dev never actually dispatch mail — they log the content instead.
 */
@Service
public class EmailServiceImpl implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailServiceImpl.class);

    private final JavaMailSender mailSender;
    private final boolean suppressSend;
    private final String senderEmail;

    public EmailServiceImpl(JavaMailSender mailSender,
                             @Value("${auth.mail.suppress-send:true}") boolean suppressSend,
                             @Value("${auth.mail.sender:no-reply@handigital.com}") String senderEmail) {
        this.mailSender = mailSender;
        this.suppressSend = suppressSend;
        this.senderEmail = senderEmail;
    }

    @Override
    public void sendAccountVerification(String toEmail, String name, String username, String temporaryPassword,
                                         String verificationLink) {
        String body = "Hello " + name + ",\n\n"
                + "An account has been created for you.\n"
                + "Username: " + username + "\n"
                + "Temporary password: " + temporaryPassword + "\n\n"
                + "Verify your account: " + verificationLink;
        send(toEmail, "Account Verification", body);
    }

    @Override
    public void sendOtp(String toEmail, String name, String otp) {
        String body = "Hello " + name + ",\n\nYour one-time password is: " + otp
                + "\n\nIt expires in 10 minutes and can be used up to 3 times.";
        send(toEmail, "New OTP Generated", body);
    }

    @Override
    public void sendPasswordChanged(String toEmail, String name, String username) {
        String body = "Hello " + name + ",\n\nThe password for account " + username
                + " was just changed. If this wasn't you, contact your administrator immediately.";
        send(toEmail, "Password Changed", body);
    }

    private void send(String toEmail, String subject, String body) {
        if (suppressSend) {
            log.info("Email suppressed (auth.mail.suppress-send=true) to={} subject={}", toEmail, subject);
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(senderEmail);
        message.setTo(toEmail);
        message.setSubject(subject);
        message.setText(body);
        mailSender.send(message);
    }
}
