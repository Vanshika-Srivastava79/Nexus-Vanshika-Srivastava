package com.nexus.service;

import com.nexus.model.*;
import com.nexus.repository.WorkerRepository;
import com.nexus.worker.WorkerThread;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * WorkerManager — owns and supervises all NEXUS simulated worker threads.
 *
 * Workers are managed threads within this JVM, not independent OS processes.
 *
 * Responsibilities:
 *   1. Initialise worker records in the DB on first run (or load existing ones).
 *   2. Start a WorkerThread for each worker after startup recovery completes.
 *   3. Receive lifecycle callbacks from WorkerThread (starting, running, slow, crashed).
 *   4. Periodically check heartbeats (watcher scheduler — every 5s).
 *   5. Schedule worker restarts with exponential backoff.
 *   6. Enforce the restart budget — after maxRestarts failures, mark OUT_OF_SERVICE.
 *   7. Emit all worker lifecycle events to the event log.
 *
 * Transactional note:
 *   - Public methods called by WorkerThread go through the Spring proxy → @Transactional works.
 *   - watcherTick() is @Scheduled and also goes through the proxy → @Transactional works.
 *   - Private helpers called from within the same bean run in the caller's transaction.
 *
 * Self-invocation: This class does NOT call its own @Transactional public methods internally
 * to avoid Spring AOP self-invocation issues. All internal work is done inline.
 */
@Service("workerManager")
public class WorkerManager {

    private static final Logger log = LoggerFactory.getLogger(WorkerManager.class);

    @Autowired
    private WorkerRepository workerRepository;

    @Autowired
    private JobService jobService;

    @Autowired
    private EventService eventService;

    @Autowired
    private StartupRecoveryService startupRecoveryService;

    @Autowired
    private RecoveryService recoveryService;

    @Value("${nexus.worker.count:3}")
    private int workerCount;

    @Value("${nexus.worker.max-restarts:5}")
    private int defaultMaxRestarts;

    @Value("${nexus.worker.heartbeat-interval-ms:5000}")
    private long heartbeatIntervalMs;

    @Value("${nexus.worker.heartbeat-timeout-ms:15000}")
    private long heartbeatTimeoutMs;

    @Value("${nexus.worker.settling-period-ms:20000}")
    private long settlingPeriodMs;

    @Value("${nexus.worker.poll-interval-ms:1000}")
    private long pollIntervalMs;

    @Value("${nexus.worker.normal-processing-ms:800}")
    private long normalProcessingMs;

    @Value("${nexus.worker.slow-processing-ms:8000}")
    private long slowProcessingMs;

    /** Live thread references. Key = worker id. */
    private final Map<String, Thread> workerThreads = new ConcurrentHashMap<>();

    /**
     * Per-worker crash signal. Set by FailureInjectionController.
     * Read and cleared by WorkerThread before processing each job.
     */
    private final Map<String, AtomicBoolean> crashSignals = new ConcurrentHashMap<>();

    /**
     * Pending restart schedule. Key = worker id, Value = System.currentTimeMillis() when to restart.
     * Populated by scheduleRestart(); consumed by watcherTick().
     */
    private final Map<String, Long> restartSchedule = new ConcurrentHashMap<>();

    // ── Initialisation ────────────────────────────────────────────────────

    @PostConstruct
    public void init() {
        // 1. Run startup recovery BEFORE starting any worker threads.
        //    This ensures no job is permanently stuck in PROCESSING.
        int recovered = startupRecoveryService.recoverInterruptedJobs();
        log.info("[WorkerManager] Startup recovery complete. Recovered {} job(s).", recovered);

        // 2. Initialise and start all worker threads.
        initializeWorkers();
    }

