package com.nexus.service;

import com.nexus.model.*;
import com.nexus.repository.ReleaseRepository;
import com.nexus.repository.WorkerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * ReleaseService — manages software deployments and rollbacks.
 *
 * Guarantees:
 *   - R-06: Rollback path is mandatory before deploying. Rollback is a 1-click action.
 *   - R-07: Releases enter a WATCHING period. If worker failures occur after a release,
 *     the release is automatically marked DEGRADED and correlated in the timeline.
 */
@Service
public class ReleaseService {

    private static final Logger log = LoggerFactory.getLogger(ReleaseService.class);

    @Autowired
    private ReleaseRepository releaseRepository;

    @Autowired
    private WorkerRepository workerRepository;

    @Autowired
    private WorkerManager workerManager;

    @Autowired
    private EventService eventService;

    @Value("${nexus.release.default-watch-period-secs:60}")
    private int defaultWatchPeriodSecs;

    /**
     * Prepare a new release. Requires a known rollback target.
     */
    @Transactional
    public Release prepareRelease(String version, String previousVersion, Integer watchPeriodSecs) {
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("Version is required.");
        }
        if (previousVersion == null || previousVersion.isBlank()) {
            // Find current active version from latest release or workers
            previousVersion = getCurrentActiveVersion();
        }

        int watchSecs = (watchPeriodSecs != null && watchPeriodSecs > 0) ? watchPeriodSecs : defaultWatchPeriodSecs;

        Release release = new Release();
        release.setId(UUID.randomUUID().toString());
        release.setVersion(version);
        release.setStatus(ReleaseStatus.PREPARING);
        release.setPreviousVersion(previousVersion);
        release.setRollbackTarget(previousVersion); // Required rollback target
        release.setWatchPeriodSecs(watchSecs);
        release.setCreatedAt(Instant.now());
        release.setUpdatedAt(Instant.now());
        releaseRepository.save(release);

        eventService.record(EventType.RELEASE_PREPARED, Severity.INFO,
                null, null, release.getId(),
                String.format("Release %s prepared. Rollback target: %s. Watch period: %ds.",
                        version, previousVersion, watchSecs));

