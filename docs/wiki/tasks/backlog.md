# Task Backlog & Ongoing Task Management

**Summary**: Living board tracking all pending, in-progress, blocked, and completed tasks across Phases 1 to 5.
**Sources**: `[[decisions/adr-001-https-server-offload-kmp]]`, `[[tasks/phases/phase-1-server-gateway]]`, `[[tasks/phases/phase-2-kmp-network-cache]]`, `[[tasks/phases/phase-3-kmp-datagrid-editor]]`, `[[tasks/phases/phase-4-yaml-forms-results]]`, `[[tasks/phases/phase-5-offline-hardening-qa]]`.
**Last updated**: 2026-12-11

---

## Ongoing Task Management Protocol
1. **WIP Limit**: Keep at most **2 active tasks** in `In Progress` per engineer (max 2-3 total) to avoid half-finished PRs.
2. **Pull Order**: Pick highest-priority `Up Next` task whose `Dependencies` are all `Done`.
3. **State Flow**: `Todo` -> `In Progress` -> `In Review / QA` -> `Done` (or `Blocked` with named owner/unblock condition).
4. **Definition of Done**: Code + tests/verification executed after final edit + `backlog.md`, phase file, `executive-summary.md`, and `docs/wiki/log.md` updated.
5. **QA Delegation**: Assign release/UI acceptance tasks (`JM-503`, `JM-504`) to `@Yuihirawasa`.

---

## In Progress (WIP)
*(None actively coding; `JM-101`, `JM-103`, `JM-104` are in `In Review / QA` awaiting Linux Docker / domain TLS host verification.)*

## In Review / QA (Local Checks Passed, Docker/Linux Host Pending)
- [ ] **JM-101** (`P0`, `Backend / Infra`): TLS Reverse Proxy & Origin Routing (HTTPS / WSS) — `In Review / QA` (`docker compose config`, proxy configs, `/version`, `/config.js`, `wss:` CSP verified; live domain TLS & Docker container check blocked on Windows host)
- [ ] **JM-103** (`P0`, `Backend / Infra`): Isolated Session Orchestrator & Idle/TTL Lifecycle — `In Review / QA` (multi-user workspace/temp/dataset isolation & `Scheduler(1,1)` slot tests pass; live Linux `jamovi-engine` OS process count & `test_readstat.py` pending Docker build)
- [ ] **JM-104** (`P1`, `Backend / Infra`): Persistent `.omv` Storage & Headless PDF Strategy — `In Review / QA` (`Server` restart `.omv` persistence + built-in `/utils/to-pdf` pass; Docker container stop/restart & Chromium/WeasyPrint live paths pending Docker build)

## Up Next (Phase 2 Queue — Unblocked by `JM-105`, Gated on `JM-101` Live TLS)
- [ ] **JM-201** (`P0`, `Mobile (KMP)`): Ktor HTTPS REST Client (`/open`, `/save`, `/upload`, `/modules`, `/i18n`) — *Deps: `JM-101` (live TLS pending), `JM-102` (Done), `JM-105` (Done)* — [[tasks/phases/phase-2-kmp-network-cache]]

## Todo by Phase

### Phase 1 — Server HTTPS Gateway & Protobuf Contract (`2026-12-14` -> `2027-01-04`)
- [ ] **JM-101** (`P0`): TLS Reverse Proxy & Origin Routing (HTTPS / WSS) — `In Review / QA`
- [x] **JM-102** (`P0`, deps: `JM-101`): Authentication & Per-Request Token Gateway — `Done`
- [ ] **JM-103** (`P0`, deps: `JM-102`): Isolated Session Orchestrator & Idle/TTL Lifecycle — `In Review / QA`
- [ ] **JM-104** (`P1`, deps: `JM-103`): Persistent `.omv` Storage & Headless PDF Strategy — `In Review / QA`
- [x] **JM-105** (`P0`): Scaffold KMP Project & Square Wire `jamovi.proto` Codegen — `Done`

