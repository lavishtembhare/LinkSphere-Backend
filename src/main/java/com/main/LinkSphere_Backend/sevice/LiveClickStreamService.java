package com.main.LinkSphere_Backend.sevice;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.main.LinkSphere_Backend.events.ClickRecordedEvent;
import jakarta.annotation.PreDestroy;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
public class LiveClickStreamService {

    private static final long EMITTER_TIMEOUT_MS = 4 * 60 * 1000L;
    private static final int MAX_CONNECTIONS_PER_USER = 3;

    private final Map<String, List<SseEmitter>> emittersByUsername = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private final ThreadPoolExecutor sender = new ThreadPoolExecutor(
            2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(200),
            runnable -> {
                Thread thread = new Thread(runnable, "live-click-sender");
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.DiscardPolicy());

    public synchronized SseEmitter subscribe(String username) {
        List<SseEmitter> userEmitters =
                emittersByUsername.computeIfAbsent(username, key -> new CopyOnWriteArrayList<>());

        while (userEmitters.size() >= MAX_CONNECTIONS_PER_USER) {
            userEmitters.remove(0).complete();
        }

        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        userEmitters.add(emitter);

        emitter.onCompletion(() -> remove(username, emitter));
        emitter.onTimeout(emitter::complete);
        emitter.onError(error -> remove(username, emitter));

        try {
            emitter.send(SseEmitter.event().name("connected").data("ok"));
        } catch (IOException e) {
            remove(username, emitter);
        }
        return emitter;
    }

    private synchronized void remove(String username, SseEmitter emitter) {
        List<SseEmitter> userEmitters = emittersByUsername.get(username);
        if (userEmitters == null) return;
        userEmitters.remove(emitter);
        if (userEmitters.isEmpty()) {
            emittersByUsername.remove(username);
        }
    }

    @KafkaListener(
            topics = "${app.kafka.topic.clicks:link-clicks}",
            // a unique group per instance, so every instance receives every click event
            groupId = "#{'${spring.kafka.consumer.group-id:linksphere-live-clicks}-' + T(java.util.UUID).randomUUID().toString()}"
    )
    public void onClickRecorded(String payload) {
        ClickRecordedEvent event;
        try {
            event = objectMapper.readValue(payload, ClickRecordedEvent.class);
        } catch (Exception e) {
            System.err.println("Failed to deserialize Kafka click event: " + e.getMessage());
            return;
        }

        List<SseEmitter> watchers = emittersByUsername.get(event.ownerUsername());
        if (watchers == null || watchers.isEmpty()) {
            return;
        }
        sender.execute(() -> push(event, watchers));
    }

    private void push(ClickRecordedEvent event, List<SseEmitter> watchers) {
        String json;
        try {
            json = objectMapper.writeValueAsString(Map.of(
                    "shortUrl", event.shortUrl(),
                    "clickedAt", event.clickedAt().toString(),
                    "suspicious", event.suspicious(),
                    "totalClicks", event.totalClicks()));
        } catch (Exception e) {
            return;
        }
        for (SseEmitter emitter : watchers) {
            try {
                emitter.send(SseEmitter.event().name("click").data(json));
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        }
    }

    @Scheduled(fixedRate = 25_000)
    public void heartbeat() {
        emittersByUsername.values().forEach(list -> {
            for (SseEmitter emitter : list) {
                try {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                } catch (Exception e) {
                    emitter.completeWithError(e);
                }
            }
        });
    }

    @PreDestroy
    public void shutdown() {
        sender.shutdownNow();
    }
}