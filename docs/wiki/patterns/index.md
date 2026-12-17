# Patterns Index

**Summary**: Implementation, code-generation, and runtime bridging patterns for all three Jamovi Mobile architecture tracks.
**Sources**: `jamovi.proto`, `jamovi-compiler/`, `jmv/`, `plots/`, `electron/app/`, `client/` (`2026-12-10`, `2026-12-11`).
**Last updated**: 2026-12-11

---

- [[patterns/kmp-yaml-codegen-and-proto]] - Track 1 (`HTTPS Server + KMP`): Generating Kotlin Square Wire Protobuf models and Compose analysis screens from jamovi schemas.
- [[patterns/kotlin-golden-tests-and-solvers-full-kotlin]] - Track 2 (`-full-kotlin`): Extracting `1,456` R `testthat` golden fixtures to verify pure-Kotlin `Multik`/`kstats` solvers and `.omv` ZIP compatibility.
- [[patterns/electron-api-shim-and-webr-vfs-electron-migration]] - Track 3 (`-electron-migration`): Bridging `window.electronAPI` to Capacitor Android, replacing localhost WebSockets with Worker `MessagePort`, and mounting `jmv` in `WebR` VFS.

## Related pages
- [[index]]
