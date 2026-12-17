# Phase 5 Backlog: 1,456-Test Parity Gate, Performance & Tab S10 Lite QA (Full Kotlin Rewrite)

**Summary**: Complete full numerical verification against R `4.6.0`, tune CPU/heap/thermal behavior on Exynos 1380, package the standalone APK, and complete QA sign-off (`2027-11-01` to `2028-01-10`).
**Sources**: `jmv/tests/testthat/`, `server/jamovi/server/formatio/omv.py` (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JMK-501`: Full `1,456`-Assertion Golden Parity Audit & Edge-Case Hardening
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `QA (@Yuihirawasa) / Stats` | **Dependencies**: `JMK-402`, `JMK-403`, `JMK-404`, `JMK-405`
- **Scope**: Run the complete `1,456`-assertion golden test suite plus adversarial fuzz datasets (collinear matrices, zero-variance columns, extreme scales `1e-9` to `1e9`, heavy missingness) and document any intentional algorithmic deviations.
- **Likely files**: `mobile-full-kotlin/shared/src/jvmTest/`, QA parity report.
- **Acceptance Criteria**:
  1. 100% of included `jmv` modules pass golden tolerance checks with zero silent wrong numbers (`NaN` or explicit warning notice shown on singular matrices).

### `JMK-502`: Coroutine Worker Cancellation, Heap Profiling & Battery/Thermal Benchmark on Exynos 1380
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JMK-304`, `JMK-402`
- **Scope**: Profile ART memory allocations, GC pause times, coroutine cancellation latency, and CPU thermal throttling during heavy `efa` parallel analysis, `cfa`, and Bayesian MCMC runs on Samsung Galaxy Tab S10 Lite (`6 GB` RAM profile).
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../`, `[[tasks/executive-summary-full-kotlin]]`.
- **Acceptance Criteria**:
  1. Peak Android app heap stays under `450 MB` on 10,000 x 100 datasets and records measured figures in `[[tasks/executive-summary-full-kotlin]]`.

### `JMK-503`: Sideload `targetSdk 35+` APK Build & Galaxy Tab S10 Lite S Pen/Layout QA
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `QA (@Yuihirawasa) / Mobile` | **Dependencies**: `JMK-301`, `JMK-502`
- **Scope**: Package R8-minified signed release APK (`targetSdk 35+`), verify offline sideload install on Android 15+ (Samsung Auto Blocker guidance), and execute full portrait, landscape, split-screen, touch, and S Pen QA on Galaxy Tab S10 Lite (`1320x2112`).
- **Likely files**: `mobile-full-kotlin/androidApp/build.gradle.kts`, QA report.
- **Acceptance Criteria**:
  1. Release APK installs offline, runs every analysis in airplane mode with zero network permissions required, and passes QA with zero P0/P1 defects.

### `JMK-504`: Bidirectional Desktop `.omv` Round-Trip Compatibility Verification
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `QA (@Yuihirawasa) / Core` | **Dependencies**: `JMK-104`, `JMK-501`
- **Scope**: Verify `.omv` files created in desktop jamovi `28.21.0.0` can be edited and re-analyzed on the Kotlin tablet app and reopened on desktop jamovi with preserved data, computed formulas, and result trees.
- **Likely files**: `mobile-full-kotlin/shared/src/commonTest/kotlin/.../formatio/`
- **Acceptance Criteria**:
  1. 20 representative multi-analysis `.omv` workbooks round-trip Desktop -> Tablet -> Desktop with zero data loss or corrupted Protobuf streams.

## Related pages
- [[tasks/backlog-full-kotlin]]
- [[tasks/executive-summary-full-kotlin]]
