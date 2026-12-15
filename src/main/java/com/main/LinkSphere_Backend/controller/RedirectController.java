package com.main.LinkSphere_Backend.controller;

import com.main.LinkSphere_Backend.sevice.UrlMappingService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;

@RestController
public class RedirectController {

    private final UrlMappingService urlMappingService;
    private final String frontendUrl;
    private final int trustedProxyHops;

    public RedirectController(
            UrlMappingService urlMappingService,
            @Value("${frontend.url:http://localhost:5173}") String frontendUrl,
            @Value("${app.client-ip.trusted-proxy-hops:1}") int trustedProxyHops) {
        this.urlMappingService = urlMappingService;
        this.trustedProxyHops = trustedProxyHops;
        this.frontendUrl = frontendUrl.endsWith("/")
                ? frontendUrl.substring(0, frontendUrl.length() - 1)
                : frontendUrl;
    }

    @GetMapping("/{shortUrl}")
    public ResponseEntity<?> redirect(@PathVariable String shortUrl, HttpServletRequest request) {
        // Cancel browser address-bar prefetch/prerender so clicks only count when actually opened
        if (isSpeculativePrefetch(request)) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header(HttpHeaders.VARY, "Sec-Purpose, Purpose")
                    .build();
        }

        UrlMappingService.LinkLookup lookup = urlMappingService.lookupForRedirect(shortUrl);

        if (!lookup.exists()) {
            return ResponseEntity.notFound().build();
        }

        if (!lookup.active()) {
            String reason = lookup.disabledReason() != null
                    ? lookup.disabledReason()
                    : "This link has been disabled due to suspicious activity.";
            return buildErrorRedirect("403", "Security Shield Triggered", reason);
        }

        // Do not count HEAD requests as clicks
        if (!"HEAD".equalsIgnoreCase(request.getMethod())) {
            String ipAddress = extractClientIp(request);
            String userAgent = request.getHeader("User-Agent");
            urlMappingService.recordClickAsync(lookup.id(), ipAddress, userAgent);
        }

        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, lookup.originalUrl())
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate")
                .header(HttpHeaders.VARY, "Sec-Purpose, Purpose")
                .build();
    }

    private boolean isSpeculativePrefetch(HttpServletRequest request) {
        return hasPrefetchHint(request.getHeader("Sec-Purpose"))
                || hasPrefetchHint(request.getHeader("Purpose"))
                || hasPrefetchHint(request.getHeader("X-Purpose"))
                || hasPrefetchHint(request.getHeader("X-Moz"));
    }

    private boolean hasPrefetchHint(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return false;
        }
        String lower = headerValue.toLowerCase(Locale.ROOT);
        return lower.contains("prefetch") || lower.contains("prerender") || lower.contains("preview");
    }

    private ResponseEntity<?> buildErrorRedirect(String code, String title, String message) {
        String encodedTitle = URLEncoder.encode(title, StandardCharsets.UTF_8);
        String encodedMessage = URLEncoder.encode(message, StandardCharsets.UTF_8);

        String redirectUri = String.format("%s/error?code=%s&title=%s&message=%s",
                frontendUrl, code, encodedTitle, encodedMessage);

        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, redirectUri)
                .build();
    }

    // Proxies append to X-Forwarded-For on the right. Anything further left is whatever the client sent.
    private String extractClientIp(HttpServletRequest request) {
        String forwarded = String.join(",", Collections.list(request.getHeaders("X-Forwarded-For")));
        if (trustedProxyHops > 0 && !forwarded.isBlank()) {
            String[] parts = forwarded.split(",");
            return parts[Math.max(0, parts.length - trustedProxyHops)].trim();
        }
        return request.getRemoteAddr();
    }
}