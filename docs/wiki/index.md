# Wiki Index

Grouped table of contents for the `D:\personal\jamovi-mobile` knowledge base, covering all three mirrored architectural plans for side-by-side comparison.

## Cross-Plan Assessment
- [[tasks/executive-assessment-plan-comparison]] - Side-by-side comparison of all 3 plans (`HTTPS Server + KMP` vs `Full Kotlin Rewrite` vs `Electron + JS/Wasm Migration`), capability matrix, 1-user server sizing, and goal-fit guide.

## Track 1: HTTPS Dedicated Server + KMP Client (Unsuffixed Baseline)
- [[tasks/executive-summary]] - Executive view, Phase 1 to 5 roadmap (~14 weeks), and 1-user Linux server requirements (`1–2 vCPU`, `2–4 GB RAM`, `10–20 GB SSD`).
- [[tasks/backlog]] - Ongoing task board (`JM-101` to `JM-504`, `22` tasks).
- [[tasks/phases/phase-1-server-gateway]] - Phase 1 (`JM-101`..`JM-105`): HTTPS/WSS TLS proxy, auth, session isolation, `.omv` persistence, and Square Wire Protobuf codegen.
- [[tasks/phases/phase-2-kmp-network-cache]] - Phase 2 (`JM-201`..`JM-204`): Ktor HTTPS/WSS client, `ComsMessage` correlation, mobile reconnect, and SAF local cache.
- [[tasks/phases/phase-3-kmp-datagrid-editor]] - Phase 3 (`JM-301`..`JM-304`): Virtualized Compose tablet spreadsheet, S Pen editing, and variable/formula editors.
- [[tasks/phases/phase-4-yaml-forms-results]] - Phase 4 (`JM-401`..`JM-405`): YAML-to-Compose form codegen for `jmv`/`plots` and native `ResultsView`.
- [[tasks/phases/phase-5-offline-hardening-qa]] - Phase 5 (`JM-501`..`JM-504`): Offline snapshot viewer, server memory soak test, sideload APK, and Tab S10 Lite QA.

## Track 2: Full On-Device Kotlin Multiplatform Rewrite (`-full-kotlin`)
- [[tasks/executive-summary-full-kotlin]] - Executive view, Phase 1 to 5 roadmap (~13 months full parity / ~5 months Core 14 MVP), and 1-user server note (`0` runtime server required).
- [[tasks/backlog-full-kotlin]] - Ongoing task board (`JMK-101` to `JMK-504`, `22` tasks).
- [[tasks/phases/phase-1-data-engine-io-full-kotlin]] - Phase 1 (`JMK-101`..`JMK-105`): Pure-KMP workspace, `1,456`-assertion R golden extractor, columnar `DataSet`, `.omv`/XLSX, and binary `.sav`/`.dta` parser.
- [[tasks/phases/phase-2-compute-yaml-codegen-full-kotlin]] - Phase 2 (`JMK-201`..`JMK-204`): Kotlin formula AST parser, all 61 spreadsheet functions, recode/filter engine, and YAML codegen.
- [[tasks/phases/phase-3-compose-grid-plots-full-kotlin]] - Phase 3 (`JMK-301`..`JMK-304`): Compose tablet data grid, variable/formula drawers, reactive coroutine dispatcher, and `Lets-Plot` charts.
- [[tasks/phases/phase-4-statistical-solvers-full-kotlin]] - Phase 4 (`JMK-401`..`JMK-405`): Pure-Kotlin statistical solvers (Tier 1 Core 14 tests + Tier 2 `afex`/`emmeans`, `psych`, `MASS`/`nnet`, `lavaan`, `BayesFactor`).
- [[tasks/phases/phase-5-parity-packaging-qa-full-kotlin]] - Phase 5 (`JMK-501`..`JMK-504`): Full `1,456`-assertion parity gate, Exynos 1380 heap/thermal profiling, sideload APK QA, and `.omv` round-trip check.

