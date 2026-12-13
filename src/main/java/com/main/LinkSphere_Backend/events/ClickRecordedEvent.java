package com.main.LinkSphere_Backend.events;

import java.time.LocalDateTime;

public record ClickRecordedEvent(
        String ownerUsername,
        String shortUrl,
        LocalDateTime clickedAt,
        boolean suspicious,
        int totalClicks) {}