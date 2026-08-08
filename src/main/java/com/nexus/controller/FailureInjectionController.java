package com.nexus.controller;

import com.nexus.model.Release;
import com.nexus.model.WorkerFailureMode;
import com.nexus.service.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Failure Injection Controller — deliberate failure triggers for reviewer demonstration.
 *
 * Demonstrates all 12 required reviewer scenarios:
 * 1. Kill a worker mid-processing: POST /api/inject/worker/{id}/kill
 * 2. Stop/restart NEXUS: Tested by restarting JVM
 * 3. Worker crash on start: POST /api/inject/worker/{id}/mode (CRASH_ON_START)
 * 4. Slow worker: POST /api/inject/worker/{id}/mode (SLOW)
 * 5. Duplicate job delivery: POST /api/inject/job/duplicate
 * 6. Deploy bad release: POST /api/inject/release/bad
 * 7. Rollback release: POST /api/releases/{id}/rollback
 * 8. Cache mismatch: POST /api/inject/consistency/mismatch
 * 9. Stale cache: POST /api/inject/consistency/stale
 * 10. Dependency down: POST /api/inject/dependency/down
 * 11. Create backlog: POST /api/inject/backlog/create
 * 12. Rate-limited recovery: POST /api/inject/recovery/start
 */
@RestController
@RequestMapping("/api/inject")
public class FailureInjectionController {

    @Autowired
    private WorkerManager workerManager;

    @Autowired
    private JobService jobService;

    @Autowired
    private ReleaseService releaseService;

    @Autowired
    private ConsistencyService consistencyService;

    @Autowired
    private RecoveryService recoveryService;

