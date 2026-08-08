package com.nexus.service;

import com.nexus.model.*;
import com.nexus.repository.ConsistencyRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
public class ConsistencyService {

    private static final Logger log = LoggerFactory.getLogger(ConsistencyService.class);

    @Autowired
    private ConsistencyRepository consistencyRepository;

    @Autowired
    private EventService eventService;

    @Value("${nexus.consistency.check-interval-ms:30000}")
    private long checkIntervalMs;

    @Value("${nexus.consistency.cache-max-age-secs:300}")
    private int defaultMaxAgeSecs;

    @Value("${nexus.consistency.max-auto-repairs:3}")
    private int maxAutoRepairs;

    private volatile boolean dependencyDown = false;

    @PostConstruct
    @Transactional
    public void init() {
        ConsistencyRecord r = consistencyRepository.findByItemKey("SKU-101")
                .orElseGet(ConsistencyRecord::new);

        if (r.getId() == null) {
            r.setId(UUID.randomUUID().toString());
            r.setItemKey("SKU-101");
        }

        Instant now = Instant.now();

        r.setSourceValue(50);
        r.setSourceUpdatedAt(now);
        r.setCacheValue(50);
        r.setCacheUpdatedAt(now);
        r.setCacheMaxAgeSecs(defaultMaxAgeSecs);
        r.setStatus(ConsistencyStatus.CONSISTENT);
        r.setLastCheckedAt(now);
        r.setEscalated(false);

        consistencyRepository.save(r);

        log.info("[ConsistencyService] Initialized healthy default record SKU-101");

    }

    @Scheduled(fixedDelay = 30000)
    @Transactional
    public List<ConsistencyRecord> checkConsistency() {
        List<ConsistencyRecord> records = consistencyRepository.findAll();
        Instant now = Instant.now();

        for (ConsistencyRecord r : records) {
            String beforeSnap = snap(r);
            long ageSecs = (r.getCacheUpdatedAt() != null)
                    ? (now.getEpochSecond() - r.getCacheUpdatedAt().getEpochSecond())
                    : 99999L;

            boolean isStale = ageSecs > r.getCacheMaxAgeSecs();
            boolean isMismatch = r.getSourceValue() != r.getCacheValue();

            ConsistencyStatus newStatus;
            EventType eventType;
            Severity severity;
            String msg;

            if (dependencyDown) {
                newStatus = ConsistencyStatus.DEGRADED;
                eventType = EventType.DEPENDENCY_UNAVAILABLE;
                severity = Severity.ERROR;
                msg = String.format("Source inventory system UNAVAILABLE for %s. Serving degraded/stale cache (qty=%d, age=%ds, max=%ds).",
                        r.getItemKey(), r.getCacheValue(), ageSecs, r.getCacheMaxAgeSecs());

            } else if (isMismatch && isStale) {
                newStatus = ConsistencyStatus.STALE_MISMATCH;
                eventType = EventType.CONSISTENCY_STALE_MISMATCH;
                severity = Severity.ERROR;
                msg = String.format("CONSISTENCY STALE_MISMATCH for %s: Source=%d, Cache=%d, Age=%ds (max=%ds).",
                        r.getItemKey(), r.getSourceValue(), r.getCacheValue(), ageSecs, r.getCacheMaxAgeSecs());

            } else if (isMismatch) {
                newStatus = ConsistencyStatus.MISMATCH;
                eventType = EventType.CONSISTENCY_MISMATCH;
                severity = Severity.WARN;
                msg = String.format("CONSISTENCY MISMATCH for %s: Source=%d, Cache=%d.",
                        r.getItemKey(), r.getSourceValue(), r.getCacheValue());

            } else if (isStale) {
                newStatus = ConsistencyStatus.STALE;
                eventType = EventType.CONSISTENCY_STALE;
                severity = Severity.WARN;
                msg = String.format("CONSISTENCY STALE for %s: Cache age is %ds (max allowed: %ds).",
                        r.getItemKey(), ageSecs, r.getCacheMaxAgeSecs());

            } else {
                newStatus = ConsistencyStatus.CONSISTENT;
                eventType = EventType.CONSISTENCY_OK;
                severity = Severity.INFO;
                msg = String.format("Consistency check OK for %s (Source=%d, Cache=%d, Age=%ds).",
                        r.getItemKey(), r.getSourceValue(), r.getCacheValue(), ageSecs);
            }

            ConsistencyStatus oldStatus = r.getStatus();
            r.setStatus(newStatus);
            r.setLastCheckedAt(now);
            consistencyRepository.save(r);

            // Record event if status changed or if in mismatch/stale state
            if (oldStatus != newStatus || newStatus != ConsistencyStatus.CONSISTENT) {
                eventService.record(eventType, severity, null, null, null, msg, beforeSnap, snap(r));
            }

            // Simple Auto-Repair Logic (Source -> Cache) if not escalated and dependency is UP
            if (!dependencyDown && isMismatch) {
                performSimpleRepair(r);
            }
        }

        return records;
    }

