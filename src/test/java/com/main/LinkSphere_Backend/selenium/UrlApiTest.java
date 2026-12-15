package com.main.LinkSphere_Backend.selenium;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Link creation, validation, listing, search, analytics, status toggle, delete and ownership. Needs a verified account. */
class UrlApiTest extends SeleniumBase {

    private static final String INVALID_URL_MESSAGE = "Please provide a valid http:// or https:// URL.";

    // ------------------------------------------------------------------ validation

    static Stream<String> invalidUrls() {
        return Stream.of("", "   ", "example.com", "ftp://example.com/file", "javascript:alert(1)",
                "data:text/html,<script>alert(1)</script>", "file:///etc/passwd", "http://", "http://exa mple.com",
                "https:/missing-slash.com");
    }

    @ParameterizedTest(name = "shorten rejects [{0}]")
    @MethodSource("invalidUrls")
    void shortenRejectsInvalidUrls(String url) {
        Resp r = api("POST", "/api/urls/shorten", Map.of("originalUrl", url), token());
        assertEquals(400, r.status(), r.body());
        assertEquals(INVALID_URL_MESSAGE, r.message());
    }

    @Test
    void shortenRejectsMissingFieldAndMalformedBody() {
        Resp missing = api("POST", "/api/urls/shorten", Map.of(), token());
        assertEquals(400, missing.status());
        assertEquals(INVALID_URL_MESSAGE, missing.message());
        assertEquals(400, raw("POST", "/api/urls/shorten", "{oops", "application/json", "Bearer " + token()).status());
    }

    // ------------------------------------------------------------------ create / list / search

    @Test
    void createdLinkHasTheExpectedShape() {
        Link l = newLink(TARGET + "?shape=" + rnd());
        JsonNode j = l.raw();
        assertTrue(l.shortUrl().matches("[A-Za-z0-9-]{1,40}"), l.shortUrl());
        assertEquals(0, j.path("clickCount").asInt());
        assertTrue(j.path("active").asBoolean());
        assertEquals(USER, j.path("username").asText());
        assertTrue(j.path("originalUrl").asText().startsWith(TARGET));
        assertFalse(blank(j.path("createdDate")));
    }

    @Test
    void sameUrlTwiceGivesTwoDistinctShortLinks() {
        String url = TARGET + "?dup=" + rnd();
        Link a = newLink(url);
        Link b = newLink(url);
        assertNotEquals(a.shortUrl(), b.shortUrl());
        assertNotNull(mine(a.shortUrl()));
        assertNotNull(mine(b.shortUrl()));
    }

    @Test
    void previewIsFilledInAsynchronously() {
        Link l = newLink(TARGET + "?preview=" + rnd());
        JsonNode n = eventually(Duration.ofSeconds(25), () -> mine(l.shortUrl()), x -> x != null && !blank(x.path("previewTitle")));
        assertNotNull(n);
        assertTrue(n.path("previewTitle").asText().contains("Example"), n.toString());
    }

    @ParameterizedTest(name = "preview fetch never touches {0}")
    @ValueSource(strings = {"http://127.0.0.1:8080/health", "http://localhost:8080/health",
            "http://169.254.169.254/latest/meta-data/", "http://[::1]:8080/health", "http://10.0.0.1/"})
    void previewFetchNeverTouchesInternalAddresses(String internal) {
        Resp r = api("POST", "/api/urls/shorten", Map.of("originalUrl", internal), token());
        Assumptions.assumeTrue(r.status() == 200, "AI safety check rejected it or was unavailable: " + r.status() + " " + r.body());
        String slug = r.json().path("shortUrl").asText();
        track(slug);
        sleep(7000); // preview runs async; give it time to (wrongly) succeed
        JsonNode n = mine(slug);
        assertNotNull(n);
        assertTrue(blank(n.path("previewTitle")) && blank(n.path("previewDescription")), "SSRF guard bypassed: " + n);
    }

    @Test
    void searchReturnsAnArrayAndNeedsAQuery() {
        newLink(TARGET + "?search=" + rnd());
        Resp r = get("/api/urls/search?query=example", token());
        assertEquals(200, r.status(), r.body());
        assertTrue(r.json().isArray());
        assertEquals(400, get("/api/urls/search", token()).status());
    }

    // ------------------------------------------------------------------ analytics