    @Transactional
    public void initializeWorkers() {
        for (int i = 1; i <= workerCount; i++) {
            String id = "worker-" + i;
            crashSignals.put(id, new AtomicBoolean(false));

            // Create DB record only on first-ever start
            if (!workerRepository.existsById(id)) {
                Worker w = new Worker();
                w.setId(id);
                w.setStatus(WorkerStatus.STARTING);
                w.setCurrentVersion("v1");
                w.setFailureMode(WorkerFailureMode.NORMAL);
                w.setRestartCount(0);
                w.setMaxRestarts(defaultMaxRestarts);
                w.setCreatedAt(Instant.now());
                w.setUpdatedAt(Instant.now());
                workerRepository.save(w);
                log.info("[WorkerManager] Created new worker record: {}", id);
            } else {
                // On restart: workers that were CRASHED/RESTARTING need to be re-launched.
                // Workers already OUT_OF_SERVICE stay out until operator recovers them.
                Worker w = workerRepository.findById(id).get();
                if (w.getStatus() == WorkerStatus.OUT_OF_SERVICE) {
                    log.warn("[WorkerManager] Worker {} is OUT_OF_SERVICE — skipping auto-start.", id);
                    continue;
                }
                // Reset status to STARTING (the thread will update it)
                w.setStatus(WorkerStatus.STARTING);
                w.setUpdatedAt(Instant.now());
                workerRepository.save(w);
            }

            startWorkerThread(id);
        }
    }

    private void startWorkerThread(String workerId) {
        // Ensure crash signal map has an entry
        crashSignals.putIfAbsent(workerId, new AtomicBoolean(false));

        WorkerThread workerRunnable = new WorkerThread(
                workerId,
                jobService,
                this,  // WorkerThread calls back into this service
                recoveryService,
                pollIntervalMs,
                heartbeatIntervalMs,
                normalProcessingMs,
                slowProcessingMs,
                crashSignals.get(workerId));

        Thread thread = new Thread(workerRunnable, "nexus-worker-" + workerId);
        thread.setDaemon(false); // Keep JVM alive while workers are running
        thread.start();
        workerThreads.put(workerId, thread);
        log.info("[WorkerManager] Started thread for worker: {}", workerId);
    }

    // ── WorkerThread lifecycle callbacks ──────────────────────────────────
    // These are called by WorkerThread through the Spring proxy, so @Transactional works.

    @Transactional
    public void onWorkerStarting(String workerId) {
        Worker w = requireWorker(workerId);
        String before = snap(w);
        w.setStatus(WorkerStatus.STARTING);
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        eventService.record(EventType.WORKER_STARTED, Severity.INFO, null, workerId, null,
                String.format("Worker %s is starting. Failure mode: %s. Restart count: %d/%d.",
                        workerId, w.getFailureMode(), w.getRestartCount(), w.getMaxRestarts()),
                before, snap(w));
    }

    @Transactional
    public void onWorkerRunning(String workerId) {
        Worker w = requireWorker(workerId);
        if (w.getStatus() == WorkerStatus.RUNNING) {
            return; // Already running — no event needed
        }

        String before = snap(w);
        w.setStatus(WorkerStatus.RUNNING);
        // Only set settledSince if it's not already set (don't overwrite the settling clock)
        if (w.getSettledSince() == null) {
            w.setSettledSince(Instant.now());
        }
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        eventService.record(EventType.WORKER_RUNNING, Severity.INFO, null, workerId, null,
                String.format("Worker %s is now RUNNING (v%s). Restart count: %d/%d.",
                        workerId, w.getCurrentVersion(), w.getRestartCount(), w.getMaxRestarts()),
                before, snap(w));
    }

    @Transactional
    public void onWorkerSlow(String workerId) {
        Worker w = requireWorker(workerId);
        if (w.getStatus() == WorkerStatus.SLOW) {
            return; // Already marked slow — avoid event flood
        }

        String before = snap(w);
        w.setStatus(WorkerStatus.SLOW);
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        eventService.record(EventType.WORKER_SLOW, Severity.WARN, null, workerId, null,
                String.format("Worker %s is running SLOW (mode=SLOW). " +
                        "Jobs may accumulate in the backlog.", workerId),
                before, snap(w));
    }

