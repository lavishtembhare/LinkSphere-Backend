package com.main.LinkSphere_Backend.selenium;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.LoggingPreferences;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;

import static org.junit.jupiter.api.Assertions.assertEquals;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SeleniumBase {

    protected static final ObjectMapper JSON = new ObjectMapper();

    protected static final String BASE = cfg("base.url", "BASE_URL", "http://localhost:8080").replaceAll("/+$", "");
    protected static final String FRONTEND = cfg("frontend.url", "FRONTEND_URL", "http://localhost:5173").replaceAll("/+$", "");
    protected static final String USER = cfg("test.username", "TEST_USERNAME", null);
    protected static final String PASS = cfg("test.password", "TEST_PASSWORD", null);
    protected static final String USER2 = cfg("test.username2", "TEST_USERNAME2", null);
    protected static final String PASS2 = cfg("test.password2", "TEST_PASSWORD2", null);
    protected static final boolean HEADLESS = !"false".equalsIgnoreCase(cfg("headless", "HEADLESS", "true"));

    /** Looks like a real browser: contains none of the BotDetectionService markers (HeadlessChrome would be flagged). */
    protected static final String HUMAN_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    protected static final String TARGET = "https://example.com/";

    private static final String FETCH_JS = """
            var done = arguments[arguments.length - 1];
            var h = {};
            if (arguments[3]) h['Content-Type'] = arguments[3];
            if (arguments[4]) h['Authorization'] = arguments[4];
            var opts = {method: arguments[0], headers: h, redirect: 'manual'};
            if (arguments[2] !== null) opts.body = arguments[2];
            fetch(arguments[1], opts).then(function (r) {
              var hd = {};
              r.headers.forEach(function (v, k) { hd[k] = v; });
              return r.text().then(function (t) { done({status: r.status, body: t, headers: hd}); });
            }).catch(function (e) { done({status: -1, body: String(e), headers: {}}); });
            """;

    public record Resp(int status, String body, Map<String, String> headers) {
        public JsonNode json() {
            try {
                return JSON.readTree(body);
            } catch (Exception e) {
                throw new AssertionError("Response is not JSON: " + body, e);
            }
        }

        public String message() {
            return json().path("message").asText();
        }

        public String header(String name) {
            return headers.get(name.toLowerCase());
        }
    }

    public record Tokens(String access, String refresh) {}

    public record Link(long id, String shortUrl, JsonNode raw) {}

    public record Hop(int status, String from, String location) {}

    public record Trace(List<Hop> hops, int docStatus, String docUrl) {
        public Hop redirect() {
            return hops.isEmpty() ? null : hops.get(0);
        }
    }

    protected WebDriver driver;
    private final List<String> created = new ArrayList<>();
    private static Tokens cached;
    private static long cachedAt;

    protected static String cfg(String prop, String env, String def) {
        String v = System.getProperty(prop);
        if (v == null || v.isBlank()) v = System.getenv(env);
        return v == null || v.isBlank() ? def : v;
    }


    @BeforeAll
    void startBrowser() {
        Assumptions.assumeTrue(serverUp(), "Backend not reachable at " + BASE + " - start it first");
        ChromeOptions o = new ChromeOptions();
        if (HEADLESS) o.addArguments("--headless=new");
        o.addArguments("--no-sandbox", "--disable-dev-shm-usage", "--window-size=1400,900", "--user-agent=" + HUMAN_UA);
        LoggingPreferences prefs = new LoggingPreferences();
        prefs.enable(LogType.PERFORMANCE, Level.ALL);
        o.setCapability("goog:loggingPrefs", prefs);
        driver = new ChromeDriver(o);
        driver.manage().timeouts().scriptTimeout(Duration.ofSeconds(40)).pageLoadTimeout(Duration.ofSeconds(30));
    }

    @AfterAll
    void stopBrowser() {
        if (driver == null) return;
        try {
            for (String slug : created) api("DELETE", "/api/urls/" + slug, null, token());
        } catch (Exception ignored) {
            // best-effort cleanup
        }
        driver.quit();
    }

    private static boolean serverUp() {
        try {
            HttpResponse<String> r = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(BASE + "/health")).timeout(Duration.ofSeconds(5)).build(),
                    HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }


    protected void onApp() {
        String url = driver.getCurrentUrl();
        if (url == null || !url.startsWith(BASE + "/")) driver.get(BASE + "/health");
    }

    @SuppressWarnings("unchecked")
    protected Resp raw(String method, String path, String payload, String contentType, String authHeader) {
        onApp();
        Map<String, Object> r = (Map<String, Object>) ((JavascriptExecutor) driver)
                .executeAsyncScript(FETCH_JS, method, BASE + path, payload, contentType, authHeader);
        Map<String, String> headers = new HashMap<>();
        ((Map<String, Object>) r.get("headers")).forEach((k, v) -> headers.put(k.toLowerCase(), String.valueOf(v)));
        return new Resp(((Number) r.get("status")).intValue(), String.valueOf(r.get("body")), headers);
    }

    protected Resp api(String method, String path, Object body, String token) {
        String payload = body == null ? null : body instanceof String s ? s : toJson(body);
        return raw(method, path, payload, payload == null ? null : "application/json", token == null ? null : "Bearer " + token);
    }

    protected Resp get(String path, String token) {
        return api("GET", path, null, token);
    }

    private static String toJson(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    protected static void requireCreds() {
        Assumptions.assumeTrue(USER != null && PASS != null,
                "Set -Dtest.username and -Dtest.password (a verified account) to run this test");
    }

    protected static void requireCreds2() {
        requireCreds();
        Assumptions.assumeTrue(USER2 != null && PASS2 != null,
                "Set -Dtest.username2 and -Dtest.password2 (a second verified account) to run this test");
    }

    protected Tokens login(String user, String pass) {
        Resp r = api("POST", "/api/auth/public/login", Map.of("username", user, "password", pass), null);
        assertEquals(200, r.status(), "login failed: " + r.body());
        return new Tokens(r.json().path("token").asText(), r.json().path("refreshToken").asText());
    }

    protected String token() {
        requireCreds();
        if (cached == null || System.currentTimeMillis() - cachedAt > 600_000) {
            cached = login(USER, PASS);
            cachedAt = System.currentTimeMillis();
        }
        return cached.access();
    }

    protected String token2() {
        requireCreds2();
        return login(USER2, PASS2).access();
    }

    protected Link newLink(String originalUrl) {
        Resp r = api("POST", "/api/urls/shorten", Map.of("originalUrl", originalUrl), token());
        Assumptions.assumeTrue(r.status() != 503, "AI safety check unavailable (Groq): " + r.body());
        assertEquals(200, r.status(), r.body());
        Link link = new Link(r.json().path("id").asLong(), r.json().path("shortUrl").asText(), r.json());
        track(link.shortUrl());
        return link;
    }

    protected void track(String shortUrl) {
        created.add(shortUrl);
    }

    protected JsonNode mine(String shortUrl) {
        for (JsonNode n : get("/api/urls/myurls", token()).json()) {
            if (shortUrl.equals(n.path("shortUrl").asText())) return n;
        }
        return null;
    }

    protected int clickCount(String shortUrl) {
        JsonNode n = mine(shortUrl);
        return n == null ? -1 : n.path("clickCount").asInt();
    }

    /** One click on a short link, without following the redirect (fast; user agent is the current browser UA). */
    protected void hit(String shortUrl) {
        raw("GET", "/" + shortUrl, null, null, null);
    }

    // ------------------------------------------------------------------ redirect tracing

    /** Navigates like a user would and returns the redirect hops Chrome saw (302 + Location) and the final document status. */
    protected Trace visit(String url) {
        drainLogs();
        try {
            driver.get(url);
        } catch (WebDriverException ignored) {
            // the redirect target (frontend / example.com) may be unreachable; the hops are logged anyway
        }
        return readTrace();
    }

    private void drainLogs() {
        driver.manage().logs().get(LogType.PERFORMANCE);
    }

    private Trace readTrace() {
        List<Hop> hops = new ArrayList<>();
        int status = -1;
        String docUrl = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            for (LogEntry e : driver.manage().logs().get(LogType.PERFORMANCE)) {
                try {
                    JsonNode m = JSON.readTree(e.getMessage()).path("message");
                    String method = m.path("method").asText();
                    JsonNode p = m.path("params");
                    if (method.equals("Network.requestWillBeSent") && p.has("redirectResponse")) {
                        JsonNode rr = p.path("redirectResponse");
                        hops.add(new Hop(rr.path("status").asInt(), rr.path("url").asText(), header(rr.path("headers"), "location")));
                    } else if (method.equals("Network.responseReceived") && "Document".equals(p.path("type").asText())) {
                        status = p.path("response").path("status").asInt();
                        docUrl = p.path("response").path("url").asText();
                    }
                } catch (Exception ignored) {
                    // not a network event
                }
            }
            if (status != -1 || !hops.isEmpty()) break;
            sleep(300);
        }
        return new Trace(hops, status, docUrl);
    }

    private static String header(JsonNode headers, String name) {
        for (Iterator<String> it = headers.fieldNames(); it.hasNext(); ) {
            String key = it.next();
            if (key.equalsIgnoreCase(name)) return headers.get(key).asText();
        }
        return null;
    }

    protected void userAgent(String ua) {
        ((ChromeDriver) driver).executeCdpCommand("Network.setUserAgentOverride", Map.<String, Object>of("userAgent", ua));
    }

    // ------------------------------------------------------------------ small utilities

    protected static <T> T eventually(Duration max, Supplier<T> source, Predicate<T> ok) {
        long end = System.nanoTime() + max.toNanos();
        T value = source.get();
        while (!ok.test(value) && System.nanoTime() < end) {
            sleep(500);
            value = source.get();
        }
        return value;
    }

    protected static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    protected static String rnd() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    protected static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    protected static String iso(LocalDateTime t) {
        return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(t.withNano(0));
    }

    protected static boolean blank(JsonNode n) {
        return n == null || n.isMissingNode() || n.isNull() || n.asText().isBlank();
    }
}