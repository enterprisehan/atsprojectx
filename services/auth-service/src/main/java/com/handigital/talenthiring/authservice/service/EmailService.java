package com.handigital.talenthiring.authservice.service;

/**
 * Outbound account-lifecycle email. Direct functional equivalent of Python's
 * {@code app/services/email} module (account verification, OTP, password-changed
 * notices) — see {@link EmailServiceImpl} for the suppress/dev-mode behaviour
 * that mirrors Python's {@code mail_suppress_send} default.
 */
public interface EmailService {

    void sendAccountVerification(String toEmail, String name, String username, String temporaryPassword,
                                  String verificationLink);

    void sendOtp(String toEmail, String name, String otp);

    void sendPasswordChanged(String toEmail, String name, String username);
}