    @Transactional
    public void onHeartbeat(String workerId) {
        // Lightweight update — just the timestamp, no event
        workerRepository.findById(workerId).ifPresent(w -> {
            w.setLastHeartbeat(Instant.now());
            w.setUpdatedAt(Instant.now());
            workerRepository.save(w);
        });
    }

    /**
     * Called by a WorkerThread when it crashes (exception in run()).
     * Updates worker status, re-queues orphaned jobs, and schedules a restart.
     */
    @Transactional
    public void onWorkerCrashed(String workerId, String reason) {
        Worker w = requireWorker(workerId);

        if (w.getStatus() == WorkerStatus.OUT_OF_SERVICE) {
            // Already out of service — don't process further
            return;
        }

        String before = snap(w);
        w.setStatus(WorkerStatus.CRASHED);
        w.setLastFailureAt(Instant.now());
        w.setLastFailureReason(reason);
        w.setSettledSince(null); // Reset settling clock
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        // Re-queue any jobs this worker was holding
        jobService.requeueJobsForCrashedWorker(workerId, reason);

        eventService.record(EventType.WORKER_CRASHED, Severity.ERROR, null, workerId, null,
                String.format("Worker %s crashed. Reason: %s", workerId, reason),
                before, snap(w));

        log.error("[WorkerManager] Worker {} crashed: {}", workerId, reason);

        // Schedule restart or mark OUT_OF_SERVICE
        scheduleRestart(w);
    }

    // ── Watcher scheduler ─────────────────────────────────────────────────

    /**
     * Periodic watcher that runs every 5 seconds.
     *
     * 1. Detects workers whose threads have died without calling onWorkerCrashed
     *    (e.g., if the thread was interrupted externally).
     * 2. Processes pending restart schedule (launching threads after backoff delay).
     * 3. Checks the settling period for restarted workers and emits WORKER_RECOVERED.
     *
     * Note: This is @Scheduled and runs via Spring's scheduler proxy — @Transactional works.
     */
    @Scheduled(fixedDelay = 5000)
    @Transactional
    public void watcherTick() {
        checkHeartbeats();
        processRestarts();
        checkSettling();
    }

    private void checkHeartbeats() {
        Instant threshold = Instant.now().minusMillis(heartbeatTimeoutMs);

        List<Worker> activeWorkers = workerRepository.findByStatusIn(
                Arrays.asList(WorkerStatus.RUNNING, WorkerStatus.SLOW));

        for (Worker w : activeWorkers) {
            boolean heartbeatMissed = w.getLastHeartbeat() == null ||
                                     w.getLastHeartbeat().isBefore(threshold);
            Thread thread = workerThreads.get(w.getId());
            boolean threadDead = thread == null || !thread.isAlive();

            if (heartbeatMissed && threadDead) {
                // Thread died without cleaning up — handle crash inline
                log.error("[WorkerManager] Watcher: worker {} thread is dead (no heartbeat). Handling crash.",
                        w.getId());
                handleCrashInline(w, "Worker thread died without reporting (heartbeat timeout).");
            }
        }
    }

    private void processRestarts() {
        long now = System.currentTimeMillis();

        List<String> toRestart = new ArrayList<>();
        restartSchedule.forEach((id, restartAt) -> {
            if (now >= restartAt) {
                toRestart.add(id);
            }
        });

        for (String workerId : toRestart) {
            restartSchedule.remove(workerId);
            log.info("[WorkerManager] Restart delay elapsed — launching thread for worker {}", workerId);
            startWorkerThread(workerId);
        }
    }

