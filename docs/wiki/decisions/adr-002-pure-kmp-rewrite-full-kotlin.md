# ADR-002: Full On-Device Kotlin Multiplatform Rewrite (Full Kotlin Track)

**Summary**: Comparison Architecture Decision Record evaluating a 100% pure-Kotlin Multiplatform rewrite of UI, file I/O, formula compute, plotting, and statistical solvers for offline Android execution.
**Sources**: `[[concepts/kotlin-on-device-architecture-full-kotlin]]`, `jmv/tests/testthat/`, `Kotlin/multik` (`0.3.1`), `Oremif/kstats` (`0.5.0`), `arXiv:2507.09089`, DORA (`2026-04-13`) (evaluated `2026-12-11`).
**Last updated**: 2026-12-11

---

## Status
**Alternative Track under Evaluation** (Mirrors `[[decisions/adr-001-https-server-offload-kmp]]` and `[[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]`; compared in `[[tasks/executive-assessment-plan-comparison]]`).

## Context
If the project goal prioritizes **100% offline capability**, **zero recurring server infrastructure**, **strict on-device data residency**, and **a single idiomatic Kotlin codebase** targeting Samsung Galaxy Tab S10 Lite (`targetSdk 35+`) plus future Desktop/iOS targets, offloading statistics to an HTTPS Linux server (`ADR-001`) is unsuitable because every analysis requires network connectivity.

## Decision (Under This Track)
1. **Pure Kotlin Runtime (`commonMain` + `androidMain`)**: Rewrite the dataset engine, `.omv`/`.csv`/`.xlsx`/`.sav` parsers, 61-function formula engine, statistical solvers, and results/chart engine entirely in Kotlin Multiplatform without bundling R, Python, C++ `jamovi-engine`, or Electron/WebView.
2. **Declarative Asset Reuse**: Keep and parse upstream `jmv` (`28` `.a.yaml`/`.u.yaml` specs), `plots` (`6` specs), `jamovi.proto` (`725` lines for `.omv` protobuf serialization), `i18n/` (`86,641` lines), and extract golden test fixtures from `jmv/tests/testthat/` (`1,456` `expect_*` assertions).
3. **Two-Tier Statistical Rollout**: Deliver a Tier 1 Core 14-analysis MVP first (~5 months, Inference for 2 engineers), followed by Tier 2 custom numerical ports for `afex`/`emmeans`, `psych`, `MASS`/`nnet`, `lavaan` CFA, and `BayesFactor` (~12 to 13 months total for full 28-module parity, Inference).

## Consequences
- **Positive**: Zero runtime server cost (`0 vCPU / 0 GB RAM` server requirement); 100% offline operation; compact `~25 to 50 MB` APK (Inference); native 120 Hz/60 Hz Compose touch and S Pen UX; zero Android W^X or background process restrictions.
- **Negative / Risks**: Highest engineering cost and longest schedule (~3x to 4x longer than `ADR-001` for full parity); high risk of subtle numerical precision regressions in edge-case matrices, degrees-of-freedom approximations, and optimizers where AI coding tools tend to slow down verification (`arXiv:2507.09089`); loses compatibility with existing R-based `.jmo` community add-on modules.

## Related pages
- [[decisions/adr-001-https-server-offload-kmp]]
- [[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]
- [[concepts/kotlin-on-device-architecture-full-kotlin]]
- [[tasks/executive-summary-full-kotlin]]
- [[tasks/executive-assessment-plan-comparison]]
