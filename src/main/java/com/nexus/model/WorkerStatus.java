package com.nexus.model;

/**
 * Lifecycle states for a NEXUS simulated worker thread.
 *
 * Normal path:   STARTING → RUNNING
 * Failure path:  RUNNING → CRASHED → RESTARTING → RUNNING (repeat up to maxRestarts)
 * Terminal:      CRASHED (×maxRestarts) → OUT_OF_SERVICE
 *
 * SLOW is a sub-state of RUNNING: the worker thread is alive but processing jobs
 * more slowly than expected (above the configured slow-processing threshold).
 */
public enum WorkerStatus {
    /** Worker thread is initialising. Not yet accepting jobs. */
    STARTING,

    /** Worker thread is healthy and processing jobs normally. */
    RUNNING,

    /** Worker is alive but taking longer than the threshold to process jobs. */
    SLOW,

    /** Worker thread has stopped unexpectedly. */
    CRASHED,

    /** Worker is waiting for its backoff delay before the next restart attempt. */
    RESTARTING,

    /** Worker has exhausted its restart budget. Operator action required. */
    OUT_OF_SERVICE
}
