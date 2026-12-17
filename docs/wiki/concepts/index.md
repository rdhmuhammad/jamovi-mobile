# Concepts Index

**Summary**: Reusable architecture, runtime, and protocol explanations across all three Jamovi Mobile candidate plans.
**Sources**: Repository inspection and official platform docs (`2026-12-10`, `2026-12-11`).
**Last updated**: 2026-12-11

---

- [[concepts/current-repo-architecture]] - Verified desktop subsystem breakdown (`electron/`, `client/`, `server/`, `engine/`, `jmv/`, `readstat/`), line counts, and local modifications.
- [[concepts/jamovi-server-protocol]] - Track 1 (`HTTPS Server + KMP`): HTTP routes, `jamovi.proto` WebSocket RPC, `Scheduler(1, 3)` R engines, and server production gaps.
- [[concepts/kotlin-on-device-architecture-full-kotlin]] - Track 2 (`-full-kotlin`): Consolidating all four desktop runtimes into an on-device pure Kotlin Multiplatform runtime and CRAN solver gap inventory.
- [[concepts/electron-js-wasm-architecture-electron-migration]] - Track 3 (`-electron-migration`): Keeping `electron/` + `client/` while migrating Python, C `ReadStat`, C++ `engine/`, and R to TypeScript + WebAssembly (`readstat.wasm` + `WebR`) + Capacitor v9 on Android.

## Related pages
- [[index]]
