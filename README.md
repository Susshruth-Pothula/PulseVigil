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

## Running locally
Right now this starts the backend (monitor API) with PostgreSQL/TimescaleDB and Redis. The other parts get added here as they're built.

### Prerequisites
- Git
- JDK 21 or newer (`java -version` should show 21+). Maven isn't needed, the repo includes the Maven wrapper.
- Docker with Docker Compose v2 (Docker Desktop on Windows and macOS). It needs to be running.

Ports 5432 (PostgreSQL), 6379 (Redis) and 8080 (backend) need to be free.

### 1. Clone the repo
```bash
git clone https://github.com/Susshruth-Pothula/PulseVigil.git
cd PulseVigil
```

### 2. Create your `.env`
```bash
cp .env.example .env
```
On Windows PowerShell: `Copy-Item .env.example .env`

The defaults work as they are, so you only need to edit `.env` if you want different values. `.env` is gitignored.

### 3. Start PostgreSQL and Redis
```bash
docker compose up -d --wait
docker compose ps
```
Both `db` and `redis` should show as `healthy`. The database data is kept in a Docker volume, so it survives `docker compose down`.

### 4. Run the backend
```bash
cd backend
./mvnw spring-boot:run
```
On Windows: `.\mvnw.cmd spring-boot:run`

The first run takes a while because Maven downloads the dependencies. Flyway creates the tables on startup.

### 5. Check that it's running
```bash
curl http://localhost:8080/actuator/health
```
The response should contain `"status":"UP"`. Then try creating and listing a monitor:
```bash
curl -X POST http://localhost:8080/api/monitors -H "Content-Type: application/json" -d '{"name":"Example","type":"HTTP","target":"https://example.com"}'
curl http://localhost:8080/api/monitors
```
In PowerShell use `curl.exe` instead of `curl`, or `Invoke-RestMethod`.

To run the tests (PostgreSQL and Redis need to be up): `./mvnw verify`

### Configuration
All settings and their defaults are listed in `.env.example`. The defaults in `.env.example`, `docker-compose.yml` and `application.yml` are the same, so it works without changing anything.

A few things to know:
- **Docker Compose reads `.env` automatically, Spring Boot doesn't.** The backend only sees variables that are set in its actual environment. If you change something in `.env`, also set it for the backend, for example in PowerShell:
  ```powershell
  $env:DB_PASSWORD = "your-password"
  .\mvnw.cmd spring-boot:run
  ```
  or with `export DB_PASSWORD=your-password` in bash, or in your IDE's run configuration.
- **`DB_NAME`, `DB_USER` and `DB_PASSWORD` are only used when the database volume is created for the first time.** Changing them later doesn't change an existing database. To start over with new values, run `docker compose down -v`, which deletes the volume and all its data, then `docker compose up -d --wait` again.
- If you change `DB_NAME`, change the database name at the end of `DB_URL` too.

### Troubleshooting
- **`release version 21 not supported`**: Maven is using an older JDK. Point `JAVA_HOME` at JDK 21 or newer.
- **`password authentication failed for user "pulsevigil"`**: the backend and the database don't agree on the password. Usually `.env` was changed after the volume was already created, or the new value wasn't passed to the backend. See Configuration above.
- **`Connection refused` on 5432 or 6379**: the containers aren't running or aren't healthy yet. Check `docker compose ps` and `docker compose logs db`.
- **Port already in use**: something else is using 5432, 6379 or 8080. Stop it, or change the port in `docker-compose.yml` / `SERVER_PORT`.
- To stop everything: `docker compose down` (keeps the data) or `docker compose down -v` (deletes it).

## API
| Method | Path | What it does |
|---|---|---|
| GET | `/api/monitors` | List all monitors |
| GET | `/api/monitors/{id}` | Get one monitor |
| POST | `/api/monitors` | Create a monitor (201) |
| PUT | `/api/monitors/{id}` | Replace a monitor |
| DELETE | `/api/monitors/{id}` | Delete a monitor (204) |
| GET | `/api/monitors/{id}/results` | Latest check results for a monitor, newest first. `?limit=` 1-500, default 50 |

Request body for POST and PUT:
```json
{
  "name": "Example",
  "type": "HTTP",
  "target": "https://example.com",
  "intervalSeconds": 60,
  "timeoutMs": 5000,
  "expectedStatus": 200,
  "enabled": true
}
```
`name`, `type` and `target` are required. `type` is one of `HTTP`, `TLS`, `DNS` or `TCP`. `intervalSeconds` (30-86400, default 60), `timeoutMs` (100-60000, default 5000), `expectedStatus` (100-599) and `enabled` (default true) are optional. Invalid input returns 400 with the problem for each field, and an unknown id returns 404.

## Check types
Each monitor gets checked on its own interval. A scheduler puts the checks that are due on a Redis queue, and workers pick them up and run them, up to 20 at a time. Every result is saved, and you can see them with the results endpoint above.

| Type | Target | Counts as up when |
|---|---|---|
| `HTTP` | A full URL, e.g. `https://example.com/health` | The response is 2xx or 3xx, or exactly `expectedStatus` if you set one. Redirects are followed. |
| `TLS` | `example.com`, `example.com:8443` or `https://example.com` (port 443 by default) | The certificate is trusted, matches the hostname and doesn't expire in the next 14 days. |
| `DNS` | A hostname, e.g. `example.com` | The name has an A or AAAA record. |
| `TCP` | `host:port`, e.g. `db.example.com:5432` | The port accepts a connection. |

If a check takes longer than `timeoutMs`, it counts as down. A down result comes with an `error` that says what went wrong, e.g. `Timed out after 5000 ms`.

The 14 days for TLS can be changed with `pulsevigil.checks.tls.expiry-warning-days` in `application.yml`. DNS checks use the machine's own DNS servers, or a specific one if you set `pulsevigil.checks.dns.server` (e.g. `1.1.1.1`).

Right now all checks run from this one backend. Checking from several regions comes later.

## Author
Susshruth Chandhra Gnan Pothula ([@Susshruth-Pothula](https://github.com/Susshruth-Pothula))
