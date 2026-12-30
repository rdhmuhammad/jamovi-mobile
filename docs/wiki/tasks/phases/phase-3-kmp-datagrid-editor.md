# Phase 3 Backlog: Compose Multiplatform Tablet Data Grid & Variable Editor

**Summary**: Build the touch and S-Pen spreadsheet UI, windowed `DataSetRR` syncing, undo/redo, and variable/formula editors (`2027-01-11` to `2027-02-15`).
**Sources**: `server/jamovi/server/datasetcontroller.py`, `jamovi.proto`, `client/main/tableview.ts`, `client/main/dataset.ts`, `client/main/variableeditor.ts` (`2026-12-10`).
**Last updated**: 2026-12-30

---

## Tasks

### `JM-301` — Virtualized Compose Spreadsheet Grid (`DataSetRR` Windowing)
- **Status**: `Done` (`2026-12-17`) | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-202` (`Done`)
- **Scope**: Render sticky column headers + row numbers and a 2D virtualized Compose grid that fetches visible `DataBlock` slices (`rowStart`, `rowCount`, `columnStart`, `columnCount`) over `DataSetRR` rather than loading whole large datasets into UI state.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/datagrid/` (`DataSetGridModels.kt`, `DataSetGridStore.kt`), `mobile/composeApp/src/commonMain/kotlin/org/jamovi/mobile/ui/datagrid/JamoviDataGrid.kt`
- **Acceptance Criteria**:
  1. Scrolling a 10,000-row x 100-column dataset on Galaxy Tab S10 Lite stays responsive without loading all cells up front. — *Verified via [`DataSetGridStoreTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonTest/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridStoreTest.kt) (LRU `64x16` max `48` tile cache + `computeVisibleColumnWindow` across 100 columns; `3/3` in `19/19` `:shared:testDebugUnitTest` & `21/21` `:shared:jvmTest`), lazy `Tooth Growth.sav` scrolling in [`Phase3LiveDataGridIntegrationTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/jvmTest/kotlin/org/jamovi/mobile/shared/live/Phase3LiveDataGridIntegrationTest.kt), and `:composeApp:assembleDebug` (`13M` APK).*
  2. Filtered rows (`rowIndices`, `rowCountExFiltered`) display accurately. — *Verified against live Docker C++/Python `DataSetController` on `Tooth Growth.sav` (`len > 20` active filter & `filtersVisible=false`: `60` -> `28` ex-filtered rows, `rowNums=[14, 20, 22, 23, ...]` + `hasFilterGapBefore` gap divider) and synthetic sparse `DataSetRR` broadcast test.*

### `JM-302` — Touch & S-Pen Cell Editing, Selection & Undo/Redo
- **Status**: `Done` (`2026-12-17`) | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-301` (`Done`)
- **Scope**: Support tap/S-Pen cell focus, multi-cell range selection, inline value editing (`DataSetRR` `SET`), clipboard copy/paste, and server-synchronized `UNDO`/`REDO` (`GetSet.UNDO`, `GetSet.REDO`).
- **Likely files**: [`DataSetGridModels.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridModels.kt), [`DataSetGridStore.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridStore.kt), [`JamoviDataGrid.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/composeApp/src/commonMain/kotlin/org/jamovi/mobile/ui/datagrid/JamoviDataGrid.kt)
- **Acceptance Criteria**:
  1. Editing cells and tapping Undo/Redo updates `changesCount` / `changesPosition` identically to desktop jamovi. — *Verified via [`DataSetGridStoreTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonTest/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridStoreTest.kt) (`21/21` `:shared:testDebugUnitTest`, `5/5` grid tests), [`Phase3LiveDataGridIntegrationTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/jvmTest/kotlin/org/jamovi/mobile/shared/live/Phase3LiveDataGridIntegrationTest.kt) against live Docker `DataSetController`/`ModTracker` on `Tooth Growth.sav` (active filter factor edit `medium -> high`, TSV paste/copy, `clearRange`, 4x `UNDO`, `REDO`, `changesCount=8`/`changesPosition=4`; `23/23` `:shared:jvmTest`), and `:composeApp:assembleDebug` (`13M` APK).*

