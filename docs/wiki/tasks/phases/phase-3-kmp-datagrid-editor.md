# Phase 3 Backlog: Compose Multiplatform Tablet Data Grid & Variable Editor

**Summary**: Build the touch and S-Pen spreadsheet UI, windowed `DataSetRR` syncing, undo/redo, and variable/formula editors (`2027-01-11` to `2027-02-15`).
**Sources**: `server/jamovi/server/datasetcontroller.py`, `jamovi.proto`, `client/main/tableview.ts`, `client/main/dataset.ts`, `client/main/variableeditor.ts` (`2026-12-10`).
**Last updated**: 2026-12-10

---

## Tasks

### `JM-301` — Virtualized Compose Spreadsheet Grid (`DataSetRR` Windowing)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-202`
- **Scope**: Render sticky column headers + row numbers and a 2D virtualized Compose grid that fetches visible `DataBlock` slices (`rowStart`, `rowCount`, `columnStart`, `columnCount`) over `DataSetRR` rather than loading whole large datasets into UI state.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../ui/datagrid/`
- **Acceptance Criteria**:
  1. Scrolling a 10,000-row x 100-column dataset on Galaxy Tab S10 Lite stays responsive without loading all cells up front.
  2. Filtered rows (`rowIndices`, `rowCountExFiltered`) display accurately.

### `JM-302` — Touch & S-Pen Cell Editing, Selection & Undo/Redo
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-301`
- **Scope**: Support tap/S-Pen cell focus, multi-cell range selection, inline value editing (`DataSetRR` `SET`), clipboard copy/paste, and server-synchronized `UNDO`/`REDO` (`GetSet.UNDO`, `GetSet.REDO`).
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../ui/datagrid/`
- **Acceptance Criteria**:
  1. Editing cells and tapping Undo/Redo updates `changesCount` / `changesPosition` identically to desktop jamovi.

### `JM-303` — Variable & Measure-Type Editor UI
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-301`
- **Scope**: Build tablet drawer/dialog for variable name, description, measure type (`NOMINAL`, `ORDINAL`, `CONTINUOUS`), data type (`INTEGER`, `DECIMAL`, `TEXT`), factor levels (`VariableLevel` pin/reorder/rename), and missing-value rules.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../ui/variables/`
- **Acceptance Criteria**:
  1. Changing a variable from Nominal to Continuous immediately reflects in server `DataSetSchema` and active analyses.

### `JM-304` — Computed, Recoded & Filter Variable Editors
- **Status**: `Todo` | **Priority**: `P2` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-303`
- **Scope**: Build formula input and recode/filter editors that submit server-evaluated formulas (`server/jamovi/server/compute/functions.py`, 61 functions) and surface formula syntax errors cleanly.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../ui/variables/`
- **Acceptance Criteria**:
  1. Creating a computed column using `LOG()` or `BOXCOX()` (executed on server) populates values and updates dependent analyses.

## Related pages
- [[tasks/backlog]]
- [[tasks/phases/phase-2-kmp-network-cache]]
- [[tasks/phases/phase-4-yaml-forms-results]]
