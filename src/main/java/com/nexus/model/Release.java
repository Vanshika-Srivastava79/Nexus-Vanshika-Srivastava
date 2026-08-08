package com.nexus.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * A release pushed by NEXUS to workers.
 *
 * Promises & Requirements:
 *   - R-06: Every release must have a known rollback path (previousVersion & rollbackTarget).
 *   - R-07: Connected to subsequent worker behaviour (failure correlation).
 *   - Releases enter a WATCHING/probation period. If worker failures occur during watching,
 *     the release is marked DEGRADED and an operator can roll back in ONE action.
 */
@Entity
@Table(name = "releases", indexes = {
    @Index(name = "idx_releases_version", columnList = "version"),
    @Index(name = "idx_releases_status", columnList = "status")
})
public class Release {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 20)
    private String version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ReleaseStatus status;

    @Column(name = "previous_version", length = 20)
    private String previousVersion;

    @Column(name = "rollback_target", length = 20)
    private String rollbackTarget;

    @Column(name = "deployed_at")
    private Instant deployedAt;

    @Column(name = "watch_until")
    private Instant watchUntil;

    @Column(name = "watch_period_secs")
    private int watchPeriodSecs = 60;

    @Column(columnDefinition = "TEXT")
    private String result;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // ── Getters and setters ───────────────────────────────────────────────

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public ReleaseStatus getStatus() { return status; }
    public void setStatus(ReleaseStatus status) { this.status = status; }

    public String getPreviousVersion() { return previousVersion; }
    public void setPreviousVersion(String previousVersion) { this.previousVersion = previousVersion; }

    public String getRollbackTarget() { return rollbackTarget; }
    public void setRollbackTarget(String rollbackTarget) { this.rollbackTarget = rollbackTarget; }

    public Instant getDeployedAt() { return deployedAt; }
    public void setDeployedAt(Instant deployedAt) { this.deployedAt = deployedAt; }

    public Instant getWatchUntil() { return watchUntil; }
    public void setWatchUntil(Instant watchUntil) { this.watchUntil = watchUntil; }

    public int getWatchPeriodSecs() { return watchPeriodSecs; }
    public void setWatchPeriodSecs(int watchPeriodSecs) { this.watchPeriodSecs = watchPeriodSecs; }

    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
