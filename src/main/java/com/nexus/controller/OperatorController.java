package com.nexus.controller;

import com.nexus.model.*;
import com.nexus.service.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

/**
 * Operator summary endpoint.
 *
 * GET /api/operator/summary — full system state JSON polled by the dashboard every 3s.
 *
 * This is the data contract for the operator dashboard.
 * It presents the platform's interpretation, not just raw numbers.
 */
@RestController
@RequestMapping("/api/operator")
public class OperatorController {

    @Autowired
    private JobService jobService;

    @Autowired
    private WorkerManager workerManager;

    @Autowired
    private EventService eventService;

    @Autowired
    private ReleaseService releaseService;

    @Autowired
    private ConsistencyService consistencyService;

    @Autowired
    private RecoveryService recoveryService;

    /**
     * Full system state for the operator dashboard.
     */
    @GetMapping("/summary")
    public Map<String, Object> getSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("timestamp", Instant.now().toString());

        // ── Jobs ─────────────────────────────────────────────────────────
        Map<String, Long> jobStats = jobService.getStats();
        summary.put("jobs", jobStats);

        // ── Workers ───────────────────────────────────────────────────────
        List<Worker> workers = workerManager.getAllWorkers();
        summary.put("workers", workers);

        // ── Releases ──────────────────────────────────────────────────────
        List<Release> releases = releaseService.getAllReleases();
        summary.put("releases", releases);
        Optional<Release> latestRelease = releaseService.getLatestRelease();
        summary.put("latestRelease", latestRelease.orElse(null));

        // ── Consistency ──────────────────────────────────────────────────
        List<ConsistencyRecord> consistencyRecords = consistencyService.getAllRecords();
        summary.put("consistency", consistencyRecords);
        summary.put("dependencyDown", consistencyService.isDependencyDown());

        // ── Recovery ─────────────────────────────────────────────────────
        summary.put("recoveryActive", recoveryService.isRecoveryActive());
        summary.put("recoveryRateLimit", recoveryService.getRateLimitJobsPerSec());
        summary.put("recoveryJobsProcessed", recoveryService.getRecoveredJobCount());

        // ── Recent jobs (for operator lifecycle view) ─────────────────────
        List<Job> allJobs = jobService.getAllJobs();
        summary.put("recentJobs", allJobs.subList(0, Math.min(12, allJobs.size())));

        // ── System health interpretation ──────────────────────────────────
        long outOfService = workers.stream()
                .filter(w -> w.getStatus() == WorkerStatus.OUT_OF_SERVICE).count();
        long crashed = workers.stream()
                .filter(w -> w.getStatus() == WorkerStatus.CRASHED ||
                             w.getStatus() == WorkerStatus.RESTARTING).count();
        long deadLettered = jobStats.getOrDefault("DEAD_LETTERED", 0L);

        boolean releaseDegraded = releases.stream()
                .anyMatch(r -> r.getStatus() == ReleaseStatus.DEGRADED || r.getStatus() == ReleaseStatus.FAILED);

        boolean consistencyProblem = consistencyRecords.stream()
                .anyMatch(c -> c.getStatus() != ConsistencyStatus.CONSISTENT);

        String systemStatus;
        String incidentSummary = null;
        String operatorAction = null;

        if (outOfService > 0) {
            systemStatus = "CRITICAL";
            incidentSummary = outOfService + " worker(s) OUT_OF_SERVICE. Restart budget exhausted.";
            operatorAction = "Recover the out-of-service worker(s), then verify the event timeline.";
        } else if (releaseDegraded) {
            systemStatus = "DEGRADED";
            incidentSummary = "Release " + (latestRelease.isPresent() ? latestRelease.get().getVersion() : "") +
                    " is DEGRADED — worker failures during watch/probation.";
            operatorAction = "One-action rollback to the previous version is available on the Releases panel.";
        } else if (crashed > 0) {
            systemStatus = "DEGRADED";
            incidentSummary = crashed + " worker(s) CRASHED or RESTARTING. NEXUS is attempting bounded recovery.";
            operatorAction = "Watch restart attempts. If a worker hits the limit it becomes OUT_OF_SERVICE.";
        } else if (consistencyService.isDependencyDown()) {
            systemStatus = "DEGRADED";
            incidentSummary = "Source inventory dependency UNAVAILABLE. Serving last-known cache (honest degraded mode).";
            operatorAction = "Restore the dependency when available. Do not treat cache as authoritative source.";
        } else if (consistencyProblem) {
            systemStatus = "DEGRADED";
            incidentSummary = "Inventory consistency problem detected (mismatch and/or stale cache).";
            operatorAction = "Inspect Consistency panel and timeline. Auto-repair may run; escalate if it keeps recurring.";
        } else if (recoveryService.isRecoveryActive()) {
            systemStatus = "RECOVERING";
            incidentSummary = "Rate-limited backlog recovery active at " +
                    recoveryService.getRateLimitJobsPerSec() + " job(s)/sec. Processed so far: " +
                    recoveryService.getRecoveredJobCount() + ".";
            operatorAction = "Wait for the backlog to drain, or stop recovery from Failure Controls.";
        } else if (deadLettered > 0) {
            systemStatus = "DEGRADED";
            incidentSummary = deadLettered + " job(s) in DEAD_LETTERED state. Review required.";
            operatorAction = "Inspect dead-lettered jobs in the timeline and decide on manual follow-up.";
        } else {
            systemStatus = "HEALTHY";
            incidentSummary = "All workers running. No active incidents.";
            operatorAction = "Create a job to demonstrate the happy path, or use Failure Controls for scenarios.";
        }

        summary.put("systemStatus", systemStatus);
        summary.put("incidentSummary", incidentSummary);
        summary.put("operatorAction", operatorAction);

        // ── Recent events (last 30 for dashboard timeline widget) ─────────
        List<Event> timeline = eventService.getTimeline();
        summary.put("recentEvents", timeline.subList(0, Math.min(30, timeline.size())));

        return summary;
    }
}
