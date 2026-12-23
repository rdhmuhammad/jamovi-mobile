# Task Backlog & Ongoing Task Management

**Summary**: Living board tracking all pending, in-progress, blocked, and completed tasks across Phases 1 to 5.
**Sources**: `[[decisions/adr-001-https-server-offload-kmp]]`, `[[tasks/phases/phase-1-server-gateway]]`, `[[tasks/phases/phase-2-kmp-network-cache]]`, `[[tasks/phases/phase-3-kmp-datagrid-editor]]`, `[[tasks/phases/phase-4-yaml-forms-results]]`, `[[tasks/phases/phase-5-offline-hardening-qa]]`.
**Last updated**: 2026-12-17

---

## Ongoing Task Management Protocol
1. **WIP Limit**: Keep at most **2 active tasks** in `In Progress` per engineer (max 2-3 total) to avoid half-finished PRs.
2. **Pull Order**: Pick highest-priority `Up Next` task whose `Dependencies` are all `Done`.
3. **State Flow**: `Todo` -> `In Progress` -> `In Review / QA` -> `Done` (or `Blocked` with named owner/unblock condition).
4. **Definition of Done**: Code + tests/verification executed after final edit + `backlog.md`, phase file, `executive-summary.md`, and `docs/wiki/log.md` updated.
5. **QA Delegation**: Assign release/UI acceptance tasks (`JM-503`, `JM-504`) to `@Yuihirawasa`.

---

## In Progress (WIP)
*(None)*

## In Review / QA
*(None)*

## Up Next (Phase 3 & 4 Unblocked Queue)
- [ ] **JM-304** (`P2`, `Mobile (UI)`): Computed, Recoded & Filter Variable Editors — *Deps: `JM-303` (`Done`)* — [[tasks/phases/phase-3-kmp-datagrid-editor]]
- [ ] **JM-402** (`P0`, `Mobile (UI)`): Compose Analysis Controls & Variable Assignment UI — *Deps: `JM-303` (`Done`), `JM-401` (`Done`)* — [[tasks/phases/phase-4-yaml-forms-results]]
- [ ] **JM-403** (`P0`, `Mobile (UI)`): Native Compose `ResultsView` (Tables, Groups, Arrays, Notices, Syntax) — *Deps: `JM-202` (`Done`)* — [[tasks/phases/phase-4-yaml-forms-results]]

## Todo by Phase

### Phase 1 — Server HTTPS Gateway & Protobuf Contract (`2026-12-14` -> `2027-01-04`)
- [x] **JM-101** (`P0`): TLS Reverse Proxy & Origin Routing (HTTPS / WSS) — `Done` *(Caddy `tls internal` + Nginx syntax verified; public ACME TLS deferred to production)*
- [x] **JM-102** (`P0`, deps: `JM-101`): Authentication & Per-Request Token Gateway — `Done`
- [x] **JM-103** (`P0`, deps: `JM-102`): Isolated Session Orchestrator & Idle/TTL Lifecycle — `Done`
- [x] **JM-104** (`P1`, deps: `JM-103`): Persistent `.omv` Storage & Headless PDF Strategy — `Done`
- [x] **JM-105** (`P0`): Scaffold KMP Project & Square Wire `jamovi.proto` Codegen — `Done`

### Phase 2 — KMP Network Core & Local `.omv` Cache (`2026-12-28` -> `2027-01-25`)
- [x] **JM-201** (`P0`, deps: `JM-101, JM-102, JM-105`): Ktor HTTPS REST Client (`/open`, `/save`, `/upload`, `/modules`, `/i18n`) — `Done`
- [x] **JM-202** (`P0`, deps: `JM-105, JM-201`): Ktor Binary WebSocket Client & `ComsMessage` Correlation — `Done`
- [x] **JM-203** (`P1`, deps: `JM-202`): Mobile Reconnect, Backoff & Session-Expiry Recovery — `Done`
- [x] **JM-204** (`P1`, deps: `JM-201`): Android SAF File Picker, Export & Local `.omv` / Response Cache — `Done`

