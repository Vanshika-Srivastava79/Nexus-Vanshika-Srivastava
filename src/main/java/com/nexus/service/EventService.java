package com.nexus.service;

import com.nexus.model.Event;
import com.nexus.model.EventType;
import com.nexus.model.Severity;
import com.nexus.repository.EventRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Central audit/event service.
 *
 * Every platform decision — job state change, worker crash, release deployment,
 * consistency check, operator action — MUST produce at least one Event record here.
 *
 * This is how Promise 5 (The Past Can Be Reconstructed) is fulfilled.
 * All subsystems call this service; the events table becomes the single timeline.
 */
@Service
public class EventService {

    @Autowired
    private EventRepository eventRepository;

    // ── Convenience overloads ─────────────────────────────────────────────

    /** Record a system-level event (no specific job/worker/release). */
    @Transactional
    public Event record(EventType type, Severity severity, String message) {
        return save(type, severity, null, null, null, message, null, null);
    }

    /** Record an event associated with a job, worker, and/or release. */
    @Transactional
    public Event record(EventType type, Severity severity,
                        String jobId, String workerId, String releaseId,
                        String message) {
        return save(type, severity, jobId, workerId, releaseId, message, null, null);
    }

    /** Record a state-transition event with before/after snapshots. */
    @Transactional
    public Event record(EventType type, Severity severity,
                        String jobId, String workerId, String releaseId,
                        String message, String beforeState, String afterState) {
        return save(type, severity, jobId, workerId, releaseId, message, beforeState, afterState);
    }

    // ── Internal builder ──────────────────────────────────────────────────

    private Event save(EventType type, Severity severity,
                       String jobId, String workerId, String releaseId,
                       String message, String beforeState, String afterState) {
        Event event = new Event();
        event.setId(UUID.randomUUID().toString());
        event.setEventType(type);
        event.setSeverity(severity);
        event.setTimestamp(Instant.now());
        event.setJobId(jobId);
        event.setWorkerId(workerId);
        event.setReleaseId(releaseId);
        event.setMessage(message != null ? message : "(no message)");
        event.setBeforeState(beforeState);
        event.setAfterState(afterState);
        return eventRepository.save(event);
    }

    // ── Query methods ─────────────────────────────────────────────────────

    /** The 200 most recent events — the operator timeline. Newest first. */
    @Transactional(readOnly = true)
    public List<Event> getTimeline() {
        return eventRepository.findTop200ByOrderByTimestampDesc();
    }

    /** Events related to a specific worker. */
    @Transactional(readOnly = true)
    public List<Event> getWorkerEvents(String workerId) {
        return eventRepository.findByWorkerIdOrderByTimestampDesc(workerId);
    }

    /** Events related to a specific job. */
    @Transactional(readOnly = true)
    public List<Event> getJobEvents(String jobId) {
        return eventRepository.findByJobIdOrderByTimestampDesc(jobId);
    }

    /** Events related to a specific release. */
    @Transactional(readOnly = true)
    public List<Event> getReleaseEvents(String releaseId) {
        return eventRepository.findByReleaseIdOrderByTimestampDesc(releaseId);
    }
}
