package com.main.LinkSphere_Backend.sevice;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.main.LinkSphere_Backend.ai.ClickSummaryService;
import com.main.LinkSphere_Backend.ai.GroqService;
import com.main.LinkSphere_Backend.ai.LinkPreviewService;
import com.main.LinkSphere_Backend.ai.LinkSearchService;
import com.main.LinkSphere_Backend.ai.ThreatAnalysisService;
import com.main.LinkSphere_Backend.ai.UrlSafetyService;
import com.main.LinkSphere_Backend.dto.ClickEventDTO;
import com.main.LinkSphere_Backend.dto.UrlMappingDTO;
import com.main.LinkSphere_Backend.events.ClickRecordedEvent;
import com.main.LinkSphere_Backend.exception.UnsafeUrlException;
import com.main.LinkSphere_Backend.models.ClickEvent;
import com.main.LinkSphere_Backend.models.UrlMapping;
import com.main.LinkSphere_Backend.models.User;
import com.main.LinkSphere_Backend.repo.ClickEventRepository;
import com.main.LinkSphere_Backend.repo.UrlMappingRepository;
import com.main.LinkSphere_Backend.security.BotDetectionService;
import lombok.AllArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

@Service
@AllArgsConstructor
public class UrlMappingService {
    private UrlMappingRepository urlMappingRepository;
    private ClickEventRepository clickEventRepository;
    private UrlSafetyService urlSafetyService;
    private LinkPreviewService linkPreviewService;
    private ClickSummaryService clickSummaryService;
    private LinkSearchService linkSearchService;
    private GroqService groqService;
    private StringRedisTemplate redisTemplate;
    private BotDetectionService botDetectionService;
    private ThreatAnalysisService threatAnalysisService;
    private KafkaTemplate<String, String> kafkaTemplate;

    public record LinkLookup(Long id, boolean exists, boolean active, String originalUrl, String disabledReason) {}

    private static final String CHARACTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final Set<String> RESERVED_SLUGS = Set.of("health", "api", "error", "swagger-ui", "v3");

    private static final String CACHE_PREFIX = "link:";
    private static final String KAFKA_CLICKS_TOPIC = "link-clicks";
    private static final Duration TTL_ACTIVE = Duration.ofMinutes(10);
    private static final Duration TTL_DISABLED = Duration.ofSeconds(30);
    private static final Duration TTL_NOT_FOUND = Duration.ofSeconds(60);
    private static final long REDIS_BACKOFF_MS = 30_000;

    private final SecureRandom random = new SecureRandom();
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final AtomicLong redisPausedUntil = new AtomicLong(0);

    public UrlMappingDTO createShortUrl(String originalUrl, User user) {
        if (originalUrl == null || !originalUrl.matches("(?i)https?://\\S+")) {
            throw new UnsafeUrlException("Please provide a valid http:// or https:// URL.");
        }

        CompletableFuture<String> slugFuture = CompletableFuture.supplyAsync(
                () -> groqService.generateText(buildSlugPrompt(originalUrl)));

        try {
            urlSafetyService.assertSafe(originalUrl);
        } catch (RuntimeException e) {
            slugFuture.cancel(true);
            throw e;
        }

        String shortUrl = resolveShortUrl(cleanSlug(awaitSlug(slugFuture)));

        UrlMapping urlMapping = new UrlMapping();
        urlMapping.setOriginalUrl(originalUrl);
        urlMapping.setShortUrl(shortUrl);
        urlMapping.setUser(user);
        urlMapping.setCreatedDate(LocalDateTime.now());
        UrlMapping savedUrlMapping = urlMappingRepository.save(urlMapping);

        evictFromCache(shortUrl);

        linkPreviewService.generateAndSavePreview(savedUrlMapping.getId());

        return convertToDto(savedUrlMapping);
    }

    private String buildSlugPrompt(String originalUrl) {
        return "Generate a short, memorable, URL-safe slug (2-4 words, lowercase, "
                + "hyphen-separated, no special characters) that represents the destination "
                + "of this URL. Respond with ONLY the slug, nothing else.\n\nURL: " + originalUrl;
    }

