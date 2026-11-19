# PulseVigil - features and roadmap

## What it is
A web app plus a background service that keeps an eye on other websites and APIs. It checks them every minute from a few locations, only calls something an outage when most locations agree, tracks incidents, sends alerts, and shows it all on a live dashboard and a public status page.

## Why I'm building it
The main problem I wanted to work on is telling a real outage apart from a failure on one network path. If a site is only checked from one place, a DNS problem, a bad route or packet loss somewhere between the checker and the site can make it look down even though the service itself is working fine. That's how you end up with false alerts. Checking from several regions and only opening an incident when most of them see the failure within the same time window fixes most of that. The other features are what that needs around it: a queue and workers to run the checks, storage for the results, incidents and alerts when something is confirmed down, and a way to see it all.

## Features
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

## Roadmap
The work is split into seven phases, done in this order. Phase 1 is finished.

| Phase | What it covers |
|---|---|
| 1. Foundation | Spring Boot backend, Docker Compose for PostgreSQL/TimescaleDB and Redis, Flyway migrations, monitor CRUD API, CI |
| 2. Check engine | Scheduler, Redis job queue and worker pool; HTTP, TLS, DNS and TCP checks; check results stored in a TimescaleDB hypertable |
| 3. Login and dashboard | JWT login, roles and API keys; React dashboard with the monitor list, status and response time charts |
| 4. Distributed checks and incidents | Checker agents in different regions, quorum-based outage confirmation, incident lifecycle |
| 5. Alerts and data | Webhook alerts with retries, maintenance windows, data retention and SLO numbers |
| 6. Live updates and self-monitoring | WebSocket updates, public status page, Prometheus metrics with Grafana, structured logging |
| 7. Testing, deployment and documentation | Testcontainers integration tests, k6 load test, Kubernetes manifests, demo deploy, design doc |
