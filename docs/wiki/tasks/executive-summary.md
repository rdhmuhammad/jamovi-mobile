# Executive Summary View — Task Management

**Summary**: Program-level view of the Jamovi Mobile (HTTPS Dedicated Server + KMP Client) roadmap, ongoing backlog status, risks, and minimum 1-user server specifications.
**Sources**: `[[decisions/adr-001-https-server-offload-kmp]]`, `[[concepts/jamovi-server-protocol]]`, `[[tasks/backlog]]`, Docker Hub `jamovi/jamovi:28.0` / `2.7.4` tags (`2026-12-10`).
**Last updated**: 2026-12-11

---

## 1. Program Status Snapshot

- **Architecture**: Reused Linux `jamovi/jamovi` statistical server over HTTPS/WSS + KMP Compose Multiplatform tablet client (`[[decisions/adr-001-https-server-offload-kmp]]`).
- **Overall Progress**: `2 / 22` tasks `Done` (`9%`: `JM-102`, `JM-105`), plus `3` Phase 1 tasks (`JM-101`, `JM-103`, `JM-104`) in `In Review / QA` awaiting Linux Docker / domain TLS verification.
- **Estimated Delivery Window**: ~14 weeks (`2026-12-14` to `2027-03-22`), Inference assuming 2 full-time engineers with AI coding assistance.

| Phase | Target Window (Inference) | Tasks (Done / Total) | Status | Critical Gate / Blocker |
| :--- | :--- | :---: | :--- | :--- |
| Phase 1: Server HTTPS Gateway & Protobuf | `2026-12-14` -> `2027-01-04` | `2 / 5` | `In Progress` | `JM-102` & `JM-105` `Done`; `JM-101`, `JM-103`, `JM-104` `In Review / QA` pending Linux Docker build, live `jamovi-engine` spawn check & live domain TLS |
| Phase 2: KMP Network Core & `.omv` Cache | `2026-12-28` -> `2027-01-25` | `0 / 4` | `Pending` | Depends on `JM-101` live TLS verification (`JM-102` & `JM-105` ready) |
| Phase 3: Compose Data Grid & Var Editor | `2027-01-11` -> `2027-02-15` | `0 / 4` | `Pending` | Depends on `JM-202` |
| Phase 4: YAML Forms & Results Viewer | `2027-01-25` -> `2027-03-01` | `0 / 5` | `Pending` | Confirm whether custom-`.src.js` `.jmo` modules are required in v1 (`JM-405`) |
| Phase 5: Offline Queue, Hardening & QA | `2027-02-22` -> `2027-03-22` | `0 / 4` | `Pending` | Needs `JM-502` real RAM/CPU soak measurements and Tab S10 Lite hardware QA |

## 2. Ongoing Backlog Watchlist (Next Actions)
- **Finish Phase 1 Linux/Docker host checks (`In Review / QA`)**: Build `docker compose` on a Linux/Docker host with a public domain to close `JM-101` (`curl -I https://<domain>/version` & live `wss://` upgrade), `JM-103` (real `jamovi-engine` subprocess count + `test_readstat.py`), and `JM-104` (container stop/restart persistence + optional headless Chromium PDF verification).
- **Start next once `JM-101` live TLS passes**: `JM-201` (Ktor HTTPS REST Client) and `JM-401` (Gradle YAML-to-Kotlin codegen, whose `JM-105` dep is now `Done`).
- **Remaining architectural watch items**:
  1. Confirm production deployment user count (`1 user` personal vs multi-user classroom) & `JAMOVI_MAX_SESSIONS` sizing on target VM.
  2. Choose whether production server image adds headless Chromium/WeasyPrint (`JM_PDF_BACKEND=auto`) or relies on built-in PDF / Android client print (`501 client_pdf_delegated`).

---

## 3. Infrastructure Note: Minimum Server Requirement (1 User Only)

If the dedicated server expects **only 1 user**, you avoid multi-container orchestration (`JM-103` simplifies to single-user bearer auth + persistent volume), **but the jamovi runtime still needs real Linux VM headroom** because it runs Ubuntu + Python + R `4.6.0` + `215` CRAN packages + C++ `jamovi-engine` subprocesses.

| Resource | Absolute Minimum (Tuned 1-User) | Recommended Baseline (1-User Smooth) | Basis & Verification Status |
| :--- | :--- | :--- | :--- |
| **CPU** | **1 vCPU** (`x86_64` or `arm64`) | **2 vCPUs** (`x86_64` or `arm64`) | **Verified**: `docker/r-base-Dockerfile` & `jamovi-Dockerfile` support both `amd64` and `arm64`. **Inference**: 1 vCPU works sequentially, while 2 vCPUs keep `aiohttp` + TLS proxy responsive while an R engine computes. |
| **RAM** | **2 GB RAM** (+ **1 to 2 GB swap**) *only if patched to 1–2 engine slots* | **4 GB RAM** (supports default `Scheduler(1, 3)` + heavy models) | **Verified**: `session.py` line 109 hardcodes `Scheduler(1, 3)` (`4` `jamovi-engine` R processes) unless patched; `engine.py` / `__main__.py` support `memory_limit_engine` / `memory_limit_session`. **Inference**: 4 R engines + Python (`numpy`/`scipy`/`ReadStat`) + `lavaan`/`BayesFactor` spikes risk OOM on <2 GB and want 4 GB unpatched. |
| **Storage** | **10 GB SSD** (tight single-image floor) | **20 GB SSD** (safe for updates, logs & `.omv` files) | **Verified**: Docker Hub `jamovi/jamovi:28.0` (`linux/arm64`) compressed size is **924.97 MB** (`2.7.4` `linux/amd64` is **866.73 MB**); `permissions.py` cloud cap defaults to **100 MB** session files. **Inference**: Uncompressed container layers (~2.2–3.0 GB) + Linux OS + TLS proxy + swap + Docker pull/upgrade headroom require >=10 GB (20 GB comfortable). |

### Single-User Optimization Checklist (To Fit on a 2 GB RAM / 10–20 GB SSD VPS)
1. **Reduce `Scheduler(1, 3)` to `Scheduler(1, 1)`** in `server/jamovi/server/session.py` (cuts concurrent `jamovi-engine` R subprocesses from 4 down to 2 or 1 — tracked in `JM-103`).
2. **Set Linux memory caps & cloud dataset limits**: Configure `JAMOVI_MEMORY_LIMIT_ENGINE`, `JAMOVI_MEMORY_LIMIT_SESSION`, and `JAMOVI_MODE=cloud` (`maxRows=10000`, `maxColumns=100`, `permissions_max_file_storage=100` MB) to stop one large `BayesFactor` or dataset from OOM-killing the server (tracked in `JM-502`).
3. **Add 1 to 2 GB swap + persistent volume**: Mount `/home/user/Documents` or spool storage on a persistent disk outside the container layer so updates do not erase `.omv` projects (`JM-104`).
4. **Verify via `JM-502` soak test**: Actual RSS/CPU numbers under real `.sav`/`.omv` workloads must be measured once the container is running; figures above remain architectural inferences until measured.

---

## Related pages
- [[tasks/backlog]]
- [[decisions/adr-001-https-server-offload-kmp]]
- [[concepts/jamovi-server-protocol]]
