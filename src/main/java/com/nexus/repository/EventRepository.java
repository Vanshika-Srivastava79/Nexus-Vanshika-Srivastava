package com.nexus.repository;

import com.nexus.model.Event;
import com.nexus.model.EventType;
import com.nexus.model.Severity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface EventRepository extends JpaRepository<Event, String> {

    /** The 200 most recent events across all subsystems — the operator timeline. */
    List<Event> findTop200ByOrderByTimestampDesc();

    /** Events related to a specific worker — for per-worker history. */
    List<Event> findByWorkerIdOrderByTimestampDesc(String workerId);

    /** Events related to a specific job — for per-job history. */
    List<Event> findByJobIdOrderByTimestampDesc(String jobId);

    /** Events related to a specific release — for release timeline. */
    List<Event> findByReleaseIdOrderByTimestampDesc(String releaseId);

    /** Events at or above a given severity — for filtering by importance. */
    List<Event> findBySeverityInOrderByTimestampDesc(List<Severity> severities);

    /** Events of a specific type — for targeted filtering. */
    List<Event> findByEventTypeOrderByTimestampDesc(EventType type);

    /** Count of events of a specific type — used for duplicate-delivery stats. */
    long countByEventType(EventType type);

    /** Events since a given time — used for release correlation window. */
    List<Event> findByTimestampAfterOrderByTimestampAsc(Instant since);
}
