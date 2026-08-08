package com.nexus.controller;

import com.nexus.model.Job;
import com.nexus.model.JobStatus;
import com.nexus.service.JobService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * REST controller for job management.
 *
 * POST /api/jobs          — submit a new job (idempotent on id)
 * GET  /api/jobs          — list jobs (optional ?status= filter)
 * GET  /api/jobs/stats    — job counts per status + oldest queued age
 * GET  /api/jobs/{id}     — get a specific job by id
 */
@RestController
@RequestMapping("/api/jobs")
public class JobController {

    @Autowired
    private JobService jobService;

    /**
     * Submit a job to NEXUS.
     *
     * Body: { "id": "job-101", "type": "PROCESS_ORDER", "payload": "{...}" }
     *
     * The id field is the idempotency key. If omitted, NEXUS generates a UUID.
     * Submitting the same id twice is safe — the second call returns the existing job
     * and a DUPLICATE_DETECTED event is recorded.
     *
     * Returns 201 CREATED for new jobs, 200 OK for duplicates.
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> submitJob(@RequestBody JobRequest request) {
        JobService.AcceptResult result =
                jobService.acceptJob(request.id(), request.type(), request.payload());

        Map<String, Object> body = new HashMap<>();
        body.put("job", result.job());
        body.put("duplicate", result.duplicate());
        body.put("message", result.duplicate()
                ? "Duplicate delivery ignored. Existing job returned; no second work item created."
                : "Job accepted and queued.");

        HttpStatus status = result.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(body);
    }

    /**
     * List jobs with an optional status filter.
     *
     * GET /api/jobs           — all jobs (newest first)
     * GET /api/jobs?status=QUEUED — only queued jobs
     */
    @GetMapping
    public List<Job> listJobs(@RequestParam(required = false) String status) {
        if (status != null && !status.isBlank()) {
            return jobService.getJobsByStatus(JobStatus.valueOf(status.toUpperCase()));
        }
        return jobService.getAllJobs();
    }

    /**
     * Job statistics — counts per status plus oldest queued job age.
     * Used by the operator dashboard.
     */
    @GetMapping("/stats")
    public Map<String, Long> getStats() {
        return jobService.getStats();
    }

    /**
     * Get a specific job by its id.
     */
    @GetMapping("/{id}")
    public ResponseEntity<Job> getJob(@PathVariable String id) {
        return jobService.getJobById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Request body for job submission. */
    public record JobRequest(String id, String type, String payload) {}
}