### `JM-303` — Variable & Measure-Type Editor UI
- **Status**: `Done` (`2026-12-17`) | **Priority**: `P1` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-301` (`Done`)
- **Scope**: Build tablet drawer/dialog for variable name, description, measure type (`NOMINAL`, `ORDINAL`, `CONTINUOUS`), data type (`INTEGER`, `DECIMAL`, `TEXT`), factor levels (`VariableLevel` pin/reorder/rename), and missing-value rules.
- **Likely files**: [`VariableEditorSheet.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/composeApp/src/commonMain/kotlin/org/jamovi/mobile/ui/variables/VariableEditorSheet.kt), [`DataSetGridModels.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridModels.kt), [`DataSetGridStore.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridStore.kt), [`JamoviDataGrid.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/composeApp/src/commonMain/kotlin/org/jamovi/mobile/ui/datagrid/JamoviDataGrid.kt)
- **Acceptance Criteria**:
  1. Changing a variable from Nominal to Continuous immediately reflects in server `DataSetSchema` and active analyses. — *Verified via [`DataSetGridStoreTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonTest/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridStoreTest.kt) (`23/23` `:shared:testDebugUnitTest`, `7/7` grid tests), [`Phase3LiveDataGridIntegrationTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/jvmTest/kotlin/org/jamovi/mobile/shared/live/Phase3LiveDataGridIntegrationTest.kt) against live Docker on `Tooth Growth.sav` (`dose` Nominal -> Continuous updated server `DataSetSchema`, missing rule `== 99`, & automatically recomputed active `jmv::descriptives` analysis `304`; plus `trial_arm` insert, pinned/renamed `VariableLevel`, and delete; `25/25` `:shared:jvmTest`), and `:composeApp:assembleDebug` (`13M` APK).*

### `JM-304` — Computed, Recoded & Filter Variable Editors
- **Status**: `Done` (`2026-12-30`) | **Priority**: `P2` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-303` (`Done`)
- **Scope**: Build formula input and recode/filter editors that submit server-evaluated formulas (`server/jamovi/server/compute/functions.py`, 61 functions) and surface formula syntax errors cleanly.
- **Likely files**: [`JamoviFormulaModels.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/datagrid/JamoviFormulaModels.kt), [`DataSetGridStore.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridStore.kt), [`DerivedVariableEditorsSheet.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/composeApp/src/commonMain/kotlin/org/jamovi/mobile/ui/variables/DerivedVariableEditorsSheet.kt), [`JamoviDataGrid.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/composeApp/src/commonMain/kotlin/org/jamovi/mobile/ui/datagrid/JamoviDataGrid.kt)
- **Acceptance Criteria**:
  1. Creating a computed column using `LOG()` or `BOXCOX()` (executed on server) populates values and updates dependent analyses. — *Verified via [`JamoviFormulaAndDerivedVariablesTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonTest/kotlin/org/jamovi/mobile/shared/datagrid/JamoviFormulaAndDerivedVariablesTest.kt) (`4/4` in `33/33` `:shared:testDebugUnitTest`), [`Phase3And4LiveEndToEndIntegrationTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/jvmTest/kotlin/org/jamovi/mobile/shared/live/Phase3And4LiveEndToEndIntegrationTest.kt) against live Docker `Tooth Growth.sav` (`LOG(len)` -> `LN(len)` `ln(4.2)≈1.435`, `BOXCOX(len)`, live edit `len[0]=25.0` recomputing `log_len` & dependent `jmv::descriptives` Mean `2.83->2.86`, `NON_EXISTENT_FN` `formulaMessage` surfacing, `RECODED` transform `len_band`, `FILTER` `len > 20` `60->29`; `38/38` `:shared:jvmTest`), and `:composeApp:assembleDebug` (`14M` APK).*

## Related pages
- [[tasks/backlog]]
- [[tasks/phases/phase-2-kmp-network-cache]]
- [[tasks/phases/phase-4-yaml-forms-results]]
