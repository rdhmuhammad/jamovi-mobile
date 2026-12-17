# Phase 3 Backlog: Compose Tablet UI, Data Grid & Lets-Plot Renderer (Full Kotlin Rewrite)

**Summary**: Build the native Compose Multiplatform spreadsheet, variable/formula drawers, generated analysis forms, APA results tables, and `Lets-Plot` statistical charts (`2027-02-15` to `2027-04-26`).
**Sources**: `client/main/tableview.ts`, `client/resultsview/table.ts`, `plots/R/`, `Lets-Plot Compose` (`3.2.2`) (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JMK-301`: Virtualized 2D Compose Spreadsheet Grid with Touch & S Pen Input
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JMK-103`
- **Scope**: Build sticky row/column headers, 2D lazy viewport virtualization backed directly by the local Kotlin columnar `DataSet`, S Pen hover/selection, inline editing, clipboard TSV/HTML paste, and Undo/Redo toolbar controls.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../ui/datagrid/`
- **Acceptance Criteria**:
  1. Sustains 60 fps scrolling on Samsung Galaxy Tab S10 Lite (`1320x2112`) on a 10,000 x 100 dataset with zero network latency.

### `JMK-302`: Variable Metadata, Factor Level, Computed & Filter Editors
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Mobile (UI)` | **Dependencies**: `JMK-203`, `JMK-301`
- **Scope**: Build tablet split-pane / bottom-sheet editors for variable setup, factor level drag-reordering, formula builder (`61` functions autocomplete), recode conditions, and row filter toggles.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../ui/variables/`
- **Acceptance Criteria**:
  1. Formula autocomplete, inline error highlighting, and factor reordering update the active grid and downstream analyses immediately.

### `JMK-303`: Generated Compose Analysis Option Forms & Reactive Execution Dispatcher
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JMK-204`, `JMK-302`
- **Scope**: Render YAML-generated Compose controls (`VariableSupplier`, `VariablesListBox`, `CollapseBox`, `enable` predicates) and dispatch background `Dispatchers.Default` solver jobs with structured cancellation when users tweak options rapidly.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../ui/analysis/`
- **Acceptance Criteria**:
  1. Toggling options cancels stale in-flight solver coroutines cleanly without freezing the UI thread.

### `JMK-304`: Native Compose `ResultsView` APA Tables, `Lets-Plot` Charts & Android PDF Export
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JMK-101`
- **Scope**: Render APA-formatted `ResultsTable` hierarchies (multi-level column groups, footnotes, `p`-value formatting, citations) in Compose, replace R `ggplot2` (`plots/R/` `6,957` lines) with `Lets-Plot Compose` (`3.2.2`) + Canvas custom layers (Q-Q, violin/raincloud, CI error bars, scree plots), and export reports via Android `PdfDocument` / `PrintManager`.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../ui/results/`, `plots/`
- **Acceptance Criteria**:
  1. All 6 standalone `plots` modules and diagnostic plots render offline at high DPI and export cleanly to PNG, SVG, and PDF.

## Related pages
- [[tasks/backlog-full-kotlin]]
- [[tasks/phases/phase-2-compute-yaml-codegen-full-kotlin]]
- [[tasks/phases/phase-4-statistical-solvers-full-kotlin]]
