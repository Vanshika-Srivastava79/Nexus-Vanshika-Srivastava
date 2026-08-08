package com.nexus.controller;

import com.nexus.model.Event;
import com.nexus.model.Release;
import com.nexus.service.EventService;
import com.nexus.service.ReleaseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST Controller for Release Management.
 *
 * GET  /api/releases              — list all releases
 * POST /api/releases              — prepare release
 * POST /api/releases/{id}/deploy  — deploy release
 * POST /api/releases/{id}/rollback — one-action rollback
 * GET  /api/releases/{id}/timeline — correlated timeline
 */
@RestController
@RequestMapping("/api/releases")
public class ReleaseController {

    @Autowired
    private ReleaseService releaseService;

    @Autowired
    private EventService eventService;

    @GetMapping
    public List<Release> listReleases() {
        return releaseService.getAllReleases();
    }

    /**
     * Prepare a new release.
     * Body: { "version": "v2", "previousVersion": "v1", "watchPeriodSecs": 60 }
     */
    @PostMapping
    public ResponseEntity<Release> prepareRelease(@RequestBody Map<String, Object> body) {
        String version = (String) body.get("version");
        String prev = (String) body.get("previousVersion");
        Integer watchPeriod = body.get("watchPeriodSecs") != null
                ? Integer.parseInt(body.get("watchPeriodSecs").toString())
                : null;

        Release release = releaseService.prepareRelease(version, prev, watchPeriod);
        return ResponseEntity.ok(release);
    }

    /**
     * Deploy a prepared release.
     */
    @PostMapping("/{id}/deploy")
    public ResponseEntity<Release> deployRelease(@PathVariable String id) {
        Release release = releaseService.deployRelease(id);
        return ResponseEntity.ok(release);
    }

    /**
     * One-action Rollback.
     */
    @PostMapping("/{id}/rollback")
    public ResponseEntity<Release> rollbackRelease(@PathVariable String id) {
        Release release = releaseService.rollbackRelease(id);
        return ResponseEntity.ok(release);
    }

    /**
     * Correlated timeline for a specific release.
     */
    @GetMapping("/{id}/timeline")
    public List<Event> getReleaseTimeline(@PathVariable String id) {
        return eventService.getReleaseEvents(id);
    }
}
