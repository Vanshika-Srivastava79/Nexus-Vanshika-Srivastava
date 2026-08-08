package com.nexus.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * A single entry in the NEXUS central audit/event log.
 *
 * Every platform decision is recorded here. All subsystems (jobs, workers,
 * releases, consistency, operator actions) write to this single table so that
 * the operator dashboard can show a unified chronological timeline.
 *
 * The beforeState and afterState fields capture JSON snapshots of the entity
 * being changed, allowing an operator to reconstruct exactly what happened
 * and why (Promise 5 — The Past Can Be Reconstructed).
 */
@Entity
@Table(name = "events", indexes = {
    @Index(name = "idx_events_timestamp", columnList = "timestamp"),
    @Index(name = "idx_events_worker_id", columnList = "worker_id"),
    @Index(name = "idx_events_job_id", columnList = "job_id"),
    @Index(name = "idx_events_release_id", columnList = "release_id"),
    @Index(name = "idx_events_severity", columnList = "severity")
})
public class Event {

    @Id
    @Column(length = 36)
    private String id;

    /** What kind of event this is. */
    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 60)
    private EventType eventType;

    /** When this event occurred. Millisecond precision. */
    @Column(nullable = false)
    private Instant timestamp;

    /** How important this event is. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Severity severity;

    /** Related job id, if any. */
    @Column(name = "job_id", length = 100)
    private String jobId;

    /** Related worker id, if any. */
    @Column(name = "worker_id", length = 50)
    private String workerId;

    /** Related release id, if any. */
    @Column(name = "release_id", length = 36)
    private String releaseId;

    /** Human-readable description of what happened and why. Never null. */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    /**
     * JSON snapshot of the entity state before the change.
     * Allows exact reconstruction of the transition.
     */
    @Column(name = "before_state", columnDefinition = "TEXT")
    private String beforeState;

    /**
     * JSON snapshot of the entity state after the change.
     */
    @Column(name = "after_state", columnDefinition = "TEXT")
    private String afterState;

    // ── Getters and setters ───────────────────────────────────────────────

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public EventType getEventType() { return eventType; }
    public void setEventType(EventType eventType) { this.eventType = eventType; }

    public Instant getTimestamp() { return timestamp; }
    public void setTimestamp(Instant timestamp) { this.timestamp = timestamp; }

    public Severity getSeverity() { return severity; }
    public void setSeverity(Severity severity) { this.severity = severity; }

    public String getJobId() { return jobId; }
    public void setJobId(String jobId) { this.jobId = jobId; }

    public String getWorkerId() { return workerId; }
    public void setWorkerId(String workerId) { this.workerId = workerId; }

    public String getReleaseId() { return releaseId; }
    public void setReleaseId(String releaseId) { this.releaseId = releaseId; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public String getBeforeState() { return beforeState; }
    public void setBeforeState(String beforeState) { this.beforeState = beforeState; }

    public String getAfterState() { return afterState; }
    public void setAfterState(String afterState) { this.afterState = afterState; }
}
