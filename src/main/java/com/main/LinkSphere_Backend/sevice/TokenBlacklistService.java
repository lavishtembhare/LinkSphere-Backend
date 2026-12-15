package com.main.LinkSphere_Backend.sevice;

import com.main.LinkSphere_Backend.models.BlacklistedToken;
import com.main.LinkSphere_Backend.repo.BlacklistedTokenRepository;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;

@Service
public class TokenBlacklistService {

    private static final int RETENTION_DAYS = 30;

    private final BlacklistedTokenRepository blacklistedTokenRepository;

    public TokenBlacklistService(BlacklistedTokenRepository blacklistedTokenRepository) {
        this.blacklistedTokenRepository = blacklistedTokenRepository;
    }

    public void blacklist(String token, String username) {
        String hash = sha256(token);
        if (blacklistedTokenRepository.existsByTokenHash(hash)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        BlacklistedToken entry = new BlacklistedToken();
        entry.setTokenHash(hash);
        entry.setUsername(username);
        entry.setBlacklistedAt(now);
        entry.setExpiryDate(now.plusDays(RETENTION_DAYS));
        blacklistedTokenRepository.save(entry);
    }

    public boolean isBlacklisted(String token) {
        return blacklistedTokenRepository.existsByTokenHash(sha256(token));
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}