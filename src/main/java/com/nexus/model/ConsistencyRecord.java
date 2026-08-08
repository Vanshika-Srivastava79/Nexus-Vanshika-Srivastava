package com.nexus.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Consistency simulation record representing source vs cache values for an item (e.g. "SKU-101").
 */
@Entity
@Table(name = "consistency_records")
public class ConsistencyRecord {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "item_key", nullable = false, length = 100, unique = true)
    private String itemKey;

    @Column(name = "source_value")
    private int sourceValue;

    @Column(name = "source_updated_at")
    private Instant sourceUpdatedAt;

    @Column(name = "cache_value")
    private int cacheValue;

    @Column(name = "cache_updated_at")
    private Instant cacheUpdatedAt;

    @Column(name = "cache_max_age_secs")
    private int cacheMaxAgeSecs = 300; // 5 min

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ConsistencyStatus status;

    @Column(name = "last_checked_at")
    private Instant lastCheckedAt;

    @Column(name = "repair_count")
    private int repairCount = 0;

    @Column(nullable = false)
    private boolean escalated = false;

    @Column(name = "last_repair_at")
    private Instant lastRepairAt;

    // ── Getters and setters ───────────────────────────────────────────────

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getItemKey() { return itemKey; }
    public void setItemKey(String itemKey) { this.itemKey = itemKey; }

    public int getSourceValue() { return sourceValue; }
    public void setSourceValue(int sourceValue) { this.sourceValue = sourceValue; }

    public Instant getSourceUpdatedAt() { return sourceUpdatedAt; }
    public void setSourceUpdatedAt(Instant sourceUpdatedAt) { this.sourceUpdatedAt = sourceUpdatedAt; }

    public int getCacheValue() { return cacheValue; }
    public void setCacheValue(int cacheValue) { this.cacheValue = cacheValue; }

    public Instant getCacheUpdatedAt() { return cacheUpdatedAt; }
    public void setCacheUpdatedAt(Instant cacheUpdatedAt) { this.cacheUpdatedAt = cacheUpdatedAt; }

    public int getCacheMaxAgeSecs() { return cacheMaxAgeSecs; }
    public void setCacheMaxAgeSecs(int cacheMaxAgeSecs) { this.cacheMaxAgeSecs = cacheMaxAgeSecs; }

    public ConsistencyStatus getStatus() { return status; }
    public void setStatus(ConsistencyStatus status) { this.status = status; }

    public Instant getLastCheckedAt() { return lastCheckedAt; }
    public void setLastCheckedAt(Instant lastCheckedAt) { this.lastCheckedAt = lastCheckedAt; }

    public int getRepairCount() { return repairCount; }
    public void setRepairCount(int repairCount) { this.repairCount = repairCount; }

    public boolean isEscalated() { return escalated; }
    public void setEscalated(boolean escalated) { this.escalated = escalated; }

    public Instant getLastRepairAt() { return lastRepairAt; }
    public void setLastRepairAt(Instant lastRepairAt) { this.lastRepairAt = lastRepairAt; }
}
