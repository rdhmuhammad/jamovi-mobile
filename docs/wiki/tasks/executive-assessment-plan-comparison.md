# Executive Assessment: Three Broad Architecture Plans Compared

**Summary**: Side-by-side executive decision matrix comparing all three mirrored Jamovi Mobile plans (`HTTPS Server + KMP`, `Full Kotlin Rewrite`, and `Electron + Non-Electron Migration to JS/Wasm`) across delivery timeline, statistical parity, offline capability, tablet UX, and 1-user server sizing.
**Sources**: `[[tasks/executive-summary]]`, `[[tasks/executive-summary-full-kotlin]]`, `[[tasks/executive-summary-electron-migration]]`, `[[decisions/adr-001-https-server-offload-kmp]]`, `[[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]`, `[[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]` (`2026-12-11`).
**Last updated**: 2026-12-11

---

## 1. Three Mirrored Plans at a Glance

| Dimension | Track 1: HTTPS Server + KMP Client (Unsuffixed Baseline) | Track 2: Full Kotlin Rewrite (`-full-kotlin`) | Track 3: Electron + Migrate Non-Electron to JS/Wasm (`-electron-migration`) |
| :--- | :--- | :--- | :--- |
| **Core Idea** | Reuse Linux `jamovi/jamovi` (`Python` + `C++` + `R 4.6.0` + `215 CRAN` + `ReadStat`) over HTTPS/WSS; build native KMP Compose client | Rewrite 100% of UI, columnar store, `.omv`/`.sav` parsers, 61 formula functions, plots, and stats solvers in pure Kotlin Multiplatform | Keep `client/` (Vue/TS) + `electron/app/` (Desktop); port Python `server/` to TS Worker, compile C `readstat/` to Wasm, run R via `WebR` VFS, wrap Android in Capacitor v9 |
| **Backlog & Tasks** | `[[tasks/backlog]]` (`JM-101` .. `JM-504`, `22` tasks) | `[[tasks/backlog-full-kotlin]]` (`JMK-101` .. `JMK-504`, `22` tasks) | `[[tasks/backlog-electron-migration]]` (`JME-101` .. `JME-504`, `22` tasks) |
| **Executive View** | `[[tasks/executive-summary]]` | `[[tasks/executive-summary-full-kotlin]]` | `[[tasks/executive-summary-electron-migration]]` |
| **Estimated Schedule (2 Engineers + AI, Inference)** | **~14 weeks (~3.2 months)** (`2026-12-14` -> `2027-03-22`) | **~56 weeks (~13 months)** full parity (`2026-12-14` -> `2028-01-10`); **~22 weeks (~5 months)** for Core 14-test MVP | **~24 weeks (~5.5 to 6 months)** (`2026-12-14` -> `2027-06-01`) |
| **Statistical Parity at Launch** | **100%** (`28 jmv + 6 plots + 215 CRAN`, exact native R `4.6.0`) | **Partial on MVP (14 tests)** or **High-risk 13-month port** for `lavaan`, `BayesFactor`, `afex` | **~95% to 100% of built-in `jmv`/`plots`** via `WebR` (`0.6.2-dev`); excludes `OpenMx` & native-binary `.jmo` |
| **Works Offline on Galaxy Tab S10 Lite** | Read/view cached `.omv` only; **analyses need internet** | **100% offline** (airplane-mode capable) | **100% offline** once `.wasm`/`.data` VFS (`~200 to 350 MB`) is bundled or cached |
| **Tablet Touch & S-Pen Ergonomics** | **Native 60/120 Hz Compose** spreadsheet & forms | **Native 60/120 Hz Compose** spreadsheet & forms | **Retrofitted Desktop DOM** inside Android System WebView (higher scroll/iframe memory overhead) |
| **Desktop Impact** | Leaves desktop Electron + Python + R unchanged | Can compile a brand-new KMP Desktop JVM app later | **Simplifies Desktop Electron too** (drops Python/C++/native R installers on Windows/macOS/Linux) |
| **Installed Android Footprint (Inference)** | **~20 to 40 MB** APK | **~25 to 55 MB** APK | **~220 to 420 MB** APK + WebR VFS assets (`~0.6 to 1.6 GB` WebView Wasm RAM) |

---

