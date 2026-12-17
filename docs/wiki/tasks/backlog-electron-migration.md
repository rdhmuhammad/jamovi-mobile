# Task Backlog & Ongoing Task Management (Electron & JS/Wasm Migration)

**Summary**: Living board tracking all pending, in-progress, blocked, and completed tasks across Phases 1 to 5 (`JME-101` to `JME-504`) for keeping Electron/Vue and migrating non-Electron source code to TypeScript and WebAssembly.
**Sources**: `[[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]`, `[[tasks/phases/phase-1-ts-server-port-electron-migration]]`, `[[tasks/phases/phase-2-readstat-wasm-compute-electron-migration]]`, `[[tasks/phases/phase-3-webr-engine-vfs-electron-migration]]`, `[[tasks/phases/phase-4-tablet-ui-capacitor-shim-electron-migration]]`, `[[tasks/phases/phase-5-wasm-tuning-packaging-qa-electron-migration]]`.
**Last updated**: 2026-12-11

---

## Ongoing Task Management Protocol
1. **WIP Limit**: Keep at most **2 active tasks** in `In Progress` per engineer (max 2 to 3 total) to prevent unverified Python-to-TS or Wasm regressions.
2. **Pull Order**: Pick highest-priority `Up Next` task whose `Dependencies` are all `Done`.
3. **State Flow**: `Todo` -> `In Progress` -> `Desktop Electron + Android WebView Check / QA` -> `Done` (or `Blocked` with named owner and unblock condition).
4. **Definition of Done**: TS/Wasm implementation + automated `vitest` and WebR `testthat` checks passing in both Electron and Android WebView + `backlog-electron-migration.md`, phase file, `executive-summary-electron-migration.md`, and `docs/wiki/log.md` updated.
5. **QA Delegation**: Assign numerical/visual parity and Samsung Galaxy Tab S10 Lite Capacitor APK QA (`JME-503`, `JME-504`) to `@Yuihirawasa`.

---

## In Progress (WIP)
*(None yet. Track under side-by-side plan comparison; see `[[tasks/executive-assessment-plan-comparison]]`.)*

## Up Next (Phase 1 & Wasm Feasibility Kickoff Queue)
- [ ] **JME-101** (`P0`, `Web / Electron`): TypeScript Server Worker Scaffold & `MessagePort` `ComsMessage` Transport (*Deps: None*) -> [[tasks/phases/phase-1-ts-server-port-electron-migration]]
- [ ] **JME-301** (`P0`, `Stats / Wasm`): Audit & Build `WebR` Wasm Package Tree for `jmv`, `jmvcore` & `plots` (*Deps: None*) -> [[tasks/phases/phase-3-webr-engine-vfs-electron-migration]]

## Todo by Phase

### Phase 1: Migrate Python `server/` Core & `.omv` I/O to TypeScript (`2026-12-14` -> `2027-01-25`)
- [ ] **JME-101** (`P0`): TypeScript Server Worker Scaffold & `MessagePort` `ComsMessage` Transport
- [ ] **JME-102** (`P0`, deps: `JME-101`): Port `Session`, `Instance`, `Settings` & Module Registry (`modules.py`) to TypeScript
- [ ] **JME-103** (`P0`, deps: `JME-101`): TypedArray Columnar `DataSet`, `DataSetRR` Windowing & `ModTracker` Undo/Redo in TS
- [ ] **JME-104** (`P0`, deps: `JME-103`): Port `.omv` ZIP (`omv.py`), CSV (`csv.py`), XLSX (`xlsx.py`) & JASP Readers/Writers to TS (`JSZip`)
- [ ] **JME-105** (`P1`, deps: `JME-102, JME-104`): Remove `child_process.spawn` of Python from `electron/app/main.js` (Pure JS Electron Boot)