    @Test
    void analyticsValidatesItsParameters() {
        String slug = newLink(TARGET + "?an=" + rnd()).shortUrl();
        String from = iso(LocalDateTime.now().minusDays(1));
        String to = iso(LocalDateTime.now().plusDays(1));

        Resp ok = get("/api/urls/analytics/" + slug + "?startDate=" + from + "&endDate=" + to, token());
        assertEquals(200, ok.status(), ok.body());
        assertTrue(ok.json().isArray());

        for (String bad : new String[]{"startDate=yesterday&endDate=today", "startDate=2024-01-01&endDate=2024-01-02"}) {
            Resp r = get("/api/urls/analytics/" + slug + "?" + bad, token());
            assertEquals(400, r.status(), bad);
            assertEquals("Invalid date format.", r.message());
        }
        assertEquals(400, get("/api/urls/analytics/" + slug, token()).status());
        assertEquals(404, get("/api/urls/analytics/nope-" + rnd() + "?startDate=" + from + "&endDate=" + to, token()).status());
    }

    @Test
    void totalClicksAndSummaryHandleEmptyAndInvalidRanges() {
        Resp empty = get("/api/urls/totalClicks?startDate=2000-01-01&endDate=2000-01-02", token());
        assertEquals(200, empty.status(), empty.body());
        assertTrue(empty.json().isObject());
        assertEquals(0, empty.json().size());

        Resp summary = get("/api/urls/totalClicks/summary?startDate=2000-01-01&endDate=2000-01-02", token());
        assertEquals(200, summary.status(), summary.body());
        assertEquals("No click activity in this period yet.", summary.json().path("summary").asText());

        Resp bad = get("/api/urls/totalClicks?startDate=01-01-2000&endDate=02-01-2000", token());
        assertEquals(400, bad.status());
        assertEquals("Invalid date format.", bad.message());
        assertEquals(400, get("/api/urls/totalClicks/summary", token()).status());
    }

    // ------------------------------------------------------------------ status / delete

    @Test
    void statusToggleWorksAndValidatesTheBody() {
        String slug = newLink(TARGET + "?status=" + rnd()).shortUrl();
        String path = "/api/urls/" + slug + "/status";

        Resp off = api("PATCH", path, Map.of("active", false), token());
        assertEquals(200, off.status(), off.body());
        assertFalse(off.json().path("active").asBoolean());

        Resp on = api("PATCH", path, Map.of("active", true), token());
        assertEquals(200, on.status());
        assertTrue(on.json().path("active").asBoolean());
        assertTrue(blank(on.json().path("disabledReason")));

        assertEquals(400, api("PATCH", path, Map.of(), token()).status());
        assertEquals(400, raw("PATCH", path, "{\"active\":\"yes\"}", "application/json", "Bearer " + token()).status());
        assertEquals(404, api("PATCH", "/api/urls/nope-" + rnd() + "/status", Map.of("active", true), token()).status());
    }

    @Test
    void deleteRemovesTheLinkOnce() {
        String slug = newLink(TARGET + "?del=" + rnd()).shortUrl();
        assertEquals(204, api("DELETE", "/api/urls/" + slug, null, token()).status());
        assertEquals(404, api("DELETE", "/api/urls/" + slug, null, token()).status());
        assertNull(mine(slug));
        assertEquals(404, api("DELETE", "/api/urls/nope-" + rnd(), null, token()).status());
    }

    // ------------------------------------------------------------------ ownership (needs a second account)

    @Test
    void otherUsersCannotReadChangeOrDeleteMyLinks() {
        requireCreds2();
        String slug = newLink(TARGET + "?own=" + rnd()).shortUrl();
        String other = token2();
        String from = iso(LocalDateTime.now().minusDays(1));
        String to = iso(LocalDateTime.now().plusDays(1));

        assertEquals(404, get("/api/urls/analytics/" + slug + "?startDate=" + from + "&endDate=" + to, other).status());
        assertEquals(404, api("PATCH", "/api/urls/" + slug + "/status", Map.of("active", false), other).status());
        assertEquals(404, api("DELETE", "/api/urls/" + slug, null, other).status());

        JsonNode still = mine(slug);
        assertNotNull(still);
        assertTrue(still.path("active").asBoolean());
        for (JsonNode n : get("/api/urls/myurls", other).json()) {
            assertNotEquals(slug, n.path("shortUrl").asText());
        }
    }
}