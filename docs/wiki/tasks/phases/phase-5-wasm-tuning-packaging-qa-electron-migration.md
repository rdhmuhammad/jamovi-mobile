# Phase 5 Backlog: Mobile Wasm Hardening, `1,456`-Test Parity & Tab S10 Lite QA (Electron Migration)

**Summary**: Prevent Android WebView WebAssembly OOM crashes on heavy models, validate all `1,456` `jmv` test assertions inside WebR, and complete sideload APK + Desktop Electron QA (`2027-04-19` to `2027-06-01`).
**Sources**: `jmv/tests/testthat/`, WebR `0.6.2-dev` docs, Capacitor `v9` Android docs (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JME-501`: Android System WebView Wasm Heap Guard, Worker Restart & Large-Model Soak Test
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Systems / Wasm` | **Dependencies**: `JME-303`, `JME-401`
- **Scope**: Benchmark WebAssembly linear memory growth (`wasm32`) inside Android System WebView on Galaxy Tab S10 Lite (`6 GB` RAM profile) across repeated `lavaan::cfa`, `BayesFactor`, and `anovaRM` runs; add proactive `gc()` triggers, row/column safety thresholds, and automatic WebR Worker respawn if an oversized model hits WebView Wasm OOM without losing `ts-server` spreadsheet state.
- **Likely files**: `ts-server/src/webr-engine/supervisor.ts`, `[[tasks/executive-summary-electron-migration]]`.
- **Acceptance Criteria**:
  1. Peak WebView + Wasm RSS, execution latency multipliers vs desktop R, and safe dataset ceilings are measured and recorded in `[[tasks/executive-summary-electron-migration]]`.
  2. Intentionally triggering a Wasm worker OOM recovers the WebR worker cleanly while keeping the user's open dataset and prior results intact.

### `JME-502`: Cold-Start VFS Boot Optimization & IndexedDB/OPFS `.omv` Auto-Save Recovery
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Web / Mobile` | **Dependencies**: `JME-303`, `JME-402`
- **Scope**: Streamline WebR + VFS asset mounting and add debounced IndexedDB / OPFS `.omv` crash-recovery snapshots so Android background WebView reclamation never loses unsaved edits.
- **Likely files**: `ts-server/src/storage/`, `android/app/`.
- **Acceptance Criteria**:
  1. Force-stopping or background-killing the Android WebView restores the unsaved `.omv` session automatically on next launch.

### `JME-503`: Run `1,456` `jmv/tests/testthat` Assertions Inside WebR & Verify Desktop Parity
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `QA (@Yuihirawasa) / Stats` | **Dependencies**: `JME-204`, `JME-304`, `JME-501`
- **Scope**: Execute all `28` `jmv/tests/testthat/test*.R` files (`1,456` `expect_*` assertions) and `plots` visual checks directly inside the packaged `WebR` runtime and compare against native R `4.6.0` desktop jamovi `28.21.0.0`.
- **Likely files**: `jmv/tests/testthat/`, QA parity report.
- **Acceptance Criteria**:
  1. 100% pass rate across all supported `jmv` tests inside `WebR` (`wasm32` floating-point differences documented within `testthat` tolerances).

### `JME-504`: Sideload Capacitor APK Packaging & Galaxy Tab S10 Lite S Pen/Touch QA Pass
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `QA (@Yuihirawasa) / Mobile` | **Dependencies**: `JME-404`, `JME-502`
- **Scope**: Build signed sideloadable Capacitor Android APK (`targetSdk 35+`) plus unified zero-Python Desktop Electron build, verify offline airplane-mode operation on Galaxy Tab S10 Lite (`1320x2112`), and complete full touch, S Pen, rotation, SAF `.sav`/`.omv`, and PDF export QA.
- **Likely files**: `android/app/build.gradle`, `electron/package.json`, QA sign-off report.
- **Acceptance Criteria**:
  1. Both the sideloaded Android APK and the pure-JS/Wasm Desktop Electron build pass QA with zero P0/P1 defects in full airplane mode.

## Related pages
- [[tasks/backlog-electron-migration]]
- [[tasks/executive-summary-electron-migration]]
