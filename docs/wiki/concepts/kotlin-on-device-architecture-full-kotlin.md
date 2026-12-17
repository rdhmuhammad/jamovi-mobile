# Full Kotlin On-Device Architecture (Full Kotlin Track)

**Summary**: Architectural blueprint for replacing all four desktop jamovi runtimes (Vue/Electron, Python, C++ `jamovi-engine`, and R/CRAN + C `ReadStat`) with a 100% pure Kotlin Multiplatform (`commonMain` + `androidMain`) on-device runtime.
**Sources**: `server/jamovi/server/`, `server/jamovi/server/formatio/`, `server/jamovi/server/compute/`, `engine/`, `jmv/`, `plots/`, `readstat/`, `Kotlin/multik` (`0.3.1`), `Oremif/kstats` (`0.5.0`), `Lets-Plot Compose` (`3.2.2`) (inspected `2026-12-11`).
**Last updated**: 2026-12-11

---

## 1. Runtime Consolidation into Pure Kotlin

In upstream desktop jamovi (`[[concepts/current-repo-architecture]]`), a single user action crosses four runtimes: Electron/Vue TypeScript (`client/`, `67,220` code lines), Python `aiohttp` (`server/`, `21,748` lines across `server/`, `core/`, and `common/`), C++ `jamovi-engine` (`engine/`, `1,688` lines), and R `4.6.0` (`jmv/R/` `31,369` lines, `plots/R/` `6,957` lines, `jmvcore/` `9,214` lines, `215` CRAN packages, plus `837,593` lines of C `readstat/`).

Under the **Full Kotlin Rewrite** (`-full-kotlin`), every subsystem executes inside a single Android / JVM / KMP process with zero child processes, zero sockets, and zero server dependency:

| Desktop Subsystem | Verified Repo Scope | Full-Kotlin Replacement | Ecosystem Coverage & Gap Status |
| :--- | :--- | :--- | :--- |
| Web Client & Electron Shell | `client/` (`67,220` LOC) + `electron/app/` (`1,831` LOC) | Compose Multiplatform tablet shell, virtualized 2D grid, S Pen handlers | **Covered**: Compose Multiplatform (`v2.5.0`) |
| Wire & `.omv` Archive Format | `jamovi.proto` (`725` LOC), `formatio/omv.py` (`511` LOC) | Square `Wire` Protobuf + Kotlin `java.util.zip` / Okio `.omv` ZIP archive reader/writer | **Covered**: Reuses `jamovi.proto` schema for `.omv` file compatibility |
| Foreign Statistical Parsers | `formatio/` (`2,134` LOC, 13 files) + `readstat/` (`837,593` LOC C) | Pure-Kotlin CSV/XLSX/ODS readers + custom binary parsers for SPSS `.sav`/`.zsav` and Stata `.dta` | **Major Gap**: No production pure-KMP `.sav` or `.dta` library exists; requires greenfield binary spec implementation |
| Formula & Compute Engine | `server/jamovi/server/compute/` (`1,763` LOC, 11 files, 61 functions) | Pure-Kotlin AST parser, dependency DAG, recode/filter engine, and 61 functions (`BOXCOX`, `QUANTILE`, `RANK`, etc.) | **Moderate Effort**: Clean self-contained specification in `compute/functions.py` (`398` LOC) and `nodes.py` (`714` LOC) |
| Core 14 Statistical Tests & Plots | Subset of `jmv/R/` + `plots/R/` | `Kotlin/multik` (`0.3.1`, pure-Kotlin NDArray/LinAlg), `Oremif/kstats` (`0.5.0`), and `Lets-Plot Compose` (`3.2.2`) | **Partial Coverage**: Basic descriptives, t-tests, correlations, contingency tables, and OLS regression have building blocks |
| Advanced CRAN Solvers | Remaining `jmv/R/` + `215` CRAN C/C++/Fortran packages | Custom Kotlin numerical solvers for `afex`/`emmeans`, `psych::fa`, `MASS::polr`, `nnet::multinom`, `lavaan` (CFA/SEM), and `BayesFactor` | **Critical Risk**: Zero pure-Kotlin equivalents exist; requires months of numerical optimization and validation against `1,456` `testthat` assertions |

## 2. Android Platform Fit (Galaxy Tab S10 Lite)

- **Clean Android 15+ compliance**: Targets `targetSdk 35+` as a standard ARM64 Android APK without violating Android 10+ W^X (`execve` block in writable storage) or triggering Android 12+ phantom process limits (`32` child processes).
- **100% offline & private**: All research and clinical datasets stay strictly in local tablet storage; works permanently offline with zero cloud hosting bills.
- **No dynamic R `.jmo` plugin compatibility**: Third-party jamovi modules (`.jmo` packages containing R code and optional `.src.js` UI hooks) cannot execute unless rewritten and compiled into Kotlin plugins.

## Related pages
- [[concepts/current-repo-architecture]]
- [[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]
- [[patterns/kotlin-golden-tests-and-solvers-full-kotlin]]
- [[tasks/executive-summary-full-kotlin]]