## Track 3: Existing Electron + Migrate Non-Electron Code to JS/Wasm (`-electron-migration`)
- [[tasks/executive-summary-electron-migration]] - Executive view, Phase 1 to 5 roadmap (~5.5 to 6 months), and 1-user server note (`0` server on-device Capacitor/Electron Mode A, or `512 MB` static / `2–4 GB` Node WebR Mode B).
- [[tasks/backlog-electron-migration]] - Ongoing task board (`JME-101` to `JME-504`, `22` tasks).
- [[tasks/phases/phase-1-ts-server-port-electron-migration]] - Phase 1 (`JME-101`..`JME-105`): Port Python `server/` session, TypedArray `DataSet`, `ModTracker`, and `.omv`/CSV/XLSX `formatio` to TS Worker; drop Python spawn from Electron.
- [[tasks/phases/phase-2-readstat-wasm-compute-electron-migration]] - Phase 2 (`JME-201`..`JME-204`): Port Python `compute/` (61 functions) to TS and compile C `readstat/` to `readstat.wasm`.
- [[tasks/phases/phase-3-webr-engine-vfs-electron-migration]] - Phase 3 (`JME-301`..`JME-304`): Replace C++ `engine/` + native R with `WebR` Worker, R-to-JS Protobuf harness, tiered `.data` VFS images, and `svglite`/Canvas plots.
- [[tasks/phases/phase-4-tablet-ui-capacitor-shim-electron-migration]] - Phase 4 (`JME-401`..`JME-405`): Capacitor v9 Android shell (`COOP`/`COEP`), `window.electronAPI` SAF/PDF shim, tablet touch/S-Pen CSS/DOM refactor, and `.jmo` Wasm guard.
- [[tasks/phases/phase-5-wasm-tuning-packaging-qa-electron-migration]] - Phase 5 (`JME-501`..`JME-504`): Android WebView `wasm32` OOM supervisor, OPFS auto-save, `1,456`-assertion WebR test run, and Tab S10 Lite APK QA.

## Decisions
- [[decisions/index]] - Index of Architecture Decision Records (ADRs).
- [[decisions/adr-001-https-server-offload-kmp]] - ADR-001 (Track 1): HTTPS Linux server offload + KMP mobile client.
- [[decisions/adr-002-pure-kmp-rewrite-full-kotlin]] - ADR-002 (Track 2, `-full-kotlin`): 100% on-device pure Kotlin Multiplatform rewrite.
- [[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]] - ADR-003 (Track 3, `-electron-migration`): Keep Electron/Vue and migrate Python/C/C++/R to TypeScript + WebAssembly (`readstat.wasm` + `WebR`) + Capacitor Android.

## Concepts
- [[concepts/index]] - Index of codebase, runtime, and protocol concepts.
- [[concepts/current-repo-architecture]] - Verified subsystem inventory (`electron/`, `client/`, `server/`, `engine/`, `jmv/`, `readstat/`), line counts, and local `7860` changes.
- [[concepts/jamovi-server-protocol]] - Track 1 HTTP endpoints, binary `ComsMessage` WebSocket flow, `Scheduler(1, 3)` workers, and multi-tenancy gaps.
- [[concepts/kotlin-on-device-architecture-full-kotlin]] - Track 2 pure-Kotlin runtime consolidation and CRAN solver gap matrix.
- [[concepts/electron-js-wasm-architecture-electron-migration]] - Track 3 Electron desktop-only binary constraint, non-Electron -> TS/Wasm migration map, and mobile WebView Wasm constraints.

## Patterns
- [[patterns/index]] - Index of implementation and bridging patterns.
- [[patterns/kmp-yaml-codegen-and-proto]] - Track 1 Square Wire `jamovi.proto` and YAML-to-Compose form generation.
- [[patterns/kotlin-golden-tests-and-solvers-full-kotlin]] - Track 2 R `testthat` golden fixture extraction and `Multik`/`kstats` solver layering.
- [[patterns/electron-api-shim-and-webr-vfs-electron-migration]] - Track 3 `window.electronAPI` Capacitor polyfill, Worker `MessagePort` `ComsMessage`, and `webr::mount` VFS packaging.

## Operations Log
- [[log]] - Append-only history of wiki updates and task state changes.