### Phase 3 — Compose Tablet Data Grid & Variable Editor (`2027-01-11` -> `2027-02-15`)
- [x] **JM-301** (`P0`, deps: `JM-202`): Virtualized Compose Spreadsheet Grid (`DataSetRR` Windowing) — `Done`
- [x] **JM-302** (`P0`, deps: `JM-301`): Touch & S-Pen Cell Editing, Selection & Undo/Redo — `Done`
- [x] **JM-303** (`P1`, deps: `JM-301`): Variable & Measure-Type Editor UI — `Done`
- [ ] **JM-304** (`P2`, deps: `JM-303`): Computed, Recoded & Filter Variable Editors

### Phase 4 — YAML-to-Compose Forms & Results Viewer (`2027-01-25` -> `2027-03-01`)
- [x] **JM-401** (`P0`, deps: `JM-105`): Gradle YAML-to-Kotlin Codegen (`*.a.yaml` + `*.u.yaml` + `i18n`) — `Done`
- [ ] **JM-402** (`P0`, deps: `JM-303, JM-401`): Compose Analysis Controls & Variable Assignment UI
- [ ] **JM-403** (`P0`, deps: `JM-202`): Native Compose `ResultsView` (Tables, Groups, Arrays, Notices, Syntax)
- [ ] **JM-404** (`P1`, deps: `JM-403`): Plot Rendering (`ResultsImage`/`ResultsSvg`) & Sandboxed HTML Fallback
- [ ] **JM-405** (`P2`, deps: `JM-402`): Custom-JS `.jmo` Module Guard / WebView Fallback

### Phase 5 — Offline Queue, Hardening & Tab S10 Lite QA (`2027-02-22` -> `2027-03-22`)
- [ ] **JM-501** (`P1`, deps: `JM-203, JM-204, JM-403`): Offline Cached `.omv` Viewer & Reconnect Sync Banner
- [ ] **JM-502** (`P0`, deps: `JM-103, JM-104`): Server Memory, Engine Limit & Concurrency Soak Testing
- [ ] **JM-503** (`P0`, deps: `JM-302, JM-404, JM-501`): Sideload APK Packaging & Galaxy Tab S10 Lite QA Pass (`@Yuihirawasa`)
- [ ] **JM-504** (`P0`, deps: `JM-403, JM-502`): Cross-Stack Numerical & Visual Parity Verification (`@Yuihirawasa`)

## Blocked / Deferred to Production Setup
- **Public-domain ACME TLS (`JM-101` production rollout)**: Local Caddy `tls internal` HTTPS/WSS (`https://localhost`, `wss://localhost/{id}/coms`) and `deploy/nginx.conf` syntax are verified; live public domain ACME cert issuance (`JAMOVI_PUBLIC_HOST`, `JAMOVI_TLS_MODE=<email>`) is deferred to production server provisioning.

