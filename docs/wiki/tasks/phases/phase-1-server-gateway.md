# Phase 1 Backlog: HTTPS Server Gateway, Multi-User Isolation & Protobuf Contract

**Summary**: Harden the reused `jamovi.server` container for public HTTPS/WSS access and generate the shared KMP Protobuf wire contract (`2026-12-14` to `2027-01-04`).
**Sources**: `Dockerfile`, `docker-compose.yaml`, `deploy/Caddyfile`, `deploy/nginx.conf`, `.env.example`, `server/jamovi/server/server.py`, `auth.py`, `orchestrator.py`, `pdfexport.py`, `session.py`, `permissions.py`, `jamovi.proto`, `mobile/` (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JM-101` — TLS Reverse Proxy & Origin Routing (HTTPS / WSS)
- **Status**: `In Review / QA` *(Blocked on local Windows host for live domain TLS/Docker checks)* | **Priority**: `P0` | **Owner**: `Backend / Infra` | **Dependencies**: `None`
- **Scope**: Configure Caddy or Nginx in front of `jamovi/jamovi` (`7860` / `41337`) for TLS termination (`https://` and `wss://`) and path-separated or host-separated origin headers (`JAMOVI_HOST_A`, `JAMOVI_HOST_B`, `JAMOVI_HOST_C`).
- **Likely files**: `docker-compose.yaml`, `Dockerfile`, `.env.example`, `deploy/Caddyfile`, `deploy/nginx.conf`, `server/jamovi/server/server.py`.
- **Acceptance Criteria**:
  1. `curl -I https://<domain>/version` returns `200 OK` with `28.21.0.0` over valid TLS. *(Blocked on Windows host: Docker Desktop Linux Engine unavailable & no public domain; `docker compose config -q`, `Caddyfile`/`nginx.conf`, and aiohttp `/version` `28.21.0.0` verified.)*
  2. WebSocket upgrade to `wss://<domain>/{instance_id}/coms` succeeds without mixed-content or CSP errors. *(Local aiohttp origin routing, `/config.js`, and `connect-src 'self' wss: data:` CSP verified; live TLS proxy upgrade pending Docker/domain host.)*

### `JM-102` — Authentication & Per-Request Token Gateway
- **Status**: `Done` *(Verified locally on aiohttp gateway)* | **Priority**: `P0` | **Owner**: `Backend / Infra` | **Dependencies**: `JM-101`
- **Scope**: Replace the single global `JAMOVI_ACCESS_KEY` cookie in `server.py` with bearer JWT/OAuth validation at the gateway/middleware layer for HTTP REST and `/{instance_id}/coms` upgrades.
- **Likely files**: `server/jamovi/server/auth.py`, `server/jamovi/server/server.py`, `server/jamovi/server/clientconnection.py`, `server/jamovi/server/webhandlers.py`, `server/jamovi/tests/test_phase1_gateway.py`.
- **Acceptance Criteria**:
  1. Unauthenticated requests to `/open`, `/save`, `/upload`, and `/{instance_id}/coms` return `401 Unauthorized`. *(Verified passing via `test_jm102_unauthenticated_requests_return_401`.)*
  2. Valid bearer tokens scope access strictly to the caller's `user_id` and `instance_id`. *(Verified passing via `test_jm102_bearer_token_scopes_user_and_instance` and `python -m jamovi.server.auth --user user-1 --ttl 3600`.)*

### `JM-103` — Isolated Session Orchestrator & Idle/TTL Lifecycle
- **Status**: `In Review / QA` *(Verified on `noop` engine runner; real Linux C++ `jamovi-engine` & `test_readstat.py` pending Docker host)* | **Priority**: `P0` | **Owner**: `Backend / Infra` | **Dependencies**: `JM-102`
- **Scope**: Isolate user sessions (per-user worker/container or strict workspace routing) so `Session`, `Modules`, `Settings`, and `session_temp/external` never leak across users; configure `TIMEOUT_IDLE` / `TIME_LIMIT` hooks (`session.py`) and optional `Scheduler(1, 1)` tuning for single-user / small-VM profiles.
- **Likely files**: `server/jamovi/server/orchestrator.py`, `server/jamovi/server/session.py`, `server/jamovi/server/server.py`, `server/jamovi/server/permissions.py`, `server/jamovi/tests/test_phase1_gateway.py`.
- **Acceptance Criteria**:
  1. Two concurrent test users cannot access each other's `/api/datasets`, `/res/`, or `/temp/` files. *(Verified passing via `test_jm103_two_users_cannot_access_each_others_datasets_res_or_temp` and `test_jm102_jm103_upload_isolation_and_capacity_limit`.)*
  2. Single-user small-VM config flag reduces spawned `jamovi-engine` processes from 4 (`Scheduler(1, 3)`) to 2 (`Scheduler(1, 1)`) or 1 and passes `pytest`. *(Slot math & `75` non-readstat tests verified passing with `engine_runner=noop`; live C++ `jamovi-engine` OS subprocess spawn & `test_readstat.py` blocked until Linux Docker build.)*

### `JM-104` — Persistent `.omv` Storage & Headless PDF Strategy
- **Status**: `In Review / QA` *(Gateway & built-in PDF verified; Docker container restart & Chromium/WeasyPrint pending Docker host)* | **Priority**: `P1` | **Owner**: `Backend / Infra` | **Dependencies**: `JM-103`
- **Scope**: Persist `.omv` projects and uploads outside ephemeral container `/tmp` spool directories; replace the Electron-only `/utils/to-pdf` stdout IPC (`server.py` `_pdfify`) with headless HTML-to-PDF rendering or explicit client-side Android print/PDF responsibility.
- **Likely files**: `server/jamovi/server/pdfexport.py`, `server/jamovi/server/orchestrator.py`, `server/jamovi/server/server.py`, `server/jamovi/server/instance.py`, `docker-compose.yaml`.
- **Acceptance Criteria**:
  1. Stopping and restarting the server container preserves saved user `.omv` files on persistent storage. *(Verified across Python `Server` restart with wiped spool directories & persistent `JAMOVI_STORAGE_PATH`; live Docker container stop/start with `jamovi_storage:/data/jamovi` pending Docker daemon.)*
  2. Exporting a report to PDF succeeds without hanging on Electron `stdin`/`stdout`. *(Verified passing via `test_jm104_headless_pdf_export_succeeds_without_electron` for built-in `%PDF-1.4` renderer and `501 client_pdf_delegated` mode.)*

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
