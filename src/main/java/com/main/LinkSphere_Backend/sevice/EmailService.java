package com.main.LinkSphere_Backend.sevice;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username}")
    private String fromAddress;

    public EmailService(JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    @Async
    public void sendOtpEmail(String toEmail, String otp, String purposeDescription) {
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(toEmail);
            message.setSubject("LinkSphere verification code");
            message.setText("Your verification code for " + purposeDescription + " is: " + otp
                    + "\n\nThis code expires in 10 minutes. If you didn't request this, you can safely ignore this email.");
            mailSender.send(message);
        } catch (MailException e) {
            log.error("Failed to send {} OTP email to {}: {}", purposeDescription, toEmail, e.getMessage());
        }
    }
}