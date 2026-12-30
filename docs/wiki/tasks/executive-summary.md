# Executive Summary View — Task Management

**Summary**: Program-level view of the Jamovi Mobile (HTTPS Dedicated Server + KMP Client) roadmap, ongoing backlog status, risks, and minimum 1-user server specifications.
**Sources**: `[[decisions/adr-001-https-server-offload-kmp]]`, `[[concepts/jamovi-server-protocol]]`, `[[tasks/backlog]]`, Docker Hub `jamovi/jamovi:28.0` / `2.7.4` tags (`2026-12-10`).
**Last updated**: 2026-12-30

---

## 1. Program Status Snapshot

- **Architecture**: Reused Linux `jamovi/jamovi` statistical server over HTTPS/WSS + KMP Compose Multiplatform tablet client (`[[decisions/adr-001-https-server-offload-kmp]]`).
- **Overall Progress**: `20 / 22` tasks `Done` (`91%`: Phase 1 `5/5` + Phase 2 `4/4` + Phase 3 `4/4` + Phase 4 `5/5` + Phase 5 `2/4` [`JM-501`, `JM-502`] complete; `JM-503` & `JM-504` queued for physical Galaxy Tab S10 Lite hardware QA; public domain ACME TLS deferred to production setup).
- **Estimated Delivery Window**: ~14 weeks (`2026-12-14` to `2027-03-22`), Inference assuming 2 full-time engineers with AI coding assistance.

| Phase | Target Window (Inference) | Tasks (Done / Total) | Status | Critical Gate / Blocker |
| :--- | :--- | :---: | :--- | :--- |
| Phase 1: Server HTTPS Gateway & Protobuf | `2026-12-14` -> `2027-01-04` | `5 / 5` | `Done` | Verified on Linux Docker (`82/82` `pytest`, Caddy `tls internal` HTTPS/WSS, `.sav`/`.omv` persistence); public domain ACME TLS deferred to production setup |
| Phase 2: KMP Network Core & `.omv` Cache | `2026-12-28` -> `2027-01-25` | `4 / 4` | `Done` | Verified (`17/17` `:shared:jvmTest`, `16/16` `:shared:testDebugUnitTest`, `:composeApp:assembleDebug`, live Docker `Phase2LiveServerIntegrationTest`) |
| Phase 3: Compose Data Grid & Var Editor | `2027-01-11` -> `2027-02-15` | `4 / 4` | `Done` | Verified (`JM-301`..`JM-304`, `38/38` `:shared:jvmTest` w/ live `Tooth Growth.sav`, `33/33` `:shared:testDebugUnitTest`, `14M` APK) |
| Phase 4: YAML Forms & Results Viewer | `2027-01-25` -> `2027-03-01` | `5 / 5` | `Done` | `JM-401`..`JM-405` verified (`42/42` `:shared:jvmTest` w/ live R models, `scatr::scat` HTTPS PNG plots & `.jmo` guard, `36/36` `:shared:testDebugUnitTest`, `14M` APK) |
| Phase 5: Offline Queue, Hardening & QA | `2027-02-22` -> `2027-03-22` | `2 / 4` | `In Progress (`JM-503` / `JM-504` on Device)` | `JM-501` & `JM-502` verified (`86/86` `pytest`, `44/44` `:shared:jvmTest` incl. live soak & limit probes, `36/36` `:shared:testDebugUnitTest`, `14M` APK); `JM-503` & `JM-504` queued for physical Tab S10 Lite hardware QA |

## 2. Ongoing Backlog Watchlist (Next Actions)
- **Up Next (All Dependencies Done — Physical Device Required)**: `JM-503` (Sideload APK Packaging & Galaxy Tab S10 Lite QA Pass) and `JM-504` (Cross-Stack Numerical & Visual Parity Verification), to be executed on the physical Galaxy Tab S10 Lite device.
- **Production deployment follow-ups (deferred per user instruction)**:
  1. Set `JAMOVI_PUBLIC_HOST=<domain>` and `JAMOVI_TLS_MODE=<email>` on the production host for public ACME TLS (`JM-101` production cutover).
  2. Confirm production user count (`1 user` personal vs multi-user classroom) & `JAMOVI_MAX_SESSIONS` sizing on target VM.
  3. Choose whether production server image adds headless Chromium/WeasyPrint (`JAMOVI_PDF_BACKEND=auto`) or relies on built-in pure-Python `%PDF-1.4` / Android client print (`501 client_pdf_delegated`).

---

## 3. Infrastructure Note: Minimum Server Requirement (1 User Only)

If the dedicated server expects **only 1 user**, you avoid multi-container orchestration (`JM-103` simplifies to single-user bearer auth + persistent volume), **but the jamovi runtime still needs real Linux VM headroom** because it runs Ubuntu + Python + R `4.6.0` + `215` CRAN packages + C++ `jamovi-engine` subprocesses.

