# NEXUS — reliability platform (demo build)

A single-machine model of NEXUS: accepts jobs, dispatches them to simulated
workers, retries with backoff, dead-letters what can't recover, restarts
crashed workers with a limited budget, manages release rollback, and detects
cache/source disagreement. Spring Boot, H2 file-mode database (no external
DB server, no cloud, no network calls at runtime).

## Start

**Needs:** Java 17+, Maven. **Needs internet the first time only**, to
download Spring Boot dependencies (~100MB from Maven Central) — after that
first build it runs fully offline. If the reviewer's machine has no internet
and no cached `.m2` repository, say so up front; this is the one external
dependency in an otherwise fully local build.

```
cd nexus
mvn spring-boot:run
```

Success looks like: logs ending in `Started NexusApplication` and a line
from Spring showing it's listening on port 8080. First boot creates
`nexus-db.mv.db` in the project folder — that file is where all state lives,
and it's what survives a restart.

Open **http://localhost:8080** in a browser.

## Use

The dashboard polls itself every 3 seconds — you don't need to refresh
anything by hand.

**Submit a job** (there's no button for this — use curl or any HTTP client):

```
curl -X POST http://localhost:8080/api/jobs \
  -H "Content-Type: application/json" \
  -d '{"type":"PROCESS_ORDER","payload":"{\"orderId\":123}"}'
```

Watch panel **01 / Job Backlog**: the count under "Queued" ticks up, then
within ~1s moves to "Processing," then to "Completed." Panel **06 / Timeline**
shows the same story as human-readable log lines underneath.

For a faster demo with more visible motion, click **11. Create Backlog** in
the Failure Controls panel and watch 50 jobs move through the pipeline at
once.

## Break

Every failure below is a button in **05 / Failure Controls** — click, then
watch the panel named alongside it.

| # | Button | What it does | Watch |
|---|---|---|---|
| 1 | Kill Worker | Kills a worker mid-job | Panel 02 — worker flips to CRASHED, restarts after backoff, restart counter (`↺ n/5`) increments |
| 3/4 | Set Failure Mode → CRASH_ON_START / SLOW | Worker fails every time it starts, or runs but slowly | Panel 02 — repeated restarts climbing toward `5/5`, then OUT_OF_SERVICE; or a SLOW badge with backlog growing in panel 01 |
| 5 | Duplicate Job | Resubmits a job that's already done | Panel 01 "Duplicates" count increments; panel 06 shows `DUPLICATE_DETECTED`, no reprocessing |
| 6 | Deploy Bad Release | Pushes `v2-bad`, starts a 60s watch window, deliberately crashes worker-2 | Panel 03 flips WATCHING → DEGRADED; a Rollback button appears |
| — | Rollback (appears on a degraded release) | One click, reverts all workers to the previous version | Panel 03 flips to ROLLED_BACK; panel 02 worker versions revert |
| 8 | Cache Mismatch | Sets the cached value to disagree with the source | Panel 04 shows MISMATCH, then auto-repairs within ~30s (`auto-repairs: 1/3`) |
| 9 | Stale Cache | Back-dates the cache timestamp past its 5-minute limit | Panel 04 shows STALE, cache age in red |
| 10 | Dep Down / Restore | Simulates the source system being unreachable | Panel 04 shows DEGRADED, system banner turns amber; click again to restore |
| 11 | Create Backlog | Bulk-creates jobs | Panel 01 queue spikes, drains back down |
| 12 | Rate-Limited Recovery | Drains the backlog at a capped rate instead of all at once | Panel 01 queue count falls steadily rather than instantly |

**Platform crash survival (not a button — do this one yourself):** stop the
process (Ctrl+C or `kill`) while jobs are mid-flight, then run
`mvn spring-boot:run` again. Nothing needs cleaning up. On the next boot the
timeline will show `JOB_INTERRUPTED` events for anything that was
`PROCESSING` when it stopped, and those jobs land back in the queue instead
of vanishing.

## Look

The dashboard is the operator view — one screen, no login. Top to bottom:

1. **Incident banner** — the platform's own plain-English verdict
   (Operational / Degraded / Critical). Read this first.
2. **01 Job Backlog** — what's waiting, running, done, or stuck.
3. **02 Worker Fleet** — each worker's state, version, and restart budget used.
4. **03 Software Releases** — current version, its watch status, rollback if needed.
5. **04 Inventory & Cache Freshness** — one tracked fact, source vs. cache, and its age.
6. **05 Failure Controls** — the break-it buttons above.
7. **06 Timeline** — the full "what happened and why," newest first.

If the banner says something's wrong, panel 06 will say when and why within
the last few lines — that's the fastest way to a first guess.