### Phase 2: Migrate Python `compute/` (61 Funcs) & Compile `readstat.wasm` (`2027-01-11` -> `2027-02-22`)
- [ ] **JME-201** (`P0`, deps: `JME-103`): Port `server/jamovi/server/compute/` Parser, AST Nodes & Type Checker to TypeScript
- [ ] **JME-202** (`P0`, deps: `JME-201`): Port All 61 Spreadsheet Functions, Recodes (`transmogrifier`) & Row Filters to TypeScript
- [ ] **JME-203** (`P1`, deps: `JME-101`): Compile C `readstat/` (`ReadStat`/`librdata`) to `readstat.wasm` via Emscripten
- [ ] **JME-204** (`P1`, deps: `JME-104, JME-203`): Wire `readstat.wasm` into TS `formatio` Worker (`.sav`, `.zsav`, `.dta`, `.sas7bdat`, `.xpt`)

### Phase 3: Migrate C++ `engine/` & Native R to `WebR` Worker & VFS (`2027-02-01` -> `2027-04-05`)
- [ ] **JME-301** (`P0`): Audit & Build `WebR` Wasm Package Tree for `jmv`, `jmvcore` & `plots` (`repo.r-wasm.org` + Custom Builds)
- [ ] **JME-302** (`P0`, deps: `JME-102, JME-301`): Replace C++ `engine/` (`RInside`/`RProtoBuf`) with R-to-JS `ResultsElement` Protobuf Harness
- [ ] **JME-303** (`P0`, deps: `JME-301, JME-302`): Package Tiered Emscripten `.data` VFS Images (`webr::mount`) & OPFS/IndexedDB Cache
- [ ] **JME-304** (`P1`, deps: `JME-302`): WebR Offscreen `svglite`/Canvas Plot Capture & Resource URL Serving

### Phase 4: Tablet Touch/S-Pen UI Refactor & Capacitor Android Shell (`2027-03-08` -> `2027-05-03`)
- [ ] **JME-401** (`P0`, deps: `JME-105`): Scaffold Capacitor v9 Android App (`@capacitor/android`, `targetSdk 35+`, `COOP`/`COEP` Asset Loader)
- [ ] **JME-402** (`P0`, deps: `JME-401`): Implement `window.electronAPI` Android Polyfill (SAF File Dialogs, Clipboard, `PrintManager` PDF)
- [ ] **JME-403** (`P0`, deps: `JME-105`): Add Responsive Tablet Viewport, Touch Targets & S-Pen Pointer Handling to `client/` Spreadsheet
- [ ] **JME-404** (`P1`, deps: `JME-403`): Adapt 3-Pane Split Layout (`tableview`, `analysisui`, `resultsview`) for `1320x2112` Portrait/Landscape
- [ ] **JME-405** (`P2`, deps: `JME-303, JME-401`): Sandboxed `.jmo` Wasm Add-On Loader & Native-Binary `.jmo` Compatibility Guard

### Phase 5: Mobile Wasm Hardening, `1,456`-Test Parity & Tab S10 Lite QA (`2027-04-19` -> `2027-06-01`)
- [ ] **JME-501** (`P0`, deps: `JME-303, JME-401`): Android System WebView Wasm Heap Guard, Worker Restart & Large-Model Soak Test
- [ ] **JME-502** (`P1`, deps: `JME-303, JME-402`): Cold-Start VFS Boot Optimization & IndexedDB/OPFS `.omv` Auto-Save Recovery
- [ ] **JME-503** (`P0`, deps: `JME-204, JME-304, JME-501`): Run `1,456` `jmv/tests/testthat` Assertions Inside WebR & Verify Desktop Parity (`@Yuihirawasa`)
- [ ] **JME-504** (`P0`, deps: `JME-404, JME-502`): Sideload Capacitor APK Packaging & Galaxy Tab S10 Lite S Pen/Touch QA Pass (`@Yuihirawasa`)

## Blocked
*(None currently. Wasm VFS bundling vs lazy-download decision tracked in `[[tasks/executive-summary-electron-migration]]`.)*

## Done
*(None yet.)*

---

## Related pages
- [[tasks/executive-summary-electron-migration]]
- [[tasks/executive-assessment-plan-comparison]]
- [[index]]
- [[log]]