## Done
- [x] **JM-101** (`P0`): TLS Reverse Proxy & Origin Routing (HTTPS / WSS) (`2026-12-17` — Caddy `tls internal` HTTPS `/version` `28.21.0.0`, `/config.js`, CSP, live `wss://` Protobuf RPC + R analysis, and `nginx -t` verified in Linux Docker; public domain ACME TLS deferred to production setup)
- [x] **JM-102** (`P0`): Authentication & Per-Request Token Gateway (`2026-12-11` — HTTP/WS 401/403 JWT scoping + CLI token minting verified on local `Server`)
- [x] **JM-103** (`P0`): Isolated Session Orchestrator & Idle/TTL Lifecycle (`2026-12-17` — `82/82` in-container `pytest` incl. `test_readstat.py`, live `.sav` HTTPS upload + `jmv::descriptives`, `single_user` 2-engine / `minimal` 1-engine OS process counts, and `JAMOVI_MEMORY_LIMIT_ENGINE=3072` `RLIMIT_AS` fix verified)
- [x] **JM-104** (`P1`): Persistent `.omv` Storage & Headless PDF Strategy (`2026-12-17` — `.omv` persistence across Docker container `--force-recreate` on `jamovi_storage:/data/jamovi` and live HTTPS `/utils/to-pdf` `%PDF-1.4` verified)
- [x] **JM-105** (`P0`): Scaffold KMP Project & Square Wire `jamovi.proto` Codegen (`2026-12-11` — `:shared:assembleDebug`, `:composeApp:assembleDebug`, `:shared:jvmTest` `4/4`, `:shared:testDebugUnitTest` `4/4`)
- [x] **JM-201** (`P0`): Ktor HTTPS REST Client (`/open`, `/save`, `/upload`, `/modules`, `/i18n`) (`2026-12-17` — `JamoviHttpClientTest`, `Phase2LiveServerIntegrationTest` against live Caddy/Jamovi for `.csv`/`.sav`/`.omv`, `jmv` [`28` analyses], `scatr` [`8` analyses], `/i18n/`, plus `SniPreservingSslSocketFactory` and `server.py` `Settings(backend=NoBackend())` fix)
- [x] **JM-202** (`P0`): Ktor Binary WebSocket Client & `ComsMessage` Correlation (`2026-12-17` — `JamoviComsClientTest` [82 concurrent burst frames], live `wss://` `InstanceRequest`/`InfoRequest`/`DataSetRR` and concurrent `jmv::descriptives` analyses `100` & `102`)
- [x] **JM-203** (`P1`): Mobile Reconnect, Backoff & Session-Expiry Recovery (`2026-12-17` — `JamoviSessionManagerTest`, Android `LifecycleEventObserver`/`ConnectivityManager`, live WSS drop recovery + `NoSuchInstanceException` `.omv` cache rehydration)
- [x] **JM-204** (`P1`): Android SAF File Picker, Export & Local `.omv` / Response Cache (`2026-12-17` — Okio `FileBackedSessionCacheStore`, `DocumentCoordinator`, `AndroidSafDocumentBridge`, `MainActivity` SAF launchers, live `.sav`/`.csv` -> `/{id}/dl/` `.omv` export round-trip, `:composeApp:assembleDebug`)
- [x] **JM-301** (`P0`): Virtualized Compose Spreadsheet Grid (`DataSetRR` Windowing) (`2026-12-17` — `DataSetGridModels.kt`, `DataSetGridStore.kt` [`64x16` LRU max 48 tiles, column-major decoding, SPSS level labels, `rowNums`/`rowIndices`/`rowCountExFiltered`], `JamoviDataGrid.kt`; verified `21/21` `:shared:jvmTest` incl. live Docker `Tooth Growth.sav` `len > 20` `60 -> 28` filter, `19/19` `:shared:testDebugUnitTest`, `13M` APK)
- [x] **JM-302** (`P0`): Touch & S-Pen Cell Editing, Selection & Undo/Redo (`2026-12-17` — `GridSelectionRange`, row/col header selection, long-press / Range chip, `parseCellValueForColumn`, inline editor & factor level chips, TSV clipboard Copy/Paste [`incCBData`], `clearRange`, keyboard shortcuts, server-synced `UNDO`/`REDO` `changesCount`/`changesPosition` parity; verified `23/23` `:shared:jvmTest` incl. live Docker `Tooth Growth.sav` `medium -> high` / paste / clear / 4x `UNDO` / `REDO`, `21/21` `:shared:testDebugUnitTest`, `13M` APK)
- [x] **JM-303** (`P1`): Variable & Measure-Type Editor UI (`2026-12-17` — `VariableEditorSheet.kt`, `VariableUpdateRequest`, `normalizeMissingValueRule`, `validateVariableUpdate`, `modifyVariable` two-step DMType+levels `SET`, `insertDataVariable`, `deleteVariable`, header double-tap & toolbar `Variable` button; verified `25/25` `:shared:jvmTest` incl. live Docker `Tooth Growth.sav` `dose` Nominal->Continuous + auto-recomputed `jmv::descriptives` analysis `304`, `trial_arm` insert/pin/delete, `23/23` `:shared:testDebugUnitTest`, `13M` APK)
- [x] **JM-401** (`P0`): Gradle YAML-to-Kotlin Codegen (`*.a.yaml` + `*.u.yaml` + `i18n`) (`2026-12-23` — `mobile/build-logic` `org.jamovi.mobile.yamlcodegen`, `JamoviPoParser`, `AnalysisOptionsCodec` [`optionspb.ts` parity], `AnalysisSpecModels`, `JamoviGeneratedCatalog`; verified `28` `jmv` + `6` `scatr` = `34` specs + `.po` i18n, `28/28` `:shared:jvmTest` incl. live Docker `jmv::ttestIS` `Tooth Growth.sav`, `25/25` `:shared:testDebugUnitTest`, `14M` APK)

---

## Related pages
- [[tasks/executive-summary]]
- [[index]]
- [[log]]
