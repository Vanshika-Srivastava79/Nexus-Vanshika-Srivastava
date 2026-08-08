package com.nexus.model;

/**
 * Severity levels for NEXUS audit events.
 *
 * INFO    — normal operation; no action required
 * WARN    — something worth noting; system is still functioning
 * ERROR   — a component failed; NEXUS is handling it
 * CRITICAL — requires operator attention; system is degraded or components are out of service
 */
public enum Severity {
    INFO,
    WARN,
    ERROR,
    CRITICAL
}
