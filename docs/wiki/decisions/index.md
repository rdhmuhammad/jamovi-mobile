# Decisions Index

**Summary**: Architecture Decision Records (ADRs) comparing the three candidate Jamovi Mobile plans.
**Sources**: Channel evaluations and repository verification (`2026-12-10`, `2026-12-11`).
**Last updated**: 2026-12-11

---

- [[decisions/adr-001-https-server-offload-kmp]] - Track 1 (Baseline): Offload R/CRAN/C++ engine to a dedicated HTTPS server and build a KMP mobile client.
- [[decisions/adr-002-pure-kmp-rewrite-full-kotlin]] - Track 2 (`-full-kotlin`): Rewrite UI, data store, file parsers, formula compute, and statistical solvers 100% in on-device Kotlin Multiplatform.
- [[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]] - Track 3 (`-electron-migration`): Keep Electron/Vue JS codebase, migrate Python/C/C++/R to TypeScript + WebAssembly (`readstat.wasm` + `WebR`), and wrap Android with Capacitor v9.
- [[tasks/executive-assessment-plan-comparison]] - Side-by-side executive decision matrix across all three ADRs.

## Related pages
- [[index]]
