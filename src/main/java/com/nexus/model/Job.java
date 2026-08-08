package com.nexus.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * A unit of background work managed by NEXUS.
 *
 * NEXUS guarantees:
 *   - Once accepted, a job reaches a terminal state (COMPLETED or DEAD_LETTERED).
 *   - The job's state and attempt count survive a NEXUS restart (stored in H2 file DB).
 *   - Duplicate submissions of the same id are detected and ignored.
 *
 * The id field is the client-supplied idempotency key (UUID format recommended).
 */
@Entity
@Table(name = "jobs", indexes = {
    @Index(name = "idx_jobs_status", columnList = "status"),
    @Index(name = "idx_jobs_assigned_worker", columnList = "assigned_worker"),
    @Index(name = "idx_jobs_retry_after", columnList = "retry_after")
})
public class Job {

    /** Client-supplied idempotency key. Used to detect duplicate submissions. */
    @Id
    @Column(length = 100)
    private String id;

    /** Describes what kind of work this is (e.g., "PROCESS_ORDER", "SEND_NOTIFICATION"). */
    @Column(nullable = false, length = 100)
    private String type;

    /** Small JSON payload describing the work. Stored as text. */
    @Column(columnDefinition = "TEXT")
    private String payload;

    /** Current lifecycle state of the job. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private JobStatus status;

    /** Number of processing attempts made so far. Persisted so restarts don't reset it. */
    @Column(nullable = false)
    private int attemptCount = 0;

    /** Maximum processing attempts before the job is DEAD_LETTERED. */
    @Column(nullable = false)
    private int maxAttempts = 3;

    /** Worker id that is currently (or most recently was) processing this job. */
    @Column(name = "assigned_worker", length = 50)
    private String assignedWorker;

    /** The error message from the most recent failed processing attempt. */
    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    /**
     * For RETRY_SCHEDULED jobs: the earliest time NEXUS may re-assign this job.
     * Null for jobs that are not scheduled for retry.
     */
    @Column(name = "retry_after")
    private Instant retryAfter;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // ── Getters and setters ───────────────────────────────────────────────

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }

    public JobStatus getStatus() { return status; }
    public void setStatus(JobStatus status) { this.status = status; }

    public int getAttemptCount() { return attemptCount; }
    public void setAttemptCount(int attemptCount) { this.attemptCount = attemptCount; }

    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }

    public String getAssignedWorker() { return assignedWorker; }
    public void setAssignedWorker(String assignedWorker) { this.assignedWorker = assignedWorker; }

    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }

    public Instant getRetryAfter() { return retryAfter; }
    public void setRetryAfter(Instant retryAfter) { this.retryAfter = retryAfter; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
