package com.main.LinkSphere_Backend.selenium;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.JavascriptExecutor;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Server-sent events at /api/urls/live (Kafka -> SSE). Streams are read with fetch() so the Authorization header can be sent. */
class LiveStreamTest extends SeleniumBase {

    private static final String START = """
            var id = arguments[0], url = arguments[1], tok = arguments[2];
            window.__sse = window.__sse || {};
            var st = {events: [], done: false, status: null, ct: null, error: null};
            window.__sse[id] = st;
            var ctrl = new AbortController();
            st.abort = function () { ctrl.abort(); };
            fetch(url, {headers: {Authorization: 'Bearer ' + tok}, signal: ctrl.signal}).then(function (r) {
              st.status = r.status;
              st.ct = r.headers.get('content-type');
              var reader = r.body.getReader(), dec = new TextDecoder(), buf = '';
              function pump() {
                return reader.read().then(function (x) {
                  if (x.done) { st.done = true; return; }
                  buf += dec.decode(x.value, {stream: true});
                  var i;
                  while ((i = buf.indexOf('\\n\\n')) >= 0) { st.events.push(buf.slice(0, i)); buf = buf.slice(i + 2); }
                  return pump();
                });
              }
              return pump();
            }).catch(function (e) { st.done = true; st.error = String(e); });
            """;

    private void startStream(String id) {
        onApp();
        ((JavascriptExecutor) driver).executeScript(START, id, BASE + "/api/urls/live", token());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> stream(String id) {
        return (Map<String, Object>) ((JavascriptExecutor) driver).executeScript(
                "var s = window.__sse[arguments[0]]; return {status: s.status, ct: s.ct, done: s.done, error: s.error, events: s.events};", id);
    }

    @SuppressWarnings("unchecked")
    private List<String> events(String id) {
        return (List<String>) stream(id).get("events");
    }

    private boolean anyEvent(String id, String... fragments) {
        return events(id).stream().anyMatch(e -> {
            for (String f : fragments) if (!e.contains(f)) return false;
            return true;
        });
    }

    @AfterEach
    void closeStreams() {
        try {
            ((JavascriptExecutor) driver).executeScript("for (var k in (window.__sse || {})) { window.__sse[k].abort(); }");
        } catch (Exception ignored) {
            // page may have navigated
        }
    }

    @Test
    void streamOpensWithAConnectedEvent() {
        startStream("a");
        assertTrue(eventually(Duration.ofSeconds(15), () -> anyEvent("a", "event:connected"), b -> b), "no connected event: " + stream("a"));
        Map<String, Object> s = stream("a");
        assertEquals(200L, ((Number) s.get("status")).longValue());
        assertTrue(String.valueOf(s.get("ct")).startsWith("text/event-stream"), String.valueOf(s.get("ct")));
    }

    @Test
    void humanClickIsPushedLive() {
        Link l = newLink(TARGET + "?live=" + rnd());
        startStream("a");
        assertTrue(eventually(Duration.ofSeconds(15), () -> anyEvent("a", "event:connected"), b -> b));
        hit(l.shortUrl());
        String slugJson = "\"shortUrl\":\"" + l.shortUrl() + "\"";
        assertTrue(eventually(Duration.ofSeconds(25), () -> anyEvent("a", "event:click", slugJson), b -> b),
                "no click event for " + l.shortUrl() + ": " + events("a"));
        assertTrue(anyEvent("a", slugJson, "\"suspicious\":false"), events("a").toString());
    }

    @Test
    void botClickIsPushedAsSuspicious() {
        Link l = newLink(TARGET + "?livebot=" + rnd());
        startStream("a");
        assertTrue(eventually(Duration.ofSeconds(15), () -> anyEvent("a", "event:connected"), b -> b));
        try {
            userAgent("Googlebot/2.1");
            hit(l.shortUrl());
        } finally {
            userAgent(HUMAN_UA);
        }
        String slugJson = "\"shortUrl\":\"" + l.shortUrl() + "\"";
        assertTrue(eventually(Duration.ofSeconds(25), () -> anyEvent("a", "event:click", slugJson, "\"suspicious\":true"), b -> b),
                "no suspicious click event: " + events("a"));
    }

    @Test
    void fourthConnectionEvictsTheOldestOne() {
        for (String id : new String[]{"s1", "s2", "s3"}) {
            startStream(id);
            assertTrue(eventually(Duration.ofSeconds(15), () -> anyEvent(id, "event:connected"), b -> b));
        }
        startStream("s4");
        assertTrue(eventually(Duration.ofSeconds(15), () -> (Boolean) stream("s1").get("done"), b -> b), "oldest stream should be closed");
        assertFalse((Boolean) stream("s4").get("done"));
        assertFalse((Boolean) stream("s2").get("done"));
    }
}