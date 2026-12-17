# `window.electronAPI` Shim, In-Worker `ComsMessage` & WebR VFS Pattern (Electron Migration Track)

**Summary**: Implementation patterns for running `client/` without a Python server by bridging `window.electronAPI` across Electron and Capacitor Android, routing `ComsMessage` to a TypeScript Worker, and mounting `jmv` inside WebR.
**Sources**: `electron/app/preload.js`, `electron/app/main.js`, `client/main/host.ts`, `client/main/coms.ts`, `engine/`, WebR `0.6.2-dev` Mounting Filesystem Data docs, Capacitor `v9` docs (`2026-12-11`).
**Last updated**: 2026-12-11

---

## 1. Cross-Shell `window.electronAPI` Adapter (Electron + Capacitor Android)
- `electron/app/preload.js` (`214` lines) exposes `28` properties/methods on `window.electronAPI` (`isElectron`, `version`, `showOpenDialog`, `showSaveDialogExternal`, `copyToClipboard`, `pasteFromClipboard`, `openUrl`, `openFile`, `exportFile`, `zoom`, window controls), consumed primarily through `client/main/host.ts`.
- On **Android (Capacitor v9)**, an injected preload script implements the exact same `window.electronAPI` interface backed by Capacitor native plugins:
  - `showOpenDialog` / `showSaveDialogExternal` / `exportFile` -> Android Storage Access Framework (`Intent.ACTION_OPEN_DOCUMENT` / `ACTION_CREATE_DOCUMENT`).
  - `copyToClipboard` / `pasteFromClipboard` -> Android `ClipboardManager` (text + HTML + PNG data URLs).
  - `convert-to-pdf` (`electron/app/main.js` line `576` `webContents.printToPDF`) -> Android `WebView.createPrintDocumentAdapter()` writing directly to PDF.
  - Desktop-only window frame calls (`minimizeWindow`, `maximizeWindow`, `constructMenu`) become safe no-ops or map to a mobile top app bar.

## 2. Replacing Localhost WebSockets with Worker `MessagePort` Transport
- `client/main/coms.ts` encodes/decodes `jamovi.proto` (`ComsMessage`) using `protobufjs` (`5.0.3`).
- Instead of opening `ws://127.0.0.1:<port>/{instance_id}/coms` to Python `aiohttp`, a 60-line transport adapter in `coms.ts` sends `Uint8Array` `ComsMessage` frames over `MessagePort` directly to the migrated **TypeScript Server Worker** (`ts-server.worker.ts`).
- Binary dataset windows (`DataSetRR`), `.omv` `JSZip` serialization, and 61-function formula recalculation run off the main UI thread inside `ts-server.worker.ts`, preventing spreadsheet scroll jank.

## 3. Replacing C++ `jamovi-engine` with `WebR` + Emscripten VFS (`webr::mount`)
- Build-time Docker pipeline compiles `jmv`, `jmvcore`, `plots`, and required `repo.r-wasm.org` CRAN packages into Emscripten `.data` filesystem images (`core-jmv.data` for fast startup + lazy-mounted `advanced-cran.data` for `lavaan`/`BayesFactor`).
- At runtime, a dedicated **WebR Worker** initializes `WebR`, mounts the VFS image via `webr::mount(mountpoint = "/jamovi-lib", source = "...")`, prepends `.libPaths("/jamovi-lib")`, and runs an R harness replacing `engine/`'s C++ `RInside` loop:
  - Receives `AnalysisOptions` JSON/Protobuf from `ts-server.worker.ts`.
  - Instantiates `jmv::<analysis>Class$new(options = ..., data = ...)`, executes `$run()`, extracts plot PNG/SVG temp files from Emscripten `/tmp`, and serializes the `ResultsGroup` tree back into `AnalysisResponse` bytes.

## Related pages
- [[concepts/electron-js-wasm-architecture-electron-migration]]
- [[tasks/phases/phase-1-ts-server-port-electron-migration]]
- [[tasks/phases/phase-3-webr-engine-vfs-electron-migration]]
- [[tasks/phases/phase-4-tablet-ui-capacitor-shim-electron-migration]]
