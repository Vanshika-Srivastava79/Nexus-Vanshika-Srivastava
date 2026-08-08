package com.nexus.model;

/**
 * Consistency states for simulated source vs cache data.
 *
 * MISMATCH and STALE are permitted to coexist as STALE_MISMATCH.
 */
public enum ConsistencyStatus {
    /** Values match and cache age is within maxAge. */
    CONSISTENT,

    /** Values differ, but cache is within maxAge. */
    MISMATCH,

    /** Values match, but cache age exceeds maxAge. */
    STALE,

    /** Values differ AND cache age exceeds maxAge. */
    STALE_MISMATCH,

    /** Source dependency unavailable; serving stale cache with explicit degraded label. */
    DEGRADED
}