## 2. Capability Matrix (`✓` = Meets Directly, `—` = Missing or Requires Major Workaround)

| Decision Criterion | HTTPS Server + KMP | Full Kotlin Rewrite (`-full-kotlin`) | Electron + JS/Wasm Migration (`-electron-migration`) |
| :--- | :---: | :---: | :---: |
| 100% R 4.6.0 & 215-CRAN numerical parity in <4 months | ✓ | — | — |
| Runs statistical analyses 100% offline in airplane mode | — | ✓ | ✓ |
| Zero recurring server hosting cost (`0 vCPU / 0 GB RAM` server) | — | ✓ | ✓ |
| Native Compose Multiplatform touch & S-Pen spreadsheet UX | ✓ | ✓ | — |
| Compact Android APK (<60 MB) with low tablet RAM (<450 MB) | ✓ | ✓ | — |
| Native SPSS `.sav` / Stata `.dta` via existing C `ReadStat` codebase | ✓ | — | ✓ |
| Runs custom `.src.js` third-party `.jmo` UI scripts without fallback | — | — | ✓ |
| Eliminates Python & native R installers from Desktop Electron too | — | — | ✓ |

---

## 3. 1-User Minimum Server Requirement Comparison

| Resource (Expecting Only 1 User) | Track 1: HTTPS Server + KMP (`[[tasks/executive-summary]]`) | Track 2: Full Kotlin Rewrite (`[[tasks/executive-summary-full-kotlin]]`) | Track 3: Electron + JS/Wasm Migration (`[[tasks/executive-summary-electron-migration]]`) |
| :--- | :--- | :--- | :--- |
| **Runtime Server CPU** | **1 vCPU** tuned min / **2 vCPUs** smooth | **0 vCPU** (100% on tablet Exynos 1380) | **0 vCPU** on-device Capacitor APK (or **1 shared vCPU** static host; **1–2 vCPUs** only if running remote Node WebR) |
| **Runtime Server RAM** | **2 GB RAM** (+ 1–2 GB swap, requires `Scheduler(1, 1)` patch) / **4 GB RAM** unpatched | **0 GB RAM** (`~150 to 450 MB` tablet app heap) | **0 GB RAM** on-device (`~600 MB to 1.6 GB` tablet WebView + `wasm32` heap; **512 MB** if static host; **2–4 GB** if remote Node WebR) |
| **Runtime Server Storage** | **10 GB SSD** tight floor / **20 GB SSD** recommended | **0 GB SSD** (`~25 to 55 MB` tablet APK) | **0 GB SSD** on-device (`~220 to 420 MB` tablet APK + VFS; **5 GB SSD** if static host; **8–15 GB SSD** if remote Node WebR) |

---

## 4. Which Plan Fits Which Goal?

1. **Choose Track 1 (`HTTPS Server + KMP`, unsuffixed)** if your primary goal is **fastest time-to-market (~3 to 4 months)**, **100% exact CRAN statistical parity (`lavaan`, `BayesFactor`, `afex`, `.sav`)**, **native tablet S-Pen UX**, and you accept running a small `2 to 4 GB RAM` Linux VPS and requiring Wi-Fi/LTE for running analyses.
2. **Choose Track 3 (`Electron + Migrate Non-Electron to JS/Wasm`, `-electron-migration`)** if your primary goal is **offline statistical parity in ~5.5 to 6 months with zero monthly server cost** AND **unifying Desktop Electron + Android into a single JS/TS + WebR codebase** (accepting a Capacitor WebView wrapper on Android, a ~250–400 MB Wasm bundle, slower `wasm32` execution, and WebView memory ceilings on huge datasets).
3. **Choose Track 2 (`Full Kotlin Rewrite`, `-full-kotlin`)** only if your primary goal is a **long-term (~13-month) commercial-grade, ultra-fast, compact (<55 MB), 100% offline native mobile/multiplatform product** where you control every line of Kotlin code (or if a **5-month Core 14-test educational MVP** without `lavaan`/`BayesFactor` already satisfies your users).

## Related pages
- [[tasks/executive-summary]]
- [[tasks/executive-summary-full-kotlin]]
- [[tasks/executive-summary-electron-migration]]
- [[decisions/adr-001-https-server-offload-kmp]]
- [[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]
- [[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]
