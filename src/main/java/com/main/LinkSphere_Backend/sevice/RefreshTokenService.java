package com.main.LinkSphere_Backend.sevice;

import com.main.LinkSphere_Backend.exception.TokenRefreshException;
import com.main.LinkSphere_Backend.models.RefreshToken;
import com.main.LinkSphere_Backend.models.User;
import com.main.LinkSphere_Backend.repo.RefreshTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
public class RefreshTokenService {

    @Value("${jwt.refresh.expiration}")
    private long refreshTokenDurationMs;

    private final RefreshTokenRepository refreshTokenRepository;

    private final TokenBlacklistService tokenBlacklistService;

    public RefreshTokenService(RefreshTokenRepository refreshTokenRepository,
                               TokenBlacklistService tokenBlacklistService) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.tokenBlacklistService = tokenBlacklistService;
    }

    public RefreshToken createRefreshToken(User user) {
        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUser(user);
        refreshToken.setExpiryDate(LocalDateTime.now().plus(Duration.ofMillis(refreshTokenDurationMs)));
        refreshToken.setToken(UUID.randomUUID().toString());
        return refreshTokenRepository.save(refreshToken);
    }

    public Optional<RefreshToken> findByToken(String token) {
        if (tokenBlacklistService.isBlacklisted(token)) {
            throw new TokenRefreshException("This session was logged out. Please sign in again.");
        }
        return refreshTokenRepository.findByToken(token);
    }

    public RefreshToken verifyExpiration(RefreshToken token) {
        if (token.getExpiryDate().isBefore(LocalDateTime.now())) {
            refreshTokenRepository.delete(token);
            throw new TokenRefreshException("Please sign in again.");
        }
        return token;
    }

    public void updateAccessToken(RefreshToken refreshToken, String newAccessToken) {
        refreshToken.setCurrentAccessToken(newAccessToken);
        refreshTokenRepository.save(refreshToken);
    }

    public boolean isCurrentAccessToken(String username, String accessToken) {
        return refreshTokenRepository.existsByUserUsernameAndCurrentAccessToken(username, accessToken);
    }

    @Transactional
    public void deleteAllForUser(User user) {
        refreshTokenRepository.deleteByUser(user);
    }

    // Only real tokens are blacklisted, so this public endpoint can't be used to flood the table
    @Transactional
    public void logout(String token) {
        refreshTokenRepository.findByToken(token).ifPresent(refreshToken -> {
            tokenBlacklistService.blacklist(token, refreshToken.getUser().getUsername());
            refreshTokenRepository.delete(refreshToken);
        });
    }
}