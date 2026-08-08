package com.nexus.controller;

import com.nexus.model.Event;
import com.nexus.model.Worker;
import com.nexus.model.WorkerFailureMode;
import com.nexus.service.EventService;
import com.nexus.service.WorkerManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST controller for worker management.
 *
 * GET  /api/workers                — list all workers
 * GET  /api/workers/{id}           — get a specific worker
 * POST /api/workers/{id}/recover   — manually recover an OUT_OF_SERVICE worker
 * GET  /api/workers/{id}/events    — event history for a specific worker
 */
@RestController
@RequestMapping("/api/workers")
public class WorkerController {

    @Autowired
    private WorkerManager workerManager;

    @Autowired
    private EventService eventService;

    /** List all workers with current status, restart count, and last heartbeat. */
    @GetMapping
    public List<Worker> listWorkers() {
        return workerManager.getAllWorkers();
    }

    /** Get a specific worker by id. */
    @GetMapping("/{id}")
    public ResponseEntity<Worker> getWorker(@PathVariable String id) {
        return workerManager.getWorker(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * Manually recover an OUT_OF_SERVICE worker.
     *
     * This is the one-action operator recovery path. It:
     *   - Resets the restart budget to 0
     *   - Resets the failure mode to NORMAL
     *   - Starts a new worker thread
     *
     * POST /api/workers/worker-2/recover
     */
    @PostMapping("/{id}/recover")
    public ResponseEntity<?> recoverWorker(@PathVariable String id) {
        try {
            Worker w = workerManager.recoverWorker(id);
            return ResponseEntity.ok(Map.of(
                    "message", "Worker " + id + " recovery initiated.",
                    "worker", w));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Get the recent event history for a specific worker.
     * Used by the dashboard to show per-worker incident details.
     */
    @GetMapping("/{id}/events")
    public List<Event> getWorkerEvents(@PathVariable String id) {
        return eventService.getWorkerEvents(id);
    }
}
