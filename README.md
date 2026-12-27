# Clojure EventPulse

[![CI](https://github.com/Alexandru2984/clojure/actions/workflows/ci.yml/badge.svg)](https://github.com/Alexandru2984/clojure/actions/workflows/ci.yml)
[![Dependency scan](https://github.com/Alexandru2984/clojure/actions/workflows/dependency-scan.yml/badge.svg)](https://github.com/Alexandru2984/clojure/actions/workflows/dependency-scan.yml)

Clojure EventPulse, also named Clojure Event Stream Inspector, is a small production web dashboard for receiving, validating, storing, filtering, and visualizing JSON events from VPS projects.

Public URL: https://clojure.micutu.com

## Features

- Modern dark dashboard with live event stream.
- Summary cards for totals, recent windows, warnings, errors, sources, and last event time.
- Recent events table with source, level, type, message, timestamp, and pretty-printed metadata.
- Filters by source, level, type, and limit.
- JSON ingestion API protected by `X-API-Key`.
- Admin login for viewing real event data.
- Public visitors see demo/mock dashboard data only.
- Server-Sent Events live updates through `/api/events/stream`.
- SQLite event history with cleanup that keeps the latest 5,000 events.
- Privacy-first: no tracking, no third-party requests, zero cookies for visitors, IPs stored only as keyed-HMAC tags, automatic event retention purge.
- `/privacy` page with the full privacy posture.
- `/docs` page with API usage and schema reference.
- `/health` endpoint for monitoring.

## Stack

- Clojure 1.11 on Java 21
- Leiningen
- Ring + Jetty
- Cheshire for JSON
- next.jdbc + SQLite JDBC
- Plain JavaScript with Server-Sent Events
- Nginx reverse proxy + Certbot SSL
- systemd service

## Continuous Integration

Two GitHub Actions workflows run automatically:

- `.github/workflows/ci.yml` — on every push and pull request to `main`: `lein deps`, `lein test`, `lein check`, and `lein uberjar`.
- `.github/workflows/dependency-scan.yml` — monthly, on `workflow_dispatch`, and whenever `project.clj` changes: generates `pom.xml` and runs OSV Scanner for known-vulnerable dependencies. This mirrors the local `scripts/dependency_scan.sh`.

The test suite covers validation, config parsing, the SQLite layer, the mock/demo layer, the SSE fan-out and stream caps, auth (PBKDF2, sessions, CSRF, login throttling, HMAC), and the HTTP routes end to end.

## Run On The VPS

From `/home/micu/clojure`:

```bash
lein test
lein uberjar
java -jar target/eventpulse-standalone.jar
```

The app reads configuration from `.env` and binds only to `127.0.0.1`.

## Environment Variables

Stored in `.env`, which is ignored by Git:

```bash
APP_HOST=127.0.0.1
APP_PORT=8120
APP_API_KEY=generated-secret-value
ADMIN_USERNAME=admin
ADMIN_PASSWORD_HASH=pbkdf2_sha256$...
APP_HASH_SECRET=generated-secret-value
EVENT_RETENTION_DAYS=30
DB_PATH=data/eventpulse.sqlite3
```

`APP_HASH_SECRET` keys the HMAC used to pseudonymize client addresses on ingested events; without it a random per-boot secret is used and client tags do not correlate across restarts. `EVENT_RETENTION_DAYS` controls the hourly retention purge (0 disables it). Plaintext `ADMIN_PASSWORD` is no longer supported; only `ADMIN_PASSWORD_HASH` works.

Do not commit or publish `.env`.

## Admin Login

Open `https://clojure.micutu.com/login` and sign in with the admin username plus the password stored in the VPS `pass` store:

```bash
pass show vps/clojure-eventpulse/admin
```

Unauthenticated visitors can still open the dashboard, but the dashboard, stats API, event listing API, and SSE endpoint return mock data instead of real VPS event data.

The deployed admin password is stored as a PBKDF2-SHA256 hash in `.env`; the plaintext lives only in the GPG-encrypted `pass` store (`~/.password-store`), which `scripts/deploy_check.sh` reads automatically. The old `.admin-login` plaintext handoff file has been shredded and is no longer used.

To rotate the admin password:

```bash
scripts/set_admin_password.sh
sudo systemctl restart clojure-eventpulse.service
```

## API Key Usage

Use a placeholder in documentation and scripts you share publicly:

```bash
curl -X POST https://clojure.micutu.com/api/events \
  -H 'Content-Type: application/json' \
  -H 'X-API-Key: REPLACE_WITH_API_KEY' \
  -d '{"source":"weather-sim","level":"warning","type":"high_cpu","message":"Simulation tick delayed","metadata":{"cpu":91,"service":"simulation"}}'
```

## Event Schema

Required fields:

- `source`: non-empty string, max 80 characters
- `level`: one of `debug`, `info`, `warning`, `error`, `critical`
- `type`: non-empty string, max 80 characters
- `message`: non-empty string, max 1000 characters

Optional fields:

- `metadata`: JSON object, max 8192 bytes when serialized

Unknown fields are rejected. Request bodies larger than 32768 bytes are rejected.

## API Endpoints

- `GET /health`
- `GET /api/events`
- `GET /api/events?source=weather-sim&level=warning&type=high_cpu&limit=50`
- `GET /api/events/stats`
- `GET /api/events/stream`
- `POST /api/events`
- `GET /login`
- `POST /login` (CSRF-protected)
- `POST /logout` (CSRF-protected)
- `GET /docs`
- `GET /privacy`
- `GET /robots.txt`
- `GET /.well-known/security.txt`

## Deployment

Systemd service name:

```bash
clojure-eventpulse.service
```

Nginx config path:

```bash
/etc/nginx/sites-available/clojure.micutu.com
```

Enabled site path:

```bash
/etc/nginx/sites-enabled/clojure.micutu.com
```

The systemd service runs as user `micu`, uses `/home/micu/clojure` as `WorkingDirectory`, reads `/home/micu/clojure/.env`, and restarts automatically on failure. The unit is sandboxed (`ProtectSystem=strict`, syscall filter, `IPAddressDeny=any` + `IPAddressAllow=localhost` so the JVM cannot make outbound connections). `MemoryDenyWriteExecute` is deliberately not set because the JVM JIT requires writable-executable memory.

## Cloudflare

The domain is proxied through Cloudflare. The nginx layer depends on three shared
`/etc/nginx/conf.d/` files (server-wide, used by all vhosts):

- `cloudflare-realip.conf` — restores the real visitor IP from `CF-Connecting-IP`, so `$remote_addr` and all rate-limit zones key on real clients, not Cloudflare edges.
- `cloudflare-origin-guard.conf` — defines `$from_cloudflare_origin` from the raw TCP peer; the vhost returns 403 to any traffic that did not come through Cloudflare or localhost, so discovering the origin IP does not bypass Cloudflare.
- The vhost overwrites `X-Forwarded-For` with `$remote_addr` instead of appending, so the app never sees a client-forged forwarded chain.

Keep the IP ranges in those files in sync with https://www.cloudflare.com/ips/ when Cloudflare updates them. Honest note on the trust model: Cloudflare terminates TLS at its edge, so Cloudflare itself can read proxied traffic. If that is ever unacceptable, switch the DNS record to DNS-only and terminate TLS exclusively at this nginx with the existing Certbot certificate.

## Smoke Checks

```bash
scripts/deploy_check.sh
scripts/dependency_scan.sh
curl -fsS http://127.0.0.1:8120/health
curl -fsS https://clojure.micutu.com/health
systemctl status clojure-eventpulse.service --no-pager
journalctl -u clojure-eventpulse-dependency-scan.service -n 100 --no-pager
systemctl list-timers clojure-eventpulse-dependency-scan.timer --no-pager
journalctl -u clojure-eventpulse.service -n 100 --no-pager
nginx -t
```

## Security Notes

- The application binds to `127.0.0.1`, never `0.0.0.0`.
- Nginx is the public TLS reverse proxy.
- `POST /api/events` requires `X-API-Key`.
- Real dashboard data requires admin login.
- Public unauthenticated dashboard traffic receives mock data only.
- API key is stored only in `.env`.
- The frontend and README do not expose the real API key.
- Incoming JSON is strictly validated.
- Client IP is never stored; events keep only a short keyed-HMAC tag (`APP_HASH_SECRET`).
- Login and logout are CSRF-protected; logout requires POST.
- Failed logins are throttled in-app with exponential backoff (max 60s lockout per username).
- Session cookies use the `__Host-` prefix, HttpOnly, Secure, and SameSite=Lax behind TLS.
- Both real and demo SSE streams have hard concurrency caps.
- CSP has no `unsafe-inline`; COOP/CORP and related headers are set.
- Events are purged hourly after `EVENT_RETENTION_DAYS` days.
- Nginx adds security headers.
- Nginx rate-limits `/login` and `/api/events`.
- Nginx limits concurrent SSE streams per client IP.
- Dynamic HTML/API responses use `Cache-Control: no-store`.
- Admin password is stored as a PBKDF2-SHA256 hash; plaintext passwords are not accepted.
- Admin sessions are random server-side tokens with an 8-hour TTL and are invalidated on app restart.
- Dependency vulnerability scanning is automated monthly with OSV Scanner via `clojure-eventpulse-dependency-scan.timer`.
- The application exposes no shell execution, code execution, or user-controlled file paths.

## Limitations And TODOs

- v1 uses an in-process SSE fanout, which is suitable for lightweight monitoring on this VPS.
- Nginx rate limiting is keyed on the connecting IP; behind Cloudflare's proxy use the real-IP configuration from `nginx/` so limits apply to real clients.
- SQLite is intentionally used for simplicity. Move to PostgreSQL if event volume grows substantially.

## Git Note

Git commits and pushes are manual. This deployment was prepared without running `git add`, `git commit`, or `git push`.

## Production runtime identity

The production service runs as the non-login system user `svc-clojure`. Install `deploy/97-clojure-eventpulse-canary-identity.conf` under `/etc/systemd/system/clojure-eventpulse-canary.service.d/97-runtime-identity.conf` when provisioning the service. Grant the identity read/write access to the existing project data directory with a scoped ACL. Keep the existing application backup identity and ensure its required access to state files is preserved.
