package com.main.LinkSphere_Backend.security;

import com.main.LinkSphere_Backend.models.UrlMapping;
import com.main.LinkSphere_Backend.repo.ClickEventRepository;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class BotDetectionService {

    private static final List<String> BOT_MARKERS = List.of(
            "bot", "crawler", "spider", "curl", "wget", "python-requests", "scrapy", "headlesschrome"
    );
    private static final int RATE_WINDOW_SECONDS = 60;
    private static final int RATE_MAX_CLICKS = 5;
    private static final int BURST_WINDOW_SECONDS = 30;
    private static final int BURST_THRESHOLD = 20;
    private static final long REDIS_BACKOFF_MS = 30_000;

    private static final DefaultRedisScript<Long> INCREMENT_WITH_TTL = new DefaultRedisScript<>(
            "local count = redis.call('INCR', KEYS[1]) " +
                    "if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end " +
                    "return count",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;
    private final ClickEventRepository clickEventRepository;
    private final AtomicLong redisPausedUntil = new AtomicLong(0);

    public BotDetectionService(StringRedisTemplate redisTemplate, ClickEventRepository clickEventRepository) {
        this.redisTemplate = redisTemplate;
        this.clickEventRepository = clickEventRepository;
    }

    public boolean isSuspicious(UrlMapping urlMapping, String ipAddress, String userAgent) {
        if (looksLikeBot(userAgent)) return true;
        return exceedsRateLimit(urlMapping, ipAddress);
    }

    /** DDoS-style flood check: total click volume regardless of source IP. */
    public boolean isUnderBurstAttack(UrlMapping urlMapping) {
        String key = "burst:" + urlMapping.getId();
        Long count = incrementRedisCounter(key, BURST_WINDOW_SECONDS);
        if (count != null) {
            return count >= BURST_THRESHOLD;
        }
        LocalDateTime windowStart = LocalDateTime.now().minusSeconds(BURST_WINDOW_SECONDS);
        return clickEventRepository.countByUrlMappingAndClickDateAfter(urlMapping, windowStart) >= BURST_THRESHOLD;
    }

    private boolean looksLikeBot(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) return true;
        String lower = userAgent.toLowerCase();
        return BOT_MARKERS.stream().anyMatch(lower::contains);
    }

    private boolean exceedsRateLimit(UrlMapping urlMapping, String ipAddress) {
        if (ipAddress == null || ipAddress.isBlank()) return false;
        String key = "ratelimit:" + urlMapping.getId() + ":" + ipAddress;
        Long count = incrementRedisCounter(key, RATE_WINDOW_SECONDS);
        if (count != null) {
            return count > RATE_MAX_CLICKS;
        }
        LocalDateTime windowStart = LocalDateTime.now().minusSeconds(RATE_WINDOW_SECONDS);
        return clickEventRepository.countByUrlMappingAndIpAddressAndClickDateAfter(urlMapping, ipAddress, windowStart)
                >= RATE_MAX_CLICKS;
    }

    private Long incrementRedisCounter(String key, int ttlSeconds) {
        if (System.currentTimeMillis() < redisPausedUntil.get()) {
            return null;
        }
        try {
            return redisTemplate.execute(INCREMENT_WITH_TTL, List.of(key), String.valueOf(ttlSeconds));
        } catch (Exception e) {
            redisPausedUntil.set(System.currentTimeMillis() + REDIS_BACKOFF_MS);
            System.err.println("Redis rate-limit unavailable, falling back to DB for 30s: " + e.getMessage());
            return null;
        }
    }
}