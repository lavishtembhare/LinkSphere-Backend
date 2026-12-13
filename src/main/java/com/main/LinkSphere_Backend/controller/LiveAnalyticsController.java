package com.main.LinkSphere_Backend.controller;

import com.main.LinkSphere_Backend.sevice.LiveClickStreamService;
import lombok.AllArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.security.Principal;

@RestController
@RequestMapping("/api/urls")
@AllArgsConstructor
public class LiveAnalyticsController {
    private LiveClickStreamService liveClickStreamService;

    @GetMapping(value = "/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasRole('USER')")
    public ResponseEntity<SseEmitter> liveClicks(Principal principal) {
        return ResponseEntity.ok()
                .header("Cache-Control", "no-cache")
                .header("X-Accel-Buffering", "no")
                .body(liveClickStreamService.subscribe(principal.getName()));
    }
}