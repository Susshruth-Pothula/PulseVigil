# PulseVigil

PulseVigil is an uptime and status monitor I'm building to learn how monitoring tools like UptimeRobot or Better Stack work under the hood.

You add a website or API, and PulseVigil checks it on a schedule from more than one location. A site only counts as "down" when most of the checkers agree, so one flaky network path doesn't trigger a false alarm. When something does go down it opens an incident, sends an alert, and shows it on a live dashboard and a public status page.

Still a work in progress. The full feature list and build plan is in [docs/PLAN.md](docs/PLAN.md).

## Planned features
- Checks from multiple regions, outage confirmed only when a majority agree
- Worker pool fed by a Redis job queue, so checks can scale out
- HTTP (with status/body checks), TLS certificate expiry, DNS and TCP checks
- Incidents that go open -> acknowledged -> resolved, with dedup, cooldowns and maintenance windows
- Webhook alerts (Slack, Telegram, generic) with retries
- Time-series storage with retention, plus SLO / error budget numbers
- JWT login, admin/viewer roles and API keys
- React dashboard with live updates over WebSockets, and a public status page
- Prometheus + Grafana to monitor the monitor itself
- Integration tests with Testcontainers and a k6 load test
- Docker Compose, GitHub Actions CI and a Kubernetes setup

## Tech stack
Java, Spring Boot, PostgreSQL + TimescaleDB, Redis, React + TypeScript, Docker, GitHub Actions, Kubernetes, Prometheus, Grafana, k6

## Author
Susshruth Chandhra Gnan Pothula ([@Susshruth-Pothula](https://github.com/Susshruth-Pothula))
