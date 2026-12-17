# Phase 2 Backlog: Kotlin Formula Engine (61 Functions) & YAML Codegen (Full Kotlin Rewrite)

**Summary**: Port jamovi's Python formula parser, 61 spreadsheet functions, recode/filter rules, and YAML-to-Kotlin UI/options generator (`2027-01-25` to `2027-03-15`).
**Sources**: `server/jamovi/server/compute/` (`1,763` LOC across 11 files), `jmv/jamovi/*.a.yaml`, `plots/jamovi/*.a.yaml`, `i18n/` (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JMK-201`: Formula Lexer, AST Parser & Dependency DAG (`compute/parser.py` Port)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Core (Kotlin)` | **Dependencies**: `JMK-103`
- **Scope**: Port `compute/parser.py` (`101` lines), `checker.py` (`101` lines), `nodes.py` (`714` lines), and `typevalues.py` (`121` lines) to Kotlin, supporting row-wise, column-wise, and `group_by` aggregation expressions plus topological recalculation with cycle detection.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../compute/`
- **Acceptance Criteria**:
  1. Formula syntax errors, circular column references, and type mismatches surface identical user-facing diagnostics to Python `compute/messages.py`.

### `JMK-202`: Port All 61 Spreadsheet Functions (Including `BOXCOX`, `QUANTILE`, `RANK`)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Stats / Core (Kotlin)` | **Dependencies**: `JMK-201`
- **Scope**: Implement all 61 functions in `server/jamovi/server/compute/functions.py` (`398` lines), including math/trig, string, date-time, `VLOOKUP`, `IF`, summary stats (`MEAN`, `STDEV`, `Z`), and pure-Kotlin ports of the 3 `numpy`/`scipy` calls (`quantile`, MLE `boxcox`, tie-aware `rankdata`).
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../compute/functions/`
- **Acceptance Criteria**:
  1. Automated test suite verifies all 61 functions against Python `functions.py` reference outputs (including `ignore_missing` and `min_valid` edge cases) within `1e-9` tolerance.

### `JMK-203`: Recode Rules (`transmogrifier.py`) & Row Filter Engine (`transfilterifier.py`)
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Core (Kotlin)` | **Dependencies**: `JMK-201`
- **Scope**: Port transformed/recoded variable evaluation (`transmogrifier.py` `106` lines, `transfudgifier.py` `80` lines) and multi-filter active row bitmasks (`transfilterifier.py` `30` lines) so filtered-out rows propagate cleanly to both the spreadsheet UI and all statistical solvers.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../compute/transforms/`
- **Acceptance Criteria**:
  1. Multi-condition `IF / ELSE` recodes and active row filters dynamically recalculate dependent computed columns and analyses.

### `JMK-204`: Gradle YAML-to-Kotlin Spec & `i18n` Codegen (`28 jmv + 6 plots`)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (Tooling)` | **Dependencies**: `JMK-101`
- **Scope**: Parse `jmv/jamovi/*.a.yaml`, `*.u.yaml`, `*.r.yaml` (`28` specs) and `plots/jamovi/*` (`6` specs) plus `i18n/` (`86,641` lines) at build time to generate immutable Kotlin option classes, result table skeletons, and Compose form descriptors.
- **Likely files**: `mobile-full-kotlin/build-logic/`, `jmv/jamovi/`, `plots/jamovi/`.
- **Acceptance Criteria**:
  1. All 34 built-in specs compile to typed Kotlin option & result schemas without hand-written boilerplate.

## Related pages
- [[tasks/backlog-full-kotlin]]
- [[tasks/phases/phase-1-data-engine-io-full-kotlin]]
- [[tasks/phases/phase-3-compose-grid-plots-full-kotlin]]
