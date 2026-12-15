package com.main.LinkSphere_Backend.selenium;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real navigations through short links: redirects, caching, click counting, bot detection,
 * per-IP rate limiting, burst auto-disable and error redirects to the frontend.
 */
class RedirectAndAbuseTest extends SeleniumBase {

    private static final String[] BOT_AGENTS = {
            "Googlebot/2.1 (+http://www.google.com/bot.html)", "curl/8.4.0", "python-requests/2.31.0",
            "Scrapy/2.11", "Wget/1.21", "Mozilla/5.0 HeadlessChrome/126.0.0.0", "SomeCrawler/1.0", "MySpider"};

    // ------------------------------------------------------------------ no account needed

    @ParameterizedTest(name = "unknown slug [{0}] -> 404")
    @ValueSource(strings = {"definitely-not-a-link", "%3Cscript%3Ealert(1)%3C", "a%20b", "%27%20OR%201%3D1", "unicode-%E2%9C%93", "with.dot"})
    void unknownSlugsReturn404(String slug) {
        Trace t = visit(BASE + "/" + slug);
        assertEquals(404, t.docStatus(), String.valueOf(t));
        assertTrue(t.hops().isEmpty(), "must not redirect: " + t.hops());
    }

    @Test
    void veryLongSlugReturns404() {
        assertEquals(404, visit(BASE + "/" + "a".repeat(3000)).docStatus());
    }

    // ------------------------------------------------------------------ redirect + counting

    @Test
    void validLinkRedirectsWith302ToTheOriginalUrl() {
        Link l = newLink(TARGET + "?redirect=" + rnd());
        Trace t = visit(BASE + "/" + l.shortUrl());
        Hop hop = t.redirect();
        assertNotNull(hop, "no redirect seen: " + t);
        assertEquals(302, hop.status());
        assertTrue(hop.from().endsWith("/" + l.shortUrl()), hop.from());
        assertEquals(l.raw().path("originalUrl").asText(), hop.location());
    }

    @Test
    void humanClickIsCountedAndAppearsInAnalytics() {
        Link l = newLink(TARGET + "?count=" + rnd());
        hit(l.shortUrl());
        assertEquals(1, eventually(Duration.ofSeconds(20), () -> clickCount(l.shortUrl()), c -> c >= 1));

        String from = iso(LocalDateTime.now().minusDays(2));
        String to = iso(LocalDateTime.now().plusDays(2));
        JsonNode perDay = get("/api/urls/analytics/" + l.shortUrl() + "?startDate=" + from + "&endDate=" + to, token()).json();
        long clicks = 0;
        for (JsonNode d : perDay) clicks += d.path("count").asLong();
        assertTrue(clicks >= 1, perDay.toString());

        JsonNode totals = get("/api/urls/totalClicks?startDate=" + LocalDate.now().minusDays(2) + "&endDate=" + LocalDate.now().plusDays(2), token()).json();
        long total = 0;
        for (JsonNode n : totals) total += n.asLong();
        assertTrue(total >= 1, totals.toString());
    }

    @Test
    void botUserAgentsStillRedirectButAreNotCounted() {
        Link l = newLink(TARGET + "?bots=" + rnd());
        try {
            for (String ua : BOT_AGENTS) {
                userAgent(ua);
                hit(l.shortUrl());
            }
        } finally {
            userAgent(HUMAN_UA);
        }
        sleep(4000); // clicks are recorded asynchronously
        assertEquals(0, clickCount(l.shortUrl()), "bot clicks must not be counted");

        hit(l.shortUrl());
        assertEquals(1, eventually(Duration.ofSeconds(20), () -> clickCount(l.shortUrl()), c -> c >= 1));
    }

    @Test
    void perIpRateLimitStopsCountingAfterFiveClicks() {
        Link l = newLink(TARGET + "?rate=" + rnd());
        for (int i = 0; i < 8; i++) {
            hit(l.shortUrl());
            sleep(250);
        }
        sleep(5000);
        int counted = clickCount(l.shortUrl());
        assertTrue(counted >= 1 && counted <= 5, "counted=" + counted + " (limit is 5 per IP per minute)");
    }

    // ------------------------------------------------------------------ disable / enable / delete

    @Test
    void ownerDisablingALinkRedirectsToTheFrontendErrorPageAndEnablingRestoresIt() {
        Link l = newLink(TARGET + "?toggle=" + rnd());
        String slug = l.shortUrl();
        String original = l.raw().path("originalUrl").asText();

        assertEquals(original, visit(BASE + "/" + slug).redirect().location()); // also warms the redirect cache

        assertEquals(200, api("PATCH", "/api/urls/" + slug + "/status", Map.of("active", false), token()).status());
        Hop off = visit(BASE + "/" + slug).redirect();
        assertNotNull(off);
        assertEquals(302, off.status());
        assertTrue(off.location().startsWith(FRONTEND + "/error?code=403"), off.location());
        assertTrue(off.location().contains("Security+Shield+Triggered"), off.location());
        assertTrue(off.location().contains("disabled"), off.location());

        assertEquals(200, api("PATCH", "/api/urls/" + slug + "/status", Map.of("active", true), token()).status());
        assertEquals(original, visit(BASE + "/" + slug).redirect().location());
    }

    @Test
    void deletedLinkStopsRedirectingImmediately() {
        Link l = newLink(TARGET + "?gone=" + rnd());
        assertNotNull(visit(BASE + "/" + l.shortUrl()).redirect()); // warms the cache
        assertEquals(204, api("DELETE", "/api/urls/" + l.shortUrl(), null, token()).status());
        Trace t = visit(BASE + "/" + l.shortUrl());
        assertEquals(404, t.docStatus());
        assertTrue(t.hops().isEmpty());
    }

    // ------------------------------------------------------------------ burst protection

    @Test
    void floodOfClicksAutoDisablesTheLinkAndExplainsWhy() {
        Link l = newLink(TARGET + "?burst=" + rnd());
        String slug = l.shortUrl();
        for (int i = 0; i < 25; i++) hit(slug);

        JsonNode disabled = eventually(Duration.ofSeconds(30), () -> mine(slug), n -> n != null && !n.path("active").asBoolean());
        assertNotNull(disabled);
        assertFalse(disabled.path("active").asBoolean(), "link should auto-disable after a burst: " + disabled);

        Hop blocked = visit(BASE + "/" + slug).redirect();
        assertNotNull(blocked);
        assertTrue(blocked.location().startsWith(FRONTEND + "/error?code=403"), blocked.location());

        // the AI verdict (or the fallback text) is stored asynchronously
        JsonNode explained = eventually(Duration.ofSeconds(45), () -> mine(slug),
                n -> n != null && n.path("disabledReason").asText("").startsWith("Auto-disabled"));
        assertNotNull(explained);
        assertTrue(explained.path("disabledReason").asText("").startsWith("Auto-disabled"), explained.toString());
    }
}