    private String awaitSlug(CompletableFuture<String> slugFuture) {
        try {
            return slugFuture.get(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException | TimeoutException e) {
            slugFuture.cancel(true);
            return null;
        }
    }

    private String cleanSlug(String rawSlug) {
        if (rawSlug == null || rawSlug.isBlank()) return null;
        String cleaned = rawSlug.trim().toLowerCase().replaceAll("[^a-z0-9-]", "").replaceAll("-{2,}", "-");
        if (cleaned.isBlank() || cleaned.length() > 30 || RESERVED_SLUGS.contains(cleaned)) return null;
        return cleaned;
    }

    private String resolveShortUrl(String smartSlug) {
        if (smartSlug != null) {
            if (urlMappingRepository.findByShortUrl(smartSlug) == null) return smartSlug;
            String withSuffix = smartSlug + "-" + generateShortUrl().substring(0, 4);
            if (urlMappingRepository.findByShortUrl(withSuffix) == null) return withSuffix;
        }
        return generateShortUrl();
    }

    private String generateShortUrl() {
        StringBuilder shortUrl = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            shortUrl.append(CHARACTERS.charAt(random.nextInt(CHARACTERS.length())));
        }
        return shortUrl.toString();
    }

    private UrlMappingDTO convertToDto(UrlMapping urlMapping) {
        UrlMappingDTO dto = new UrlMappingDTO();
        dto.setId(urlMapping.getId());
        dto.setOriginalUrl(urlMapping.getOriginalUrl());
        dto.setShortUrl(urlMapping.getShortUrl());
        dto.setClickCount(urlMapping.getClickCount());
        dto.setCreatedDate(urlMapping.getCreatedDate());
        dto.setUsername(urlMapping.getUser().getUsername());
        dto.setPreviewTitle(urlMapping.getPreviewTitle());
        dto.setPreviewDescription(urlMapping.getPreviewDescription());
        dto.setActive(urlMapping.isActive());
        dto.setDisabledReason(urlMapping.getDisabledReason());
        return dto;
    }

    public LinkLookup lookupForRedirect(String shortUrl) {
        String key = CACHE_PREFIX + shortUrl;

        LinkLookup cached = readFromCache(key);
        if (cached != null) return cached;

        UrlMapping mapping = urlMappingRepository.findByShortUrl(shortUrl);
        LinkLookup lookup = (mapping == null)
                ? new LinkLookup(null, false, false, null, null)
                : new LinkLookup(mapping.getId(), true, mapping.isActive(), mapping.getOriginalUrl(), mapping.getDisabledReason());

        writeToCache(key, lookup);
        return lookup;
    }

    @Async
    public void recordClickAsync(Long urlMappingId, String ipAddress, String userAgent) {
        UrlMapping urlMapping = urlMappingRepository.findById(urlMappingId).orElse(null);
        if (urlMapping == null || !urlMapping.isActive()) return;

        boolean suspicious = botDetectionService.isSuspicious(urlMapping, ipAddress, userAgent);

        ClickEvent clickEvent = new ClickEvent();
        clickEvent.setUrlMapping(urlMapping);
        clickEvent.setClickDate(LocalDateTime.now());
        clickEvent.setIpAddress(truncate(ipAddress));
        clickEvent.setUserAgent(truncate(userAgent)); // both columns are varchar(255)
        clickEvent.setSuspicious(suspicious);
        clickEventRepository.save(clickEvent);

        if (!suspicious) {
            urlMappingRepository.incrementClickCount(urlMappingId);
        }

        // only the thread that actually flips active -> false triggers the analysis
        boolean burstDetected = botDetectionService.isUnderBurstAttack(urlMapping)
                && urlMappingRepository.disableIfActive(urlMappingId) == 1;

        int totalClicks = urlMappingRepository.findById(urlMappingId)
                .map(UrlMapping::getClickCount)
                .orElse(0);

        // Best-effort live push to Kafka
        try {
            ClickRecordedEvent event = new ClickRecordedEvent(
                    urlMapping.getUser().getUsername(),
                    urlMapping.getShortUrl(),
                    clickEvent.getClickDate(),
                    suspicious,
                    totalClicks);

            String payload = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(KAFKA_CLICKS_TOPIC, event.ownerUsername(), payload);
        } catch (Exception e) {
            System.err.println("Kafka click event publish failed: " + e.getMessage());
        }

        if (burstDetected) {
            evictFromCache(urlMapping.getShortUrl());
            threatAnalysisService.analyzeAndExplain(urlMapping.getId());
        }
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 255 ? value : value.substring(0, 255);
    }

