# ADR-003: Keep Electron/Vue Stack & Migrate Non-Electron Code to TypeScript + WebAssembly (Electron Migration Track)

**Summary**: Comparison Architecture Decision Record evaluating migrating jamovi's Python server, C `ReadStat`, C++ `jamovi-engine`, and R/CRAN packages into TypeScript and WebAssembly (`readstat.wasm` + `WebR`) inside the existing Electron/Vue codebase, wrapped with Capacitor WebView for Android.
**Sources**: `[[concepts/electron-js-wasm-architecture-electron-migration]]`, `electron/app/`, `client/`, Electron README (`#platform-support`), WebR `0.6.2-dev` docs, Capacitor `v9` docs (evaluated `2026-12-11`).
**Last updated**: 2026-12-11

---

## Status
**Alternative Track under Evaluation** (Mirrors `[[decisions/adr-001-https-server-offload-kmp]]` and `[[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]`; compared in `[[tasks/executive-assessment-plan-comparison]]`).

## Context
Jamovi already invests `67,220` code lines in its Vue/TypeScript web client (`client/`), `11,547` lines in its Node.js module compiler (`jamovi-compiler/`), and `1,831` lines in its Electron shell (`electron/app/`). If the goal is to **eliminate Python, C++, and native OS R installers across Desktop and Mobile**, **keep a single JavaScript/TypeScript + R codebase**, and **run offline without rewriting 31,369 lines of `jmv` R statistics into Kotlin**, migrating the non-Electron native layers into JS/TS + WebAssembly is the natural web-centric path.

## Decision (Under This Track)
1. **Unify Backend Logic in TypeScript**: Port `server/jamovi/server/` (`Session`, `Instance`, `DataSetController`, `ModTracker`, `.omv`/CSV/XLSX `formatio`, and `compute/`'s 61 spreadsheet functions) from Python to a TypeScript Web Worker communicating with `client/main/coms.ts` via `ComsMessage` (`protobufjs`).
2. **Compile C & R Layers to WebAssembly**: Compile `readstat/` C parsers to `readstat.wasm` via Emscripten, and replace C++ `engine/` + native R `4.6.0` with a `WebR` (`0.6.2-dev`) Web Worker mounting a prepackaged `.data` virtual filesystem containing `jmv`, `jmvcore`, `plots`, and `r-wasm` CRAN binaries.
3. **Dual Shell Packaging (Electron Desktop + Capacitor Android)**: Run the unified JS + Wasm bundle inside Electron on Windows/macOS/Linux (removing `child_process.spawn` of Python/R), and package it as an Android `targetSdk 35+` sideloaded APK via Capacitor v9 (`@capacitor/android`) with a `window.electronAPI` bridge shim and tablet touch/S-Pen CSS adaptations.

## Consequences
- **Positive**: Reuses `client/` (`67,220` LOC), `jamovi-compiler/`, `jmv/R/` (`31,369` LOC), and `plots/R/` (`6,957` LOC); works offline on both Desktop Electron and Android tablet (`0` runtime server required when Wasm VFS is bundled); preserves custom `.src.js` UI execution; ~5.5 to 6 months estimated delivery (`Inference`, roughly half the time of a full pure-Kotlin math rewrite).
- **Negative / Risks**: Electron itself does **not** run on Android (requires maintaining Capacitor + Android System WebView on mobile); large APK / local Wasm VFS asset footprint (`~200 to 400 MB` compressed); WebAssembly executes `1.5x to 4x` slower than native code and faces strict Chromium WebView Wasm memory caps on heavy `BayesFactor`/`lavaan` models; porting `21,748` lines of Python `server/` and retrofitting desktop DOM (`client/`) for S Pen/touch carries UI sluggishness risks compared to native Compose.

## Related pages
- [[decisions/adr-001-https-server-offload-kmp]]
- [[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]
- [[concepts/electron-js-wasm-architecture-electron-migration]]
- [[tasks/executive-summary-electron-migration]]
- [[tasks/executive-assessment-plan-comparison]]
