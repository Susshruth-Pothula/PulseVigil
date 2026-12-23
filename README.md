# PulseVigil

PulseVigil is an uptime and status monitor I'm building to learn how monitoring tools like UptimeRobot or Better Stack work under the hood.

You add a website or API, and PulseVigil checks it on a schedule from more than one location. A site only counts as "down" when most of the checkers agree, so one flaky network path doesn't trigger a false alarm. When something does go down it opens an incident, sends an alert, and shows it on a live dashboard and a public status page.

Still a work in progress. The full feature list and build plan is in [docs/PLAN.md](docs/PLAN.md).

## Planned features
- Checks from multiple regions, outage confirmed only when a majority agree
- Worker pool fed by a Redis job queue, so checks can scale out
- HTTP (with status/body checks), TLS certificate expiry, DNS and TCP checks
- Incidents that go open -> acknowledged -> resolved, with dedup, cooldowns and maintenance windows
- Signed webhook alerts with retries and reminders
- Time-series storage with retention, plus SLO / error budget numbers
- JWT login, admin/viewer roles and API keys
- React dashboard with live updates over WebSockets, and a public status page
- Prometheus + Grafana to monitor the monitor itself
- Integration tests with Testcontainers and a k6 load test
- Docker Compose, GitHub Actions CI and a Kubernetes setup

## Tech stack
Java, Spring Boot, PostgreSQL + TimescaleDB, Redis, React + TypeScript, Docker, GitHub Actions, Kubernetes, Prometheus, Grafana, k6

## Running locally
Right now this starts the backend (monitor API) with PostgreSQL/TimescaleDB and Redis, and the React dashboard. The other parts get added here as they're built.

### Prerequisites
- Git
- JDK 21 or newer (`java -version` should show 21+). Maven isn't needed, the repo includes the Maven wrapper.
- Docker with Docker Compose v2 (Docker Desktop on Windows and macOS). It needs to be running.
- Node.js 22.22 or newer (`node -v`) for the frontend. npm comes with it.

Ports 5432 (PostgreSQL), 6379 (Redis), 8080 (backend) and 5173 (frontend) need to be free.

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

The defaults work as they are, so you only need to edit `.env` if you want different values. They're local development values, not real credentials. `.env` is gitignored.

### 3. Start PostgreSQL and Redis
```bash
docker compose up -d --wait
docker compose ps
```
Both `db` and `redis` should show as `healthy`. The database data is kept in a Docker volume, so it survives `docker compose down`.

### 4. Run the backend
The first time you start it, give it a password for the admin account. The backend creates an `admin` user with that password, but only while there are no users yet. Replace `your-password-here` with your own (at least 8 characters):
```bash
cd backend
export ADMIN_PASSWORD='your-password-here'
./mvnw spring-boot:run
```
On Windows PowerShell:
```powershell
cd backend
$env:ADMIN_PASSWORD = 'your-password-here'
.\mvnw.cmd spring-boot:run
```
Keep the single quotes around the password, otherwise characters like `@` or `$` can break the command. After the first run the admin is saved in the database, so you don't need `ADMIN_PASSWORD` anymore.

The first run takes a while because Maven downloads the dependencies. Flyway creates the tables on startup. On Windows, stopping it with Ctrl+C asks `Terminate batch job (Y/N)?`, answer `Y`.

### 5. Check that it's running
```bash
curl http://localhost:8081/actuator/health
```
The response should contain `"status":"UP"`. Health and metrics have their own port (8081), the API stays on 8080.

