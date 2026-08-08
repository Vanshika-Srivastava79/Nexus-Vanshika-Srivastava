package com.nexus.repository;

import com.nexus.model.Worker;
import com.nexus.model.WorkerStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface WorkerRepository extends JpaRepository<Worker, String> {

    /** All workers in a given status — used by the heartbeat watcher. */
    List<Worker> findByStatus(WorkerStatus status);

    /** Workers in any of the given statuses — e.g., RUNNING + SLOW for heartbeat monitoring. */
    List<Worker> findByStatusIn(List<WorkerStatus> statuses);

    /**
     * RUNNING workers that have a non-zero restart count — used by the settling checker
     * to determine which workers need a RECOVERED event emitted.
     */
    List<Worker> findByStatusAndRestartCountGreaterThan(WorkerStatus status, int count);
}
