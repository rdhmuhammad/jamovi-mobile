# Jamovi Server Protocol & Production Gaps

**Summary**: `jamovi.server` already speaks HTTP + binary WebSocket Protobuf (`jamovi.proto`), but is single-process, lacks built-in TLS/multi-user auth, and calls Electron IPC for PDF export.
**Sources**: `server/jamovi/server/server.py`, `session.py`, `clientconnection.py`, `permissions.py`, `scheduler.py`, `engine.py`, `enginemanager.py`, `jamovi.proto`, `client/main/coms.ts` (inspected `2026-12-10`).
**Last updated**: 2026-12-10

---

## Transport & Endpoints (`server.py`, `jamovi.proto`)
- **HTTP REST routes**:
  - `GET /`, `GET /config.js`, `GET /version`, `GET /api/datasets`
  - `GET|POST /open`, `GET|POST /{instance_id}/open`, `POST /{instance_id}/save`, `POST /{instance_id}/upload`
  - `GET /{path}/dl/{file}`, `GET /{instance_id}/temp/{filename}`
  - `GET /modules/{module_name}`, `/modules/{module_name}/i18n/{code}`, `/analyses/{module}/{analysis}/{part}`
  - `GET /i18n/`, `POST /utils/to-pdf`
- **WebSocket RPC**: `GET /{instance_id}/coms` upgrades to WebSocket sending binary `ComsMessage` Protobuf frames (`725`-line `jamovi.proto`).
  - Core messages: `InstanceRequest`/`InstanceResponse`, `DataSetRR` (windowed blocks + `GET`/`SET`/`UNDO`/`REDO`), `AnalysisRequest`/`AnalysisResponse` (`ResultsElement` tree: `table`, `group`, `array`, `image`, `svg`, `html`, `notice`, `preformatted`, `text`), `InfoRequest`/`InfoResponse`, `SettingsRequest`/`SettingsResponse`.
  - Mobile drop handling: `clientconnection.py` distinguishes deliberate closes from `WSCloseCode.ABNORMAL_CLOSURE` (`1006`) so sleeping clients do not immediately garbage-collect instances.

## Engine Pool & Memory Controls
- `session.py` line 109 instantiates `Scheduler(1, 3, self._analyses, self._modules)`: `1` init slot + `3` run slots = **`4` `jamovi-engine` R subprocesses** per active `Session`.
- `server/__main__.py` supports `memory_limit_session` (`RLIMIT_AS` on Linux) and `engine.py` supports `memory_limit_engine` (`prlimit` `RLIMIT_AS` on Linux) plus `analysis_duration_limit`.
- `permissions.py` supports `JAMOVI_MODE=cloud` (disables local filesystem open/save, defaults `maxRows=10000`, `maxColumns=100`, `permissions_max_file_storage=100` MB).

## Gaps Before Public Mobile HTTPS Use
1. **No built-in TLS**: `web.TCPSite` serves plain HTTP/WS; a reverse proxy (Caddy/Nginx/Traefik) is required for HTTPS + WSS (`443`).
2. **Single-tenant `Session` & weak auth**: One `Server` owns one `Session` sharing `Modules`, `Settings`, and `session_temp/external`, guarded only by a single global `JAMOVI_ACCESS_KEY` cookie. Multi-user deployments need JWT/OAuth auth plus per-user container/worker isolation.
3. **Ephemeral session storage**: `Session` cleans up or drops state on `TIMEOUT_IDLE`, `TIME_LIMIT`, or container restart; persistent `.omv` object/volume storage is required.
4. **Broken headless PDF route**: `/utils/to-pdf` calls `_pdfify()` which writes `request: convert-to-pdf` to Electron stdout; headless Linux containers need Playwright/WeasyPrint or Android-side PDF generation.

## Related pages
- [[concepts/current-repo-architecture]]
- [[patterns/kmp-yaml-codegen-and-proto]]
- [[tasks/executive-summary]]