    public void disableDueToAbuse(UrlMapping urlMapping) {
        urlMapping.setActive(false);
        urlMappingRepository.save(urlMapping);
        evictFromCache(urlMapping.getShortUrl());
    }

    public List<UrlMappingDTO> getUrlsByUser(User user) {
        return urlMappingRepository.findByUser(user).stream().map(this::convertToDto).toList();
    }

    public List<ClickEventDTO> getClickEventsByDate(String shortUrl, User user, LocalDateTime start, LocalDateTime end) {
        UrlMapping urlMapping = urlMappingRepository.findByShortUrlAndUser(shortUrl, user).orElse(null);
        if (urlMapping != null) {
            return clickEventRepository.findByUrlMappingAndClickDateBetween(urlMapping, start, end)
                    .stream()
                    .collect(Collectors.groupingBy(click -> click.getClickDate().toLocalDate(), Collectors.counting()))
                    .entrySet().stream()
                    .map(entry -> {
                        ClickEventDTO dto = new ClickEventDTO();
                        dto.setClickDate(entry.getKey());
                        dto.setCount(entry.getValue());
                        return dto;
                    })
                    .collect(Collectors.toList());
        }
        return null;
    }

    public Map<LocalDate, Long> getTotalClicksByUserAndDate(User user, LocalDate start, LocalDate end) {
        List<UrlMapping> urlMappings = urlMappingRepository.findByUser(user);
        List<ClickEvent> clickEvents = clickEventRepository.findByUrlMappingInAndClickDateBetween(
                urlMappings, start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        return clickEvents.stream()
                .collect(Collectors.groupingBy(click -> click.getClickDate().toLocalDate(), Collectors.counting()));
    }

    public String getClickSummary(User user, LocalDate start, LocalDate end) {
        return clickSummaryService.summarize(getTotalClicksByUserAndDate(user, start, end));
    }

    public List<UrlMappingDTO> searchUrls(String query, User user) {
        List<UrlMapping> matches = linkSearchService.search(query, urlMappingRepository.findByUser(user));
        return matches.stream().map(this::convertToDto).toList();
    }

    public UrlMappingDTO setActiveStatus(String shortUrl, User user, boolean active) {
        UrlMapping urlMapping = urlMappingRepository.findByShortUrlAndUser(shortUrl, user).orElse(null);
        if (urlMapping == null) return null;
        urlMapping.setActive(active);
        if (active) {
            urlMapping.setDisabledReason(null);
        }
        UrlMappingDTO result = convertToDto(urlMappingRepository.save(urlMapping));
        evictFromCache(shortUrl);
        return result;
    }

    // Inside UrlMappingService.java
    @Transactional
    public boolean deleteUrl(String shortUrl, User user) {
        UrlMapping urlMapping = urlMappingRepository.findByShortUrlAndUser(shortUrl, user).orElse(null);
        if (urlMapping == null) return false;
        clickEventRepository.deleteByUrlMapping(urlMapping);
        clickEventRepository.flush();
        urlMappingRepository.delete(urlMapping);
        urlMappingRepository.flush();
        evictFromCache(shortUrl);
        return true;
    }

    public void evictFromCache(String shortUrl) {
        if (!redisAvailable()) return;
        try {
            redisTemplate.delete(CACHE_PREFIX + shortUrl);
        } catch (Exception e) {
            pauseRedis(e);
        }
    }

    private boolean redisAvailable() {
        return System.currentTimeMillis() >= redisPausedUntil.get();
    }

    private void pauseRedis(Exception e) {
        redisPausedUntil.set(System.currentTimeMillis() + REDIS_BACKOFF_MS);
        Throwable root = e.getCause() != null ? e.getCause() : e;
        System.err.println("Redis unavailable, bypassing cache for 30s: " + root.getMessage());
    }

    private LinkLookup readFromCache(String key) {
        if (!redisAvailable()) return null;
        try {
            String json = redisTemplate.opsForValue().get(key);
            return json == null ? null : objectMapper.readValue(json, LinkLookup.class);
        } catch (Exception e) {
            pauseRedis(e);
            return null;
        }
    }

    private void writeToCache(String key, LinkLookup lookup) {
        if (!redisAvailable()) return;
        try {
            Duration ttl = !lookup.exists() ? TTL_NOT_FOUND : (lookup.active() ? TTL_ACTIVE : TTL_DISABLED);
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(lookup), ttl);
        } catch (Exception e) {
            pauseRedis(e);
        }
    }
}