        log.info("[ReleaseService] Prepared release {} with rollback target {}", version, previousVersion);
        return release;
    }

    /**
     * Deploy a release to all workers.
     */
    @Transactional
    public Release deployRelease(String releaseId) {
        Release release = releaseRepository.findById(releaseId)
                .orElseThrow(() -> new NoSuchElementException("Release not found: " + releaseId));

        if (release.getStatus() != ReleaseStatus.PREPARING) {
            throw new IllegalStateException("Can only deploy releases in PREPARING state. Current: " + release.getStatus());
        }

        Instant now = Instant.now();
        Instant watchUntil = now.plusSeconds(release.getWatchPeriodSecs());

        release.setStatus(ReleaseStatus.DEPLOYING);
        release.setDeployedAt(now);
        release.setWatchUntil(watchUntil);
        release.setUpdatedAt(now);
        releaseRepository.save(release);

        eventService.record(EventType.RELEASE_DEPLOYING, Severity.INFO,
                null, null, release.getId(),
                String.format("Deploying release %s to all workers...", release.getVersion()));

        // Update all workers to new release version
        List<Worker> workers = workerRepository.findAll();
        for (Worker w : workers) {
            workerManager.updateWorkerVersion(w.getId(), release.getVersion());
        }

        release.setStatus(ReleaseStatus.WATCHING);
        release.setUpdatedAt(Instant.now());
        releaseRepository.save(release);

        eventService.record(EventType.RELEASE_WATCHING, Severity.INFO,
                null, null, release.getId(),
                String.format("Release %s is now in WATCHING state for %ds (until %s).",
                        release.getVersion(), release.getWatchPeriodSecs(), watchUntil));

        log.info("[ReleaseService] Deployed release {}. Watching until {}", release.getVersion(), watchUntil);
        return release;
    }

    /**
     * One-action Rollback. Reverts all workers to the rollback target version.
     */
    @Transactional
    public Release rollbackRelease(String releaseId) {
        Release release = releaseRepository.findById(releaseId)
                .orElseThrow(() -> new NoSuchElementException("Release not found: " + releaseId));

        String target = release.getRollbackTarget();
        if (target == null || target.isBlank()) {
            throw new IllegalStateException("No rollback target specified for release " + release.getVersion());
        }

        release.setStatus(ReleaseStatus.ROLLBACK);
        release.setUpdatedAt(Instant.now());
        releaseRepository.save(release);

        eventService.record(EventType.RELEASE_ROLLBACK_STARTED, Severity.WARN,
                null, null, release.getId(),
                String.format("Rollback initiated for release %s. Reverting workers to %s.",
                        release.getVersion(), target));

        // Revert workers to target version and reset failure modes to NORMAL
        List<Worker> workers = workerRepository.findAll();
        for (Worker w : workers) {
            workerManager.updateWorkerVersion(w.getId(), target);
            if (w.getFailureMode() != WorkerFailureMode.NORMAL) {
                workerManager.setFailureMode(w.getId(), WorkerFailureMode.NORMAL);
            }
        }

        release.setStatus(ReleaseStatus.ROLLED_BACK);
        release.setResult("Rolled back to " + target + " in response to operator action or degradation.");
        release.setUpdatedAt(Instant.now());
        releaseRepository.save(release);

        eventService.record(EventType.RELEASE_ROLLED_BACK, Severity.WARN,
                null, null, release.getId(),
                String.format("Release %s successfully ROLLED_BACK to %s. All workers running version %s.",
                        release.getVersion(), target, target));

        log.warn("[ReleaseService] Release {} rolled back to {}", release.getVersion(), target);
        return release;
    }

    /**
     * Periodic watcher for releases in WATCHING state.
     * Correlates worker failures with the current release.
     */
    @Scheduled(fixedDelay = 5000)
    @Transactional
    public void watchReleases() {
        List<Release> watching = releaseRepository.findByStatus(ReleaseStatus.WATCHING);
        if (watching.isEmpty()) return;

        Instant now = Instant.now();

        for (Release release : watching) {
            // Check if any workers are CRASHED, RESTARTING, or OUT_OF_SERVICE since deployment
            List<Worker> failedWorkers = workerRepository.findAll().stream()
                    .filter(w -> w.getStatus() == WorkerStatus.CRASHED ||
                                 w.getStatus() == WorkerStatus.RESTARTING ||
                                 w.getStatus() == WorkerStatus.OUT_OF_SERVICE)
                    .toList();

            if (!failedWorkers.isEmpty()) {
                release.setStatus(ReleaseStatus.DEGRADED);
                release.setResult(failedWorkers.size() + " worker(s) failed during watching period: " +
                        failedWorkers.stream().map(Worker::getId).toList());
                release.setUpdatedAt(now);
                releaseRepository.save(release);

                eventService.record(EventType.RELEASE_DEGRADED, Severity.ERROR,
                        null, null, release.getId(),
                        String.format("RELEASE DEGRADED: %d worker(s) (%s) failed during probation of release %s. " +
                                "One-action rollback to %s recommended.",
                                failedWorkers.size(),
                                failedWorkers.stream().map(Worker::getId).toList(),
                                release.getVersion(), release.getRollbackTarget()));

                log.error("[ReleaseService] Release {} DEGRADED due to worker failures", release.getVersion());

            } else if (now.isAfter(release.getWatchUntil())) {
                // Probation period passed cleanly
                release.setStatus(ReleaseStatus.HEALTHY);
                release.setResult("Passed watching period with zero worker failures.");
                release.setUpdatedAt(now);
                releaseRepository.save(release);

                eventService.record(EventType.RELEASE_HEALTHY, Severity.INFO,
                        null, null, release.getId(),
                        String.format("Release %s completed watch period successfully. Status: HEALTHY.",
                                release.getVersion()));

                log.info("[ReleaseService] Release {} marked HEALTHY", release.getVersion());
            }
        }
    }

    @Transactional(readOnly = true)
    public List<Release> getAllReleases() {
        return releaseRepository.findAllByOrderByCreatedAtDesc();
    }

    @Transactional(readOnly = true)
    public Optional<Release> getLatestRelease() {
        return releaseRepository.findFirstByOrderByCreatedAtDesc();
    }

    private String getCurrentActiveVersion() {
        return workerRepository.findAll().stream()
                .map(Worker::getCurrentVersion)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse("v1");
    }
}
