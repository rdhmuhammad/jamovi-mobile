# Phase 2 Backlog: KMP Networking Core, WSS Sync & Local `.omv` Cache

**Summary**: Connect the KMP mobile client to the hardened HTTPS/WSS backend using Ktor, handle mobile connection drops, and store datasets offline (`2026-12-28` to `2027-01-25`).
**Sources**: `server/jamovi/server/server.py`, `clientconnection.py`, `client/main/coms.ts`, `client/main/instance.ts`, Ktor 3.6.2 docs (`2026-12-10`).
**Last updated**: 2026-12-10

---

## Tasks

### `JM-201` — Ktor HTTPS REST Client (`/open`, `/save`, `/upload`, `/modules`, `/i18n`)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JM-101`, `JM-102`, `JM-105`
- **Scope**: Implement authenticated `Ktor` HTTP client calls in `commonMain` for opening datasets (streaming NDJSON progress lines from `/open`), saving (`/save`), uploading file options (`/upload`), fetching module/analysis descriptors (`/modules/{name}`, `/analyses/{ns}/{name}`), and fetching `i18n` JSON.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../net/`
- **Acceptance Criteria**:
  1. Integration test uploads a `.csv` and `.omv` over HTTPS and receives `{status: "OK", instanceId}`.
  2. Module descriptors (`jmv`, `plots`) and `i18n` JSON decode into typed Kotlin models.

### `JM-202` — Ktor Binary WebSocket Client & `ComsMessage` Correlation
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JM-105`, `JM-201`
- **Scope**: Implement `Ktor` `WebSockets` (`OkHttp` engine on Android, `Frame.Binary`, `pingIntervalMillis`) connected to `wss://<host>/{instance_id}/coms`, matching `ComsMessage.id` requests to async replies and server-pushed `AnalysisResponse` streams.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../coms/`
- **Acceptance Criteria**:
  1. `InstanceRequest` / `InfoRequest` / `DataSetRR` (`GET`) succeed over `wss://` with correlated transaction IDs.
  2. Concurrent analysis updates stream progress (`IN_PROGRESS` -> `COMPLETE`) without dropping frames.

### `JM-203` — Mobile Reconnect, Backoff & Session-Expiry Recovery
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JM-202`
- **Scope**: Mirror `client/main/coms.ts` `verify()` and `reconnect()` behavior for Android sleep/network switches, handling `WSCloseCode.ABNORMAL_CLOSURE` (`1006`) and gracefully re-opening from cached `.omv` if `NoSuchInstanceException` or `TIMEOUT_IDLE` occurs.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../coms/`
- **Acceptance Criteria**:
  1. Airplane-mode toggle or backgrounding on Android for 60s automatically restores `wss://` or re-hydrates the session from the latest saved state with clear user status.

### `JM-204` — Android SAF File Picker, Export & Local `.omv` / Response Cache
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Mobile (Android/KMP)` | **Dependencies**: `JM-201`
- **Scope**: Wire Android Storage Access Framework (`OpenDocument` / `CreateDocument`) for `.omv`, `.csv`, `.xlsx`, `.sav`, `.dta` files, plus local cache storage for recent `.omv` snapshots and serialized `AnalysisResponse` trees.
- **Likely files**: `mobile/shared/src/androidMain/kotlin/.../files/`
- **Acceptance Criteria**:
  1. User can pick a `.sav` or `.csv` from Android Files, run a server open/save cycle, and export `.omv` back to local tablet storage.

## Related pages
- [[tasks/backlog]]
- [[tasks/phases/phase-1-server-gateway]]
- [[tasks/phases/phase-3-kmp-datagrid-editor]]
