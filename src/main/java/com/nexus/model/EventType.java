package com.nexus.model;

/**
 * All event types recorded in the NEXUS central audit/event log.
 *
 * Every platform decision — job state change, worker lifecycle event, release action,
 * consistency check, operator action — produces at least one Event record.
 * The operator timeline presents all subsystems on a single chronological axis.
 */
public enum EventType {

    // ── Job events ─────────────────────────────────────────────────────────
    /** Job received and validated (idempotency check passed). */
    JOB_ACCEPTED,
    /** Job placed into the queue for processing. */
    JOB_QUEUED,
    /** Job assigned to a specific worker. */
    JOB_ASSIGNED,
    /** Worker has started processing the job. */
    JOB_STARTED,
    /** Job successfully processed. */
    JOB_COMPLETED,
    /** Job processing failed; may be retried. */
    JOB_FAILED,
    /** Job scheduled for retry after a backoff delay. */
    JOB_RETRY_SCHEDULED,
    /** Job exhausted all retry attempts; moved to dead-letter state. */
    JOB_DEAD_LETTERED,
    /**
     * Job was in PROCESSING state when NEXUS restarted; returned to QUEUED/DEAD_LETTERED
     * by startup recovery. Recorded so the interruption is visible in the timeline.
     */
    JOB_INTERRUPTED,
    /** A job with this ID was already known; second delivery detected and ignored. */
    DUPLICATE_DETECTED,

    // ── Worker events ───────────────────────────────────────────────────────
    /** Worker thread is beginning to start. */
    WORKER_STARTED,
    /** Worker thread entered the RUNNING state and is ready for jobs. */
    WORKER_RUNNING,
    /** Worker is alive but processing slower than the threshold. */
    WORKER_SLOW,
    /** Worker thread stopped unexpectedly. */
    WORKER_CRASHED,
    /** NEXUS is scheduling a restart attempt for a crashed worker. */
    WORKER_RESTART_ATTEMPT,
    /** Worker has been running stably for the settling period after a restart. */
    WORKER_RECOVERED,
    /** Worker exhausted its restart budget and is taken out of service. */
    WORKER_OUT_OF_SERVICE,
    /** Operator manually recovered an OUT_OF_SERVICE worker. */
    WORKER_MANUALLY_RECOVERED,

    // ── Release events ──────────────────────────────────────────────────────
    /** Release record created; rollback path confirmed before proceeding. */
    RELEASE_PREPARED,
    /** Release is being deployed to workers. */
    RELEASE_DEPLOYING,
    /** Release is under observation during the watch/probation period. */
    RELEASE_WATCHING,
    /** Release passed the watch period without failures. */
    RELEASE_HEALTHY,
    /** Failures detected during the watch period; release marked degraded. */
    RELEASE_DEGRADED,
    /** Rollback initiated for a degraded or failed release. */
    RELEASE_ROLLBACK_STARTED,
    /** Workers have been rolled back to the previous version. */
    RELEASE_ROLLED_BACK,
    /** Release watch period expired while system was in a failing state. */
    RELEASE_FAILED,

    // ── Consistency events ──────────────────────────────────────────────────
    /** Periodic or on-demand comparison of source vs cache triggered. */
    CONSISTENCY_CHECK,
    /** Source and cache values agree and cache is fresh. */
    CONSISTENCY_OK,
    /** Source and cache values disagree; cache is within its max age. */
    CONSISTENCY_MISMATCH,
    /** Cache is older than its maximum allowed age. */
    CONSISTENCY_STALE,
    /** Cache is both outdated AND disagrees with the source value. */
    CONSISTENCY_STALE_MISMATCH,
    /** NEXUS auto-repaired the cache from the authoritative source. */
    CONSISTENCY_REPAIRED,
    /** Mismatch recurred after max auto-repairs; operator must act. */
    CONSISTENCY_ESCALATED,
    /** A dependency (source system) is unavailable; stale cache being served. */
    DEPENDENCY_UNAVAILABLE,
    /** A previously unavailable dependency has been restored. */
    DEPENDENCY_RESTORED,

    // ── Recovery events ─────────────────────────────────────────────────────
    /** Backlog recovery started after workers returned. */
    RECOVERY_STARTED,
    /** Recovery rate limiter is active; processing capped to protect healthy workers. */
    RECOVERY_RATE_LIMITED,
    /** Backlog has been fully drained. */
    RECOVERY_COMPLETE,

    // ── Operator events ─────────────────────────────────────────────────────
    /**
     * An operator performed a manual action.
     * The message field explains what action was taken and why.
     */
    OPERATOR_ACTION
}
