# NEXUS — Reliability Platform

NEXUS is a reliability-focused job processing platform.

It accepts background jobs, assigns them to workers, and keeps track of what happens when something goes wrong.

The main idea is simple:

> **NEXUS is not only about processing jobs. It is about handling failures safely, recovering from them, and making the system state visible to the operator.**

The platform demonstrates worker failures, retries and recovery, duplicate-job detection, release degradation and rollback, cache/source consistency checks, dependency failures, backlog handling, and rate-limited recovery.

### Tech Stack

- Java 17
- Spring Boot
- Spring Data JPA / Hibernate
- H2 file-based database
- HTML
- CSS
- JavaScript
- Maven

The application runs locally and does not require an external database or cloud service.

---

# System Architecture

```text
                         ┌──────────────────────┐
                         │      Operator        │
                         │      / Reviewer      │
                         └──────────┬───────────┘
                                    │
                                    ▼
                         ┌──────────────────────┐
                         │   Web Dashboard      │
                         │   HTML / CSS / JS    │
                         └──────────┬───────────┘
                                    │ HTTP
                                    ▼
                    ┌───────────────────────────────┐
                    │       Spring Boot API         │
                    │        Controllers            │
                    └──────────────┬────────────────┘
                                   │
             ┌─────────────────────┼─────────────────────┐
             │                     │                     │
             ▼                     ▼                     ▼
      ┌─────────────┐      ┌─────────────┐      ┌──────────────┐
      │ Job Service │      │   Worker    │      │   Release    │
      │             │      │   Manager   │      │   Service    │
      └──────┬──────┘      └──────┬──────┘      └──────┬───────┘
             │                    │                    │
             │                    ▼                    │
             │             ┌─────────────┐             │
             │             │   Workers   │             │
             │             │ W1 W2 W3   │             │
             │             └──────┬──────┘             │
             │                    │                    │
             └────────────────────┼────────────────────┘
                                  │
                    ┌─────────────┴─────────────┐
                    │                           │
                    ▼                           ▼
             ┌──────────────┐          ┌─────────────────┐
             │  Recovery    │          │   Consistency   │
             │   Service    │          │    Service      │
             └──────┬───────┘          └────────┬────────┘
                    │                           │
                    ▼                           ▼
             ┌─────────────────┐         ┌──────────────┐
             │ Backlog / Queue │         │ Source/Cache │
             │ Rate-Limited    │         │  Monitoring  │
             │ Recovery        │         └──────────────┘
             └─────────────────┘

                    All important events
                            │
                            ▼
                    ┌───────────────┐
                    │ Event Service │
                    │ Audit Timeline│
                    └───────┬───────┘
                            │
                            ▼
                    ┌───────────────┐
                    │ H2 Database   │
                    │ JPA/Hibernate │
                    └───────────────┘
```

### How it works

1. The operator uses the web dashboard.
2. The frontend sends requests to the Spring Boot REST API.
3. Controllers pass those requests to the appropriate service.
4. `JobService` manages jobs.
5. `WorkerManager` manages the worker fleet and worker failures.
6. `ReleaseService` handles releases and rollback.
7. `ConsistencyService` checks source data against cached data.
8. `RecoveryService` handles controlled recovery and backlog processing.
9. `EventService` records important events in the timeline.
10. JPA/Hibernate stores the application state in the H2 database.

The main reliability flow is:

```text
Failure
   ↓
Detection
   ↓
State Change
   ↓
Recovery / Degradation
   ↓
Event Recorded
   ↓
Visible to Operator
```

---

# 1. Start

## Requirements

- Java 17+
- Maven

The first build may need internet access so Maven can download the Spring Boot dependencies from Maven Central.

After the dependencies are downloaded, the application runs locally without an external database, cloud service, or runtime network dependency.

## Run

From the project root:

```bash
cd nexus
mvn spring-boot:run
```

A successful startup should end with something similar to:

```text
Started NexusApplication
```

The application runs on:

```text
http://localhost:8080
```

Open that address in your browser.

On first startup, the H2 file database is created in the project directory. The database stores the application state and allows relevant state to survive a restart.

---

# 2. Use

The dashboard is the main operator interface.

It automatically refreshes its information, so the reviewer does not need to manually refresh the page.

## Submit a Job

A job can be submitted through the REST API.

Example:

```bash
curl -X POST http://localhost:8080/api/jobs ^
-H "Content-Type: application/json" ^
-d "{\"type\":\"PROCESS_ORDER\",\"payload\":\"{\\\"orderId\\\":123}\"}"
```

The basic flow is:

```text
Job Submitted
     ↓
Queued
     ↓
Picked by Worker
     ↓
Processing
     ↓
Completed
```

On the dashboard:

- **01 / Job Backlog** shows the job moving through the system.
- **02 / Worker Fleet** shows which worker is processing it.
- **06 / Timeline** records the important events.

For a faster demonstration, use **Create Backlog** in the Failure Controls section. This creates multiple jobs so the movement through the system is easier to see.

---

# 3. Break — Failure Demonstrations

NEXUS contains controls that allow the reviewer to deliberately create failures and observe how the platform responds.

All of these controls are available in:

**05 / Failure Controls**

---

## 1. Kill Worker

Simulates an unexpected worker failure while the worker is processing work.

### What happens

```text
Worker Processing
       ↓
Worker Fails
       ↓
Failure Detected
       ↓
Worker Restart
       ↓
Recovery
```

### Watch

**02 / Worker Fleet**

The worker changes state, restarts after backoff, and its restart counter increases.

The **06 / Timeline** also records the failure and recovery events.

---

## 2. Set Failure Mode

