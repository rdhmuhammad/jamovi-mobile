# Task Backlog & Ongoing Task Management (Full Kotlin Rewrite)

**Summary**: Living board tracking all pending, in-progress, blocked, and completed tasks across Phases 1 to 5 (`JMK-101` to `JMK-504`) for the 100% pure-Kotlin Multiplatform rewrite track.
**Sources**: `[[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]`, `[[tasks/phases/phase-1-data-engine-io-full-kotlin]]`, `[[tasks/phases/phase-2-compute-yaml-codegen-full-kotlin]]`, `[[tasks/phases/phase-3-compose-grid-plots-full-kotlin]]`, `[[tasks/phases/phase-4-statistical-solvers-full-kotlin]]`, `[[tasks/phases/phase-5-parity-packaging-qa-full-kotlin]]`.
**Last updated**: 2026-12-11

---

## Ongoing Task Management Protocol
1. **WIP Limit**: Keep at most **2 active tasks** in `In Progress` per engineer (max 2 to 3 total) so numerical verification never lags behind solver code.
2. **Pull Order**: Pick highest-priority `Up Next` task whose `Dependencies` are all `Done`.
3. **State Flow**: `Todo` -> `In Progress` -> `Golden Parity Check / QA` -> `Done` (or `Blocked` with named owner and unblock condition).
4. **Definition of Done**: Pure-Kotlin implementation + passing R golden fixture assertions (`JMK-102`) executed after final edit + `backlog-full-kotlin.md`, phase file, `executive-summary-full-kotlin.md`, and `docs/wiki/log.md` updated.
5. **QA Delegation**: Assign numerical parity audit and Galaxy Tab S10 Lite hardware QA (`JMK-501`, `JMK-503`) to `@Yuihirawasa`.

---

## In Progress (WIP)
*(None yet. Track under side-by-side plan comparison; see `[[tasks/executive-assessment-plan-comparison]]`.)*

## Up Next (Phase 1 Kickoff Queue)
- [ ] **JMK-101** (`P0`, `Mobile (KMP)`): Scaffold Pure-KMP Workspace & `.omv` Wire Protobuf Schema â€” *Deps: None* â€” [[tasks/phases/phase-1-data-engine-io-full-kotlin]]
- [ ] **JMK-102** (`P0`, `Stats / Tooling`): R `testthat` Golden Fixture Extractor (`1,456` Assertions -> JSON/Protobuf) â€” *Deps: None* â€” [[tasks/phases/phase-1-data-engine-io-full-kotlin]]

## Todo by Phase

### Phase 1: KMP Foundation, Golden Suite & File I/O (`2026-12-14` -> `2027-02-15`)
- [ ] **JMK-101** (`P0`): Scaffold Pure-KMP Workspace & `.omv` Wire Protobuf Schema
- [ ] **JMK-102** (`P0`): R `testthat` Golden Fixture Extractor (`1,456` Assertions -> JSON/Protobuf)
- [ ] **JMK-103** (`P0`, deps: `JMK-101`): In-Memory Columnar `DataSet` Engine & `ModTracker` Undo/Redo
- [ ] **JMK-104** (`P0`, deps: `JMK-103`): Native `.omv` ZIP, CSV/TSV & XLSX Reader/Writer
- [ ] **JMK-105** (`P1`, deps: `JMK-103`): Pure-Kotlin Binary SPSS `.sav`/`.zsav` & Stata `.dta` Parser

### Phase 2: Kotlin Formula Engine (61 Funcs) & YAML Codegen (`2027-01-25` -> `2027-03-15`)
- [ ] **JMK-201** (`P0`, deps: `JMK-103`): Formula Lexer, AST Parser & Dependency DAG (`compute/parser.py` Port)
- [ ] **JMK-202** (`P0`, deps: `JMK-201`): Port All 61 Spreadsheet Functions (Including `BOXCOX`, `QUANTILE`, `RANK`)
- [ ] **JMK-203** (`P1`, deps: `JMK-201`): Recode Rules (`transmogrifier.py`) & Row Filter Engine (`transfilterifier.py`)
- [ ] **JMK-204** (`P0`, deps: `JMK-101`): Gradle YAML-to-Kotlin Spec & `i18n` Codegen (`28 jmv + 6 plots`)

### Phase 3: Compose Tablet UI, Data Grid & Lets-Plot Renderer (`2027-02-15` -> `2027-04-26`)
- [ ] **JMK-301** (`P0`, deps: `JMK-103`): Virtualized 2D Compose Spreadsheet Grid with Touch & S Pen Input
- [ ] **JMK-302** (`P1`, deps: `JMK-203, JMK-301`): Variable Metadata, Factor Level, Computed & Filter Editors
- [ ] **JMK-303** (`P0`, deps: `JMK-204, JMK-302`): Generated Compose Analysis Option Forms & Reactive Execution Dispatcher
- [ ] **JMK-304** (`P0`, deps: `JMK-101`): Native Compose `ResultsView` APA Tables, `Lets-Plot` Charts & Android PDF Export

### Phase 4: Pure-Kotlin Statistical Solvers â€” Tier 1 & Tier 2 (`2027-03-01` -> `2027-11-01`)
- [ ] **JMK-401** (`P0`, deps: `JMK-102, JMK-103`): Core Math & Distribution Primitives (`Multik` + `kstats` + Non-Central Distributions)
- [ ] **JMK-402** (`P0`, deps: `JMK-401`): Tier 1 Core 14 Statistical Analyses (Descriptives, T-Tests, Correlation, Contingency, OLS/Logistic, One-Way ANOVA, Reliability)
- [ ] **JMK-403** (`P1`, deps: `JMK-402`): Factorial & Repeated-Measures ANOVA + `emmeans` Post-Hoc Solver (`afex`/`car` Port)
- [ ] **JMK-404** (`P1`, deps: `JMK-401`): PCA, EFA (`psych` Oblique/Orthogonal Rotations), Multinomial & Ordinal Regression (`MASS::polr` / `nnet`)
- [ ] **JMK-405** (`P2`, deps: `JMK-404`): Structural Equation Modeling / CFA (`lavaan` Subset) & Bayesian Hypothesis Solvers (`BayesFactor` Port)

### Phase 5: 1,456-Test Parity Gate, Performance & Tab S10 Lite QA (`2027-11-01` -> `2028-01-10`)
- [ ] **JMK-501** (`P0`, deps: `JMK-402, JMK-403, JMK-404, JMK-405`): Full `1,456`-Assertion Golden Parity Audit & Edge-Case Hardening (`@Yuihirawasa`)
- [ ] **JMK-502** (`P0`, deps: `JMK-304, JMK-402`): Coroutine Worker Cancellation, Heap Profiling & Battery/Thermal Benchmark on Exynos 1380
- [ ] **JMK-503** (`P0`, deps: `JMK-301, JMK-502`): Sideload `targetSdk 35+` APK Build & Galaxy Tab S10 Lite S Pen/Layout QA (`@Yuihirawasa`)
- [ ] **JMK-504** (`P1`, deps: `JMK-104, JMK-501`): Bidirectional Desktop `.omv` Round-Trip Compatibility Verification

## Blocked
*(None currently. Strategic scope choice between Core 14 MVP vs Full 28-Module Parity tracked in `[[tasks/executive-summary-full-kotlin]]`.)*

## Done
*(None yet.)*

---

## Related pages
- [[tasks/executive-summary-full-kotlin]]
- [[tasks/executive-assessment-plan-comparison]]
- [[index]]
- [[log]]