Everything under `/api` needs a login. Log in with the admin password and copy the `token` from the response:
```bash
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d '{"username":"admin","password":"your-password-here"}'
```
Then send the token with each request, for example to create and list a monitor:
```bash
TOKEN=paste-the-token-here
curl -X POST http://localhost:8080/api/monitors -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{"name":"Example","type":"HTTP","target":"https://example.com"}'
curl http://localhost:8080/api/monitors -H "Authorization: Bearer $TOKEN"
```
In PowerShell it's easier with `Invoke-RestMethod`, which also keeps the token for you:
```powershell
$login = Invoke-RestMethod -Method Post http://localhost:8080/api/auth/login -ContentType 'application/json' -Body '{"username":"admin","password":"your-password-here"}'
$headers = @{ Authorization = "Bearer $($login.token)" }
Invoke-RestMethod -Method Post http://localhost:8080/api/monitors -Headers $headers -ContentType 'application/json' -Body '{"name":"Example","type":"HTTP","target":"https://example.com"}'
Invoke-RestMethod http://localhost:8080/api/monitors -Headers $headers
```

To run the backend tests (PostgreSQL and Redis need to be up): `./mvnw verify`

### 6. Run the frontend
In a second terminal, with the backend still running:
```bash
cd frontend
npm ci
npm run dev
```
Then open http://localhost:5173 and log in as `admin`.

The Vite dev server passes `/api` and `/ws` requests on to the backend at `http://localhost:8080`, so there's no CORS setup to do. If your backend runs somewhere else, set `BACKEND_URL` before `npm run dev`.

What's in the dashboard so far:
- The monitor list: what every region saw over the last 30 check intervals, the majority under it and the verdict from the live quorum. So you can see why a monitor counts as down or why one failing region isn't enough. When an incident is open it says so and since when
- A page per monitor that says why it counts as up or down: what each region reports and since when, the last 40 check intervals with the times an incident opened or resolved and a response time chart with one line per region
- Forms to add and edit monitors, and buttons to pause, resume and delete them. These are only there for admins, viewers can look but not change anything.

A login lasts an hour. After that you're sent back to the login page.

To run the frontend tests and checks: `npm test`, `npm run lint` and `npm run build` (the build ends up in `frontend/dist`).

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
- **`DB_URL`, `REDIS_HOST` and `REDIS_PORT` are only read by the backend.** Compose uses `DB_NAME`, `DB_USER` and `DB_PASSWORD` to create the database and the backend uses `DB_URL`, `DB_USER` and `DB_PASSWORD` to connect to it. If you change `DB_NAME`, change the database name at the end of `DB_URL` too.
- **`SERVER_PORT` (default `8080`) is the API port.**
- **`ADMIN_USERNAME` (default `admin`) and `ADMIN_PASSWORD` only matter on the first start**, when there are no users yet. To set a new admin password later, see Troubleshooting.
- **`MANAGEMENT_PORT` (default `8081`) serves health and metrics.** Only Prometheus needs to reach it. Don't open it to the internet.
- **`GRAFANA_ADMIN_PASSWORD` is needed for Grafana**, see Watching it with Prometheus and Grafana below.
- **`JWT_SECRET` signs the login tokens.** If you leave it empty, the backend makes a random one every time it starts, so you have to log in again after each restart. If you set it, use at least 32 characters.
- **`LIVE_ALLOWED_ORIGINS` lists other sites that may open the live connection** (`/ws/updates`), comma separated and without wildcards. Empty means only the dashboard's own origin.
- **`STATUS_PAGE_TITLE` (default `Status`) is the heading of the public status page.**
- **`PUBLIC_READ` (default `false`) lets people look at the dashboard without logging in.** See Public read mode below before you turn it on.
- **`CONTACT_EMAIL` and `CONTACT_LINKEDIN` are what the contact page shows.** Both are empty by default and only meant to be set on the server. The backend doesn't start if the email looks wrong or the LinkedIn link isn't an `https` link to linkedin.com.
- **How long data is kept:** raw check results 7 days, hourly rollups (checks, up checks and response times per monitor, region and hour) 90 days, daily rollups indefinitely. The backend deletes old data once an hour; the settings are `pulsevigil.retention.*` in `application.yml`. Raw results have to be kept at least 3 days and hourly rollups at least 4, otherwise the backend doesn't start: the rollups are recalculated over the last 2 or 3 days, and recalculating over deleted results would delete those rollups too.

