package com.main.LinkSphere_Backend.scheduler;

import com.main.LinkSphere_Backend.repo.BlacklistedTokenRepository;
import com.main.LinkSphere_Backend.repo.RefreshTokenRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public class RefreshTokenCleanupScheduler {

    private final RefreshTokenRepository refreshTokenRepository;

    private final BlacklistedTokenRepository blacklistedTokenRepository;

    public RefreshTokenCleanupScheduler(RefreshTokenRepository refreshTokenRepository,
                                        BlacklistedTokenRepository blacklistedTokenRepository) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.blacklistedTokenRepository = blacklistedTokenRepository;
    }

    // one minute after startup, then every 6 hours
    @Scheduled(initialDelay = 60_000, fixedDelay = 6 * 60 * 60 * 1000)
    public void removeExpiredTokens() {
        LocalDateTime now = LocalDateTime.now();
        int removed = refreshTokenRepository.deleteExpired(now);
        int unlisted = blacklistedTokenRepository.deleteExpired(now);
        if (removed > 0 || unlisted > 0) {
            System.out.println("Removed " + removed + " expired refresh token(s) and "
                    + unlisted + " old blacklist entry(ies)");
        }
    }
}