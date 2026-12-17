# Phase 4 Backlog: Pure-Kotlin Statistical Solvers, Tier 1 & Tier 2 (Full Kotlin Rewrite)

**Summary**: Rewrite `jmv/R/` (`31,369` lines) and its underlying CRAN numerical routines in pure Kotlin, split into Tier 1 Core 14 tests and Tier 2 advanced solvers (`2027-03-01` to `2027-11-01`).
**Sources**: `jmv/R/`, `jmvcore/R/`, `docker/deps-Dockerfile`, `Kotlin/multik` (`0.3.1`), `Oremif/kstats` (`0.5.0`) (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JMK-401`: Core Math & Distribution Primitives (`Multik` + `kstats` + Non-Central Distributions)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Stats (Kotlin)` | **Dependencies**: `JMK-102`, `JMK-103`
- **Scope**: Assemble the pure-Kotlin numerical foundation atop `Multik` (`QR`, `SVD`, `Cholesky`, `eigen`) and `kstats` (`t`, `F`, `chi-square`, `normal`, `binomial`), adding accurate Kotlin ports of non-central `t`/`F` CDFs (for Cohen's `d` and `eta^2` CIs), Studentized range `ptukey`/`qtukey`, Shapiro-Wilk (`SWilk`), and exact Fisher/Mann-Whitney p-values.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../stats/math/`
- **Acceptance Criteria**:
  1. Distribution CDF/quantile accuracy matches R `stats` within `1e-7` across tail probabilities (`1e-12` to `1 - 1e-12`).

### `JMK-402`: Tier 1 Core 14 Statistical Analyses (Core MVP Target ~`2027-05-17`)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Stats (Kotlin)` | **Dependencies**: `JMK-401`
- **Scope**: Implement and verify 14 foundational `jmv` analyses in pure Kotlin: `descriptives`, `ttestOneS`, `ttestIS` (Student, Welch, Mann-Whitney, Levene, Shapiro-Wilk), `ttestPS`, `corrMatrix`, `corrPart`, `contTables` (`chi^2`, Fisher exact, odds ratio, Cramer's `V`), `contTablesPaired` (McNemar), `propTest2`, `propTestN`, `anovaOneW` (Welch + Fisher + Games-Howell/Tukey), `linReg` (OLS, VIF, Cook's distance, Durbin-Watson), `logRegBin` (IRLS), and `reliability` (Cronbach's `alpha`, McDonald's `omega` basic).
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../stats/tier1/`
- **Acceptance Criteria**:
  1. Passes 100% of `JMK-102` R golden assertions for all 14 Tier 1 modules, including case weights and missing-value exclusions (`listwise`/`per-analysis`).

### `JMK-403`: Factorial & Repeated-Measures ANOVA + `emmeans` Post-Hoc Solver (`afex`/`car` Port)
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Stats (Kotlin)` | **Dependencies**: `JMK-402`
- **Scope**: Implement Type I/II/III Sums of Squares (`anova`, `ancova`, `manova`), Repeated-Measures `anovaRM` (Mauchly's sphericity test, Greenhouse-Geisser and Huynh-Feldt `epsilon` corrections), non-parametric Kruskal-Wallis / Friedman (`anovaNP`, `anovaRMNP`), and estimated marginal means (`emmeans`) with Tukey/Scheffe/Bonferroni/Holm contrasts.
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../stats/anova/`
- **Acceptance Criteria**:
  1. Matches R `afex` + `car` + `emmeans` golden fixtures across unbalanced designs, covariates, and within-between interactions within `1e-5`.

### `JMK-404`: PCA, EFA (`psych` Rotations), Multinomial & Ordinal Regression (`MASS::polr` / `nnet`)
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Stats (Kotlin)` | **Dependencies**: `JMK-401`
- **Scope**: Implement Principal Component Analysis (`pca`) and Exploratory Factor Analysis (`efa`: minimum residual, ML, principal axis; Bartlett's sphericity, KMO, parallel analysis Monte Carlo eigenvalues; orthogonal `varimax`/`quartimax` and oblique `oblimin`/`promax` `GPArotation` solvers), plus multinomial logistic (`logRegMulti`), ordinal proportional-odds (`logRegOrd` BFGS), and log-linear regression (`logLinear`).
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../stats/multivariate/`
- **Acceptance Criteria**:
  1. Factor loadings, uniquenesses, rotation matrices, and ordinal thresholds match `psych`, `MASS::polr`, and `nnet::multinom` golden tests within `1e-4`.

### `JMK-405`: Structural Equation Modeling / CFA (`lavaan` Subset) & Bayesian Solvers (`BayesFactor` Port)
- **Status**: `Todo` | **Priority**: `P2` | **Owner**: `Stats (Kotlin)` | **Dependencies**: `JMK-404`
- **Scope**: Build constrained multivariate normal ML / FIML covariance-structure optimizer for Confirmatory Factor Analysis (`cfa`: parameter table, identification constraints, asymptotic Delta-method SEs, CFI/TLI/RMSEA/SRMR fit indices, modification indices) plus JZS / Jeffreys-Zellner-Siow adaptive quadrature & MCMC Bayes factor solvers (`BayesFactor` equivalents for t-tests, contingency tables, correlation, ANOVA, and regression).
- **Likely files**: `mobile-full-kotlin/shared/src/commonMain/kotlin/.../stats/cfa/`, `bayes/`
- **Acceptance Criteria**:
  1. Converges to R `lavaan::cfa` and `BayesFactor` golden test results on all `jmv` test suites without numerical divergence or mobile ANRs.

## Related pages
- [[tasks/backlog-full-kotlin]]
- [[patterns/kotlin-golden-tests-and-solvers-full-kotlin]]
- [[tasks/phases/phase-5-parity-packaging-qa-full-kotlin]]