### Phase 2 — KMP Network Core & Local `.omv` Cache (`2026-12-28` -> `2027-01-25`)
- [ ] **JM-201** (`P0`, deps: `JM-101, JM-102, JM-105`): Ktor HTTPS REST Client (`/open`, `/save`, `/upload`, `/modules`, `/i18n`)
- [ ] **JM-202** (`P0`, deps: `JM-105, JM-201`): Ktor Binary WebSocket Client & `ComsMessage` Correlation
- [ ] **JM-203** (`P1`, deps: `JM-202`): Mobile Reconnect, Backoff & Session-Expiry Recovery
- [ ] **JM-204** (`P1`, deps: `JM-201`): Android SAF File Picker, Export & Local `.omv` / Response Cache

### Phase 3 — Compose Tablet Data Grid & Variable Editor (`2027-01-11` -> `2027-02-15`)
- [ ] **JM-301** (`P0`, deps: `JM-202`): Virtualized Compose Spreadsheet Grid (`DataSetRR` Windowing)
- [ ] **JM-302** (`P0`, deps: `JM-301`): Touch & S-Pen Cell Editing, Selection & Undo/Redo
- [ ] **JM-303** (`P1`, deps: `JM-301`): Variable & Measure-Type Editor UI
- [ ] **JM-304** (`P2`, deps: `JM-303`): Computed, Recoded & Filter Variable Editors

### Phase 4 — YAML-to-Compose Forms & Results Viewer (`2027-01-25` -> `2027-03-01`)
- [ ] **JM-401** (`P0`, deps: `JM-105`): Gradle YAML-to-Kotlin Codegen (`*.a.yaml` + `*.u.yaml` + `i18n`)
- [ ] **JM-402** (`P0`, deps: `JM-303, JM-401`): Compose Analysis Controls & Variable Assignment UI
- [ ] **JM-403** (`P0`, deps: `JM-202`): Native Compose `ResultsView` (Tables, Groups, Arrays, Notices, Syntax)
- [ ] **JM-404** (`P1`, deps: `JM-403`): Plot Rendering (`ResultsImage`/`ResultsSvg`) & Sandboxed HTML Fallback
- [ ] **JM-405** (`P2`, deps: `JM-402`): Custom-JS `.jmo` Module Guard / WebView Fallback

### Phase 5 — Offline Queue, Hardening & Tab S10 Lite QA (`2027-02-22` -> `2027-03-22`)
- [ ] **JM-501** (`P1`, deps: `JM-203, JM-204, JM-403`): Offline Cached `.omv` Viewer & Reconnect Sync Banner
- [ ] **JM-502** (`P0`, deps: `JM-103, JM-104`): Server Memory, Engine Limit & Concurrency Soak Testing
- [ ] **JM-503** (`P0`, deps: `JM-302, JM-404, JM-501`): Sideload APK Packaging & Galaxy Tab S10 Lite QA Pass (`@Yuihirawasa`)
- [ ] **JM-504** (`P0`, deps: `JM-403, JM-502`): Cross-Stack Numerical & Visual Parity Verification (`@Yuihirawasa`)

## Blocked
- **JM-101 / JM-103 / JM-104 live Linux Docker & TLS verification**: Local Windows host has no running Docker daemon (`dockerDesktopLinuxEngine` unavailable), no native `caddy`/`nginx` binaries, and no public domain for live ACME TLS, live C++ `jamovi-engine` subprocess spawn count, `test_readstat.py`, or container restart verification (`JM-101` AC1-2, `JM-103` AC2 OS process check, `JM-104` AC1 container check).

## Done
- [x] **JM-102** (`P0`): Authentication & Per-Request Token Gateway (`2026-12-11` — HTTP/WS 401/403 JWT scoping + CLI token minting verified on local `Server`)
- [x] **JM-105** (`P0`): Scaffold KMP Project & Square Wire `jamovi.proto` Codegen (`2026-12-11` — `:shared:assembleDebug`, `:composeApp:assembleDebug`, `:shared:jvmTest` `4/4`, `:shared:testDebugUnitTest` `4/4`)

---

## Related pages
- [[tasks/executive-summary]]
- [[index]]
- [[log]]
