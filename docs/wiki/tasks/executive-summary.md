# Executive Summary View — Task Management

**Summary**: Program-level view of the Jamovi Mobile (HTTPS Dedicated Server + KMP Client) roadmap, ongoing backlog status, risks, and minimum 1-user server specifications.
**Sources**: `[[decisions/adr-001-https-server-offload-kmp]]`, `[[concepts/jamovi-server-protocol]]`, `[[tasks/backlog]]`, Docker Hub `jamovi/jamovi:28.0` / `2.7.4` tags (`2026-12-10`).
**Last updated**: 2026-12-30

---

## 1. Program Status Snapshot

- **Architecture**: Reused Linux `jamovi/jamovi` statistical server over HTTPS/WSS + KMP Compose Multiplatform tablet client (`[[decisions/adr-001-https-server-offload-kmp]]`).
- **Overall Progress**: `19 / 22` tasks `Done` (`86%`: Phase 1 `5/5` + Phase 2 `4/4` + Phase 3 `4/4` + Phase 4 `5/5` + Phase 5 `1/4` [`JM-501`] complete; public domain ACME TLS deferred to production setup).
- **Estimated Delivery Window**: ~14 weeks (`2026-12-14` to `2027-03-22`), Inference assuming 2 full-time engineers with AI coding assistance.

| Phase | Target Window (Inference) | Tasks (Done / Total) | Status | Critical Gate / Blocker |
| :--- | :--- | :---: | :--- | :--- |
| Phase 1: Server HTTPS Gateway & Protobuf | `2026-12-14` -> `2027-01-04` | `5 / 5` | `Done` | Verified on Linux Docker (`82/82` `pytest`, Caddy `tls internal` HTTPS/WSS, `.sav`/`.omv` persistence); public domain ACME TLS deferred to production setup |
| Phase 2: KMP Network Core & `.omv` Cache | `2026-12-28` -> `2027-01-25` | `4 / 4` | `Done` | Verified (`17/17` `:shared:jvmTest`, `16/16` `:shared:testDebugUnitTest`, `:composeApp:assembleDebug`, live Docker `Phase2LiveServerIntegrationTest`) |
| Phase 3: Compose Data Grid & Var Editor | `2027-01-11` -> `2027-02-15` | `4 / 4` | `Done` | Verified (`JM-301`..`JM-304`, `38/38` `:shared:jvmTest` w/ live `Tooth Growth.sav`, `33/33` `:shared:testDebugUnitTest`, `14M` APK) |
| Phase 4: YAML Forms & Results Viewer | `2027-01-25` -> `2027-03-01` | `5 / 5` | `Done` | `JM-401`..`JM-405` verified (`42/42` `:shared:jvmTest` w/ live R models, `scatr::scat` HTTPS PNG plots & `.jmo` guard, `36/36` `:shared:testDebugUnitTest`, `14M` APK) |
| Phase 5: Offline Queue, Hardening & QA | `2027-02-22` -> `2027-03-22` | `1 / 4` | `In Progress (`JM-502` / `JM-503` Next)` | `JM-501` verified (`42/42` `:shared:jvmTest` live `.omv` offline parse + reconnect edit replay); needs `JM-502` soak test & Tab S10 Lite hardware QA (`JM-503`/`JM-504`) |

## 2. Ongoing Backlog Watchlist (Next Actions)
- **Up Next (All Dependencies Done)**: `JM-502` (Server Memory, Engine Limit & Concurrency Soak Testing) and `JM-503` (Sideload APK Packaging & Galaxy Tab S10 Lite QA Pass).
- **Production deployment follow-ups (deferred per user instruction)**:
  1. Set `JAMOVI_PUBLIC_HOST=<domain>` and `JAMOVI_TLS_MODE=<email>` on the production host for public ACME TLS (`JM-101` production cutover).
  2. Confirm production user count (`1 user` personal vs multi-user classroom) & `JAMOVI_MAX_SESSIONS` sizing on target VM.
  3. Choose whether production server image adds headless Chromium/WeasyPrint (`JAMOVI_PDF_BACKEND=auto`) or relies on built-in pure-Python `%PDF-1.4` / Android client print (`501 client_pdf_delegated`).