    private void checkSettling() {
        Instant settleThreshold = Instant.now().minusMillis(settlingPeriodMs);

        List<Worker> candidates = workerRepository
                .findByStatusAndRestartCountGreaterThan(WorkerStatus.RUNNING, 0);

        for (Worker w : candidates) {
            if (w.getSettledSince() != null && w.getSettledSince().isBefore(settleThreshold)) {
                // Worker has been stable for the settling period — declare RECOVERED
                eventService.record(EventType.WORKER_RECOVERED, Severity.INFO, null, w.getId(), null,
                        String.format(
                                "Worker %s has remained stable for %ds after %d restart(s). " +
                                "Declared RECOVERED. Restart budget still consumed (%d/%d).",
                                w.getId(), settlingPeriodMs / 1000,
                                w.getRestartCount(), w.getRestartCount(), w.getMaxRestarts()));

                // Clear settledSince so we don't emit RECOVERED repeatedly for the same run
                w.setSettledSince(null);
                w.setUpdatedAt(Instant.now());
                workerRepository.save(w);
            }
        }
    }

    // ── Restart logic ─────────────────────────────────────────────────────

    /**
     * Decide what to do after a worker crash.
     * Called from onWorkerCrashed (transactional context) and handleCrashInline.
     */
    private void scheduleRestart(Worker w) {
        int nextAttempt = w.getRestartCount() + 1;

        if (nextAttempt > w.getMaxRestarts()) {
            // Restart budget exhausted
            markOutOfService(w);
            return;
        }

        // Exponential backoff: 5s, 10s, 20s, 40s, 80s (base 5s)
        long delayMs = 5000L * (1L << (nextAttempt - 1));
        long restartAt = System.currentTimeMillis() + delayMs;
        restartSchedule.put(w.getId(), restartAt);

        // Increment restart count and update status to RESTARTING
        w.setRestartCount(nextAttempt);
        w.setStatus(WorkerStatus.RESTARTING);
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        eventService.record(EventType.WORKER_RESTART_ATTEMPT, Severity.WARN, null, w.getId(), null,
                String.format(
                        "Scheduling restart attempt %d/%d for worker %s in %ds. " +
                        "Exponential backoff applied.",
                        nextAttempt, w.getMaxRestarts(), w.getId(), delayMs / 1000));

        log.warn("[WorkerManager] Restart attempt {}/{} for {} scheduled in {}ms",
                nextAttempt, w.getMaxRestarts(), w.getId(), delayMs);
    }

    private void markOutOfService(Worker w) {
        w.setStatus(WorkerStatus.OUT_OF_SERVICE);
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        eventService.record(EventType.WORKER_OUT_OF_SERVICE, Severity.CRITICAL, null, w.getId(), null,
                String.format(
                        "⚠ WORKER %s IS OUT_OF_SERVICE. " +
                        "Failed %d/%d times without recovering. " +
                        "NEXUS has stopped attempting restarts. " +
                        "Operator action required: POST /api/workers/%s/recover",
                        w.getId(), w.getRestartCount(), w.getMaxRestarts(), w.getId()));

        log.error("[WorkerManager] Worker {} → OUT_OF_SERVICE (restarts {}/{})",
                w.getId(), w.getRestartCount(), w.getMaxRestarts());
    }

    /**
     * Inline crash handler — used by watcherTick() to avoid Spring AOP self-invocation.
     * The watcher tick is already @Transactional so these operations participate in it.
     */
    private void handleCrashInline(Worker w, String reason) {
        String before = snap(w);
        w.setStatus(WorkerStatus.CRASHED);
        w.setLastFailureAt(Instant.now());
        w.setLastFailureReason(reason);
        w.setSettledSince(null);
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        // Re-queue orphaned jobs
        jobService.requeueJobsForCrashedWorker(w.getId(), reason);

        eventService.record(EventType.WORKER_CRASHED, Severity.ERROR, null, w.getId(), null,
                String.format("Worker %s crashed (detected by watcher). Reason: %s", w.getId(), reason),
                before, snap(w));

        scheduleRestart(w);
    }

    // ── Operator actions ──────────────────────────────────────────────────

