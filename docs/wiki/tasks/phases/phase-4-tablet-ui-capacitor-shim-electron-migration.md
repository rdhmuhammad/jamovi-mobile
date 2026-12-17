# Phase 4 Backlog: Tablet Touch/S-Pen UI Refactor & Capacitor Android Shell (Electron Migration)

**Summary**: Package the unified JS + Wasm jamovi app onto Android 15+ (`targetSdk 35+`) using Capacitor v9 with a `window.electronAPI` bridge, and adapt `client/` (`67,220` LOC) for Galaxy Tab S10 Lite touch and S Pen ergonomics (`2027-03-08` to `2027-05-03`).
**Sources**: `electron/app/preload.js` (`214` LOC), `client/main/host.ts`, `client/index.html`, `client/main/tableview.ts`, Capacitor `v9` Android docs (`2026-12-11`).
**Last updated**: 2026-12-11

---

## Tasks

### `JME-401`: Scaffold Capacitor v9 Android App (`@capacitor/android`, `targetSdk 35+`, `COOP`/`COEP` Asset Loader)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile / Web` | **Dependencies**: `JME-105`
- **Scope**: Initialize `@capacitor/android` (`v9`, API `26+`, `targetSdk 35+`) serving the Vite-built `client/` + `ts-server` + `.wasm`/`.data` assets via `WebViewAssetLoader` with `Cross-Origin-Opener-Policy: same-origin` and `Cross-Origin-Embedder-Policy: require-corp` headers so WebR `SharedArrayBuffer` worker channels work offline.
- **Likely files**: `capacitor.config.ts`, `android/` Gradle project.
- **Acceptance Criteria**:
  1. `crossOriginIsolated === true` inside Android System WebView on Android 15+, and both `ts-server` and `WebR` workers boot offline without CORS or mixed-content errors.

### `JME-402`: Implement `window.electronAPI` Android Polyfill (SAF File Dialogs, Clipboard, `PrintManager` PDF)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile / Web` | **Dependencies**: `JME-401`
- **Scope**: Implement a Capacitor native Kotlin plugin + preload script exposing the `window.electronAPI` contract expected by `client/main/host.ts` (`showOpenDialog`, `showSaveDialogExternal`, `exportFile` via Android SAF; rich text/HTML/image clipboard; `PrintManager` PDF export replacing Electron `webContents.printToPDF`; Android `ACTION_VIEW` intent handling `.omv`/`.sav`/`.csv` files).
- **Likely files**: `android/app/src/main/java/.../ElectronBridgePlugin.kt`, `client/main/host.ts`.
- **Acceptance Criteria**:
  1. Tapping Open, Save, Export PDF, and Copy Table/Image in `client/` on Galaxy Tab S10 Lite triggers native Android SAF, Clipboard, and PDF export without modifying downstream Vue views.

### `JME-403`: Add Responsive Tablet Viewport, Touch Targets & S-Pen Pointer Handling to `client/` Spreadsheet
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Web (UI)` | **Dependencies**: `JME-105`
- **Scope**: Add mobile `<meta name="viewport">` to `client/index.html`, replace desktop-only mouse/hover/right-click assumptions in `client/main/tableview.ts` and context menus with `PointerEvent` (`touch` + `pen` S Pen barrel/long-press context menu, drag-fill handles, `>=44dp` hit targets, soft-keyboard cell input avoidance).
- **Likely files**: `client/index.html`, `client/main/tableview.ts`, `client/common/`.
- **Acceptance Criteria**:
  1. Touch scrolling, S Pen cell selection, long-press context menus, and soft-keyboard numeric/formula entry work smoothly on `1320x2112` without unintended browser zoom or obscured cells.

### `JME-404`: Adapt 3-Pane Split Layout (`tableview`, `analysisui`, `resultsview`) for `1320x2112` Portrait/Landscape
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Web (UI)` | **Dependencies**: `JME-403`
- **Scope**: Refactor desktop `minWidth: 800` fixed 3-pane splitters so Landscape shows collapsible 2-pane (`Data` or `Options` + `Results`) and Portrait switches cleanly via a tablet segmented tab/drawer bar while keeping `framesg` iframe messaging intact.
- **Likely files**: `client/main/`, `client/analysisui/`, `client/resultsview/`.
- **Acceptance Criteria**:
  1. Rotating Galaxy Tab S10 Lite between Portrait, Landscape, and Samsung One UI Split-Screen View preserves active options and scroll state with zero clipped dialogs.

### `JME-405`: Sandboxed `.jmo` Wasm Add-On Loader & Native-Binary `.jmo` Compatibility Guard
- **Status**: `Todo` | **Priority**: `P2` | **Owner**: `Web / Wasm` | **Dependencies**: `JME-303`, `JME-401`
- **Scope**: Allow sideloading pure-R + custom `.src.js` `.jmo` modules into WebR VFS (`client/analysisui/main.ts` already runs `.src.js` natively!), while detecting and gracefully blocking `.jmo` packages that contain native desktop `.so`/`.dll` C/Fortran binaries not compiled for `wasm32`.
- **Likely files**: `ts-server/src/modules/`, `client/main/store/pagesideload.ts`.
- **Acceptance Criteria**:
  1. Pure-R `.jmo` add-ons with custom `.src.js` UI install and execute offline; native-binary `.jmo` files show a clear Wasm compatibility notice instead of crashing WebR.

## Related pages
- [[tasks/backlog-electron-migration]]
- [[patterns/electron-api-shim-and-webr-vfs-electron-migration]]
- [[tasks/phases/phase-5-wasm-tuning-packaging-qa-electron-migration]]