Workers can be placed into different modes:

```text
NORMAL
SLOW
CRASH
CRASH_ON_START
```

### NORMAL

Normal processing.

### SLOW

The worker processes jobs more slowly.

This can be used to show how slower workers affect the backlog.

### CRASH

The worker deliberately crashes.

### CRASH_ON_START

The worker crashes whenever it starts.

This can demonstrate repeated restart attempts and the restart limit.

### Watch

**02 / Worker Fleet**

For repeated failures, the restart count increases toward the allowed limit. If the worker cannot recover within that limit, it can become unavailable.

---

## 3. Duplicate Job

This simulates the same job being delivered again.

Normally:

```text
Job 101
   ↓
Worker
   ↓
Processed
```

A duplicate delivery could look like:

```text
Job 101
   ↓
Job 101 again
```

NEXUS detects the duplicate instead of creating a second piece of work.

### Watch

- Duplicate count in **01 / Job Backlog**
- `DUPLICATE_DETECTED` in **06 / Timeline**
- No second processing of the same work

---

## 4. Deploy Bad Release

This simulates deploying a faulty release.

The control:

- deploys `v2-bad`
- starts a release watch/probation period
- deliberately causes a worker failure

### Watch

**03 / Software Releases**

The release can move from:

```text
WATCHING
   ↓
DEGRADED
```

If the release becomes degraded, a rollback option becomes available.

---

## 5. Rollback

Rollback is available after a release becomes degraded.

It returns the workers to the previous release version.

### Watch

- **03 / Software Releases**
- **02 / Worker Fleet**
- **06 / Timeline**

The release should show that it was rolled back.

---

## 6. Cache Mismatch

NEXUS tracks a simple source value and cached value.

Example:

```text
Source = 50
Cache  = 52
```

The values disagree, so the system detects:

```text
MISMATCH
```

NEXUS can automatically repair the cache using the source value as the authoritative value.

```text
Source = 50
Cache  = 52

      ↓ Auto Repair

Source = 50
Cache  = 50
```

### Watch

**04 / Inventory & Cache Freshness**

You can also see the repair information and related events in the timeline.

---

## 7. Stale Cache

A cache can also be considered unsafe if it is too old, even when its value is correct.

For example:

```text
Cache Age = 8 minutes
Maximum Age = 5 minutes
```

NEXUS marks the cache as:

```text
STALE
```

### Watch

**04 / Inventory & Cache Freshness**

The cache age and stale state are shown on the dashboard.

---

## 8. Dependency Down / Restore

This simulates the source inventory dependency becoming unavailable.

Click:

**Dep Down**

The system should not pretend everything is healthy.

Instead:

```text
Dependency Unavailable
          ↓
       DEGRADED
```

The dashboard shows the degraded state.

Click the restore control to bring the dependency back.

### Watch

- System status/banner
- **04 / Inventory & Cache Freshness**
- **06 / Timeline**

---

## 9. Create Backlog

Creates a larger number of jobs at once.

This simulates a situation where work arrives faster than workers can process it.

```text
Many Jobs
    ↓
Queue
    ↓
Backlog
```

### Watch

**01 / Job Backlog**

The queued job count increases and then gradually decreases as workers process the jobs.

---

## 10. Rate-Limited Recovery

After a backlog has been created, recovery can be started at a controlled rate.

The goal is to avoid processing everything at once and creating another load spike.

```text
Large Backlog
      ↓
Controlled Recovery
      ↓
Fixed Processing Rate
      ↓
Backlog Gradually Decreases
```

### Watch

**01 / Job Backlog**

The queue should decrease steadily instead of disappearing immediately.

---

# 4. Platform Restart / Crash Recovery

This is not a dashboard button.

To test platform restart recovery:

1. Start NEXUS.
2. Let some jobs enter `PROCESSING`.
3. Stop the application using `Ctrl+C`.
4. Start it again:

```bash
mvn spring-boot:run
```

NEXUS checks the jobs that were processing when the application stopped.

Jobs that were interrupted are recorded as interrupted and returned to the queue instead of simply disappearing.

The timeline records the corresponding events.

---

# 5. Look — Operator Dashboard

The dashboard is designed as the main control room for NEXUS.

The important sections are:

### System / Incident Banner

Shows the current high-level state:

```text
Operational
Degraded
Critical
```

This is the first thing to check.

### 01 / Job Backlog

Shows:

- queued jobs
- processing jobs
- completed jobs
- backlog

### 02 / Worker Fleet

Shows:

- worker state
- worker version
- restart information
- failure/recovery state

### 03 / Software Releases

Shows:

- current release
- release state
- watch/probation status
- rollback when required

### 04 / Inventory & Cache Freshness

Shows:

- source value
- cached value
- consistency state
- cache age
- dependency state

### 05 / Failure Controls

Contains the controls used to deliberately create the failure scenarios.

### 06 / Timeline

Shows the sequence of important system and operator events.

This is useful when investigating a failure because it answers:

> **What happened, when did it happen, and what did NEXUS do about it?**

---

# Design Principle

The main idea behind NEXUS is:

> **Failures should not be hidden. They should be detected, handled, recorded, and clearly shown to the operator.**

NEXUS therefore focuses not only on the successful path:

```text
Job → Worker → Completed
```

but also on the failure paths:

```text
Worker Failure → Detection → Recovery
```

```text
Duplicate Delivery → Detection → No Duplicate Work
```

```text
Bad Release → Degradation → Rollback
```

```text
Cache Problem → Detection → Repair / Degradation
```

```text
Dependency Failure → Detection → Honest Degraded State
```

```text
Backlog → Controlled Recovery → Normal Processing
```
