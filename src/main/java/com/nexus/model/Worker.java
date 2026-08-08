package com.nexus.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * A simulated worker component managed by NEXUS.
 *
 * Workers are managed threads within the NEXUS JVM (not independent OS processes).
 * Their failure mode and restart count are stored in the database so they survive
 * a NEXUS restart — meaning a CRASH_ON_START mode set before restart is still active
 * when NEXUS comes back up.
 *
 * NEXUS guarantees:
 *   - A crashed worker will be restarted up to maxRestarts times.
 *   - The restart count is never reset merely because NEXUS itself restarts.
 *   - After maxRestarts failures, the worker is placed OUT_OF_SERVICE and an alert
 *     is recorded. Operator action is required to recover it.
 */
@Entity
@Table(name = "workers")
public class Worker {

    /** Stable identifier, e.g. "worker-1", "worker-2", "worker-3". */
    @Id
    @Column(length = 50)
    private String id;

    /** Current operational state of the worker thread. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private WorkerStatus status;

    /** The release version this worker is currently running. */
    @Column(name = "current_version", length = 20)
    private String currentVersion;

    /**
     * Current failure mode, persisted in the DB.
     * Set via the Failure Injection API. Survives NEXUS restarts.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "failure_mode", nullable = false, length = 30)
    private WorkerFailureMode failureMode = WorkerFailureMode.NORMAL;

    /**
     * Total restart attempts made across all failure episodes.
     * NOT reset when NEXUS restarts — only reset by an explicit operator action.
     */
    @Column(name = "restart_count", nullable = false)
    private int restartCount = 0;

    /** Maximum restarts before the worker is placed OUT_OF_SERVICE. */
    @Column(name = "max_restarts", nullable = false)
    private int maxRestarts = 5;

    /** Timestamp of the most recent heartbeat received from the worker thread. */
    @Column(name = "last_heartbeat")
    private Instant lastHeartbeat;

    /** Timestamp of the most recent crash. */
    @Column(name = "last_failure_at")
    private Instant lastFailureAt;

    /** Human-readable reason for the most recent crash. */
    @Column(name = "last_failure_reason", columnDefinition = "TEXT")
    private String lastFailureReason;

    /**
     * Timestamp when the worker most recently entered the RUNNING state after a restart.
     * Used to determine whether the settling period has elapsed.
     * Null if the recovery event has already been emitted for the current run.
     */
    @Column(name = "settled_since")
    private Instant settledSince;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // ── Getters and setters ───────────────────────────────────────────────

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public WorkerStatus getStatus() { return status; }
    public void setStatus(WorkerStatus status) { this.status = status; }

    public String getCurrentVersion() { return currentVersion; }
    public void setCurrentVersion(String currentVersion) { this.currentVersion = currentVersion; }

    public WorkerFailureMode getFailureMode() { return failureMode; }
    public void setFailureMode(WorkerFailureMode failureMode) { this.failureMode = failureMode; }

    public int getRestartCount() { return restartCount; }
    public void setRestartCount(int restartCount) { this.restartCount = restartCount; }

    public int getMaxRestarts() { return maxRestarts; }
    public void setMaxRestarts(int maxRestarts) { this.maxRestarts = maxRestarts; }

    public Instant getLastHeartbeat() { return lastHeartbeat; }
    public void setLastHeartbeat(Instant lastHeartbeat) { this.lastHeartbeat = lastHeartbeat; }

    public Instant getLastFailureAt() { return lastFailureAt; }
    public void setLastFailureAt(Instant lastFailureAt) { this.lastFailureAt = lastFailureAt; }

    public String getLastFailureReason() { return lastFailureReason; }
    public void setLastFailureReason(String lastFailureReason) { this.lastFailureReason = lastFailureReason; }

    public Instant getSettledSince() { return settledSince; }
    public void setSettledSince(Instant settledSince) { this.settledSince = settledSince; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
