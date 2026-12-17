# Phase 2 Backlog: Migrate Python `compute/` (61 Funcs) & Compile `readstat.wasm` (Electron Migration)

**Summary**: Port jamovi's 1,763-line Python spreadsheet formula engine to TypeScript and compile `readstat/` (`837,593` lines C) to WebAssembly via Emscripten (`2027-01-11` to `2027-02-22`).
**Sources**: `server/jamovi/server/compute/` (`11` files, `1,763` LOC), `server/jamovi/server/formatio/readstat.py` (`336` LOC), `readstat/` (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JME-201`: Port `server/jamovi/server/compute/` Parser, AST Nodes & Type Checker to TypeScript
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Web / Core (TS)` | **Dependencies**: `JME-103`
- **Scope**: Port `parser.py` (`101` lines), `checker.py` (`101` lines), `nodes.py` (`714` lines), `funcmeta.py` (`83` lines), and `typevalues.py` (`121` lines) to TypeScript inside `ts-server`, preserving row-wise, column-wise, and `group_by` dependency evaluation.
- **Likely files**: `ts-server/src/compute/`
- **Acceptance Criteria**:
  1. Formula parsing, column dependency graphs, and syntax error messages match Python `pytest` test cases 100%.

### `JME-202`: Port All 61 Spreadsheet Functions, Recodes (`transmogrifier`) & Row Filters to TypeScript
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Web / Core (TS)` | **Dependencies**: `JME-201`
- **Scope**: Port all 61 functions in `compute/functions.py` (`398` lines), including TypeScript numerical implementations of `numpy.quantile`, `scipy.stats.boxcox`, and `scipy.stats.rankdata`, plus `transmogrifier.py` (`106` lines), `transfudgifier.py` (`80` lines), and `transfilterifier.py` (`30` lines).
- **Likely files**: `ts-server/src/compute/functions.ts`, `transforms.ts`.
- **Acceptance Criteria**:
  1. All 61 functions, recoded variables, and multi-rule row filters match Python reference outputs within `1e-9` across missing-value and group-by cases.

### `JME-203`: Compile C `readstat/` (`ReadStat`/`librdata`) to `readstat.wasm` via Emscripten
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Systems / Wasm` | **Dependencies**: `JME-101`
- **Scope**: Build a reproducible Docker Emscripten toolchain compiling C `ReadStat` and `librdata` from `readstat/` (with bundled `zlib` for `.zsav` and minimal `iconv` charset tables) into a standalone ES module + `readstat.wasm` binary.
- **Likely files**: `readstat/`, `ts-server/wasm/readstat/`.
- **Acceptance Criteria**:
  1. `readstat.wasm` initializes cleanly in both Electron Chromium and Android System WebView workers with <3 MB `.wasm` binary size.

### `JME-204`: Wire `readstat.wasm` into TS `formatio` Worker (`.sav`, `.zsav`, `.dta`, `.sas7bdat`, `.xpt`)
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Web / Core (TS)` | **Dependencies**: `JME-104`, `JME-203`
- **Scope**: Port `server/jamovi/server/formatio/readstat.py` (`336` lines) callback bindings to JS/TS over Emscripten `ccall`/heap views so SPSS, Stata, and SAS imports/exports stream into the TypeScript columnar `DataSet` without blocking the UI thread.
- **Likely files**: `ts-server/src/formatio/readstat-wasm.ts`
- **Acceptance Criteria**:
  1. Importing and exporting 25 benchmark `.sav`, `.zsav`, `.dta`, and `.sas7bdat` datasets preserves variable labels, value labels, user-defined missing values, and date formats identically to desktop jamovi.

## Related pages
- [[tasks/backlog-electron-migration]]
- [[tasks/phases/phase-1-ts-server-port-electron-migration]]
- [[tasks/phases/phase-3-webr-engine-vfs-electron-migration]]
