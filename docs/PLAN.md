# PulseVigil - features and build plan

## What it is
A web app plus a background service that keeps an eye on other websites and APIs. It checks them every minute from a few locations, only calls something an outage when most locations agree, tracks incidents, sends alerts, and shows it all on a live dashboard and a public status page.

## Features
I picked these so the project covers a bit of everything, not just a CRUD app with a frontend.

| # | Area | Feature |
|---|---|---|
| 1 | Distributed systems | Checker agents in 2-3 regions, outage confirmed by quorum within a time window |
| 2 | Concurrency / scaling | Scheduler -> Redis job queue -> worker pool that can scale out, with jitter so checks don't all fire at once |
| 3 | Networking | HTTP checks (status code, body/JSON), TLS certificate expiry, DNS resolution, TCP port |
| 4 | Reliability | Incident lifecycle (open -> acknowledged -> resolved), dedup, alert cooldown, maintenance windows |
| 5 | Integrations | Webhooks (Slack, Telegram, generic) with exponential backoff retries and idempotency keys |
| 6 | Data | TimescaleDB for check results, retention (raw 7 days -> hourly 90 days -> daily), SLO / error budget |
| 7 | Security | JWT auth, admin/viewer roles, hashed API keys |
| 8 | Frontend | React + TypeScript dashboard with WebSocket updates, public status page with incident history |
| 9 | Observability | Prometheus metrics, Grafana dashboard, JSON logs |
| 10 | Testing | Testcontainers integration tests, k6 load test to find out how many monitors it can handle |
| 11 | DevOps | Docker Compose, GitHub Actions CI, Kubernetes manifests (k3d), demo deploy |
| 12 | Design | `docs/DESIGN.md` with architecture diagrams, trade-offs and how it would scale |

## Schedule
| Day | Work |
|---|---|
| 1 | Spring Boot setup, Docker Compose (Postgres/Timescale, Redis), Flyway, CI, monitor CRUD API |
| 2 | Scheduler, Redis queue, worker pool; HTTP / TLS / DNS / TCP checks; store results in a hypertable |
| 3 | JWT auth, roles, API keys; React dashboard with monitor list, status and response time charts |
| 4 | Checker agents with regions, quorum outage confirmation, incident lifecycle |
| 5 | Webhooks with retries, maintenance windows, retention and SLO numbers |
| 6 | WebSocket live updates, public status page, Prometheus + Grafana, logging |
| 7 | Testcontainers tests, k6 load test, Kubernetes, deploy, DESIGN.md, README cleanup |
