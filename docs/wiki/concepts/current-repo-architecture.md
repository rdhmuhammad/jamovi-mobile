# Current Repository Architecture

**Summary**: `D:\personal\jamovi-mobile` is a jamovi `28.21.0.0` (commit `1d95e11a`) checkout with zero Android code and local Hugging Face Spaces Docker adjustments on port `7860`.
**Sources**: `version`, `git log`, `git diff`, `Dockerfile`, `docker-compose.yaml`, `docker/deps-Dockerfile`, `electron/`, `server/`, `engine/`, `client/`, `jmv/`, `plots/`, `readstat/`, `i18n/`, `jamovi-compiler/` (inspected `2026-12-10` and `2026-12-11`).
**Last updated**: 2026-12-11

---

## Subsystems & Measured Scope

| Subsystem | Repo Path | Verified Scope | Role in Current Stack |
| :--- | :--- | :--- | :--- |
| Desktop Electron Shell | `electron/app/` | 7 files (`1,831` lines: `main.js` `740`, `tmp.js` `518`, `preload.js` `214`, `ini.js` `173`, `splash.html` `156`, `os-tmpdir.js` `21`, `package.json` `9`) | Spawns Python `serverExe`, exposes `window.electronAPI` (`28` members), and runs `webContents.printToPDF` |
| Web Client | `client/` | 307 code files (`67,220` lines excl. `lib/`, `tests/`, `assets/`; only 7 files check `host.isElectron`) | Vue `3.5` / Vite `8.3` / TypeScript spreadsheet, 3-origin iframe UI (`main`, `analysisui`, `resultsview`), `protobufjs` `5.0.3`, `jszip` `3.10.2` |
| Python Server | `server/jamovi/server/` | 90 `.py`/`.proto` files (`16,797` lines) + `core/` (`1,563`) + `common/` (`3,388`); includes `formatio/` (`13` files, `2,134` lines) and `compute/` (`11` files, `1,763` lines) | `aiohttp` HTTP/WebSocket server, session manager, 61 spreadsheet compute functions (`3` using `numpy`/`scipy`), `.omv`/CSV/XLSX I/O |
| C++ Engine | `engine/` | 18 files (`1,688` lines) | Spawned subprocess bridging `nanomsg` + Boost `mmap` + `RInside`/`Rcpp` |
| Statistical Analyses | `jmv/`, `plots/`, `jmvcore/` | `jmv/R/` (`31,369` lines, `28` `.a.yaml`, `0` `.src.js`), `plots/R/` (`6,957` lines, `6` `.a.yaml`, `0` `.src.js`), `jmvcore/` (`9,214` lines) | Statistical tests (`1,456` `expect_*` assertions in `jmv/tests/testthat/`) and `ggplot2` plots |
| CRAN Runtime | `docker/deps-Dockerfile`, `docker/r-base-Dockerfile` | R `4.6.0`, TinyTeX, Pandoc `3.9.0.2`, 215 CRAN packages + `jmvReadWrite` | C/C++/Fortran statistical solvers (`lavaan`, `BayesFactor`, `afex`, `emmeans`, `lme4`, etc.) |
| File Parsers | `readstat/` | 1,866 files (`837,593` lines) | C `ReadStat`/`librdata` bindings for `.sav`, `.zsav`, `.dta`, `.sas7bdat`, `.xpt` |
| Compiler & i18n | `jamovi-compiler/`, `i18n/` | `jamovi-compiler/` (`11,547` lines Node.js), `i18n/` (`86,641` lines) | Compiles `.a.yaml`/`.u.yaml`/`.r.yaml` specs and localization JSON |

## Local Uncommitted Changes Observed (`2026-12-10`)
- `README.md`: Added YAML frontmatter (`sdk: docker`, `app_port: 7860`).
- `Dockerfile`: Added multi-stage container build targeting `jamovi/jamovi-deps:28.1`, exposing port `7860`, setting `JAMOVI_SESSION_EXPIRES=0`, `JAMOVI_ALLOW_ARBITRARY_CODE=false`, `JAMOVI_LISTEN_PORT=7860`, and path-separated origins (`$H`, `$H/analyses`, `$H/results`).
- `server/jamovi/server/server.py`: Uses `conf.get('listen_port') or port_a` when starting path-separated `TCPSite`.

## Related pages
- [[concepts/jamovi-server-protocol]]
- [[concepts/kotlin-on-device-architecture-full-kotlin]]
- [[concepts/electron-js-wasm-architecture-electron-migration]]
- [[tasks/executive-assessment-plan-comparison]]
