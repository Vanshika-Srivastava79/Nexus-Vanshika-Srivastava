package com.nexus.repository;

import com.nexus.model.Job;
import com.nexus.model.JobStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface JobRepository extends JpaRepository<Job, String> {

    /** All jobs with a given status. Used for dashboard stats and filtering. */
    List<Job> findByStatus(JobStatus status);

    /**
     * The oldest QUEUED job — for FIFO processing order.
     * "Oldest" = lowest createdAt, ensuring fairness.
     */
    Optional<Job> findFirstByStatusOrderByCreatedAtAsc(JobStatus status);

    /**
     * A RETRY_SCHEDULED job whose backoff delay has elapsed.
     * Used by the processing loop to pick up jobs that are ready to retry.
     */
    Optional<Job> findFirstByStatusAndRetryAfterBeforeOrderByRetryAfterAsc(
            JobStatus status, Instant now);

    /**
     * All PROCESSING jobs assigned to a specific worker.
     * Used when a worker crashes to re-queue its in-flight jobs.
     */
    List<Job> findByStatusAndAssignedWorker(JobStatus status, String assignedWorker);

    /** Count of jobs in each status — used for dashboard statistics. */
    long countByStatus(JobStatus status);

    /** All jobs ordered newest first — for the job list view. */
    List<Job> findAllByOrderByCreatedAtDesc();
}