---

## 3. Infrastructure Note: Minimum Server Requirement (1 User Only)

If the dedicated server expects **only 1 user**, you avoid multi-container orchestration (`JM-103` simplifies to single-user bearer auth + persistent volume), **but the jamovi runtime still needs real Linux VM headroom** because it runs Ubuntu + Python + R `4.6.0` + `215` CRAN packages + C++ `jamovi-engine` subprocesses.

| Resource | Absolute Minimum (Tuned 1-User) | Recommended Baseline (1-User Smooth) | Basis & Verification Status |
| :--- | :--- | :--- | :--- |
| **CPU** | **1 vCPU** (`x86_64` or `arm64`) | **2 vCPUs** (`x86_64` or `arm64`) | **Verified**: `docker/r-base-Dockerfile` & `jamovi-Dockerfile` support both `amd64` and `arm64`. **Inference**: 1 vCPU works sequentially, while 2 vCPUs keep `aiohttp` + TLS proxy responsive while an R engine computes. |
| **RAM** | **2 GB RAM** (+ **1 to 2 GB swap**) *only if patched to 1–2 engine slots* | **4 GB RAM** (supports default `Scheduler(1, 3)` + heavy models) | **Measured (`2026-12-17`)**: Built image (`1.09 GB` unpacked) measured `~155 MB` RSS (`873 MB` VSZ) for `python3` server + `~186 MB` RSS (`1,127 MB` VSZ) active / `~167 MB` RSS (`977 MB` VSZ) idle per `jamovi-engine` under `single_user` (`2` engines = `~509 MB` RSS total for `jmv::descriptives`), and `~76 MB` RSS (`722 MB` VSZ) idle for `minimal` (`1` engine). **Important**: `JAMOVI_MEMORY_LIMIT_ENGINE` (`RLIMIT_AS`) must be `>= 2048–3072 MB` (default updated to `3072`) because `1024 MB` `RLIMIT_AS` fails loading `RProtoBuf`. Heavy `lavaan`/`BayesFactor` runs remain to be profiled in `JM-502`. |
| **Storage** | **10 GB SSD** (tight single-image floor) | **20 GB SSD** (safe for updates, logs & `.omv` files) | **Verified**: Built `jamovi-mobile-jamovi:latest` image reports `1.09 GB` content size (`docker images`); Docker Hub `jamovi/jamovi:28.0` (`linux/arm64`) compressed is **924.97 MB** (`2.7.4` `linux/amd64` **866.73 MB**). **Inference**: >=10 GB SSD needed for OS + swap + Caddy + `.omv` volumes (20 GB comfortable). |

### Single-User Optimization Checklist (To Fit on a 2 GB RAM / 10–20 GB SSD VPS)
1. **Reduce `Scheduler(1, 3)` to `Scheduler(1, 1)`** via `JAMOVI_SERVER_PROFILE=single_user` (`2` engines) or `minimal` (`1` engine) — verified in Linux Docker `ps`.
2. **Set Linux memory caps & cloud dataset limits**: Keep `JAMOVI_MEMORY_LIMIT_ENGINE=3072` (virtual `RLIMIT_AS` headroom for R + `RProtoBuf`), optionally set `JAMOVI_MEMORY_LIMIT_SESSION`, and use `JAMOVI_MODE=cloud` (`maxRows=10000`, `maxColumns=100`, `permissions_max_file_storage=100` MB).
3. **Add 1 to 2 GB swap + persistent volume**: Mount `/data/jamovi` (`jamovi_storage`) on a persistent volume so container updates preserve `.omv` projects (`JM-104` verified across container recreation).
4. **Verify via `JM-502` soak test**: Profile peak RSS/CPU under heavy `.sav`/`.omv` + `lavaan` + `BayesFactor` concurrency workloads.

---

## Related pages
- [[tasks/backlog]]
- [[decisions/adr-001-https-server-offload-kmp]]
- [[concepts/jamovi-server-protocol]]