### Troubleshooting
- **`release version 21 not supported`**: Maven is using an older JDK. Point `JAVA_HOME` at JDK 21 or newer.
- **`password authentication failed for user "pulsevigil"`**: the backend and the database don't agree on the password. Usually `.env` was changed after the volume was already created, or the new value wasn't passed to the backend. See Configuration above.
- **`Connection refused` on 5432 or 6379**: the containers aren't running or aren't healthy yet. Check `docker compose ps` and `docker compose logs db`.
- **Port already in use**: something else is using 5432, 6379, 8080 or 5173. Stop it, or change the port in `docker-compose.yml` / `SERVER_PORT`.
- **"Invalid username or password" on a fresh setup**: the backend was started without `ADMIN_PASSWORD`, so no admin was created. Stop the backend, set `ADMIN_PASSWORD` and start it again.
- **Forgot the admin password**: there's no password reset in the app yet. The backend only creates an admin when there are no users at all, so the way back is to delete the admin and let the backend create it again. That only works if the admin is the only user, so this command only deletes it in that case:
  ```bash
  docker compose exec -T db psql -U pulsevigil -d pulsevigil -c "delete from users where username = 'admin' and (select count(*) from users) = 1"
  ```
  - `DELETE 1`: the admin is gone. Stop the backend if it's running, then start it again with the new `ADMIN_PASSWORD` as in step 4. The log should say `Created the first user 'admin' as ADMIN`.
  - `DELETE 0`: nothing was deleted, because there are other users or no user called `admin`. Deleting the admin wouldn't bring it back then. You can see who's there with `docker compose exec -T db psql -U pulsevigil -d pulsevigil -c "select username, role from users"`.

  Deleting the admin also deletes the API keys it created. Monitors and their check results stay. If you set `ADMIN_USERNAME` to something else, use that name instead of `admin`.
- **The backend stops at startup in migration 14 (`add check result rollups`)**: this migration can't run inside a transaction, so if it fails, the parts before the error stay. Flyway doesn't record the failed attempt and runs it again from the top on the next start, and every step in it can safely run twice. So fix what the error says (for example, the database has to be the `timescale/timescaledb` image) and start the backend again, nothing has to be cleaned up by hand.
- **"Can't reach the server" on the login page**: the backend isn't running on port 8080, or `BACKEND_URL` points to the wrong place.
- **Logged out after restarting the backend**: that's expected when `JWT_SECRET` isn't set, see Configuration.
- **`npm ci` complains about the Node version**: you need Node.js 22.22 or newer.
- To stop everything: Ctrl+C in the backend and frontend terminals, then `docker compose down` (keeps the data) or `docker compose down -v` (deletes it).

## API
Everything under `/api` needs a login, except logging in itself. Send the token from `/api/auth/login` as `Authorization: Bearer <token>`. There are two roles: a `VIEWER` can only read (GET requests), an `ADMIN` can also create, change and delete. Without a login you get 401, with the wrong role 403.