    /**
     * Manually recover an OUT_OF_SERVICE worker.
     * Resets the restart count (fresh budget), resets failure mode to NORMAL,
     * and starts a new worker thread.
     *
     * Operator action — recorded in the event log.
     */
    @Transactional
    public Worker recoverWorker(String workerId) {
        Worker w = requireWorker(workerId);

        if (w.getStatus() != WorkerStatus.OUT_OF_SERVICE) {
            throw new IllegalStateException(
                    "Worker " + workerId + " is not OUT_OF_SERVICE (current status: " + w.getStatus() + ")");
        }

        String before = snap(w);

        // Operator explicitly intervenes — reset restart budget and failure mode
        w.setRestartCount(0);
        w.setFailureMode(WorkerFailureMode.NORMAL);
        w.setStatus(WorkerStatus.STARTING);
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        eventService.record(EventType.WORKER_MANUALLY_RECOVERED, Severity.INFO, null, workerId, null,
                String.format(
                        "Operator manually recovered worker %s. " +
                        "Restart budget reset to 0/%d. Failure mode set to NORMAL. Starting...",
                        workerId, w.getMaxRestarts()),
                before, snap(w));

        // Remove any pending restart entry (operator is taking over)
        restartSchedule.remove(workerId);

        // Start a fresh thread
        startWorkerThread(workerId);
        return w;
    }

    /**
     * Set a worker's failure mode. Called by FailureInjectionController.
     * The failure mode is persisted in the DB so it survives NEXUS restarts.
     */
    @Transactional
    public void setFailureMode(String workerId, WorkerFailureMode mode) {
        Worker w = requireWorker(workerId);
        String before = snap(w);
        w.setFailureMode(mode);
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);

        eventService.record(EventType.OPERATOR_ACTION, Severity.WARN, null, workerId, null,
                String.format(
                        "Operator set failure mode for worker %s to %s. " +
                        "Effect will be applied on next job poll or worker start.",
                        workerId, mode),
                before, snap(w));

        log.warn("[WorkerManager] Failure mode for {} set to {}", workerId, mode);
    }

    /**
     * Send a crash signal to a running worker (simulates a mid-flight kill).
     * The WorkerThread reads this flag before its next job processing cycle.
     */
    @Transactional
    public void signalCrash(String workerId) {
        requireWorker(workerId); // Validates the worker exists
        crashSignals.computeIfAbsent(workerId, k -> new AtomicBoolean(false)).set(true);

        eventService.record(EventType.OPERATOR_ACTION, Severity.WARN, null, workerId, null,
                String.format(
                        "Operator triggered crash injection for worker %s. " +
                        "Worker will crash on next processing cycle.",
                        workerId));

        log.warn("[WorkerManager] Crash signal sent to worker {}", workerId);
    }

    /**
     * Update worker version (called during release deployment).
     */
    @Transactional
    public void updateWorkerVersion(String workerId, String version) {
        Worker w = requireWorker(workerId);
        w.setCurrentVersion(version);
        w.setUpdatedAt(Instant.now());
        workerRepository.save(w);
    }

    // ── Read operations ───────────────────────────────────────────────────

    /**
     * Get the current failure mode for a worker (called by WorkerThread).
     * Uses a fresh DB read to allow live injection.
     */
    @Transactional(readOnly = true)
    public WorkerFailureMode getFailureMode(String workerId) {
        return workerRepository.findById(workerId)
                .map(Worker::getFailureMode)
                .orElse(WorkerFailureMode.NORMAL);
    }

    @Transactional(readOnly = true)
    public List<Worker> getAllWorkers() {
        return workerRepository.findAll();
    }

    @Transactional(readOnly = true)
    public Optional<Worker> getWorker(String workerId) {
        return workerRepository.findById(workerId);
    }

    // ── Internal helpers ──────────────────────────────────────────────────

    private Worker requireWorker(String workerId) {
        return workerRepository.findById(workerId)
                .orElseThrow(() -> new NoSuchElementException("Worker not found: " + workerId));
    }

    private String snap(Worker w) {
        return String.format(
                "{\"id\":\"%s\",\"status\":\"%s\",\"failureMode\":\"%s\",\"restartCount\":%d}",
                w.getId(), w.getStatus(), w.getFailureMode(), w.getRestartCount());
    }
}
