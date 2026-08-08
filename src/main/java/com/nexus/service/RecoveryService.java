package com.nexus.service;

import com.nexus.model.EventType;
import com.nexus.model.Severity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * RecoveryService — controls rate-limited backlog recovery when workers return.
 *
 * Requirement R-11: Backlog recovery must be speed-limited so that returning workers
 * do not overload healthy services.
 *
 * Enforcement: WorkerThread calls {@link #throttleIfActive()} after each completed job
 * while recovery mode is on. Delay = 1000ms / rateJobsPerSecond.
 */
@Service
public class RecoveryService {

    private static final Logger log = LoggerFactory.getLogger(RecoveryService.class);

    @Autowired
    private EventService eventService;

    @Lazy
    @Autowired
    private JobService jobService;

    @Value("${nexus.recovery.rate-jobs-per-second:5}")
    private int rateLimitJobsPerSec;

    private final AtomicBoolean recoveryActive = new AtomicBoolean(false);

    /** Jobs completed under rate-limit since recovery started (for operator visibility). */
    private final AtomicLong recoveredJobCount = new AtomicLong(0);

    /**
     * Activate rate-limited recovery mode.
     */
    public void startRecovery() {
        recoveryActive.set(true);
        recoveredJobCount.set(0);
        eventService.record(EventType.RECOVERY_STARTED, Severity.WARN, null, null, null,
                String.format(
                        "Backlog recovery initiated. Workers will process at most %d job(s)/sec " +
                        "until the backlog is drained (R-11 Rate Limiting).",
                        rateLimitJobsPerSec));
        log.warn("[RecoveryService] Started rate-limited backlog recovery ({}/s)", rateLimitJobsPerSec);
    }

    /**
     * Stop recovery mode (returns to normal processing speed).
     */
    public void stopRecovery() {
        if (recoveryActive.getAndSet(false)) {
            long count = recoveredJobCount.get();
            eventService.record(EventType.RECOVERY_COMPLETE, Severity.INFO, null, null, null,
                    String.format(
                            "Backlog recovery completed. %d job(s) processed under rate limit. " +
                            "Normal processing speed resumed.", count));
            log.info("[RecoveryService] Backlog recovery completed (jobs={}).", count);
        }
    }

    public boolean isRecoveryActive() {
        return recoveryActive.get();
    }

    public int getRateLimitJobsPerSec() {
        return rateLimitJobsPerSec;
    }

    public long getRecoveredJobCount() {
        return recoveredJobCount.get();
    }

    /**
     * Delay between jobs while recovery mode is active.
     * Called by WorkerThread after each successful job completion.
     *
     * @return milliseconds to sleep (0 if recovery is not active)
     */
    public long throttleDelayMs() {
        if (!recoveryActive.get()) {
            return 0;
        }
        int rate = Math.max(1, rateLimitJobsPerSec);
        return 1000L / rate;
    }

    /**
     * Record that one job was processed under recovery rate limiting.
     * Auto-stops recovery when the backlog is fully drained.
     */
    public void onJobProcessedUnderRecovery() {
        if (!recoveryActive.get()) {
            return;
        }
        long n = recoveredJobCount.incrementAndGet();
        if (n == 1 || n % 5 == 0) {
            eventService.record(EventType.RECOVERY_RATE_LIMITED, Severity.INFO, null, null, null,
                    String.format(
                            "Rate-limited recovery active: %d job(s) processed so far at ≤%d/sec.",
                            n, rateLimitJobsPerSec));
        }
        if (jobService.isBacklogEmpty()) {
            stopRecovery();
        }
    }
}
