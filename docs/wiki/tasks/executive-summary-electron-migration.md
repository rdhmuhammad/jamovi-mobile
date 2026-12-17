# Executive Summary View: Task Management (Electron & JS/Wasm Migration)

**Summary**: Program-level view of the Electron/Vue retention + Python/C/C++/R-to-TypeScript/WebAssembly migration (`-electron-migration`) roadmap, ongoing backlog status, risks, and 1-user server / APK sizing.
**Sources**: `[[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]`, `[[concepts/electron-js-wasm-architecture-electron-migration]]`, `[[tasks/backlog-electron-migration]]`, Electron README, WebR `0.6.2-dev` docs, Capacitor `v9` docs (`2026-12-11`).
**Last updated**: 2026-12-11

---

## 1. Program Status Snapshot

- **Architecture**: Keep `client/` (Vue/TS) + `electron/app/` (Desktop) + `jamovi-compiler/`, migrate Python `server/` (`21,748` LOC) to TypeScript Worker, compile C `readstat/` (`837,593` LOC) to `readstat.wasm`, replace C++ `engine/` + native R with `WebR` (`0.6.2-dev`) VFS images, and wrap with Capacitor v9 Android System WebView + `window.electronAPI` shim on Galaxy Tab S10 Lite (`[[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]`).
- **Overall Progress**: `0 / 22` tasks Done (`0%`) across Phases 1 to 5 (`JME-101` through `JME-504`).
- **Estimated Delivery Window**: ~24 weeks / ~5.5 to 6 months (`2026-12-14` to `2027-06-01`), Inference assuming 2 full-time engineers with AI coding assistance.

| Phase | Target Window (Inference) | Tasks (Done / Total) | Status | Critical Gate / Blocker |
| :--- | :--- | :---: | :--- | :--- |
| Phase 1: Migrate Python `server/` Core & `.omv` to TS | `2026-12-14` -> `2027-01-25` | `0 / 5` | `Ready` | Faithful TS port of `DataSetController`, `ModTracker` & `omv.py` (`JME-103`, `JME-104`) |
| Phase 2: Migrate 61 Compute Funcs & `readstat.wasm` | `2027-01-11` -> `2027-02-22` | `0 / 4` | `Pending` | Emscripten compilation of C `readstat/` + `zlib`/`iconv` (`JME-203`) |
| Phase 3: Migrate C++ `engine/` & R to `WebR` VFS | `2027-02-01` -> `2027-04-05` | `0 / 4` | `Pending` | Verify all `jmv`/`plots` CRAN Wasm deps & replace C++ `RProtoBuf` (`JME-301`, `JME-302`) |
| Phase 4: Tablet Touch/S-Pen UI & Capacitor Android Shim | `2027-03-08` -> `2027-05-03` | `0 / 5` | `Pending` | Electron lacks Android binaries; requires Capacitor v9 + 3-iframe refactor (`JME-401`, `JME-404`) |
| Phase 5: Wasm Memory Tuning, Parity & Tab S10 Lite QA | `2027-04-19` -> `2027-06-01` | `0 / 4` | `Pending` | Android WebView `wasm32` OOM ceiling under `lavaan`/`BayesFactor` (`JME-501`) |

## 2. Ongoing Backlog Watchlist (Next Actions)
- **Start immediately (`Up Next` if Track 3 is selected)**: `JME-101` (In-Worker `ComsMessage` transport & TS server scaffold) and `JME-301` (Audit & build `WebR` CRAN Wasm package tree for `jmv` + `plots`, to surface any missing Wasm C/Fortran packages early).
- **Decisions needed before Phase 3 / Phase 4**:
  1. Decide whether to **bundle the ~200 to 350 MB Wasm CRAN `.data` VFS inside the APK** (100% offline from first install) or **download/lazy-mount advanced Wasm packages (`lavaan`, `BayesFactor`) on first run**.
  2. Confirm whether `client/`'s 3-origin iframe separation (`main`, `analysisui`, `resultsview`) should be collapsed into a single origin for simpler Capacitor `COOP`/`COEP` `SharedArrayBuffer` setup (only needed if untrusted third-party `.jmo` JS sandboxing is dropped).

---

## 3. Infrastructure Note: Minimum Server Requirement (1 User Only)

Once Python, C `ReadStat`, C++ `jamovi-engine`, and R are migrated to **TypeScript + WebAssembly (`readstat.wasm` + `WebR`)**, you can run for **1 user** in either **On-Device Offline Mode (Mode A, recommended)** or **1-User Self-Hosted Web/Node Mode (Mode B)**:

| Resource | Mode A: Bundled On-Device APK / Desktop Electron (1 User) | Mode B1: 1-User Static HTTPS Asset Host (WebR Runs on Tablet) | Mode B2: 1-User Remote Node.js + Node WebR Server | Basis & Verification Status |
| :--- | :--- | :--- | :--- | :--- |
| **CPU** | **0 vCPU** (runs on Galaxy Tab S10 Lite Exynos 1380) | **1 shared vCPU** (static Nginx/Caddy file host only; `$0` on Cloudflare/GitHub Pages) | **1 vCPU** min / **2 vCPUs** smooth (`x86_64` or `arm64`) | **Verified**: WebR (`0.6.2-dev`) runs in both Chromium Web Workers and Node.js (`>=22.12`). **Inference**: Single-threaded Wasm R runs `1.5x to 4x` slower than native Linux R (`[[tasks/executive-summary]]`). |
| **RAM** | **0 GB Server RAM** (uses **~600 MB to 1.6 GB** Android WebView + Wasm heap on tablet) | **512 MB Server RAM** (serves static `.js`/`.wasm`/`.data` files with `COOP`/`COEP` headers) | **2 GB RAM** (+ 1 GB swap) min / **4 GB RAM** smooth | **Verified**: WebR docs warn mobile browsers enforce strict Wasm RAM limits regardless of device RAM. **Inference**: Chromium renderer + `wasm32` R heap + VFS cache consume `0.6 to 1.6 GB` on device (or in Node V8 under Mode B2). |
| **Storage** | **0 GB Server SSD** (APK / local app data uses **~220 to 420 MB** on tablet) | **5 GB SSD** (OS + ~350 MB static Wasm VFS assets + optional WebDAV `.omv` sync) | **8 to 10 GB SSD** min / **15 GB SSD** smooth | **Inference**: Emscripten `.wasm` + `jmv`/`plots`/CRAN `.data` VFS images are smaller than full Ubuntu + TinyTeX Docker layers (`~2.5 to 3.0 GB`), saving ~5 GB vs native Linux Docker (`[[tasks/executive-summary]]`). |

### Single-User Engineering Takeaway
1. **If deployed on-device (Mode A)**: Like Full Kotlin, **1-user runtime server requirement is `0 vCPU, 0 GB RAM, 0 GB SSD` (`$0/mo`)**, while avoiding rewriting 31,369 lines of R statistical math.
2. **Watch the Mobile WebView Wasm Ceiling**: Unlike native Kotlin (low heap) or a 4 GB Linux server (native 64-bit R), Android System WebView runs `WebR` inside a `32-bit` WebAssembly sandbox (`wasm32`) that can OOM-crash the renderer tab on large `.sav` files or heavy `BayesFactor`/`lavaan` models unless chunked and capped in `JME-501`.

---

## Related pages
- [[tasks/backlog-electron-migration]]
- [[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]
- [[concepts/electron-js-wasm-architecture-electron-migration]]
- [[tasks/executive-assessment-plan-comparison]]
