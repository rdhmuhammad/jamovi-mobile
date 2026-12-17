# Phase 1 Backlog: HTTPS Server Gateway, Multi-User Isolation & Protobuf Contract

**Summary**: Harden the reused `jamovi.server` container for public HTTPS/WSS access and generate the shared KMP Protobuf wire contract (`2026-12-14` to `2027-01-04`).
**Sources**: `Dockerfile`, `docker-compose.yaml`, `deploy/Caddyfile`, `deploy/nginx.conf`, `.env.example`, `server/jamovi/server/server.py`, `auth.py`, `orchestrator.py`, `pdfexport.py`, `session.py`, `permissions.py`, `jamovi.proto`, `mobile/` (`2026-12-17`).
**Last updated**: 2026-12-17

---

## Tasks

### `JM-101` — TLS Reverse Proxy & Origin Routing (HTTPS / WSS)
- **Status**: `Done` *(Linux Docker + Caddy `tls internal` & Nginx syntax verified; public domain ACME TLS deferred to production setup)* | **Priority**: `P0` | **Owner**: `Backend / Infra` | **Dependencies**: `None`
- **Scope**: Configure Caddy or Nginx in front of `jamovi/jamovi` (`7860` / `41337`) for TLS termination (`https://` and `wss://`) and path-separated or host-separated origin headers (`JAMOVI_HOST_A`, `JAMOVI_HOST_B`, `JAMOVI_HOST_C`).
- **Likely files**: `docker-compose.yaml`, `Dockerfile`, `.env.example`, `deploy/Caddyfile`, `deploy/nginx.conf`, `server/jamovi/server/server.py`.
- **Acceptance Criteria**:
  1. `curl -I https://<domain>/version` returns `200 OK` with `28.21.0.0` over valid TLS. *(Verified via live Docker Compose Caddy `tls internal` with Caddy local root CA: `https://localhost/version`, `/analyses/version`, and `/results/version` return `HTTP/2 200` with `28.21.0.0`; `nginx -t` passes cleanly; public domain ACME TLS deferred to production setup.)*
  2. WebSocket upgrade to `wss://<domain>/{instance_id}/coms` succeeds without mixed-content or CSP errors. *(Verified live over `wss://localhost/{instance_id}/coms` through Caddy with `Sec-WebSocket-Protocol: bearer, <jwt>`, `DataSetRR`, real R `jmv::descriptives` `AnalysisResponse`, `/config.js`, and `connect-src 'self' wss: data:` CSP.)*

### `JM-102` — Authentication & Per-Request Token Gateway
- **Status**: `Done` *(Verified locally on aiohttp gateway and live Caddy HTTPS/WSS)* | **Priority**: `P0` | **Owner**: `Backend / Infra` | **Dependencies**: `JM-101`
- **Scope**: Replace the single global `JAMOVI_ACCESS_KEY` cookie in `server.py` with bearer JWT/OAuth validation at the gateway/middleware layer for HTTP REST and `/{instance_id}/coms` upgrades.
- **Likely files**: `server/jamovi/server/auth.py`, `server/jamovi/server/server.py`, `server/jamovi/server/clientconnection.py`, `server/jamovi/server/webhandlers.py`, `server/jamovi/tests/test_phase1_gateway.py`.
- **Acceptance Criteria**:
  1. Unauthenticated requests to `/open`, `/save`, `/upload`, and `/{instance_id}/coms` return `401 Unauthorized`. *(Verified passing via `test_jm102_unauthenticated_requests_return_401` and live Caddy HTTPS `/open` returning `401`.)*
  2. Valid bearer tokens scope access strictly to the caller's `user_id` and `instance_id`. *(Verified passing via `test_jm102_bearer_token_scopes_user_and_instance` and `python -m jamovi.server.auth --user user-1 --ttl 3600`.)*

