package com.nexus;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * NEXUS — Infrastructure Engineering Challenge
 *
 * A small local reliability platform that:
 *   - accepts, queues, retries and dead-letters background jobs
 *   - manages simulated worker threads with configurable failure modes
 *   - supports release lifecycle with rollback
 *   - detects inventory/cache consistency mismatches and stale data
 *   - records a full audit/event timeline
 *   - exposes an operator dashboard for incident understanding
 *
 * Everything runs locally. No cloud, no external services, no internet required.
 *
 * Database: H2 file-mode (./nexus-db.mv.db) — state persists across restarts.
 * Dashboard: http://localhost:8080
 * H2 Console: http://localhost:8080/h2-console
 */
@SpringBootApplication
@EnableScheduling
public class NexusApplication {

    public static void main(String[] args) {
        SpringApplication.run(NexusApplication.class, args);
    }
}
