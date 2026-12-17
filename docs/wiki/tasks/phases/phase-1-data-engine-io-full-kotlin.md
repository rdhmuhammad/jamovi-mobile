# Phase 1 Backlog: KMP Foundation, Golden Suite & File I/O (Full Kotlin Rewrite)

**Summary**: Establish the pure-Kotlin workspace, automated R `testthat` golden fixture harness, columnar `DataSet` engine, and native `.omv`/`.csv`/`.xlsx`/`.sav` file parsers (`2026-12-14` to `2027-02-15`).
**Sources**: `server/jamovi/server/jamovi.proto`, `server/jamovi/server/formatio/` (`2,134` LOC), `readstat/`, `jmv/tests/testthat/` (`1,456` assertions) (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JMK-101`: Scaffold Pure-KMP Workspace & `.omv` Wire Protobuf Schema
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (KMP)` | **Dependencies**: `None`
- **Scope**: Initialize Gradle Kotlin Multiplatform (`commonMain`, `androidMain`, `jvmTest`) + Compose Multiplatform workspace (`mobile-full-kotlin/`) with `Kotlin/multik` (`0.3.1`), `Oremif/kstats` (`0.5.0`), `Lets-Plot Compose` (`3.2.2`), and Square `Wire` Protobuf models generated from `server/jamovi/server/jamovi.proto` for `.omv` archive compatibility.
- **Likely files**: `mobile-full-kotlin/build.gradle.kts`, `server/jamovi/server/jamovi.proto`.
- **Acceptance Criteria**:
  1. `./gradlew :shared:assembleDebug` and `:shared:jvmTest` succeed cleanly with zero native C/R/Python runtime dependencies.
  2. Generated `Wire` classes round-trip `AnalysisOptions`, `ResultsElement`, and `DataSetSchema` payloads identically to desktop `jamovi_pb2`.

### `JMK-102`: R `testthat` Golden Fixture Extractor (`1,456` Assertions -> JSON/Protobuf)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Stats / Tooling` | **Dependencies**: `None`
- **Scope**: Build a dev-time R script that executes all `28` `jmv/tests/testthat/test*.R` test files (`1,456` `expect_*` checks) in desktop R `4.6.0` and exports input datasets, option configurations, and expected numeric cell outputs into versioned JSON/Protobuf test fixtures.
- **Likely files**: `tools/golden-extractor/`, `jmv/tests/testthat/`.
- **Acceptance Criteria**:
  1. Extractor emits deterministic golden fixtures for all 28 `jmv` modules with documented numeric tolerances (`1e-6` exact, `1e-4` iterative).
  2. Kotlin `jvmTest` runner loads fixtures and reports per-module assertion pass counts in CI.

### `JMK-103`: In-Memory Columnar `DataSet` Engine & `ModTracker` Undo/Redo
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Core (Kotlin)` | **Dependencies**: `JMK-101`
- **Scope**: Replace Python `DataSetController` and C++ Boost `mmap` buffers with an idiomatic Kotlin columnar store (`IntArray`, `DoubleArray`, dictionary-encoded factor `String` tables, `NA`/`NaN` bitmasks) supporting `NOMINAL`, `ORDINAL`, `CONTINUOUS` measure types, `VariableLevel` ordering, and full command-stack `Undo`/`Redo`.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../data/`
- **Acceptance Criteria**:
  1. 100,000-row x 50-column dataset allocates <60 MB heap and supports O(1) viewport slicing for the spreadsheet UI.
  2. Multi-cell edits, column insertions, and measure-type conversions undo and redo deterministically.

### `JMK-104`: Native `.omv` ZIP, CSV/TSV & XLSX Reader/Writer
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Core (Kotlin)` | **Dependencies**: `JMK-103`
- **Scope**: Port `server/jamovi/server/formatio/omv.py` (`511` lines), `csv.py` (`104` lines), and `xlsx.py` (`145` lines) to pure Kotlin using `Okio`/ZIP streams (`META`, `MANIFEST.MF`, `xdata.json`, `data.bin`, analysis protobufs) and Android SAF streams.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../formatio/`
- **Acceptance Criteria**:
  1. `.omv` files saved on desktop jamovi `28.21.0.0` open with all columns, factor labels, missing-value rules, and saved results intact.
  2. `.omv` files written on Android open without warnings in desktop jamovi `28.21.0.0`.

### `JMK-105`: Pure-Kotlin Binary SPSS `.sav`/`.zsav` & Stata `.dta` Parser
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Core (Kotlin)` | **Dependencies**: `JMK-103`
- **Scope**: Implement pure-Kotlin binary readers for SPSS System Files (`.sav` bytecode compression and `.zsav` zlib blocks: variable records, value labels, missing ranges, character encodings) and Stata `.dta` (`114` to `119` formats) to replace C `readstat/` (`837,593` lines) without JNI/NDK C toolchains.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../formatio/sav/`, `dta/`
- **Acceptance Criteria**:
  1. Corpus of 25 real-world `.sav`, `.zsav`, and `.dta` datasets matches Python `formatio/readstat.py` (`336` lines) column values, variable labels, and missing-value codes 100%.

## Related pages
- [[tasks/backlog-full-kotlin]]
- [[tasks/executive-summary-full-kotlin]]
- [[patterns/kotlin-golden-tests-and-solvers-full-kotlin]]