    /** 1. Kill worker mid-processing */
    @PostMapping("/worker/{id}/kill")
    public ResponseEntity<Map<String, String>> killWorker(@PathVariable String id) {
        try {
            workerManager.signalCrash(id);
            return ResponseEntity.ok(Map.of(
                    "action", "CRASH_SIGNAL_SENT",
                    "workerId", id,
                    "message", "Crash signal sent to " + id + ". Worker will crash on next cycle."));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 3 & 4. Set worker failure mode (NORMAL, SLOW, CRASH, CRASH_ON_START) */
    @PostMapping("/worker/{id}/mode")
    public ResponseEntity<Map<String, String>> setWorkerMode(
            @PathVariable String id,
            @RequestBody Map<String, String> body) {
        try {
            String modeStr = body.getOrDefault("mode", "NORMAL").toUpperCase();
            WorkerFailureMode mode = WorkerFailureMode.valueOf(modeStr);
            workerManager.setFailureMode(id, mode);
            return ResponseEntity.ok(Map.of(
                    "action", "FAILURE_MODE_SET",
                    "workerId", id,
                    "mode", mode.name(),
                    "message", "Failure mode for " + id + " set to " + mode.name() + "."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Invalid mode. Valid values: NORMAL, SLOW, CRASH, CRASH_ON_START"));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 5. Deliver duplicate job */
    @PostMapping("/job/duplicate")
    public ResponseEntity<?> duplicateJob(@RequestBody Map<String, String> body) {
        String jobId = body.get("jobId");
        if (jobId == null || jobId.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "jobId is required"));
        }

        return jobService.getJobById(jobId)
                .map(existingJob -> {
                    JobService.AcceptResult result =
                            jobService.acceptJob(jobId, existingJob.getType(), existingJob.getPayload());
                    return ResponseEntity.ok(Map.of(
                            "action", "DUPLICATE_SUBMITTED",
                            "jobId", jobId,
                            "duplicate", result.duplicate(),
                            "message", "Job " + jobId + " resubmitted. DUPLICATE_DETECTED event recorded. No second work item created."));
                })
                .orElse(ResponseEntity.badRequest().body(Map.of("error", "Job not found: " + jobId)));
    }

    /** 6. Deploy a bad release that triggers worker crashes */
    @PostMapping("/release/bad")
    public ResponseEntity<?> deployBadRelease() {
        try {
            Release release = releaseService.prepareRelease("v2-bad", "v1", 60);
            releaseService.deployRelease(release.getId());

            // Make worker-2 crash during probation window to trigger degradation
            workerManager.setFailureMode("worker-2", WorkerFailureMode.CRASH);

            return ResponseEntity.ok(Map.of(
                    "action", "BAD_RELEASE_DEPLOYED",
                    "releaseId", release.getId(),
                    "version", "v2-bad",
                    "message", "Bad release v2-bad deployed. worker-2 set to CRASH mode to trigger release degradation."));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 8. Cache mismatch */
    @PostMapping("/consistency/mismatch")
    public ResponseEntity<?> injectMismatch(@RequestBody Map<String, Object> body) {
        String key = body.getOrDefault("itemKey", "SKU-101").toString();
        int cacheVal = body.containsKey("cacheValue")
                ? Integer.parseInt(body.get("cacheValue").toString())
                : 52; // source is 50

        consistencyService.injectMismatch(key, cacheVal);
        return ResponseEntity.ok(Map.of(
                "action", "MISMATCH_INJECTED",
                "itemKey", key,
                "cacheValue", cacheVal,
                "message", "Cache mismatch injected for " + key + " (Cache=" + cacheVal + ", Source=50)."));
    }

    /** 9. Cache stale */
    @PostMapping("/consistency/stale")
    public ResponseEntity<?> injectStale(@RequestBody Map<String, Object> body) {
        String key = body.getOrDefault("itemKey", "SKU-101").toString();
        int ageMins = body.containsKey("ageMinutes")
                ? Integer.parseInt(body.get("ageMinutes").toString())
                : 8; // max is 5 mins

        consistencyService.injectStale(key, ageMins);
        return ResponseEntity.ok(Map.of(
                "action", "STALE_INJECTED",
                "itemKey", key,
                "ageMinutes", ageMins,
                "message", "Stale cache injected for " + key + " (Age: " + ageMins + "m, Max: 5m)."));
    }

    /** 10. Dependency down */
    @PostMapping("/dependency/down")
    public ResponseEntity<?> dependencyDown() {
        consistencyService.setDependencyDown(true);
        return ResponseEntity.ok(Map.of(
                "action", "DEPENDENCY_DOWN",
                "message", "Source inventory dependency marked UNAVAILABLE. System serving degraded stale cache."));
    }

    @PostMapping("/dependency/up")
    public ResponseEntity<?> dependencyUp() {
        consistencyService.setDependencyDown(false);
        return ResponseEntity.ok(Map.of(
                "action", "DEPENDENCY_UP",
                "message", "Source inventory dependency RESTORED. System returned to NORMAL."));
    }

    /** 11. Create backlog */
    @PostMapping("/backlog/create")
    public ResponseEntity<Map<String, Object>> createBacklog(@RequestBody Map<String, Object> body) {
        int count = body.containsKey("count")
                ? Integer.parseInt(body.get("count").toString())
                : 50;
        String type = body.containsKey("type") ? body.get("type").toString() : "BACKLOG_JOB";

        count = Math.min(count, 500);
        int created = jobService.createBulkJobs(count, type);

        return ResponseEntity.ok(Map.of(
                "action", "BACKLOG_CREATED",
                "jobsCreated", created,
                "type", type,
                "message", created + " jobs queued to simulate backlog."));
    }

    /** 12. Controlled backlog recovery */
    @PostMapping("/recovery/start")
    public ResponseEntity<?> startRecovery() {
        recoveryService.startRecovery();
        return ResponseEntity.ok(Map.of(
                "action", "RECOVERY_STARTED",
                "rateLimit", recoveryService.getRateLimitJobsPerSec(),
                "message", "Rate-limited recovery started at " + recoveryService.getRateLimitJobsPerSec() +
                        " jobs/sec. Workers will throttle between jobs until backlog is drained."));
    }

    @PostMapping("/recovery/stop")
    public ResponseEntity<?> stopRecovery() {
        recoveryService.stopRecovery();
        return ResponseEntity.ok(Map.of(
                "action", "RECOVERY_STOPPED",
                "message", "Rate-limited recovery stopped. Normal processing speed resumed."));
    }
}
