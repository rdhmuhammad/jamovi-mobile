# Phase 1 Backlog: Migrate Python `server/` Core & `.omv` I/O to TypeScript (Electron Migration)

**Summary**: Port Python `jamovi.server` session, dataset, undo/redo, and `.omv`/CSV/XLSX `formatio` into a TypeScript Worker and boot Electron without spawning Python (`2026-12-14` to `2027-01-25`).
**Sources**: `server/jamovi/server/`, `server/jamovi/server/formatio/` (`2,134` LOC), `client/main/coms.ts`, `electron/app/main.js` (`740` LOC) (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JME-101`: TypeScript Server Worker Scaffold & `MessagePort` `ComsMessage` Transport
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Web / Electron` | **Dependencies**: `None`
- **Scope**: Create `ts-server/` TypeScript package reusing `protobufjs` (`5.0.3`) and `server/jamovi/server/jamovi.proto` (`725` lines); add a `MessagePort` / Web Worker transport option to `client/main/coms.ts` so `client/` communicates with `ts-server` in-process without opening localhost TCP sockets.
- **Likely files**: `ts-server/`, `client/main/coms.ts`, `server/jamovi/server/jamovi.proto`.
- **Acceptance Criteria**:
  1. `vitest` suite exchanges `InstanceRequest`/`InstanceResponse` and `InfoRequest`/`InfoResponse` frames between `coms.ts` and `ts-server.worker.ts` with <1 ms round-trip overhead.

### `JME-102`: Port `Session`, `Instance`, `Settings` & Module Registry (`modules.py`) to TypeScript
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Web / Electron` | **Dependencies**: `JME-101`
- **Scope**: Port `session.py`, `instance.py`, `settings.py`, and `modules.py` to TypeScript, reading compiled `jmv` (`28` specs) and `plots` (`6` specs) YAML/JSON metadata produced by `jamovi-compiler/` (`index.js`) plus `i18n/` localization catalogs.
- **Likely files**: `ts-server/src/session/`, `jamovi-compiler/`, `i18n/`.
- **Acceptance Criteria**:
  1. `client/` boots to the main jamovi workspace, populates the top analysis ribbon (`jmv` + `plots`), and switches UI languages cleanly without Python running.

### `JME-103`: TypedArray Columnar `DataSet`, `DataSetRR` Windowing & `ModTracker` Undo/Redo in TS
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Web / Electron` | **Dependencies**: `JME-101`
- **Scope**: Replace Python `datasetcontroller.py` + `core/` memory buffers with JS `Float64Array`/`Int32Array` columnar buffers, string level dictionaries, `DataSetRR` (`GET`/`SET`/`UNDO`/`REDO`) block slicing, and full `ModTracker` undo/redo command history.
- **Likely files**: `ts-server/src/dataset/`
- **Acceptance Criteria**:
  1. Editing cells, inserting/deleting columns, changing factor levels, and clicking Undo/Redo in `client/main/tableview.ts` behave identically to Python `jamovi.server`.

### `JME-104`: Port `.omv` ZIP (`omv.py`), CSV (`csv.py`), XLSX (`xlsx.py`) & JASP Readers/Writers to TS
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Web / Electron` | **Dependencies**: `JME-103`
- **Scope**: Port `server/jamovi/server/formatio/omv.py` (`511` lines), `csv.py` (`104` lines), `xlsx.py` (`145` lines), `ods.py` (`114` lines), and `jasp.py` (`130` lines) to TypeScript using `jszip` (`3.10.2`, already in `client/package.json`) and streaming CSV/XLSX parsers inside the worker.
- **Likely files**: `ts-server/src/formatio/`
- **Acceptance Criteria**:
  1. `.omv` files saved by desktop jamovi `28.21.0.0` load with identical schema, `data.bin` values, `xdata.json` factor levels, and saved `ResultsElement` trees, and re-saved `.omv` archives reopen cleanly in upstream desktop jamovi.

### `JME-105`: Remove `child_process.spawn` of Python from `electron/app/main.js` (Pure JS Electron Boot)
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Web / Electron` | **Dependencies**: `JME-102`, `JME-104`
- **Scope**: Update `electron/app/main.js` (lines `622` to `705`) to boot directly from bundled `client/` + `ts-server` without spawning `config.serverExe` (Python), keeping direct `webContents.printToPDF` (`convertToPDF`) and native file open/save IPC.
- **Likely files**: `electron/app/main.js`, `electron/app/preload.js`.
- **Acceptance Criteria**:
  1. Desktop Electron launches to an interactive spreadsheet and opens/saves `.omv` and `.csv` files on a machine with zero Python or native R installed.

## Related pages
- [[tasks/backlog-electron-migration]]
- [[tasks/executive-summary-electron-migration]]
- [[patterns/electron-api-shim-and-webr-vfs-electron-migration]]
