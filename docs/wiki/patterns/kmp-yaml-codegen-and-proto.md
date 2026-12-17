# KMP Wire Protobuf & YAML Form Codegen Pattern

**Summary**: Reuse `jamovi.proto`, `*.a.yaml`, `*.u.yaml`, `i18n` JSON, and SVG icons instead of hand-coding 34 analysis forms and wire DTOs in Kotlin.
**Sources**: `server/jamovi/server/jamovi.proto`, `jamovi-compiler/README.md`, `jmv/jamovi/*.a.yaml`, `plots/jamovi/*.a.yaml`, `client/analysisui/main.ts`, Square Wire docs, Ktor docs (`2026-12-10`).
**Last updated**: 2026-12-10

---

## 1. Wire Contract Reuse (`jamovi.proto` -> Square Wire)
- `server/jamovi/server/jamovi.proto` (`725` lines) defines `ComsMessage`, `DataSetRR`, `AnalysisRequest`, `AnalysisResponse`, and `ResultsElement`.
- Square `Wire` Gradle plugin generates immutable Kotlin Multiplatform message classes and `ProtoAdapter` encoders/decoders directly into `commonMain`.
- `Ktor` Client (`WebSockets` plugin with `Frame.Binary`, `pingIntervalMillis`, `OkHttp` engine on Android) transports serialized `ComsMessage` bytes over `wss://<host>/{instance_id}/coms`.

## 2. Declarative UI Reuse (`*.a.yaml` / `*.u.yaml` -> Compose)
- Built-in `jmv` (`28` `.a.yaml`) and `plots` (`6` `.a.yaml`) contain **`0` `.src.js` custom event files**.
- A Gradle/Kotlin codegen task parses `*.a.yaml` (options/defaults/types) and `*.u.yaml` (layout controls: `VariableSupplier`, `VariablesListBox`, `CheckBox`, `RadioButton`, `TextBox`, `LayoutBox`, `enable` rules) into typed Kotlin option state + Compose UI bindings, paired with `i18n/json` strings.
- **Caveat for third-party `.jmo` modules**: External modules may bundle custom JS executed via `new Function(...)` in `client/analysisui/main.ts`. Native Compose forms should detect custom `.src.js` dependencies and either show an unsupported notice or route to a sandboxed WebView `analysisui` fallback.

## Related pages
- [[concepts/jamovi-server-protocol]]
- [[tasks/phases/phase-4-yaml-forms-results]]
