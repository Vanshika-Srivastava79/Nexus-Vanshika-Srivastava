package com.nexus.service;

import com.nexus.model.EventType;
import com.nexus.model.Job;
import com.nexus.model.JobStatus;
import com.nexus.model.Severity;
import com.nexus.repository.EventRepository;
import com.nexus.repository.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Job lifecycle service — the authoritative source for all job state transitions.
 *
 * Rules enforced here:
 *   - Idempotency: submitting the same job id twice is safe (DUPLICATE_DETECTED).
 *   - Retry limit: jobs are retried up to maxAttempts times with exponential backoff.
 *   - Dead-lettering: jobs that exhaust retries reach DEAD_LETTERED (never disappear).
 *   - Worker crash recovery: PROCESSING jobs for a crashed worker return to QUEUED.
 *
 * All state transitions produce Event records via EventService.
 */
@Service
public class JobService {

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private EventService eventService;

    @Autowired
    private EventRepository eventRepository;

    @Value("${nexus.job.max-attempts:3}")
    private int defaultMaxAttempts;

    @Value("${nexus.job.retry-delay-base-ms:2000}")
    private long retryDelayBaseMs;

    // ── Job submission ────────────────────────────────────────────────────

    /**
     * Result of job acceptance — distinguishes a new job from a duplicate delivery.
     */
    public record AcceptResult(Job job, boolean duplicate) {}

    /**
     * Accept a new job. Idempotent: if the id already exists, returns the existing
     * job and records a DUPLICATE_DETECTED event instead of creating a duplicate.
     *
     * @param id      Client-supplied idempotency key (UUID recommended)
     * @param type    Describes the kind of work (e.g., "PROCESS_ORDER")
     * @param payload Small JSON body describing the work
     * @return        AcceptResult with the Job (new or existing) and duplicate flag
     */
    @Transactional
    public AcceptResult acceptJob(String id, String type, String payload) {
        // Idempotency check
        if (id != null && !id.isBlank()) {
            Optional<Job> existing = jobRepository.findById(id);
            if (existing.isPresent()) {
                Job dup = existing.get();
                eventService.record(
                        EventType.DUPLICATE_DETECTED, Severity.WARN,
                        id, null, null,
                        String.format(
                                "Duplicate submission: job %s was already received. " +
                                "Current status: %s. Second delivery ignored — no duplicate work created.",
                                id, dup.getStatus()));
                log.warn("[JobService] Duplicate submission for job {} (status={})", id, dup.getStatus());
                return new AcceptResult(dup, true);
            }
        }

        // Generate id if not provided
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }

        Instant now = Instant.now();
        Job job = new Job();
        job.setId(id);
        job.setType(type != null ? type : "UNKNOWN");
        job.setPayload(payload);
        job.setStatus(JobStatus.ACCEPTED);
        job.setAttemptCount(0);
        job.setMaxAttempts(defaultMaxAttempts);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        jobRepository.save(job);

        eventService.record(
                EventType.JOB_ACCEPTED, Severity.INFO,
                id, null, null,
                String.format("Job %s accepted. Type: %s. Payload: %s",
                        id, job.getType(),
                        payload != null && payload.length() > 80 ? payload.substring(0, 80) + "…" : payload));

