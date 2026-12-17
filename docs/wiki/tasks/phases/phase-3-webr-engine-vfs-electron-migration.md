# Phase 3 Backlog: Migrate C++ `engine/` & Native R to `WebR` Worker & VFS (Electron Migration)

**Summary**: Replace C++ `jamovi-engine` (`nanomsg` + Boost `mmap` + `RInside`) and native OS R `4.6.0` with an in-process `WebR` (`0.6.2-dev`) Web Worker mounting `jmv`, `jmvcore`, `plots`, and CRAN Wasm packages (`2027-02-01` to `2027-04-05`).
**Sources**: `engine/` (`1,688` LOC), `jmv/`, `plots/`, `jmvcore/`, `docker/deps-Dockerfile`, WebR `0.6.2-dev` docs (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JME-301`: Audit & Build `WebR` Wasm Package Tree for `jmv`, `jmvcore` & `plots`
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Stats / Wasm` | **Dependencies**: `None`
- **Scope**: Resolve the exact recursive `Imports`/`Suggests` closure of `jmv` (`28` analyses), `plots` (`6` plots), and `jmvcore` against `repo.r-wasm.org` (`wasm32-unknown-emscripten`), and compile local repo versions of `jmvcore`, `jmv`, `plots`, and any missing pure-R/C/Fortran CRAN dependencies with `rwasm::build()`.
- **Likely files**: `jmv/`, `jmvcore/`, `plots/`, `tools/webr-builder/`.
- **Acceptance Criteria**:
  1. Automated build manifest confirms `library(jmv)` and `library(plots)` load inside headless `WebR` (`0.6.2-dev`) and documents any unsupported optional packages (e.g., `OpenMx`).

### `JME-302`: Replace C++ `engine/` (`RInside`/`RProtoBuf`) with R-to-JS `ResultsElement` Protobuf Harness
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Stats / Web` | **Dependencies**: `JME-102`, `JME-301`
- **Scope**: Replace `engine/` (`18` C++ files, `1,688` lines) and `RProtoBuf` C++ bindings with a lightweight R runner + JS `protobufjs` serializer inside the WebR Worker: pass column slices and `AnalysisOptions` into `jmvcore::Analysis`, stream incremental `ResultsGroup` states to JS, and encode `AnalysisResponse` Protobuf payloads for `client/resultsview/`.
- **Likely files**: `ts-server/src/webr-engine/`, `jmvcore/R/`.
- **Acceptance Criteria**:
  1. Creating and modifying `ttestIS`, `anova`, `anovaRM`, `linReg`, `pca`, `efa`, and `cfa` in `client/` streams `IN_PROGRESS` -> `COMPLETE` `AnalysisResponse` tables into `client/resultsview/` with zero C++ `jamovi-engine` process.

### `JME-303`: Package Tiered Emscripten `.data` VFS Images (`webr::mount`) & OPFS/IndexedDB Cache
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Systems / Wasm` | **Dependencies**: `JME-301`, `JME-302`
- **Scope**: Split the Wasm R library into a fast-boot `core-jmv.data` VFS image (`jmvcore`, `jmv`, `plots`, `ggplot2`, core stats) and an on-demand `heavy-cran.data` VFS image (`lavaan`, `BayesFactor`, `afex`, `emmeans`, `psych`) mounted via `webr::mount()` and cached in Origin Private File System (OPFS) / IndexedDB or bundled APK assets.
- **Likely files**: `tools/webr-builder/`, `ts-server/src/webr-engine/vfs.ts`.
- **Acceptance Criteria**:
  1. Cold start to first `descriptives` / `ttestIS` run completes in <4 seconds on desktop Electron and <8 seconds on Galaxy Tab S10 Lite after initial cache/asset mount.

### `JME-304`: WebR Offscreen `svglite`/Canvas Plot Capture & Resource URL Serving
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Web / Stats` | **Dependencies**: `JME-302`
- **Scope**: Configure R graphics device inside WebR (`svglite` / WebR `webr::canvas()` PNG/SVG capture) so `jmv` diagnostic plots and all 6 `plots` (`ggplot2`) modules emit `Blob` / `data:` or virtual `/res/` URLs rendered cleanly by `client/resultsview/` and exportable as PNG/SVG/PDF.
- **Likely files**: `ts-server/src/webr-engine/plots.ts`, `client/resultsview/`.
- **Acceptance Criteria**:
  1. Raincloud, violin, Q-Q, scree, and marginal-means plots render crisply with custom jamovi themes and font fallback inside WebR without native Cairo/X11 dependencies.

## Related pages
- [[tasks/backlog-electron-migration]]
- [[patterns/electron-api-shim-and-webr-vfs-electron-migration]]
- [[tasks/phases/phase-4-tablet-ui-capacitor-shim-electron-migration]]
