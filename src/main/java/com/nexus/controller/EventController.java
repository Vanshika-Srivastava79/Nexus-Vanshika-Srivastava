package com.nexus.controller;

import com.nexus.model.Event;
import com.nexus.service.EventService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST controller for the NEXUS event/audit timeline.
 *
 * GET /api/events/timeline — the 200 most recent events across all subsystems
 * GET /api/events/job/{id} — events for a specific job
 * GET /api/events/release/{id} — events for a specific release
 */
@RestController
@RequestMapping("/api/events")
public class EventController {

    @Autowired
    private EventService eventService;

    /**
     * The operator timeline — 200 most recent events, all subsystems, newest first.
     * This is the single unified view connecting jobs, workers, releases, and consistency.
     */
    @GetMapping("/timeline")
    public List<Event> getTimeline() {
        return eventService.getTimeline();
    }

    /** Events for a specific job (for deep-dive on a single job). */
    @GetMapping("/job/{jobId}")
    public List<Event> getJobEvents(@PathVariable String jobId) {
        return eventService.getJobEvents(jobId);
    }

    /** Events for a specific release (for release timeline view). */
    @GetMapping("/release/{releaseId}")
    public List<Event> getReleaseEvents(@PathVariable String releaseId) {
        return eventService.getReleaseEvents(releaseId);
    }
}
