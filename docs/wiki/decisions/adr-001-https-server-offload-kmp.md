# ADR-001: Dedicated HTTPS Statistical Server + KMP Mobile Client

**Summary**: Keep the R/Python/C++ statistical backend on a dedicated Linux HTTPS server and rewrite only the mobile client in Kotlin Multiplatform + Compose Multiplatform.
**Sources**: Repository audit, Samsung Galaxy Tab S10 Lite target constraints, sideload distribution constraint, Docker Hub `jamovi/jamovi` tags (`2026-12-10`).
**Last updated**: 2026-12-10

---

## Context
- Target hardware: Samsung Galaxy Tab S10 Lite (ARM64 Exynos 1380, 6/8 GB RAM, Android 15+, S Pen).
- Distribution: Outside Google Play (direct APK sideloading).
- Technical constraints verified in repo and Android docs:
  1. Statistical tests live in R `4.6.0` + `215` CRAN packages + `jmvReadWrite` + Fortran BLAS/LAPACK (`libgfortran5`), driven by C++ `jamovi-engine` (`nanomsg` + `mmap`) and Python `aiohttp`.
  2. Android NDK lacks Fortran; Android 10+ W^X (`execve`) and Android 12+ phantom process killer break desktop/Termux subprocess bundling unless using a fragile custom-prefix `targetSdk 28` bootstrap.
  3. Rewriting all 28 `jmv` + 6 `plots` analyses (`lavaan`, `BayesFactor`, `afex`/`emmeans`) and `.sav` parsing in pure Kotlin was estimated at 12 to 13 months even with AI tools.

## Decision
1. **Dedicated Linux Server (Reused)**: Run `jamovi/jamovi` (`Dockerfile` + `server/` + `engine/` + `R` + `jmv`/`plots`) on Linux behind a TLS reverse proxy, auth gateway, and per-user session isolation.
2. **KMP Mobile Client (Rewritten + Spec Reused)**: Build a `targetSdk 35+` Android tablet app in Kotlin Multiplatform (`Compose Multiplatform`, `Ktor` HTTPS/WSS client, `Square Wire` Protobuf bindings generated from `jamovi.proto`, and Compose forms generated from `.a.yaml`/`.u.yaml` specs).

## Consequences
- **Positive**: 100% statistical and `.sav`/`.omv` parity from day one; small Android APK; avoids Android W^X and phantom process limits; faster AI-assisted delivery (~3 to 4 months estimated for 2 engineers).
- **Negative / Risks**: Requires internet access for analyses; introduces server hosting cost and dataset privacy/compliance duties; requires wrapping `server.py` with TLS, auth, session isolation, persistent storage, and non-Electron PDF export.

## Related pages
- [[concepts/jamovi-server-protocol]]
- [[patterns/kmp-yaml-codegen-and-proto]]
- [[tasks/executive-summary]]
