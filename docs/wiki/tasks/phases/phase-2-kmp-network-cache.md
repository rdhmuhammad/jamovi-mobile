# Phase 2 Backlog: KMP Networking Core, WSS Sync & Local `.omv` Cache

**Summary**: Connect the KMP mobile client to the hardened HTTPS/WSS backend using Ktor, handle mobile connection drops, and store datasets offline (`2026-12-28` to `2027-01-25`).
**Sources**: `server/jamovi/server/server.py`, `clientconnection.py`, `client/main/coms.ts`, `client/main/instance.ts`, Ktor 3.6.2 docs (`2026-12-10`).
**Last updated**: 2026-12-17

---

## Tasks

### `JM-201` — Ktor HTTPS REST Client (`/open`, `/save`, `/upload`, `/modules`, `/i18n`)
- **Status**: `Done` (`2026-12-17`) | **Priority**: `P0` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JM-101`, `JM-102`, `JM-105`
- **Scope**: Implement authenticated `Ktor` HTTP client calls in `commonMain` for opening datasets (streaming NDJSON progress lines from `/open`), saving (`/save`), uploading file options (`/upload`), fetching module/analysis descriptors (`/modules/{name}`, `/analyses/{ns}/{name}`), and fetching `i18n` JSON.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../net/`
- **Acceptance Criteria**:
  1. Integration test uploads a `.csv` and `.omv` over HTTPS and receives `{status: "OK", instanceId}`. *(Verified offline via `JamoviHttpClientTest` + live Caddy HTTPS `Phase2LiveServerIntegrationTest` for `.csv`, `Tooth Growth.sav`, and exported `.omv`; fixed duplicate `form-data` `Content-Disposition` header, JDK single-label `localhost` SNI handling, and `server.py` `Settings(backend=NoBackend())` bug.)*
  2. Module descriptors (`jmv`, `plots`) and `i18n` JSON decode into typed Kotlin models. *(Verified against live `/modules/jmv` [`28` analyses], `/modules/scatr` [`8` analyses], `/i18n/`, `/i18n/id.json`, and `/modules/jmv/i18n/id`.)*

### `JM-202` — Ktor Binary WebSocket Client & `ComsMessage` Correlation
- **Status**: `Done` (`2026-12-17`) | **Priority**: `P0` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JM-105`, `JM-201`
- **Scope**: Implement `Ktor` `WebSockets` (`OkHttp` engine on Android, `Frame.Binary`, `pingIntervalMillis`) connected to `wss://<host>/{instance_id}/coms`, matching `ComsMessage.id` requests to async replies and server-pushed `AnalysisResponse` streams.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../coms/`
- **Acceptance Criteria**:
  1. `InstanceRequest` / `InfoRequest` / `DataSetRR` (`GET`) succeed over `wss://` with correlated transaction IDs. *(Verified in `JamoviComsClientTest` and live `wss://localhost/{id}/coms` `Phase2LiveServerIntegrationTest`.)*
  2. Concurrent analysis updates stream progress (`IN_PROGRESS` -> `COMPLETE`) without dropping frames. *(Verified in `JamoviComsClientTest` [82 concurrent burst frames] and live concurrent R `jmv::descriptives` analyses `100` & `102` returning `N=4`, `Mean=25.0`.)*

### `JM-203` — Mobile Reconnect, Backoff & Session-Expiry Recovery
- **Status**: `Done` (`2026-12-17`) | **Priority**: `P1` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JM-202`
- **Scope**: Mirror `client/main/coms.ts` `verify()` and `reconnect()` behavior for Android sleep/network switches, handling `WSCloseCode.ABNORMAL_CLOSURE` (`1006`) and gracefully re-opening from cached `.omv` if `NoSuchInstanceException` or `TIMEOUT_IDLE` occurs.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../coms/`, `mobile/composeApp/src/androidMain/kotlin/.../AndroidSessionBridge.kt`
- **Acceptance Criteria**:
  1. Airplane-mode toggle or backgrounding on Android for 60s automatically restores `wss://` or re-hydrates the session from the latest saved state with clear user status. *(Verified in `JamoviSessionManagerTest` [heartbeat verify timeout -> abandon -> backoff retry, `1006` auto-reconnect, `NoSuchInstanceException` `.omv` cache rehydration], Android `LifecycleEventObserver`/`ConnectivityManager` wiring in `MainActivity`/`AndroidSessionBridge`, and live Docker recovery in `Phase2LiveServerIntegrationTest`.)*

### `JM-204` — Android SAF File Picker, Export & Local `.omv` / Response Cache
- **Status**: `Done` (`2026-12-17`) | **Priority**: `P1` | **Owner**: `Mobile (Android/KMP)` | **Dependencies**: `JM-201`
- **Scope**: Wire Android Storage Access Framework (`OpenDocument` / `CreateDocument`) for `.omv`, `.csv`, `.xlsx`, `.sav`, `.dta` files, plus local cache storage for recent `.omv` snapshots and serialized `AnalysisResponse` trees.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../files/`, `mobile/shared/src/androidMain/kotlin/.../files/`, `mobile/composeApp/src/androidMain/kotlin/.../MainActivity.kt`
- **Acceptance Criteria**:
  1. User can pick a `.sav` or `.csv` from Android Files, run a server open/save cycle, and export `.omv` back to local tablet storage. *(Verified in `SessionCacheAndDocumentTest`, `MainActivity` SAF `OpenDocument`/`CreateDocument` launchers + `AndroidSafDocumentBridge`, live `.sav`/`.csv` -> workspace save -> `/{id}/dl/` `.omv` ZIP export round-trip in `Phase2LiveServerIntegrationTest`, and `:composeApp:assembleDebug` APK build.)*

## Related pages
- [[tasks/backlog]]
- [[tasks/phases/phase-1-server-gateway]]
- [[tasks/phases/phase-3-kmp-datagrid-editor]]
