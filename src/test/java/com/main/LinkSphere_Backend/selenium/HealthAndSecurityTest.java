package com.main.LinkSphere_Backend.selenium;

import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;

import java.io.IOException;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Smoke test, security headers, authentication gate on every protected route, and CORS. */
class HealthAndSecurityTest extends SeleniumBase {

    private static final String[][] PROTECTED = {
            {"GET", "/api/urls/myurls"},
            {"POST", "/api/urls/shorten"},
            {"GET", "/api/urls/analytics/abc?startDate=2024-01-01T00:00:00&endDate=2024-01-02T00:00:00"},
            {"GET", "/api/urls/totalClicks?startDate=2024-01-01&endDate=2024-01-02"},
            {"GET", "/api/urls/totalClicks/summary?startDate=2024-01-01&endDate=2024-01-02"},
            {"GET", "/api/urls/search?query=x"},
            {"PATCH", "/api/urls/abc/status"},
            {"DELETE", "/api/urls/abc"},
            {"GET", "/api/urls/live"},
            {"PATCH", "/api/users/username"},
            {"PATCH", "/api/users/email"},
            {"POST", "/api/users/delete-account"},
            {"GET", "/api/anything/else"}};

    // ------------------------------------------------------------------ smoke

    @Test
    void healthReturnsPlainTextWithoutAuth() {
        Resp r = get("/health", null);
        assertEquals(200, r.status());
        assertEquals("Server Running Properly", r.body());
        assertTrue(r.header("content-type").startsWith("text/plain"), r.header("content-type"));
    }

    @Test
    void healthRendersInTheBrowser() {
        driver.get(BASE + "/health");
        assertEquals("Server Running Properly", driver.findElement(By.tagName("body")).getText().trim());
    }

    @Test
    void healthRejectsWriteMethods() {
        assertEquals(405, api("POST", "/health", null, null).status());
        assertEquals(405, api("DELETE", "/health", null, null).status());
    }

    @Test
    void securityHeadersAreSet() {
        Resp r = get("/health", null);
        assertEquals("nosniff", r.header("x-content-type-options"));
        assertEquals("DENY", r.header("x-frame-options"));
    }

    // ------------------------------------------------------------------ authentication gate

    static Stream<Arguments> badAuthMatrix() {
        String forged = forgedJwt();
        String[][] auths = {
                {"no token", null},
                {"garbage token", "Bearer garbage"},
                {"forged HS256 signature", "Bearer " + forged},
                {"alg=none token", "Bearer " + b64("{\"alg\":\"none\"}") + "." + b64("{\"sub\":\"admin\",\"roles\":\"ROLE_USER\"}") + "."},
                {"Basic credentials", "Basic YWRtaW46YWRtaW4="},
                {"lowercase bearer scheme", "bearer " + forged}};
        List<Arguments> out = new ArrayList<>();
        for (String[] endpoint : PROTECTED) {
            for (String[] auth : auths) {
                out.add(Arguments.of(endpoint[0], endpoint[1], auth[0], auth[1]));
            }
        }
        return out.stream();
    }

    @ParameterizedTest(name = "{0} {1} with {2} -> 401")
    @MethodSource("badAuthMatrix")
    void protectedRoutesRejectMissingOrInvalidCredentials(String method, String path, String label, String authHeader) {
        assertEquals(401, raw(method, path, null, null, authHeader).status());
    }

    private static String forgedJwt() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Jwts.builder()
                .subject("admin")
                .claim("roles", "ROLE_USER")
                .expiration(new Date(System.currentTimeMillis() + 600_000))
                .signWith(Keys.hmacShaKeyFor(key))
                .compact();
    }

    // ------------------------------------------------------------------ CORS

    @Test
    void corsAllowsTheConfiguredFrontendOrigin() throws Exception {
        URI origin = URI.create(FRONTEND);
        Assumptions.assumeTrue("http".equals(origin.getScheme()) && origin.getPort() > 0
                        && ("localhost".equals(origin.getHost()) || "127.0.0.1".equals(origin.getHost())),
                "frontend.url must be http://localhost:<port> so this test can stand in for the frontend");
        HttpServer probe = startProbe(origin.getPort()); // null when the real frontend already owns the port
        try {
            driver.get(FRONTEND + "/");
            Map<String, Object> res = crossOriginLogin();
            assertEquals(Boolean.TRUE, res.get("ok"), "browser blocked the call: " + res);
            assertEquals(400L, ((Number) res.get("status")).longValue()); // empty body reaches validation
        } finally {
            if (probe != null) probe.stop(0);
        }
    }

    @Test
    void corsBlocksOtherOrigins() throws Exception {
        HttpServer probe = startProbe(0);
        try {
            driver.get("http://localhost:" + probe.getAddress().getPort() + "/");
            Map<String, Object> res = crossOriginLogin();
            assertEquals(Boolean.FALSE, res.get("ok"), "foreign origin must not be allowed: " + res);
        } finally {
            probe.stop(0);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> crossOriginLogin() {
        return (Map<String, Object>) ((JavascriptExecutor) driver).executeAsyncScript("""
                var done = arguments[arguments.length - 1];
                fetch(arguments[0], {method: 'POST', headers: {'Content-Type': 'application/json'}, body: '{}'})
                  .then(function (r) { done({ok: true, status: r.status}); })
                  .catch(function (e) { done({ok: false, error: String(e)}); });
                """, BASE + "/api/auth/public/login");
    }

    private static HttpServer startProbe(int port) throws IOException {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
            server.createContext("/", ex -> {
                byte[] page = "<html><body>origin probe</body></html>".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "text/html");
                ex.sendResponseHeaders(200, page.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(page);
                }
            });
            server.start();
            return server;
        } catch (BindException e) {
            return null;
        }
    }
}