    private void performSimpleRepair(ConsistencyRecord r) {
        if (r.isEscalated()) {
            log.warn("[ConsistencyService] Record {} is escalated — skipping auto-repair.", r.getItemKey());
            return;
        }

        if (r.getRepairCount() >= maxAutoRepairs) {
            r.setEscalated(true);
            r.setStatus(ConsistencyStatus.MISMATCH); // Keep mismatch status
            consistencyRepository.save(r);

            eventService.record(EventType.CONSISTENCY_ESCALATED, Severity.CRITICAL, null, null, null,
                    String.format("CONSISTENCY ESCALATED for %s: Auto-repaired %d times, but mismatch recurred. Operator intervention required.",
                            r.getItemKey(), r.getRepairCount()));
            log.error("[ConsistencyService] Escalated record {}", r.getItemKey());
            return;
        }

        String beforeSnap = snap(r);
        int oldCache = r.getCacheValue();

        // Source wins (simple repair)
        r.setCacheValue(r.getSourceValue());
        r.setCacheUpdatedAt(Instant.now());
        r.setRepairCount(r.getRepairCount() + 1);
        r.setLastRepairAt(Instant.now());
        r.setStatus(ConsistencyStatus.CONSISTENT);
        consistencyRepository.save(r);

        eventService.record(EventType.CONSISTENCY_REPAIRED, Severity.WARN, null, null, null,
                String.format("Auto-repaired cache for %s: Cache value %d → %d (authoritative source). Attempt %d/%d.",
                        r.getItemKey(), oldCache, r.getSourceValue(), r.getRepairCount(), maxAutoRepairs),
                beforeSnap, snap(r));

        log.warn("[ConsistencyService] Auto-repaired cache for {} (qty={})", r.getItemKey(), r.getSourceValue());
    }

    // ── Failure Injection Methods ──────────────────────────────────────────

    @Transactional
    public void injectMismatch(String itemKey, int newCacheValue) {
        ConsistencyRecord r = consistencyRepository.findByItemKey(itemKey)
                .orElseThrow(() -> new NoSuchElementException("Item not found: " + itemKey));

        String before = snap(r);
        r.setCacheValue(newCacheValue);
        r.setEscalated(false); // Reset escalation for new demo
        consistencyRepository.save(r);

        eventService.record(EventType.OPERATOR_ACTION, Severity.WARN, null, null, null,
                String.format("Injected cache mismatch for %s: Cache set to %d (Source is %d).",
                        itemKey, newCacheValue, r.getSourceValue()),
                before, snap(r));

        checkConsistency();
    }

    @Transactional
    public void injectStale(String itemKey, int ageMinutes) {
        ConsistencyRecord r = consistencyRepository.findByItemKey(itemKey)
                .orElseThrow(() -> new NoSuchElementException("Item not found: " + itemKey));

        String before = snap(r);
        Instant backdated = Instant.now().minusSeconds(ageMinutes * 60L);
        r.setCacheUpdatedAt(backdated);
        consistencyRepository.save(r);

        eventService.record(EventType.OPERATOR_ACTION, Severity.WARN, null, null, null,
                String.format("Injected stale cache for %s: Back-dated cache timestamp by %d min.",
                        itemKey, ageMinutes),
                before, snap(r));

        checkConsistency();
    }

    @Transactional
    public void setDependencyDown(boolean down) {
        this.dependencyDown = down;
        EventType type = down ? EventType.DEPENDENCY_UNAVAILABLE : EventType.DEPENDENCY_RESTORED;
        Severity sev = down ? Severity.ERROR : Severity.INFO;
        String msg = down
                ? "Source inventory dependency marked UNAVAILABLE. System entering DEGRADED mode."
                : "Source inventory dependency RESTORED. System returning to NORMAL mode.";

        eventService.record(type, sev, null, null, null, msg);
        checkConsistency();
    }

    @Transactional(readOnly = true)
    public List<ConsistencyRecord> getAllRecords() {
        return consistencyRepository.findAll();
    }

    @Transactional(readOnly = true)
    public boolean isDependencyDown() {
        return dependencyDown;
    }

    private String snap(ConsistencyRecord r) {
        return String.format("{\"itemKey\":\"%s\",\"source\":%d,\"cache\":%d,\"status\":\"%s\",\"repairs\":%d}",
                r.getItemKey(), r.getSourceValue(), r.getCacheValue(), r.getStatus(), r.getRepairCount());
    }
}
