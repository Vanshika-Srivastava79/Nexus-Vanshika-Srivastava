package com.nexus.service;

import com.nexus.model.EventType;
import com.nexus.model.Job;
import com.nexus.model.JobStatus;
import com.nexus.model.Severity;
import com.nexus.repository.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Startup Recovery Service — runs once on every NEXUS boot.
 *
 * Problem: If NEXUS stops (crash or graceful) while jobs are in PROCESSING state,
 * those jobs could be permanently stuck because the worker that was processing them
 * no longer exists. Without intervention, these jobs would never reach a terminal state.
 *
 * Solution: On startup, scan for all PROCESSING jobs. For each one:
 *   - If attempts remaining: return to QUEUED so a live worker can pick it up.
 *   - If no attempts remaining: move to DEAD_LETTERED.
 *
 * A JOB_INTERRUPTED event is recorded for every recovered job, making the interruption
 * visible in the operator timeline.
 *
 * This service must complete before WorkerManager starts the worker threads.
 * The @DependsOn annotation on WorkerManager ensures this ordering.
 */
@Service("startupRecoveryService")
public class StartupRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(StartupRecoveryService.class);

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private EventService eventService;

    @Value("${nexus.job.max-attempts:3}")
    private int defaultMaxAttempts;

    /**
     * Recover all jobs that were left in PROCESSING when NEXUS last stopped.
     * Called by WorkerManager before starting worker threads.
     *
     * @return the number of jobs recovered
     */
    @Transactional
    public int recoverInterruptedJobs() {
        List<Job> interrupted = jobRepository.findByStatus(JobStatus.PROCESSING);

        if (interrupted.isEmpty()) {
            log.info("[StartupRecovery] No interrupted jobs found.");
            return 0;
        }

        log.warn("[StartupRecovery] Found {} job(s) in PROCESSING state — NEXUS was stopped mid-flight.",
                interrupted.size());

        int recovered = 0;
        int deadLettered = 0;

        for (Job job : interrupted) {
            String before = snap(job);
            String worker = job.getAssignedWorker();

            if (job.getAttemptCount() < job.getMaxAttempts()) {
                // Return to QUEUED — a running worker will pick it up
                job.setStatus(JobStatus.QUEUED);
                job.setAssignedWorker(null);
                job.setUpdatedAt(Instant.now());
                jobRepository.save(job);

                eventService.record(
                        EventType.JOB_INTERRUPTED, Severity.WARN,
                        job.getId(), worker, null,
                        String.format(
                                "Job %s was PROCESSING (assigned to %s) when NEXUS stopped. " +
                                "Returned to QUEUED. Attempt %d/%d used.",
                                job.getId(), worker, job.getAttemptCount(), job.getMaxAttempts()),
                        before, snap(job));

                log.warn("[StartupRecovery] Job {} → QUEUED (attempts {}/{})",
                        job.getId(), job.getAttemptCount(), job.getMaxAttempts());
                recovered++;
            } else {
                // No retries left — move to DEAD_LETTERED
                job.setStatus(JobStatus.DEAD_LETTERED);
                job.setLastError("Job interrupted at NEXUS restart; retry limit already reached.");
                job.setUpdatedAt(Instant.now());
                jobRepository.save(job);

                eventService.record(
                        EventType.JOB_INTERRUPTED, Severity.ERROR,
                        job.getId(), worker, null,
                        String.format(
                                "Job %s was PROCESSING when NEXUS stopped and has exhausted all %d attempt(s). " +
                                "Moved to DEAD_LETTERED. Operator action required.",
                                job.getId(), job.getMaxAttempts()),
                        before, snap(job));

                log.error("[StartupRecovery] Job {} → DEAD_LETTERED (attempts exhausted)", job.getId());
                deadLettered++;
            }
        }

        // Record a summary event on the timeline
        eventService.record(
                EventType.OPERATOR_ACTION, Severity.WARN,
                null, null, null,
                String.format(
                        "Startup recovery complete: %d job(s) returned to QUEUED, " +
                        "%d job(s) moved to DEAD_LETTERED (retry limit reached).",
                        recovered, deadLettered));

        log.warn("[StartupRecovery] Done. Recovered={}, DeadLettered={}", recovered, deadLettered);
        return recovered + deadLettered;
    }

    /** Minimal JSON snapshot of a job for before/after state recording. */
    private String snap(Job job) {
        return String.format(
                "{\"id\":\"%s\",\"status\":\"%s\",\"attemptCount\":%d,\"assignedWorker\":\"%s\"}",
                job.getId(), job.getStatus(), job.getAttemptCount(),
                job.getAssignedWorker() != null ? job.getAssignedWorker() : "null");
    }
}
