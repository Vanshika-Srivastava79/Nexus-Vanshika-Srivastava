package com.nexus.model;

/**
 * Lifecycle states for a NEXUS job.
 *
 * Normal path:   ACCEPTED → QUEUED → PROCESSING → COMPLETED
 * Retry path:    PROCESSING → RETRY_SCHEDULED → PROCESSING (up to maxAttempts)
 * Failure path:  PROCESSING → FAILED / DEAD_LETTERED
 * Duplicate:     DUPLICATE_DETECTED (terminal, not a failure)
 */
public enum JobStatus {
    /** Job has been received and validated by NEXUS. */
    ACCEPTED,

    /** Job is waiting in the queue to be picked up by a worker. */
    QUEUED,

    /** Job has been assigned to a worker and is actively being processed. */
    PROCESSING,

    /** Job failed but has remaining retry attempts; waiting for backoff delay. */
    RETRY_SCHEDULED,

    /** Job was successfully processed. Terminal state. */
    COMPLETED,

    /** Job failed and has been marked as failed (pre-dead-letter). */
    FAILED,

    /** Job exhausted all retry attempts. Operator action required. Terminal state. */
    DEAD_LETTERED,

    /** A job with this ID was already submitted. Second delivery ignored. Terminal state. */
    DUPLICATE_DETECTED
}
