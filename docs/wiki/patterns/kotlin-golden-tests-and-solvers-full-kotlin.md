# R-to-Kotlin Golden Fixture & Solver Verification Pattern (Full Kotlin Track)

**Summary**: Methodology for validating pure-Kotlin statistical solvers, formula functions, and `.omv`/`.sav` parsers against desktop R `4.6.0` and `jmv/tests/testthat/` (`1,456` assertions).
**Sources**: `jmv/tests/testthat/test*.R`, `jmv/jamovi/*.a.yaml`, `server/jamovi/server/jamovi.proto`, `Kotlin/multik` (`0.3.1`), `Oremif/kstats` (`0.5.0`) (`2026-12-11`).
**Last updated**: 2026-12-11

---

## 1. Dev-Time R Golden Fixture Extraction
- Because AI-generated math code is prone to silent sign, degrees-of-freedom, or convergence bugs on rank-deficient inputs, no Kotlin statistical module is written without an automated golden fixture harness.
- A build-time R script runs all `28` `jmv/tests/testthat/test*.R` files (`1,456` `expect_*` assertions) plus synthetic corner cases (`NA`/`NaN`, weighted rows, collinear predictors, unbalanced factor cells) in desktop R `4.6.0` and serializes input tables, `AnalysisOptions`, and expected `ResultsElement` Protobuf/JSON outputs into `testFixtures/golden/`.
- Kotlin `commonTest` suites assert numerical tolerances (`1e-6` for closed-form tests; `1e-4` for iterative MLE/MCMC optimizers like CFA and BayesFactor) on every commit.

## 2. Reusing `.omv` Protobuf & YAML Schemas Offline
- Desktop `.omv` files are ZIP archives (`server/jamovi/server/formatio/omv.py`, `511` lines) storing metadata, binary column buffers (`data.bin`), factor metadata (`xdata.json`), and serialized Protobuf analysis states (`jamovi.proto`).
- Reusing Square `Wire` on `jamovi.proto` allows the pure-Kotlin app to open and save `.omv` projects created on desktop jamovi `28.21.0.0` seamlessly.
- The same YAML-to-Compose Gradle codegen (`*.a.yaml` + `*.u.yaml` + `i18n/json`) generates option state classes and tablet UI forms for all 34 built-in analyses (`28` `jmv` + `6` `plots`).

## 3. Layered Numerical Stack in `commonMain`
1. **Linear Algebra & NDArrays**: `multik-core` + `multik-kotlin` (`0.3.1`) for pure-Kotlin cross-platform matrix operations, QR/SVD/Cholesky decompositions, and array slicing.
2. **Distributions & Basic Hypothesis Tests**: `Oremif/kstats` (`0.5.0`, `kstats-core`, `kstats-distributions`, `kstats-hypothesis`, `kstats-correlation`) extended with custom non-central `t`, `F`, Studentized range (Tukey), and Wishart distributions.
3. **Custom Iterative Optimizers**: Dedicated Kotlin L-BFGS-B / Nelder-Mead / Gauss-Hermite quadrature modules required for `JMK-404` (`lavaan` CFA) and `JMK-405` (`BayesFactor`).

## Related pages
- [[concepts/kotlin-on-device-architecture-full-kotlin]]
- [[patterns/kmp-yaml-codegen-and-proto]]
- [[tasks/phases/phase-4-statistical-solvers-full-kotlin]]