| Method | Path | What it does |
|---|---|---|
| POST | `/api/auth/login` | Log in with `{"username": "...", "password": "..."}`. Returns a token that's valid for an hour |
| GET | `/api/auth/me` | Your username and roles |
| GET | `/api/monitors` | List all monitors |
| GET | `/api/monitors/{id}` | Get one monitor |
| POST | `/api/monitors` | Create a monitor (201) |
| PUT | `/api/monitors/{id}` | Replace a monitor |
| DELETE | `/api/monitors/{id}` | Delete a monitor (204) |
| GET | `/api/monitors/{id}/results` | Latest check results for a monitor, newest first. `?limit=` 1-500, default 50 |
| GET | `/api/monitors/{id}/results/range` | Every result between `?from=` and `?to=` (ISO times, at most 6 hours apart, `to` not included), oldest first, 1000 per page. Send `nextCursor` back as `?cursor=` until it comes back empty |
| GET | `/api/monitors/{id}/uptime` | Uptime over 24h, 7d, 30d and 90d, per region over 24h, and the SLO with its error budget. See Uptime and SLO below |
| GET | `/api/uptime` | Every monitor's uptime over one window. `?window=24h` (default), `7d`, `30d` or `90d` |
| GET | `/api/monitors/{id}/quorum` | What each region says about a monitor right now and whether most of them agree it's down. See Live quorum below |
| GET | `/api/quorum` | The same for every monitor, by monitor id. `?after=` the last id you got (default 0), `?limit=` 1-100, default 100. `nextAfter` is set when there are more |
| GET | `/api/incidents` | Incidents of all monitors, newest first. `?status=open`, `resolved` or `all` (default), `?limit=` 1-500, default 50 |
| GET | `/api/incidents/{id}` | One incident with its history, oldest step first. See Incident history below |
| GET | `/api/monitors/{id}/incidents` | Incidents of one monitor, newest first. `?limit=` like above |
| POST | `/api/incidents/{id}/acknowledge` | Mark an open incident as seen. Acknowledging again keeps the first one. 409 if it's already resolved, or if it changed at the same moment (just try again) |
| GET | `/api/maintenance-windows` | Maintenance windows, newest first. `?status=upcoming`, `active`, `ended` or `all` (default), `?limit=` 1-500, default 50 |
| GET | `/api/maintenance-windows/{id}` | Get one maintenance window |
| POST | `/api/maintenance-windows` | Plan maintenance with `{"title": "DB upgrade", "startsAt": "2026-12-04T22:00:00Z", "endsAt": "2026-12-04T23:30:00Z", "monitorIds": [1, 2]}` (201). Checks keep running, but no incidents open or reopen for those monitors and no reminders are sent. Starts at most 5 minutes in the past, lasts at most 7 days |
| PUT | `/api/maintenance-windows/{id}` | Change a window that hasn't started yet (409 once it has) |
| DELETE | `/api/maintenance-windows/{id}` | Delete a window that hasn't started yet (204, 409 once it has) |
| POST | `/api/maintenance-windows/{id}/end` | End an active window now. Ending one that already ended returns it unchanged, 409 if it hasn't started |
| GET | `/api/webhooks` | List webhooks (admins only, since webhook URLs often contain a token) |
| GET | `/api/webhooks/{id}` | Get one webhook (admins only) |
| POST | `/api/webhooks` | Add a webhook with `{"name": "Team chat", "url": "https://...", "reminderMinutes": 30}` (201). `reminderMinutes` is optional (5-1440). The response has the signing secret, it's only shown this once |
| PUT | `/api/webhooks/{id}` | Change a webhook's name, URL, `enabled` or `reminderMinutes`. The secret stays the same |
| DELETE | `/api/webhooks/{id}` | Delete a webhook (204) |
| GET | `/api/public/settings` | No login needed. Whether public read mode is on and the contact details from `CONTACT_EMAIL` and `CONTACT_LINKEDIN` (empty when they aren't set) |
| GET | `/api/public/status` | Data for the public status page at `/status`, no login needed. Only monitors with `onStatusPage` set are on it: their name, status, uptime, incident times and the titles and times of their maintenance windows. It's cached for 30 seconds, so a change can take that long to show up |
| GET | `/api/api-keys` | List API keys (the keys themselves are never shown again) |
| POST | `/api/api-keys` | Create an API key with `{"name": "CI", "role": "VIEWER"}` (201) |
| DELETE | `/api/api-keys/{id}` | Revoke an API key (204) |
| GET | `/api/users` | List users, oldest first (admins logged in with a password only) |
| POST | `/api/users` | Add a user with `{"username": "demo", "password": "...", "role": "VIEWER"}` (201). 409 if the name is taken. See Users below |

Request body for monitor POST and PUT:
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

### Uptime and SLO
- **Uptime** is the share of checks that were up, from all regions together, as a percentage to 3 decimals, rounded down (so it only shows 100.000 if nothing failed). One region failing on its own lowers it, even when no incident opens. With no checks in a window it's `null`, not 100.
- **Maintenance**: checks during a maintenance window of that monitor don't count. For the last 7 days (as long as raw results are kept) that's exact. Anything older comes from hourly rollups, and there every hour that touches a maintenance window is left out whole: a window from 22:10 to 23:20 leaves out 22:00 to 00:00. Each window in the response says which applies: `maintenanceExclusion` is `EXACT`, or `HOURLY_BEFORE_EXACT_FROM` with the time it's exact from in `exactFrom`. The oldest hour of a 30d or 90d window counts whole too, so it can reach up to 59 minutes further back than `from`.
- **SLO**: `pulsevigil.slo.target` (default 99.9) over a rolling `pulsevigil.slo.window` (default 30 days), the same for every monitor. `errorBudgetRemaining` is 1 when nothing was spent, 0 when it's used up and below 0 when it's overspent. The downtime minutes are an estimate: they count the window minus maintenance as checked time, while uptime counts checks.

### API keys
API keys are for scripts and other tools that can't log in with a password. An admin who logged in with a password can create one with `POST /api/api-keys`. The response contains the key, and that's the only time you'll see it, because only a hash of it is stored. Send it as `X-API-Key: <key>` instead of the bearer token. A key gets the role it was created with (`VIEWER` by default). API keys can't create or revoke other keys, so a leaked key can't be used to make new ones.

### Users
The first admin comes from `ADMIN_PASSWORD`. After that an admin who logged in with a password can add more users with `POST /api/users`, for example a viewer for a demo who can look around but can't change anything:
```bash
curl -X POST http://localhost:8080/api/users -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d '{"username":"demo","password":"pick-a-password","role":"VIEWER"}'
```
In PowerShell, with `$headers` from step 5:
```powershell
Invoke-RestMethod -Method Post http://localhost:8080/api/users -Headers $headers -ContentType 'application/json' -Body '{"username":"demo","password":"pick-a-password","role":"VIEWER"}'
```
Usernames are 1 to 50 letters, digits, dots, underscores or hyphens and are saved in lowercase. Passwords need at least 8 characters and at most 72 bytes. bcrypt ignores anything after 72 bytes, so longer ones are refused instead of quietly cut off. The role is `VIEWER` unless you say otherwise. An API key can't create users, not even an admin key. Deleting users or changing passwords isn't in the API yet.

### Public read mode
With `PUBLIC_READ=true` anyone can look at the dashboard without logging in, which is handy for a demo. Only these GET endpoints open up: monitors, results (also by range), uptime, live quorum and incidents (also one incident with its history). Everything else still needs a login: every change, `/api/auth/me`, users, API keys, webhooks and maintenance windows. A new endpoint stays closed until it's added to that list on purpose. A request with a wrong or expired token still gets 401, also on the open endpoints.

People who aren't logged in see less than people who are:
- no monitor `target`, because URLs often carry tokens or internal host names
- no `acknowledgedBy` on incidents and no `actor` on history steps (when it was acknowledged is still there)
- instead of the error text of a check, incident cause or vote, one of a few fixed texts: `HTTP 503`, `Timed out`, `DNS lookup failed`, `TLS handshake failed`, `Certificate expired`, `Certificate expires soon`, `Connection failed`, `Invalid target` or `Check failed`. Error texts can contain host names, addresses or ports, so they're never passed through

The live connection works for them too: they send `{"type":"guest"}` instead of logging in and get the same "something changed" messages as everyone else, which don't contain any data. One backend lets at most 200 guests watch at the same time (`pulsevigil.live.max-guests`). The next one gets closed with code 4003. A guest connection is closed with code 4004 after 30 minutes (`pulsevigil.live.guest-lifetime`), the dashboard then simply connects again. `pulsevigil_live_guest_sessions` in the metrics shows how many are watching.

When the site is reachable from the internet, a few things belong in front of the backend. **None of this is set up in this repo yet, it comes with the deploy config:**
- **A rate limit at the reverse proxy**, per client address, for `/api/` and for new connections to `/ws/updates`. With nginx that's something like `limit_req_zone $binary_remote_addr zone=api:10m rate=10r/s;` plus `limit_req zone=api burst=20 nodelay;` on the API and `limit_conn` for the live connection.
- **Only trusted proxy headers.** The rate limit has to use the address the proxy itself sees (`$binary_remote_addr`), not an `X-Forwarded-For` the client sent. The proxy should set `X-Forwarded-For` itself and overwrite whatever came in. The backend doesn't use client addresses for anything.
- **Only the proxy is reachable from outside.** Postgres, Redis, the management port (`8081`) and the backend's own port should only be reachable inside the server's private network, so nothing can go around the proxy and its limits.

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

### Checking from several regions
Every due check is queued once for each region in `CHECK_REGIONS` (comma-separated), and each region has its own queue in Redis. A checker agent only takes the checks for its own region (`CHECK_REGION`), and every result is saved with the region that ran it.

By default there's only one region, `local`, and the backend runs its checks itself. To try it with three regions, start the agents and tell the backend about them:
```bash
docker compose --profile agents up -d --build
cd backend
export CHECK_REGIONS=eu-central,us-east,ap-south
export PULSEVIGIL_WORKER_ENABLED=false
./mvnw spring-boot:run
```
On Windows PowerShell:
```powershell
docker compose --profile agents up -d --build
cd backend
$env:CHECK_REGIONS = 'eu-central,us-east,ap-south'
$env:PULSEVIGIL_WORKER_ENABLED = 'false'
.\mvnw.cmd spring-boot:run
```
The agents are the same backend image with the scheduler turned off. Compose gives them `eu-central,us-east,ap-south` as `CHECK_REGIONS`, and a worker won't start if its own `CHECK_REGION` isn't in that list, so a typo shows up as an error instead of an agent that quietly does nothing. The same goes for the backend: with the three regions set, it only starts when its own worker is off. All three run on your own machine, so the regions are only names for now. What matters is that each region checks on its own. `docker compose logs -f agent-us-east` shows what one agent is doing, and `docker compose --profile agents stop` stops them. If you stop the agents, unset those two variables again (`unset CHECK_REGIONS PULSEVIGIL_WORKER_ENABLED`, or `Remove-Item Env:CHECK_REGIONS, Env:PULSEVIGIL_WORKER_ENABLED` in PowerShell), otherwise checks pile up in Redis and nothing runs them.

When an agent was down for a while, it skips the checks that waited in its queue for more than 5 minutes (`pulsevigil.worker.max-job-age`) instead of running all of them at once.

### Live quorum
The quorum endpoints show what the incident check would decide if it ran right now. They use the same rules: each region's latest result counts if it's newer than 2 × interval + timeout, and a monitor is down when most configured regions say so. Every region gets a `state`:
- `UP` or `DOWN`: its latest result is recent enough to count
- `STALE`: it has a result, but an older one that doesn't count anymore (you still get what it said and when)
- `NO_DATA`: nothing in the last 2 windows

The `situation` keeps what the regions say apart from what happened to the incident, because the incident check only runs every 10 seconds (`evaluationIntervalMs`):

| Situation | Meaning |
|---|---|
| `UP` | Most regions see it up and there's no open incident |
| `NOT_ENOUGH_DATA` | Not enough regions reported to decide either way |
| `DOWN_INCIDENT_PENDING` | Most regions see it down, but no incident is open yet. The next check opens one if it's still down |
| `DOWN_REOPEN_PENDING` | Same, but an incident resolved less than the flap cooldown ago, so that one reopens (`canReopenUntil`) |
| `DOWN_SUPPRESSED_BY_MAINTENANCE` | Most regions see it down, but it's in a maintenance window, so no incident opens |
| `INCIDENT_OPEN` | There's an open incident (also when too few regions report to resolve it) |
| `UP_RESOLVE_PENDING` | Most regions see it up again, the open incident resolves at the next check |
| `PAUSED` | The monitor is paused, so the incident check skips it |

All monitors in one response are judged at the same moment (`evaluatedAt`). `/api/quorum` makes the same 4 database queries whatever the page size, and the results query only reads the last 2 windows of each monitor through the `monitor_id, checked_at` index.

The backend image here is only what the agents need. Running the whole app (backend and frontend) in Docker comes later.

### Incident history
Every time an incident opens, reopens, resolves or gets acknowledged, a step is saved in the same transaction as the change itself. So there's never a change without its step or the other way round. Each step from the incident check keeps the quorum numbers and what every region said at that moment, with the same `state` as the live quorum (`UP`, `DOWN`, `STALE` or `NO_DATA`) and the window it was judged against (`windowMs`). An acknowledgement keeps who did it. An incident has at most one acknowledged step, the database makes sure of that.

`GET /api/incidents/{id}` returns the newest 500 steps, oldest first. The rest is counted, not dropped silently:
- `eventsOmitted`: how many older steps were left out because of the 500 limit
- `historyBackfilled`: the incident is older than this history. Its first steps were rebuilt from the incident itself, without regions (`backfilled` on those steps), because nobody saved them back then
- `unrecordedReopens`: reopens from before the history existed. Only the last one's time was ever stored, so they're counted instead of made up

## Alerts
When an incident opens, reopens or resolves, PulseVigil POSTs JSON to every enabled webhook (`POST /api/webhooks`). They're generic, so Slack and Telegram would need a small relay for now.

| Event | Sent when |
|---|---|
| `incident.opened` | Most regions agree the monitor is down |
| `incident.reopened` | It goes down again within 5 minutes of recovering, so a flapping site keeps one incident |
| `incident.resolved` | It's back up (also during maintenance) |
| `incident.reminder` | Optional per webhook (`reminderMinutes`), repeated while the incident is open and nobody acknowledged it |

Acknowledging an incident stops the reminders. During maintenance nothing opens or reopens and no reminders go out.

The body has the event, `occurredAt` and the whole incident as it is at that moment (monitor, regions down, cause, reopen count, acknowledgement), so a later alert makes sense without the earlier ones. The headers are `X-PulseVigil-Event`, `X-PulseVigil-Delivery`, `X-PulseVigil-Timestamp` and `X-PulseVigil-Signature`.

**Signature:** `sha256=` followed by the hex HMAC-SHA256 of `<timestamp>.<raw body>`, keyed with the webhook's secret (`whsec_...`). The secret is only shown once, when the webhook is created. Receivers should compare in constant time and refuse old timestamps, so a recorded request can't be replayed.

**Retries:** any 2xx counts as delivered. Network errors, timeouts, 408, 429 and 5xx are tried again, 6 attempts in total with exponential backoff and jitter (about 30s, 2m, 8m, 32m and 1h apart). On 429 and 503 the receiver's `Retry-After` is used instead. Other codes and redirects fail straight away.

**Duplicates and stale alerts:** alerts for one incident and webhook go out oldest first. An alert is skipped if a newer one for that incident already arrived and a reminder is skipped if the incident was acknowledged or resolved in the meantime. In rare cases a request arrives twice. The `X-PulseVigil-Delivery` value is the same both times, so receivers can drop the second one.

**Security:** private and loopback addresses are refused unless `WEBHOOK_ALLOW_PRIVATE=true`. Cloud metadata and other reserved addresses are always refused. The address is checked every time a request goes out, after the hostname is looked up, so a DNS change can't sneak past it.

## Logs
When you run the backend with `mvnw` the logs are normal readable text. In Docker (the agents for now) every log line is one JSON object in the ECS format, so a log tool like Loki or Elasticsearch can read it without any parsing rules. Every line has a `region` field, so with three agents writing at the same time you can still tell which one wrote what. You can switch it yourself with `LOG_FORMAT`: `ecs` for JSON, empty for plain text. `docker compose logs -f agent-us-east` shows one agent's logs.

## Metrics
The backend and the agents serve Prometheus metrics at `http://localhost:8081/actuator/prometheus`, on the management port and not the API's. There's no login on that port, so keep it inside your own network. Asking for metrics on the API port is always refused, even if the management port gets set to the API's by mistake.

Labels never contain monitor names or ids. A monitor can be private and the number of series shouldn't grow with every monitor you add. Next to the standard JVM, HTTP, database pool and Redis metrics there are these:

| Metric | What it counts |
|---|---|
| `pulsevigil_checks_total` | Checks that finished as UP or DOWN, by `region`, `type` and `status` |
| `pulsevigil_check_duration_seconds` | How long checks took, by `region` and `type` (histogram) |
| `pulsevigil_checks_dropped_total` | Checks that never ran or whose result was lost, by `region` and `reason`: `stale` (waited too long in the queue), `unreadable`, `error` (the checker itself broke) or `unsaved` (ran but couldn't be saved, so it's in `pulsevigil_checks_total` too) |
| `pulsevigil_checks_queued_total` | Checks the scheduler queued, by `region` |
| `pulsevigil_check_queue_length` | Checks waiting in each region's queue right now |
| `pulsevigil_workers_busy` | Checks an agent is running right now, by `region` |
| `pulsevigil_incident_changes_total` | Incidents `opened`, `reopened`, `resolved` or held back by maintenance (`suppressed`) |
| `pulsevigil_incidents_open` | Open incidents right now |
| `pulsevigil_incident_evaluation_seconds` | How long one round over all monitors took |
| `pulsevigil_webhook_deliveries_total` | Delivery attempts by `outcome`: `sent`, `retry` (failed and will be tried again) or `failed` (failed for good, including a disabled webhook). A delivery that fails twice and then gets through counts 2 retries and 1 sent. Alerts skipped because they're out of date aren't attempts, so they aren't counted |
| `pulsevigil_webhook_delivery_seconds` | How long sending one webhook request took |
| `pulsevigil_webhook_deliveries_pending` | Deliveries waiting to be sent |
| `pulsevigil_live_connections` | Open live dashboard connections on this instance |
| `pulsevigil_live_events_dropped_total` | Live events dropped because too many were waiting |

### Watching it with Prometheus and Grafana
Docker Compose can start Prometheus and Grafana too, with a dashboard already set up. First set a Grafana admin password in `.env`:
```
GRAFANA_ADMIN_PASSWORD=pick-something-long
```
Grafana refuses to start without it, or with `admin`. The password is only used the first time Grafana starts. After that it's stored in the `grafana-data` volume, so to change it later use Grafana's own profile page (or `docker compose rm -sf grafana` and `docker volume rm pulsecom_grafana-data` to start over).

Then start everything, with the backend running as in step 4:
```bash
docker compose --profile agents --profile monitoring up -d --build
```
- Grafana: http://localhost:3000, log in as `admin`. The PulseVigil dashboard is in the PulseVigil folder and shows checks, queues, incidents, webhooks, live connections, the API and the JVM for every instance.
- Prometheus: http://localhost:9090. Under Status > Targets the backend and the three agents should all be up.

Both only listen on `127.0.0.1`, so they can't be reached from other machines. Prometheus keeps 7 days of data. It scrapes the backend on your machine through `host.docker.internal:8081` and the agents by their Compose names. The agents' 8081 isn't published at all. If you change the dashboard file, restart Grafana (`docker compose restart grafana`) to load it.

## Author
Susshruth Chandhra Gnan Pothula ([@Susshruth-Pothula](https://github.com/Susshruth-Pothula))
