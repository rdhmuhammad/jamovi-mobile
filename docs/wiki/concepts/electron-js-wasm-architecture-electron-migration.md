# Electron & JS/WebAssembly Migration Architecture (Electron Migration Track)

**Summary**: Architectural blueprint for keeping jamovi's existing Electron/Vue TypeScript stack (`electron/` + `client/` + `jamovi-compiler/`) while migrating all non-Electron source code (Python `server/`, C `readstat/`, C++ `engine/`, and R/CRAN) into TypeScript and WebAssembly (`readstat.wasm` + `WebR`).
**Sources**: `electron/app/main.js` (`740` LOC), `electron/app/preload.js` (`214` LOC), `client/package.json`, `client/main/host.ts`, `server/`, `readstat/`, `engine/`, Electron GitHub README (`#platform-support`), WebR `0.6.2-dev` docs, Capacitor `v9` Android docs (inspected `2026-12-11`).
**Last updated**: 2026-12-11

---

## 1. Critical Platform Constraint: Electron Has No Native Android Binary

- **Verified Platform Fact**: Official Electron (`github.com/electron/electron#platform-support`) builds binaries strictly for **macOS, Windows, and Linux** (`x64` and `arm64`). Electron does **not** compile to Android or produce an `.apk`.
- **How an Electron-First Migration Reaches Galaxy Tab S10 Lite**:
  1. Currently, `electron/app/main.js` (line `624`) runs `child_process.spawn(config.serverExe, ...)` to launch a native Python + C++ + R `4.6.0` stack on desktop OSes.
  2. By migrating all non-Electron native backend code into **TypeScript + WebAssembly (`readstat.wasm` + `WebR`)**, the entire application becomes a pure **Chromium JS + Wasm runtime** with zero OS-specific Python/C++/R executables.
  3. On **Desktop**, that unified JS + Wasm bundle continues running directly inside **Electron** (`electron/app/`).
  4. On **Samsung Galaxy Tab S10 Lite (Android 15+, `targetSdk 35+`)**, the **exact same JS + Wasm bundle** is wrapped inside **Capacitor v9 (`@capacitor/android`, Android System WebView)** with a ~300-line `window.electronAPI` compatibility shim replacing `electron/app/preload.js` (`214` lines).

## 2. Subsystem Migration Map (Non-Electron -> Electron / JS / Wasm)

| Subsystem in Repo | Verified Current Stack | Action in Electron Migration Track | Technical Fit & Caveats |
| :--- | :--- | :--- | :--- |
| Electron Shell | `electron/app/` (`7` files, `1,831` lines; `@electron/asar` `^4.2.0`) | **Keep on Desktop; shim `window.electronAPI` via Capacitor v9 on Android** | Only `7` files in `client/main/` (`host.ts`, `main.ts`, `instance.ts`, `backstage.ts`, `fsentrybrowserview.ts`, `pagesideload.ts`, `resultspanel.ts`) check `host.isElectron` |
| Web Client & Compiler | `client/` (`307` files, `67,220` code lines; Vue `3.5`, Vite `8.3`, `protobufjs` `5.0.3`, `jszip` `3.10.2`) + `jamovi-compiler/` (`11,547` lines Node.js) | **Reuse directly + refactor CSS/DOM for tablet touch & S Pen** | Preserves 100% of existing UI views, `ResultsView` rendering, Quill notes, KaTeX math, and third-party `.jmo` custom `.src.js` forms; desktop mouse/3-iframe layout needs touch tuning |
| Python Server Core & `.omv` I/O | `server/jamovi/server/` (`16,797` LOC) + `core/` (`1,563` LOC) + `common/` (`3,388` LOC), incl. `formatio/` (`2,134` LOC) | **Migrate Python -> TypeScript Web Worker / Electron UtilityProcess** | `protobufjs` and `JSZip` already exist in `client/package.json`; replaces localhost TCP/WebSocket hops with zero-copy `MessageChannel` / Worker `postMessage` frames |
| Python Compute Engine | `server/jamovi/server/compute/` (`1,763` LOC, `11` files, `61` spreadsheet functions) | **Migrate Python AST & 61 functions -> TypeScript** | Straightforward 1:1 port; only 3 functions (`quantile`, `boxcox`, `rankdata`) depend on `numpy`/`scipy` and can be written in TS or delegated to WebR |
| C `ReadStat` Parsers | `readstat/` (`837,593` LOC C `ReadStat`/`librdata`) | **Compile existing C source -> `readstat.wasm` via Emscripten** | Avoids hand-porting 837K lines of C binary SPSS `.sav` / Stata `.dta` / SAS parsers |
| C++ `jamovi-engine` + R 4.6.0 + CRAN | `engine/` (`1,688` LOC C++ `nanomsg`/Boost `mmap`/`RInside`) + `jmv/` (`31,369` LOC R) + `plots/` (`6,957` LOC R) + `215` CRAN pkgs | **Migrate to `WebR` (`0.6.2-dev` Wasm R) + JS/R Protobuf bridge + mounted `.data` VFS** | Reuses `jmv`, `jmvcore`, `plots`, and `repo.r-wasm.org` CRAN Wasm binaries without rewriting R math, subject to mobile WebView Wasm RAM limits and 1.5x to 4x Wasm slowdown |

## 3. Mobile WebAssembly Constraints (Verified in WebR Docs)

- **Mobile browser/WebView RAM caps**: WebR documentation explicitly warns that mobile browsers/WebViews impose strict WebAssembly linear memory limits (`wasm32` ceiling, often `1 to 2 GB` before renderer tab kill) regardless of the Galaxy Tab S10 Lite's `6/8 GB` physical RAM.
- **Cross-Origin Isolation (`COOP` / `COEP`)**: WebR worker communication using `SharedArrayBuffer` requires serving local app assets through an HTTPS-like custom scheme / `WebViewAssetLoader` injecting `Cross-Origin-Opener-Policy: same-origin` and `Cross-Origin-Embedder-Policy: require-corp` (or falling back to `postMessage` channel mode).
- **Wasm CRAN gaps**: Core `jmv` dependencies (`lavaan`, `BayesFactor`, `afex`, `emmeans`, `psych`, `ggplot2`) have `r-wasm` builds, whereas `OpenMx` and native desktop-compiled third-party `.jmo` C/Fortran binaries are unsupported unless recompiled with Emscripten + custom LLVM `flang`.

## Related pages
- [[concepts/current-repo-architecture]]
- [[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]
- [[patterns/electron-api-shim-and-webr-vfs-electron-migration]]
- [[tasks/executive-summary-electron-migration]]
