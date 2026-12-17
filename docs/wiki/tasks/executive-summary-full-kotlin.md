# Executive Summary View: Task Management (Full Kotlin Rewrite)

**Summary**: Program-level view of the 100% pure-Kotlin Multiplatform (`-full-kotlin`) roadmap, ongoing backlog status, numerical parity gates, and 1-user server / on-device resource requirements.
**Sources**: `[[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]`, `[[concepts/kotlin-on-device-architecture-full-kotlin]]`, `[[tasks/backlog-full-kotlin]]` (`2026-12-11`).
**Last updated**: 2026-12-11

---

## 1. Program Status Snapshot

- **Architecture**: 100% On-Device Pure Kotlin Multiplatform Rewrite (`Compose Multiplatform` + `Multik` + `kstats` + `Lets-Plot` + custom Kotlin `.omv`/`.sav` parsers and CRAN solver ports; `[[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]`).
- **Overall Progress**: `0 / 22` tasks Done (`0%`) across Phases 1 to 5 (`JMK-101` through `JMK-504`).
- **Estimated Delivery Window**:
  - **Full 28-Analysis Parity**: ~56 weeks / ~13 months (`2026-12-14` to `2028-01-10`), Inference assuming 2 full-time engineers with AI coding assistance and strict R golden-test verification.
  - **Core 14-Test MVP Option**: ~22 weeks / ~5 months (`2026-12-14` to `2027-05-17`), Inference if Tier 2 advanced CRAN solvers (`JMK-403` to `JMK-405`: `afex`/`emmeans`, `lavaan`, `BayesFactor`) and native `.sav` writing are deferred to v2.

| Phase | Target Window (Inference) | Tasks (Done / Total) | Status | Critical Gate / Blocker |
| :--- | :--- | :---: | :--- | :--- |
| Phase 1: KMP Foundation, Golden Suite & File I/O | `2026-12-14` -> `2027-02-15` | `0 / 5` | `Ready` | Pure-Kotlin binary SPSS `.sav`/`.dta` parser fidelity (`JMK-105`) |
| Phase 2: Formula Engine (61 Funcs) & YAML Codegen | `2027-01-25` -> `2027-03-15` | `0 / 4` | `Pending` | Depends on `JMK-101`, `JMK-103` |
| Phase 3: Compose Data Grid, Var Editor & Lets-Plot | `2027-02-15` -> `2027-04-26` | `0 / 4` | `Pending` | Depends on `JMK-103`, `JMK-203` |
| Phase 4: Pure-Kotlin Statistical Solvers (Tier 1 & 2) | `2027-03-01` -> `2027-11-01` | `0 / 5` | `Pending` | Decide Core 14 MVP cutoff vs porting `lavaan` & `BayesFactor` (`JMK-404`, `JMK-405`) |
| Phase 5: 1,456-Test Parity, Optimization & Tab S10 QA | `2027-11-01` -> `2028-01-10` | `0 / 4` | `Pending` | Must pass 1,456 golden `testthat` assertions (`JMK-501`) and Tab S10 Lite thermal/RAM soak (`JMK-502`) |

## 2. Ongoing Backlog Watchlist (Next Actions)
- **Start immediately (`Up Next` if Track 2 is selected)**: `JMK-101` (KMP project scaffold + `jamovi.proto` Wire models) and `JMK-102` (R `testthat` golden fixture exporter).
- **Decisions needed before Phase 1 / Phase 4**:
  1. Decide whether **Core 14-Test MVP** (~5 months) is acceptable for v1, or if full 28-module CRAN parity (`lavaan`, `BayesFactor`, `afex`) is mandatory before first release.
  2. Decide whether pure-Kotlin SPSS `.sav` read-only support suffices for v1 (deferring `.sav`/`.dta` export).

---

## 3. Infrastructure Note: Minimum Server Requirement (1 User Only)

Because the **Full Kotlin Rewrite** executes 100% of spreadsheet storage, formulas, file parsing, plotting, and statistical computation locally inside the Android APK on the Samsung Galaxy Tab S10 Lite, **no runtime statistical server is required**.

| Resource | Runtime Statistical Server (1 User) | Optional Self-Hosted Backup / APK Update Server (1 User) | On-Device Tablet Footprint (Galaxy Tab S10 Lite) | Basis & Verification Status |
| :--- | :--- | :--- | :--- | :--- |
| **CPU** | **0 vCPU** (none required) | **1 shared vCPU** (static HTTPS / WebDAV only, optional) | Exynos 1380 `arm64-v8a` (`4x Cortex-A78 + 4x A55`) | **Verified**: `Multik` (`0.3.1`), `kstats` (`0.5.0`), and `Compose Multiplatform` compile natively to Android JVM/ART with zero external server calls. **Inference**: Iterative CFA/Bayesian MCMC runs (`JMK-404`/`JMK-405`) will load 1 to 4 tablet cores for several seconds on datasets >5,000 rows. |
| **RAM** | **0 GB RAM** (none required) | **256 to 512 MB RAM** (if self-hosting Nginx/Caddy file sync; `$0` on GitHub Releases) | **~150 to 450 MB app heap** (fits easily inside `6 GB` or `8 GB` tablet RAM) | **Inference**: Columnar primitive arrays (`DoubleArray`/`IntArray`) for 10,000 x 100 cells occupy ~8 MB raw memory plus Compose UI and `Multik` scratch matrices; benchmarked in `JMK-502`. |
| **Storage** | **0 GB SSD** (none required) | **2 to 5 GB SSD** (OS + static APK + `.omv` backups, optional) | **~25 to 55 MB installed APK** + user `.omv` files on `128/256 GB` tablet storage | **Inference**: Eliminating R (`4.6.0`), `215` CRAN packages, Python, and Chromium keeps the sideloaded `targetSdk 35+` APK compact. |

### Single-User Cost & Operations Takeaway
1. **Zero monthly server bill (`$0/mo`)**: Ideal if you have 1 user (or many offline classroom tablets) and want zero VPS maintenance, zero TLS/Docker administration, and permanent offline availability.
2. **Trade-off moves from server ops to math engineering**: You save `1–2 vCPUs / 2–4 GB RAM / 10–20 GB SSD` of Linux server hosting compared to `[[tasks/executive-summary]]`, at the cost of ~8 to 9 extra months of specialized statistical solver engineering to match desktop jamovi's `215` CRAN packages.

---

## Related pages
- [[tasks/backlog-full-kotlin]]
- [[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]
- [[concepts/kotlin-on-device-architecture-full-kotlin]]
- [[tasks/executive-assessment-plan-comparison]]
