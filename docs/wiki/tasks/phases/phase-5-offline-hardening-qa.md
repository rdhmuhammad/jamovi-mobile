# Phase 5 Backlog: Offline Queue, Server Hardening & Tab S10 Lite QA

**Summary**: Add offline viewing/edit queueing, soak-test server limits, package the sideloaded `targetSdk 35+` APK, and complete Galaxy Tab S10 Lite QA (`2027-02-22` to `2027-03-22`).
**Sources**: `server/jamovi/server/permissions.py`, `engine.py`, `__main__.py`, `jmv/tests/testthat/` (`2026-12-10`).
**Last updated**: 2026-12-30

---

## Tasks

### `JM-501` — Offline Cached `.omv` Viewer & Reconnect Sync Banner
- **Status**: `Done` (`2026-12-30`) | **Priority**: `P1` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JM-203` (`Done`), `JM-204` (`Done`), `JM-403` (`Done`)
- **Scope**: Allow opening previously synced `.omv` snapshots and viewing cached tables/plots offline, showing a clear "Offline: edits queued / analyses require server connection" banner until HTTPS/WSS returns.
- **Likely files**: [`PlatformFileStorage.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/files/PlatformFileStorage.kt) (`readZipEntries`), [`SessionCacheStore.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/files/SessionCacheStore.kt), [`OmvArchiveReader.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/offline/OmvArchiveReader.kt), [`OfflineSyncQueue.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/offline/OfflineSyncQueue.kt), [`DataSetGridStore.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/datagrid/DataSetGridStore.kt), [`AnalysisSessionStore.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/analysis/AnalysisSessionStore.kt), [`JamoviWorkspaceState.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/composeApp/src/commonMain/kotlin/org/jamovi/mobile/JamoviWorkspaceState.kt), [`App.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/composeApp/src/commonMain/kotlin/org/jamovi/mobile/App.kt)
- **Acceptance Criteria**:
  1. Enabling airplane mode still allows browsing recently opened datasets and results without crashes, and reconnects cleanly when Wi-Fi resumes. — *Verified via [`OmvOfflineAndQueueTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonTest/kotlin/org/jamovi/mobile/shared/offline/OmvOfflineAndQueueTest.kt) (`36/36` `:shared:testDebugUnitTest`), [`Phase5LiveOfflineAndPlotIntegrationTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/jvmTest/kotlin/org/jamovi/mobile/shared/live/Phase5LiveOfflineAndPlotIntegrationTest.kt) exporting live `Tooth Growth.sav` `.omv`, disconnecting, opening offline (`4.20`, `Vitamin C`, plot PNG, cached `scatr::scat` results), queuing edit `99.5`, and replaying cleanly after reconnect (`42/42` `:shared:jvmTest`), plus `:composeApp:assembleDebug` (`14M` APK).*

### `JM-502` — Server Memory, Engine Limit & Concurrency Soak Testing
- **Status**: `Done` (`2026-12-30`) | **Priority**: `P0` | **Owner**: `Backend / QA` | **Dependencies**: `JM-103` (`Done`), `JM-104` (`Done`)
- **Scope**: Benchmark `jamovi.server` under single-user (`2 GB` tuned / `4 GB` standard) and multi-user container limits using `memory_limit_engine`, `memory_limit_session`, `analysis_duration_limit`, and `permissions_max_rows`/`permissions_max_columns` with heavy `lavaan`, `BayesFactor`, and `anovaRM` runs.
- **Likely files**: [`engine.py`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/server/jamovi/server/engine.py) (`limit_analyses_duration` fallback), [`permissions.py`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/server/jamovi/server/permissions.py) (`None`/empty string fallback), [`docker-compose.yaml`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/docker-compose.yaml), [`test_limits_and_soak.py`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/server/jamovi/tests/test_limits_and_soak.py), [`Phase5ServerSoakAndLimitsIntegrationTest.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/jvmTest/kotlin/org/jamovi/mobile/shared/live/Phase5ServerSoakAndLimitsIntegrationTest.kt).
- **Acceptance Criteria**:
  1. Measured peak RSS, CPU, and disk usage are documented in `[[tasks/executive-summary]]` (replacing inferred sizing estimates). — *Measured `2026-12-30`: `minimal` (`--memory=2g`) `644.4 MiB` cgroup `memory.peak`; compose `single_user` soak `896.2 MiB` / `950.9 MiB` cgroup `memory.peak`, `232.68%` burst CPU; `default` 4-engine (`--memory=4g`, `4` concurrent sessions / `12` analyses) `1,673.8 MiB` cgroup `memory.peak`; image `4.13 GB`, `/data/jamovi` `36 KB`.*
  2. Oversized jobs hit graceful timeout/memory errors without OOM-crashing the host VM. — *Verified via `86/86` in-container `pytest`, `44/44` `:shared:jvmTest` (`500`-row `BayesFactor` `4829 ms`, `lavaan` CFA `1965 ms`, `anovaRM` `1816 ms`, `4`-session concurrent soak `5308 ms`, live `maxRows=10000`/`maxColumns=100` rejection), plus isolated container limit probes (`1s` timeout -> `"exceeded the current time limits"` + `2.0 s` recovery; `1200 MB` `RLIMIT_AS` -> `"hitting a resource limit"` with gateway HTTP 200), `36/36` `:shared:testDebugUnitTest`, and `:composeApp:assembleDebug` (`14M` APK).*

### `JM-503` — Sideload APK Packaging & Galaxy Tab S10 Lite QA Pass
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `QA (@Yuihirawasa) / Mobile` | **Dependencies**: `JM-302` (`Done`), `JM-404` (`Done`), `JM-501` (`Done`)
- **Scope**: Build signed release APK (`targetSdk 35+`, `arm64-v8a` optimized), verify sideload installation on Android 15+ (including Samsung One UI Auto Blocker flow), and run full touch, S Pen, split-screen, and rotation QA on Samsung Galaxy Tab S10 Lite (`1320x2112`).
- **Likely files**: `mobile/androidApp/build.gradle.kts`, QA checklist report.
- **Acceptance Criteria**:
  1. APK size is verified compact (no bundled R/Python runtime) and installs cleanly via sideloading on Tab S10 Lite.
  2. QA sign-off checklist passes with zero P0/P1 layout, input, or crash bugs.

### `JM-504` — Cross-Stack Numerical & Visual Parity Verification
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `QA (@Yuihirawasa) / Backend` | **Dependencies**: `JM-403` (`Done`), `JM-502` (`Done`)
- **Scope**: Run representative datasets (`.csv`, `.sav`, `.omv`) across `ttestIS`, `anova`, `anovaRM`, `linReg`, `pca`, `cfa`, and `plots` through the KMP tablet client against the HTTPS server and verify displayed values, footnotes, and plots match desktop `jamovi` v28.21.
- **Likely files**: `jmv/tests/testthat/`, QA parity matrix.
- **Acceptance Criteria**:
  1. 100% numeric and structural match between KMP `ResultsView` and desktop `jamovi` on all benchmarked analyses.

## Related pages
- [[tasks/backlog]]
- [[tasks/executive-summary]]
