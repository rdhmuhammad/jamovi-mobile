# Phase 4 Backlog: YAML-to-Compose Analysis Forms & Results Viewer

**Summary**: Auto-generate native Compose option forms for all 28 `jmv` and 6 `plots` modules and render `AnalysisResponse` tables, plots, and notices (`2027-01-25` to `2027-03-01`).
**Sources**: `jmv/jamovi/*.a.yaml`, `*.u.yaml`, `plots/jamovi/*.a.yaml`, `client/analysisui/main.ts`, `client/resultsview/create.ts`, `table.ts` (`2026-12-10`).
**Last updated**: 2026-12-23

---

## Tasks

### `JM-401` — Gradle YAML-to-Kotlin Codegen (`*.a.yaml` + `*.u.yaml` + `i18n`)
- **Status**: `Done` (`2026-12-23`) | **Priority**: `P0` | **Owner**: `Mobile (Tooling)` | **Dependencies**: `JM-105` (`Done`)
- **Scope**: Build a Kotlin/Gradle generator parsing `jmv/jamovi/*.a.yaml`, `*.u.yaml`, `0000.yaml`, and `plots/jamovi/*` (all `0` `.src.js` files) plus `i18n/json` into typed option defaults, `AnalysisOptions` Protobuf mappers, and UI layout trees.
- **Likely files**: [`JamoviYamlCodegenPlugin.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/build-logic/src/main/kotlin/org/jamovi/mobile/codegen/JamoviYamlCodegenPlugin.kt), [`JamoviPoParser.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/build-logic/src/main/kotlin/org/jamovi/mobile/codegen/JamoviPoParser.kt), [`AnalysisOptionsCodec.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/analysis/AnalysisOptionsCodec.kt), [`AnalysisSpecModels.kt`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonMain/kotlin/org/jamovi/mobile/shared/analysis/AnalysisSpecModels.kt)
- **Acceptance Criteria**:
  1. Codegen succeeds across all 28 `jmv` and 6 `plots` specs with zero manual edits per analysis. — *Verified via `:shared:generateJamoviYaml`, `:shared:compileKotlinJvm`, `:shared:compileDebugKotlinAndroid`, and [`AnalysisYamlCodegenTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonTest/kotlin/org/jamovi/mobile/shared/analysis/AnalysisYamlCodegenTest.kt) (`28` `jmv` + `6` `scatr` = `34` analyses + `.po` i18n catalogs; `25/25` `:shared:testDebugUnitTest`).*
  2. Generated `AnalysisOptions` serialize to identical Protobuf payloads as `client/main/optionspb.ts`. — *Verified byte-for-byte in [`AnalysisYamlCodegenTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/commonTest/kotlin/org/jamovi/mobile/shared/analysis/AnalysisYamlCodegenTest.kt) (incl. `arrayify` nested lists & maps) and end-to-end against live Docker R `jmv::ttestIS` on `Tooth Growth.sav` (`t≈1.915, df=58.0`) in [`Phase4LiveYamlCodegenIntegrationTest`](file:///home/antigravity/rdhmuhammad/jamovi-mobile/mobile/shared/src/jvmTest/kotlin/org/jamovi/mobile/shared/live/Phase4LiveYamlCodegenIntegrationTest.kt) (`28/28` `:shared:jvmTest`).*

### `JM-402` — Compose Analysis Controls & Variable Assignment UI
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-303` (`Done`), `JM-401` (`Done`)
- **Scope**: Implement Compose tablet controls matching `jamovi-compiler` schemas (`VariableSupplier`, `VariablesListBox`, `CheckBox`, `RadioButton`, `ComboBox`, `TextBox`, `CollapseBox`, `enable`/`filter` expressions) with touch + S-Pen ergonomics.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../ui/analysis/`
- **Acceptance Criteria**:
  1. Independent Samples T-Test, One-Way ANOVA, Repeated Measures ANOVA, Linear Regression, and CFA options can be configured and trigger `AnalysisRequest` (`INIT`/`RUN`).

### `JM-403` — Native Compose `ResultsView` (Tables, Groups, Arrays, Notices, Syntax)
- **Status**: `Todo` | **Priority**: `P0` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-202`
- **Scope**: Render `ResultsElement` Protobuf trees natively in Compose: `ResultsTable` (grouped headers, `Format` bitflags, footnotes, symbols, `sortKey`), `ResultsGroup`, `ResultsArray`, `ResultsNotice`, `ResultsText`, `ResultsSyntax` (R syntax), and `Reference` citations.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../ui/results/`
- **Acceptance Criteria**:
  1. Tables with multi-row headers, `p`-value footnotes, and APA citations match desktop `client/resultsview/table.ts` semantics without horizontal overflow clipping on 1320x2112 portrait/landscape.

### `JM-404` — Plot Rendering (`ResultsImage`/`ResultsSvg`) & Sandboxed HTML Fallback
- **Status**: `Todo` | **Priority**: `P1` | **Owner**: `Mobile (UI)` | **Dependencies**: `JM-403`
- **Scope**: Fetch and display server-rendered plot assets (`/{instance_id}/{analysis_id}/res/{resource_id}`) with pinch-zoom and image/SVG share export; wrap `ResultsHtml` and rich-text annotations in a restricted WebView panel.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../ui/results/`
- **Acceptance Criteria**:
  1. `plots` and `jmv` diagnostic plots load cleanly over authenticated HTTPS and export as PNG/SVG.

### `JM-405` — Custom-JS `.jmo` Module Guard / WebView Fallback
- **Status**: `Todo` | **Priority**: `P2` | **Owner**: `Mobile (KMP)` | **Dependencies**: `JM-402`
- **Scope**: Detect modules outside pure-YAML (`ui/*.src.js` executed via `new Function(...)` in `client/analysisui/main.ts`) and either render a clear fallback badge or load `analysisui.html` inside an authenticated WebView pane.
- **Likely files**: `mobile/shared/src/commonMain/kotlin/.../ui/analysis/`
- **Acceptance Criteria**:
  1. Opening a third-party module with custom JS never crashes the Compose UI and either falls back cleanly or notifies the user.

## Related pages
- [[tasks/backlog]]
- [[patterns/kmp-yaml-codegen-and-proto]]
- [[tasks/phases/phase-5-offline-hardening-qa]]