### `JM-103` — Isolated Session Orchestrator & Idle/TTL Lifecycle
- **Status**: `Done` *(Verified in Linux Docker image with live `jamovi-engine`, R `4.6.0`, and `readstat`)* | **Priority**: `P0` | **Owner**: `Backend / Infra` | **Dependencies**: `JM-102`
- **Scope**: Isolate user sessions (per-user worker/container or strict workspace routing) so `Session`, `Modules`, `Settings`, and `session_temp/external` never leak across users; configure `TIMEOUT_IDLE` / `TIME_LIMIT` hooks (`session.py`) and optional `Scheduler(1, 1)` tuning for single-user / small-VM profiles.
- **Likely files**: `server/jamovi/server/orchestrator.py`, `server/jamovi/server/session.py`, `server/jamovi/server/server.py`, `server/jamovi/server/permissions.py`, `docker-compose.yaml`, `.env.example`, `server/jamovi/tests/test_phase1_gateway.py`.
- **Acceptance Criteria**:
  1. Two concurrent test users cannot access each other's `/api/datasets`, `/res/`, or `/temp/` files. *(Verified passing via `test_jm103_two_users_cannot_access_each_others_datasets_res_or_temp`, `test_jm102_jm103_upload_isolation_and_capacity_limit`, and live multi-user HTTPS checks.)*
  2. Single-user small-VM config flag reduces spawned `jamovi-engine` processes from 4 (`Scheduler(1, 3)`) to 2 (`Scheduler(1, 1)`) or 1 and passes `pytest`. *(Verified in Linux Docker: `82/82` `pytest` tests pass incl. `test_readstat.py`; live OS `ps` confirms `2` `jamovi-engine` processes under `single_user` and `1` under `minimal`; live `.sav` HTTPS upload + `jmv::descriptives` pass after raising `JAMOVI_MEMORY_LIMIT_ENGINE` default from `1024` to `3072` MB to fit `~1.1 GB` Linux `VSZ`.)*

### `JM-104` — Persistent `.omv` Storage & Headless PDF Strategy
- **Status**: `Done` *(Verified across Docker container recreation & live HTTPS `/utils/to-pdf`)* | **Priority**: `P1` | **Owner**: `Backend / Infra` | **Dependencies**: `JM-103`
- **Scope**: Persist `.omv` projects and uploads outside ephemeral container `/tmp` spool directories; replace the Electron-only `/utils/to-pdf` stdout IPC (`server.py` `_pdfify`) with headless HTML-to-PDF rendering or explicit client-side Android print/PDF responsibility.
- **Likely files**: `server/jamovi/server/pdfexport.py`, `server/jamovi/server/orchestrator.py`, `server/jamovi/server/server.py`, `server/jamovi/server/instance.py`, `docker-compose.yaml`.
- **Acceptance Criteria**:
  1. Stopping and restarting the server container preserves saved user `.omv` files on persistent storage. *(Verified across `docker compose up -d --force-recreate --no-deps jamovi` with `jamovi_storage:/data/jamovi`: `live-study.omv` reopened cleanly and preserved cell data `[10, 20, 30, 40]`.)*
  2. Exporting a report to PDF succeeds without hanging on Electron `stdin`/`stdout`. *(Verified passing via `test_jm104_headless_pdf_export_succeeds_without_electron` and live HTTPS `POST /utils/to-pdf` returning `%PDF-1.4`; optional Chromium/WeasyPrint backends remain configurable if added in production.)*

### `JM-105` — Scaffold KMP Project & Square Wire `jamovi.proto` Codegen
- **Status**: `Done` | **Priority**: `P0` | **Owner**: `Mobile (KMP)` | **Dependencies**: `None`
- **Scope**: Initialize Gradle Kotlin Multiplatform (`commonMain`, `androidMain`) + Compose Multiplatform project and generate Kotlin models from `server/jamovi/server/jamovi.proto` via Square `Wire`.
- **Likely files**: `mobile/` Gradle project, `server/jamovi/server/jamovi.proto`.
- **Acceptance Criteria**:
  1. `./gradlew :shared:assembleDebug` compiles generated Kotlin classes for `ComsMessage`, `DataSetRR`, `AnalysisRequest`, `AnalysisResponse`, and `ResultsElement`. *(Verified passing: `:shared:assembleDebug` & `:composeApp:assembleDebug` built cleanly.)*
  2. Unit test round-trips sample `ComsMessage` bytes matching Python `jamovi_pb2`. *(Verified passing: `4/4` tests in `ComsWireRoundTripTest` pass on both `:shared:jvmTest` and `:shared:testDebugUnitTest`.)*

## Related pages
- [[tasks/backlog]]
- [[tasks/executive-summary]]
- [[concepts/jamovi-server-protocol]]