        // Immediately transition to QUEUED
        job.setStatus(JobStatus.QUEUED);
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);

        eventService.record(
                EventType.JOB_QUEUED, Severity.INFO,
                id, null, null,
                String.format("Job %s queued and waiting for a worker.", id));

        log.info("[JobService] Job {} accepted and queued (type={})", id, type);
        return new AcceptResult(job, false);
    }

    // ── Worker assignment ─────────────────────────────────────────────────

    /**
     * Attempt to pick the next available job for a worker.
     *
     * Prioritises:
     *   1. RETRY_SCHEDULED jobs whose backoff delay has elapsed (oldest retry first).
     *   2. QUEUED jobs (oldest first, FIFO).
     *
     * Synchronized to prevent two workers from picking the same job.
     * Safe for multi-threaded callers within this JVM.
     *
     * @param workerId The worker requesting a job
     * @return         The assigned Job, or null if no work is available
     */
    @Transactional
    public synchronized Job pickNextJob(String workerId) {
        Instant now = Instant.now();
        Job job = null;

        // 1. Check for retry-ready jobs first
        Optional<Job> retryJob = jobRepository
                .findFirstByStatusAndRetryAfterBeforeOrderByRetryAfterAsc(JobStatus.RETRY_SCHEDULED, now);
        if (retryJob.isPresent()) {
            job = retryJob.get();
        } else {
            // 2. Take the oldest queued job
            Optional<Job> queued = jobRepository.findFirstByStatusOrderByCreatedAtAsc(JobStatus.QUEUED);
            if (queued.isPresent()) {
                job = queued.get();
            }
        }

        if (job == null) {
            return null; // No work available
        }

        String before = snap(job);
        job.setStatus(JobStatus.PROCESSING);
        job.setAssignedWorker(workerId);
        job.setAttemptCount(job.getAttemptCount() + 1);
        job.setRetryAfter(null);
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);

        eventService.record(
                EventType.JOB_ASSIGNED, Severity.INFO,
                job.getId(), workerId, null,
                String.format(
                        "Job %s assigned to %s. Attempt %d/%d.",
                        job.getId(), workerId, job.getAttemptCount(), job.getMaxAttempts()),
                before, snap(job));

        log.debug("[JobService] Job {} → PROCESSING (worker={}, attempt={}/{})",
                job.getId(), workerId, job.getAttemptCount(), job.getMaxAttempts());
        return job;
    }

    // ── Job completion ────────────────────────────────────────────────────

    /**
     * Mark a job as successfully completed.
     *
     * @param jobId    The job that was processed
     * @param workerId The worker that completed it
     */
    @Transactional
    public void completeJob(String jobId, String workerId) {
        Job job = jobRepository.findById(jobId).orElse(null);
        if (job == null) {
            log.warn("[JobService] completeJob called for unknown job: {}", jobId);
            return;
        }

        String before = snap(job);
        job.setStatus(JobStatus.COMPLETED);
        job.setUpdatedAt(Instant.now());
        jobRepository.save(job);

        eventService.record(
                EventType.JOB_COMPLETED, Severity.INFO,
                jobId, workerId, null,
                String.format(
                        "Job %s completed successfully by %s on attempt %d.",
                        jobId, workerId, job.getAttemptCount()),
                before, snap(job));

        log.info("[JobService] Job {} COMPLETED by {}", jobId, workerId);
    }

    // ── Job failure and retry ─────────────────────────────────────────────

    /**
     * Record a job processing failure.
     *
     * If attempts remain: schedule a retry with exponential backoff.
     * If attempts exhausted: move to DEAD_LETTERED.
     *
     * Backoff schedule (base=2000ms):
     *   Attempt 1 failure → retry in 2s
     *   Attempt 2 failure → retry in 4s
     *   Attempt 3 failure → DEAD_LETTERED
     *
     * @param jobId    The job that failed
     * @param workerId The worker that failed it
     * @param reason   Human-readable failure reason
     */
    @Transactional
    public void failJob(String jobId, String workerId, String reason) {
        Job job = jobRepository.findById(jobId).orElse(null);
        if (job == null) {
            log.warn("[JobService] failJob called for unknown job: {}", jobId);
            return;
        }

        String before = snap(job);
        job.setLastError(reason);
        job.setUpdatedAt(Instant.now());

        if (job.getAttemptCount() < job.getMaxAttempts()) {
            // Exponential backoff: base * 2^(attempt-1)
            // Attempt 1 → 2s, attempt 2 → 4s, attempt 3 → 8s (if maxAttempts > 3)
            long delayMs = retryDelayBaseMs * (1L << (job.getAttemptCount() - 1));
            Instant retryAfter = Instant.now().plusMillis(delayMs);

            job.setStatus(JobStatus.RETRY_SCHEDULED);
            job.setRetryAfter(retryAfter);
            jobRepository.save(job);

            eventService.record(
                    EventType.JOB_RETRY_SCHEDULED, Severity.WARN,
                    jobId, workerId, null,
                    String.format(
                            "Job %s failed on attempt %d/%d. Retry in %ds. Reason: %s",
                            jobId, job.getAttemptCount(), job.getMaxAttempts(),
                            delayMs / 1000, reason),
                    before, snap(job));

            log.warn("[JobService] Job {} → RETRY_SCHEDULED (attempt={}/{}, delay={}ms)",
                    jobId, job.getAttemptCount(), job.getMaxAttempts(), delayMs);
        } else {
            // Exhausted all attempts
            job.setStatus(JobStatus.DEAD_LETTERED);
            jobRepository.save(job);

            eventService.record(
                    EventType.JOB_DEAD_LETTERED, Severity.ERROR,
                    jobId, workerId, null,
                    String.format(
                            "Job %s has exhausted all %d attempt(s) and is now DEAD_LETTERED. " +
                            "Operator action required. Last error: %s",
                            jobId, job.getMaxAttempts(), reason),
                    before, snap(job));

            log.error("[JobService] Job {} → DEAD_LETTERED (attempts exhausted)", jobId);
        }
    }

    // ── Crash recovery ────────────────────────────────────────────────────

    /**
     * Re-queue all PROCESSING jobs that were assigned to a crashed worker.
     *
     * These jobs are returned to QUEUED (not RETRY_SCHEDULED) because the failure
     * was infrastructure-level, not a logical job failure. The attempt count is NOT
     * incremented — the worker never actually processed the job.
     *
     * This is called by WorkerManager when a worker crash is detected.
     *
     * @param workerId The crashed worker
     * @param reason   Why the worker crashed
     */
    @Transactional
    public void requeueJobsForCrashedWorker(String workerId, String reason) {
        List<Job> orphaned = jobRepository.findByStatusAndAssignedWorker(
                JobStatus.PROCESSING, workerId);

        if (orphaned.isEmpty()) {
            return;
        }

        log.warn("[JobService] Re-queuing {} job(s) from crashed worker {}", orphaned.size(), workerId);

        for (Job job : orphaned) {
            String before = snap(job);

            // pickNextJob already incremented attemptCount when assigning.
            // Infrastructure crash is not a logical job failure — roll the attempt back
            // so the retry budget is preserved for real processing failures.
            if (job.getAttemptCount() > 0) {
                job.setAttemptCount(job.getAttemptCount() - 1);
            }

            job.setStatus(JobStatus.QUEUED);
            job.setAssignedWorker(null);
            job.setLastError("Worker " + workerId + " crashed: " + reason);
            job.setUpdatedAt(Instant.now());
            jobRepository.save(job);

            eventService.record(
                    EventType.JOB_FAILED, Severity.WARN,
                    job.getId(), workerId, null,
                    String.format(
                            "Job %s returned to QUEUED after worker %s crashed. " +
                            "Attempt rolled back to %d/%d (infrastructure failure, not job failure). Reason: %s",
                            job.getId(), workerId, job.getAttemptCount(),
                            job.getMaxAttempts(), reason),
                    before, snap(job));
        }
    }

    // ── Bulk operations for failure injection ─────────────────────────────

    /**
     * Create multiple queued jobs for backlog demonstration.
     * Used by the failure injection controller.
     *
     * @param count Number of jobs to create
     * @param type  Job type label
     * @return Number of jobs created
     */
    @Transactional
    public int createBulkJobs(int count, String type) {
        Instant now = Instant.now();
        for (int i = 0; i < count; i++) {
            Job job = new Job();
            job.setId(UUID.randomUUID().toString());
            job.setType(type != null ? type : "BULK_JOB");
            job.setPayload("{\"bulk\":true,\"seq\":" + i + "}");
            job.setStatus(JobStatus.QUEUED);
            job.setAttemptCount(0);
            job.setMaxAttempts(defaultMaxAttempts);
            job.setCreatedAt(now);
            job.setUpdatedAt(now);
            jobRepository.save(job);
        }

        eventService.record(
                EventType.OPERATOR_ACTION, Severity.INFO,
                null, null, null,
                String.format("Failure injection: %d bulk job(s) of type '%s' created to simulate backlog.", count, type));

        log.info("[JobService] Created {} bulk jobs (type={})", count, type);
        return count;
    }

    // ── Queries ───────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Job> getAllJobs() {
        return jobRepository.findAllByOrderByCreatedAtDesc();
    }

    @Transactional(readOnly = true)
    public List<Job> getJobsByStatus(JobStatus status) {
        return jobRepository.findByStatus(status);
    }

    @Transactional(readOnly = true)
    public Optional<Job> getJobById(String id) {
        return jobRepository.findById(id);
    }

    @Transactional(readOnly = true)
    public Map<String, Long> getStats() {
        Map<String, Long> stats = new HashMap<>();
        for (JobStatus status : JobStatus.values()) {
            // DUPLICATE_DETECTED is an event, not a persisted job status.
            // Keep the key for dashboard compatibility but populate from events below.
            if (status == JobStatus.DUPLICATE_DETECTED) {
                continue;
            }
            stats.put(status.name(), jobRepository.countByStatus(status));
        }

        // Duplicate deliveries are counted from audit events (idempotency path)
        stats.put("DUPLICATE_DETECTED", eventRepository.countByEventType(EventType.DUPLICATE_DETECTED));

        // Oldest waiting job age in seconds (useful for backlog monitoring)
        Optional<Job> oldest = jobRepository.findFirstByStatusOrderByCreatedAtAsc(JobStatus.QUEUED);
        stats.put("oldestQueuedAgeSeconds",
                oldest.map(j -> Instant.now().getEpochSecond() - j.getCreatedAt().getEpochSecond())
                      .orElse(0L));

        return stats;
    }

    /** True when there is no queued/retry/processing work left. */
    @Transactional(readOnly = true)
    public boolean isBacklogEmpty() {
        long queued = jobRepository.countByStatus(JobStatus.QUEUED);
        long retry = jobRepository.countByStatus(JobStatus.RETRY_SCHEDULED);
        long processing = jobRepository.countByStatus(JobStatus.PROCESSING);
        return queued == 0 && retry == 0 && processing == 0;
    }

    // ── Internal helpers ──────────────────────────────────────────────────

    /** Compact JSON snapshot of a job for event before/after state fields. */
    private String snap(Job job) {
        return String.format(
                "{\"id\":\"%s\",\"status\":\"%s\",\"attemptCount\":%d,\"assignedWorker\":\"%s\"}",
                job.getId(), job.getStatus(), job.getAttemptCount(),
                job.getAssignedWorker() != null ? job.getAssignedWorker() : "null");
    }
}
