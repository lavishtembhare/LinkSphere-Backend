package com.main.LinkSphere_Backend.sevice;

import com.main.LinkSphere_Backend.exception.OtpException;
import com.main.LinkSphere_Backend.models.OtpPurpose;
import com.main.LinkSphere_Backend.models.OtpVerification;
import com.main.LinkSphere_Backend.models.User;
import com.main.LinkSphere_Backend.repo.OtpVerificationRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class OtpService {

    private static final int OTP_VALIDITY_MINUTES = 10;
    private static final int RESET_TOKEN_VALIDITY_MINUTES = 15;
    private static final int RESEND_COOLDOWN_SECONDS = 60;
    private static final int MAX_ATTEMPTS = 5;

    private final SecureRandom random = new SecureRandom();

    private final OtpVerificationRepository otpVerificationRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;

    public OtpService(OtpVerificationRepository otpVerificationRepository, PasswordEncoder passwordEncoder, EmailService emailService) {
        this.otpVerificationRepository = otpVerificationRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
    }

    public void generateAndSendOtp(User user, String targetEmail, OtpPurpose purpose, String purposeDescription) {
        otpVerificationRepository.findTopByUserAndPurposeOrderByIdDesc(user, purpose)
                .ifPresent(latest -> {
                    if (!latest.isVerified()
                            && latest.getCreatedAt() != null
                            && latest.getCreatedAt().isAfter(LocalDateTime.now().minusSeconds(RESEND_COOLDOWN_SECONDS))) {
                        throw new OtpException("Please wait 60 seconds before requesting another code.");
                    }
                });

        String otp = String.format("%06d", random.nextInt(1_000_000));

        OtpVerification record = new OtpVerification();
        record.setUser(user);
        record.setTargetEmail(targetEmail);
        record.setOtpHash(passwordEncoder.encode(otp));
        record.setPurpose(purpose);
        record.setExpiryDate(LocalDateTime.now().plusMinutes(OTP_VALIDITY_MINUTES));
        record.setVerified(false);
        record.setAttempts(0);
        record.setCreatedAt(LocalDateTime.now());
        otpVerificationRepository.save(record);

        emailService.sendOtpEmail(targetEmail, otp, purposeDescription);
    }

    public boolean hasLiveCode(User user, OtpPurpose purpose) {
        return otpVerificationRepository.findTopByUserAndPurposeOrderByIdDesc(user, purpose)
                .map(r -> !r.isVerified() && r.getExpiryDate().isAfter(LocalDateTime.now()))
                .orElse(false);
    }

    public OtpVerification verifyOtp(User user, OtpPurpose purpose, String submittedOtp) {
        OtpVerification record = otpVerificationRepository
                .findTopByUserAndPurposeOrderByIdDesc(user, purpose)
                .orElseThrow(() -> new OtpException("No verification code was requested. Please request a new one."));

        if (record.isVerified()) {
            throw new OtpException("This code has already been used.");
        }
        if (record.getExpiryDate().isBefore(LocalDateTime.now())) {
            throw new OtpException("This code has expired. Please request a new one.");
        }
        if (record.getAttempts() >= MAX_ATTEMPTS) {
            throw new OtpException("Too many failed attempts. Please request a new code.");
        }
        if (submittedOtp == null || !passwordEncoder.matches(submittedOtp.trim(), record.getOtpHash())) {
            record.setAttempts(record.getAttempts() + 1);
            otpVerificationRepository.save(record);
            int remaining = MAX_ATTEMPTS - record.getAttempts();
            if (remaining <= 0) {
                throw new OtpException("Too many failed attempts. Please request a new code.");
            }
            throw new OtpException("Incorrect verification code. " + remaining + " attempt(s) remaining.");
        }

        record.setVerified(true);
        if (purpose == OtpPurpose.PASSWORD_RESET) {
            record.setResetToken(UUID.randomUUID().toString());
            record.setExpiryDate(LocalDateTime.now().plusMinutes(RESET_TOKEN_VALIDITY_MINUTES));
        }
        return otpVerificationRepository.save(record);
    }
}