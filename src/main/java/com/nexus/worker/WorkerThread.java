package com.nexus.worker;

import com.nexus.model.Job;
import com.nexus.model.WorkerFailureMode;
import com.nexus.service.JobService;
import com.nexus.service.RecoveryService;
import com.nexus.service.WorkerManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Simulated NEXUS worker — a managed thread within the NEXUS JVM.
 *
 * This is NOT an independent OS process. It is a plain Java thread managed
 * by WorkerManager. Worker threads and WorkerManager run in the same JVM.
 *
 * Responsibilities:
 *   - Emit heartbeats at configured intervals so WorkerManager can detect failures.
 *   - Poll for available jobs and process them.
 *   - Respect the configured failure mode (NORMAL, SLOW, CRASH, CRASH_ON_START).
 *   - Respond to crash signals injected by the operator.
 *   - Enforce rate-limited backlog recovery when RecoveryService is active.
 *   - Report lifecycle events back to WorkerManager (starting, running, slow, crashed).
 */
public class WorkerThread implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(WorkerThread.class);

    private final String workerId;
    private final JobService jobService;
    private final WorkerManager workerManager;
    private final RecoveryService recoveryService;
    private final long pollIntervalMs;
    private final long heartbeatIntervalMs;
    private final long normalProcessingMs;
    private final long slowProcessingMs;

    /**
     * Set to true by WorkerManager for graceful shutdown.
     * The thread checks this flag between job polls.
     */
    volatile boolean running = true;

    /**
     * Set to true by FailureInjectionController to simulate a mid-flight kill.
     * The thread checks this flag before and during job processing.
     * Automatically cleared after being read at the top of the loop, or consumed
     * during mid-processing crash.
     */
    final AtomicBoolean crashSignal;

    public WorkerThread(String workerId, JobService jobService, WorkerManager workerManager,
                        RecoveryService recoveryService,
                        long pollIntervalMs, long heartbeatIntervalMs,
                        long normalProcessingMs, long slowProcessingMs,
                        AtomicBoolean crashSignal) {
        this.workerId = workerId;
        this.jobService = jobService;
        this.workerManager = workerManager;
        this.recoveryService = recoveryService;
        this.pollIntervalMs = pollIntervalMs;
        this.heartbeatIntervalMs = heartbeatIntervalMs;
        this.normalProcessingMs = normalProcessingMs;
        this.slowProcessingMs = slowProcessingMs;
        this.crashSignal = crashSignal;
    }

    @Override
    public void run() {
        try {
            // ── Startup ───────────────────────────────────────────────────
            workerManager.onWorkerStarting(workerId);

            // CRASH_ON_START: crash before entering the loop
            WorkerFailureMode mode = workerManager.getFailureMode(workerId);
            if (mode == WorkerFailureMode.CRASH_ON_START) {
                throw new WorkerCrashException(
                        "Worker configured to crash on start (CRASH_ON_START mode). " +
                        "This is deliberate failure injection.");
            }

            workerManager.onWorkerRunning(workerId);
            long lastHeartbeatMs = System.currentTimeMillis();

            // ── Main processing loop ──────────────────────────────────────
            while (running && !Thread.currentThread().isInterrupted()) {

                // Heartbeat
                long now = System.currentTimeMillis();
                if (now - lastHeartbeatMs >= heartbeatIntervalMs) {
                    workerManager.onHeartbeat(workerId);
                    lastHeartbeatMs = System.currentTimeMillis();
                }

                // Check crash signal (operator kill injection) — before picking work
                if (crashSignal.getAndSet(false)) {
                    throw new WorkerCrashException(
                            "Worker killed by operator action (failure injection: kill).");
                }

                // Re-read failure mode from DB (allows live injection)
                mode = workerManager.getFailureMode(workerId);

                if (mode == WorkerFailureMode.CRASH) {
                    throw new WorkerCrashException(
                            "Worker configured to crash (CRASH mode). " +
                            "Triggered on next job check.");
                }

                // Update status for SLOW mode
                if (mode == WorkerFailureMode.SLOW) {
                    workerManager.onWorkerSlow(workerId);
                } else {
                    workerManager.onWorkerRunning(workerId);
                }

                // Pick and process a job
                Job job = jobService.pickNextJob(workerId);
                if (job != null) {
                    processJob(job, mode);
                    workerManager.onHeartbeat(workerId);
                    lastHeartbeatMs = System.currentTimeMillis();

                    // R-11: rate-limit after each job while recovery mode is active
                    applyRecoveryThrottle();
                } else {
                    // No jobs — if recovery was active and backlog is gone, close it out
                    if (recoveryService != null && recoveryService.isRecoveryActive()
                            && jobService.isBacklogEmpty()) {
                        recoveryService.stopRecovery();
                    }
                    sleepChunked(pollIntervalMs);
                }
            }

            log.info("[{}] Worker thread stopped gracefully.", workerId);

        } catch (WorkerCrashException e) {
            log.error("[{}] Worker crashed: {}", workerId, e.getMessage());
            workerManager.onWorkerCrashed(workerId, e.getMessage());

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[{}] Worker thread interrupted.", workerId);
            workerManager.onWorkerCrashed(workerId, "Worker thread interrupted.");

        } catch (Exception e) {
            log.error("[{}] Unexpected exception in worker thread: {}", workerId, e.getMessage(), e);
            workerManager.onWorkerCrashed(workerId, "Unexpected error: " + e.getMessage());
        }
    }

    // ── Job processing ────────────────────────────────────────────────────

    /**
     * Simulate processing a job.
     *
     * NORMAL: sleep normalProcessingMs then complete the job.
     * SLOW:   sleep slowProcessingMs (with heartbeating) then complete the job.
     *
     * If a kill/crash signal arrives mid-processing, the job is LEFT in PROCESSING
     * and WorkerCrashException is thrown so WorkerManager re-queues it.
     * The job must NOT be marked COMPLETED in that case.
     */
    private void processJob(Job job, WorkerFailureMode mode) throws InterruptedException {
        long processingMs = (mode == WorkerFailureMode.SLOW) ? slowProcessingMs : normalProcessingMs;

        log.debug("[{}] Processing job {} (mode={}, estimatedMs={})",
                workerId, job.getId(), mode, processingMs);

        try {
            boolean killedMidFlight = sleepChunked(processingMs);

            // Kill arrived during work — do NOT complete; crash and let requeue handle it
            if (killedMidFlight || crashSignal.get()) {
                crashSignal.set(false);
                throw new WorkerCrashException(
                        "Worker killed mid-processing job " + job.getId() +
                        ". Job remains PROCESSING until crash recovery re-queues it.");
            }

            jobService.completeJob(job.getId(), workerId);

            if (recoveryService != null && recoveryService.isRecoveryActive()) {
                recoveryService.onJobProcessedUnderRecovery();
            }

        } catch (WorkerCrashException e) {
            throw e; // propagate to stop the thread and trigger requeue

        } catch (InterruptedException e) {
            jobService.failJob(job.getId(), workerId,
                    "Worker thread interrupted during job processing.");
            throw e;

        } catch (Exception e) {
            jobService.failJob(job.getId(), workerId,
                    "Unexpected error during processing: " + e.getMessage());
        }
    }

    /**
     * Sleep for the recovery throttle delay when rate-limited recovery is active.
     */
    private void applyRecoveryThrottle() throws InterruptedException {
        if (recoveryService == null) {
            return;
        }
        long delay = recoveryService.throttleDelayMs();
        if (delay > 0) {
            sleepChunked(delay);
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    /**
     * Sleep for totalMs but in small chunks so we can:
     *   1. Check the crash signal between chunks.
     *   2. Continue sending heartbeats during long sleeps (SLOW mode).
     *   3. Respond quickly to interrupt signals.
     *
     * @return true if a crash signal was observed during the sleep (mid-flight kill)
     */
    private boolean sleepChunked(long totalMs) throws InterruptedException {
        long remaining = totalMs;
        long chunkMs = Math.min(1500L, Math.max(1L, totalMs));
        boolean killed = false;

        while (remaining > 0 && running && !Thread.currentThread().isInterrupted()) {
            if (crashSignal.get()) {
                return true; // mid-flight kill — caller must not complete the job
            }

            long sleep = Math.min(remaining, chunkMs);
            Thread.sleep(sleep);
            remaining -= sleep;

            // Heartbeat during long SLOW processing
            if (totalMs >= heartbeatIntervalMs) {
                workerManager.onHeartbeat(workerId);
            }
        }

        if (crashSignal.get()) {
            killed = true;
        }
        return killed;
    }

    public void stop() {
        running = false;
    }

    // ── Inner exception ───────────────────────────────────────────────────

    /** Typed exception for deliberate worker crash scenarios. */
    public static class WorkerCrashException extends RuntimeException {
        public WorkerCrashException(String message) {
            super(message);
        }
    }
}
