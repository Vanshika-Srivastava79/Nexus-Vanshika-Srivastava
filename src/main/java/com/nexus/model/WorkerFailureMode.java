package com.nexus.model;

/**
 * Configurable failure modes for NEXUS simulated worker threads.
 *
 * These are stored in the database so they persist across NEXUS restarts.
 * Changed via the Failure Injection API or the operator dashboard.
 */
public enum WorkerFailureMode {
    /** Worker processes jobs normally at the configured normal-processing speed. */
    NORMAL,

    /** Worker processes jobs slowly (slow-processing-ms), causing backlog growth. */
    SLOW,

    /** Worker crashes when it next attempts to process a job. */
    CRASH,

    /**
     * Worker crashes immediately during startup, before entering the processing loop.
     * Used to demonstrate bounded restart behaviour leading to OUT_OF_SERVICE.
     */
    CRASH_ON_START
}