| Resource | Absolute Minimum (Tuned 1-User) | Recommended Baseline (1-User Smooth / Multi-Engine) | Basis & Verification Status |
| :--- | :--- | :--- | :--- |
| **CPU** | **1 vCPU** (`x86_64` or `arm64`) | **2 vCPUs** (`x86_64` or `arm64`) | **Measured (`2026-12-30`) & Verified**: `docker/r-base-Dockerfile` & `jamovi-Dockerfile` build for `amd64`/`arm64`. Live `Phase5ServerSoakAndLimitsIntegrationTest` burst CPU peaked at `232.68%` (multi-core parallel R) with `caddy` at `2.40%` CPU; idle CPU is `0.00%` for both containers. |
| **RAM** | **2 GB RAM** (+ **1 GB swap** recommended headroom) with `minimal` (`1` engine) | **4 GB RAM** (supports `single_user` 2-engine or `default` 4-engine + concurrent `BayesFactor`/`lavaan`) | **Measured (`2026-12-30` cgroup v2 & `ps`)**: Idle `jamovi` uses `104.7 MiB` (`python3` RSS `143.2 MiB` / VSZ `628.4 MiB`) + `caddy` `11.32 MiB`. Under strict `--memory=2g` cgroup (`JAMOVI_SERVER_PROFILE=minimal`, `JAMOVI_MEMORY_LIMIT_ENGINE=2048`), `500`-row `BayesFactor` (`3.33 s`) + `lavaan` CFA (`1.81 s`) + `anovaRM` (`1.35 s`) peaked at **`644.4 MiB` cgroup `memory.peak`** (`jamovi-engine` RSS `510.5 MiB` / VSZ `1,596.5 MiB`, `python3` RSS `175.3 MiB`). Under default compose `single_user` (`2` engines, `JAMOVI_MEMORY_LIMIT_ENGINE=3072`) running heavy soak + `4` concurrent sessions (`12` analyses in `5.31 s`), container memory peaked at **`896.2 MiB` (`950.9 MiB` cgroup `memory.peak`)** (`engine #1` `511.5 MiB` RSS / `1,597 MiB` VSZ; `engine #2` `234.5 MiB` RSS / `1,153.6 MiB` VSZ; `python3` `177.7 MiB` RSS; `caddy` `12.68 MiB`). Under strict `--memory=4g` cgroup (`JAMOVI_SERVER_PROFILE=default`, `4` engines, `4` concurrent sessions / `12` analyses in `16.10 s`), cgroup `memory.peak` hit **`1,673.8 MiB` (`1.63 GiB`)** (`4` engines at `274.9–487.9 MiB` RSS each + `python3` `225.0 MiB` RSS). **Important**: Keep `JAMOVI_MEMORY_LIMIT_ENGINE` (`RLIMIT_AS`) at `2048–3072 MB` (`1200 MB` hits R limit on `BayesFactor`; `512 MB` hits OpenBLAS startup failure; both recover cleanly without crashing the Python gateway). |
| **Storage** | **10 GB SSD** (tight single-image floor) | **20 GB SSD** (safe for OS, updates, logs & `.omv` volumes) | **Measured (`2026-12-30`)**: `jamovi-mobile-jamovi:latest` local Docker image size is `4.13 GB` (`docker images`; `/usr/lib/jamovi` server tree `35M`), with `/data/jamovi` session storage at `36 KB` after soak (`28 KB` idle). Docker Hub compressed `jamovi/jamovi:28.0` (`arm64`) is `924.97 MB` (`2.7.4` `amd64` `866.73 MB`). At least `10 GB` SSD is required for base OS + Docker image layers + Caddy + `.omv` volume (`20 GB` recommended). |

### Single-User Optimization Checklist (To Fit on a 2 GB RAM / 10–20 GB SSD VPS)
1. **Use `JAMOVI_SERVER_PROFILE=minimal` (`1` engine) or `single_user` (`2` engines)**: Verified under strict `2 GB` Docker cgroup (`644.4 MiB` peak for `minimal`; `950.9 MiB` peak for `single_user`).
2. **Set Linux memory, duration & dataset limits**: Keep `JAMOVI_MEMORY_LIMIT_ENGINE=2048`–`3072` (virtual `RLIMIT_AS` headroom for R `BayesFactor` + `lavaan` `~1.6 GB` VSZ), optionally set `JAMOVI_MEMORY_LIMIT_SESSION`, `JAMOVI_ANALYSIS_DURATION_LIMIT` / `JAMOVI_LIMIT_ANALYSES_DURATION` (`1s` tested -> clean timeout + `2.0 s` `Descriptives` recovery), and `JAMOVI_MODE=cloud` (`permissions_max_rows=10000`, `permissions_max_columns=100`, `permissions_max_file_storage=100` MB).
3. **Mount persistent storage**: Map `/data/jamovi` (`jamovi_storage`) on a persistent volume so container updates preserve `.omv` projects (`JM-104` verified across container recreation).
4. **Physical device validation remaining (`JM-503`, `JM-504`)**: Sideload release APK verification and cross-stack desktop parity sign-off on Samsung Galaxy Tab S10 Lite.

---

## Related pages
- [[tasks/backlog]]
- [[decisions/adr-001-https-server-offload-kmp]]
- [[concepts/jamovi-server-protocol]]
