package com.nexus.model;

/**
 * Lifecycle states for a NEXUS Release.
 *
 * Normal path:   PREPARING → DEPLOYING → WATCHING → HEALTHY
 * Failure path:  WATCHING → DEGRADED → ROLLBACK → ROLLED_BACK
 *               (or WATCHING expires while degraded → FAILED)
 */
public enum ReleaseStatus {
    /** Release created with known rollback target. */
    PREPARING,

    /** Deploying version to workers. */
    DEPLOYING,

    /** Release is deployed and undergoing observation during the probation window. */
    WATCHING,

    /** Release passed probation period without worker failures. */
    HEALTHY,

    /** Worker failures detected during watching period; candidates for rollback. */
    DEGRADED,

    /** Rollback in progress. */
    ROLLBACK,

    /** Successfully reverted to previous version in one operator action. */
    ROLLED_BACK,

    /** Watch period expired while in degraded/failed state. */
    FAILED
}
