# Jamovi Mobile: Agent Instructions & LLM Wiki

## Project Context
- **Repository**: `D:\personal\jamovi-mobile` (fork/checkout of `jamovi` v28.21.0.0, commit `1d95e11a`, with local Docker/HF port `7860` server adaptation).
- **Target Device**: Samsung Galaxy Tab S10 Lite (ARM64 Exynos 1380, 6/8 GB RAM, 128/256 GB storage, 10.9-inch 1320x2112 display with S Pen, Android 15+).
- **Distribution**: Sideloaded APK outside Google Play (`targetSdk 35+` recommended).
- **Candidate Architectures under Comparison** (see `[[tasks/executive-assessment-plan-comparison]]`):
  1. **Track 1 (Unsuffixed baseline)**: **HTTPS Dedicated Server + KMP Mobile Client** (`[[decisions/adr-001-https-server-offload-kmp]]`, tasks `JM-101`..`JM-504`).
  2. **Track 2 (`-full-kotlin` suffix)**: **Full On-Device Pure Kotlin Multiplatform Rewrite** (`[[decisions/adr-002-pure-kmp-rewrite-full-kotlin]]`, tasks `JMK-101`..`JMK-504`).
  3. **Track 3 (`-electron-migration` suffix)**: **Keep Electron/Vue + Migrate Non-Electron Code (Python/C/C++/R) to TypeScript & WebAssembly (`readstat.wasm` + `WebR`) + Capacitor Android Shell** (`[[decisions/adr-003-migrate-to-electron-js-wasm-electron-migration]]`, tasks `JME-101`..`JME-504`).
- **Git Safety**: Never run destructive git commands or change branch/history without explicit user approval.

---

# LLM Wiki

A persistent, interlinked knowledge base maintained by AI agents (based on Andrej Karpathy's LLM Wiki pattern).

## Folder Structure & Context Suffixes

| Folder / File | Purpose | Ownership |
| :--- | :--- | :--- |
| `docs/raw/` | Immutable user-authored source docs and requirements | Human only (never edit) |
| `docs/raw/tasks/` | User-authored raw task specifications (`TASK-xxx.md`) | Human only (never edit) |
| `docs/wiki/tasks/executive-assessment-plan-comparison.md` | Master 3-plan comparison & goal-fit decision matrix | AI Agents |
| `docs/wiki/**/*` (unsuffixed task/ADR files) | Track 1 (`HTTPS Server + KMP`): `executive-summary.md`, `backlog.md`, `phase-1..5`, `JM-xxx` | AI Agents |
| `docs/wiki/**/*-full-kotlin.md` | Track 2 (`Full Kotlin Rewrite`): `executive-summary-full-kotlin.md`, `backlog-full-kotlin.md`, `phase-1..5-*-full-kotlin.md`, `JMK-xxx` | AI Agents |
| `docs/wiki/**/*-electron-migration.md` | Track 3 (`Electron + JS/Wasm Migration`): `executive-summary-electron-migration.md`, `backlog-electron-migration.md`, `phase-1..5-*-electron-migration.md`, `JME-xxx` | AI Agents |
| `docs/wiki/index.md` | Grouped table of contents for all three tracks in the wiki | AI Agents |
| `docs/wiki/log.md` | Append-only chronological record of wiki operations | AI Agents |

## Ingest Workflow (Raw -> Wiki)

When a new source document is added to `docs/raw/`:
1. Read the full source document without modifying `docs/raw/`.
2. Create or update relevant pages in `docs/wiki/concepts/`, `docs/wiki/decisions/`, or `docs/wiki/patterns/` (using `-full-kotlin` or `-electron-migration` suffixes when specific to those tracks).
3. Connect pages with path-qualified wiki-links (e.g., `[[concepts/jamovi-server-protocol]]`).
4. Update `docs/wiki/index.md` with grouped entries and one-line summaries.
5. Append a dated line to `docs/wiki/log.md`.

## Page Format

Every wiki page (except `index.md` and `log.md`) uses this header:

```markdown
# Page Title

**Summary**: One to two sentences describing this page.
**Sources**: Raw files, repo paths, or verified external docs this page draws from.
**Last updated**: YYYY-MM-DD

---
...
## Related pages
- [[relative/wiki/link]]
```

## Question Answering & Lint

- Read `docs/wiki/index.md` first when answering architecture or backlog questions, then verify cited code paths directly.
- Never turn assumptions into verified facts; label verified repo/doc claims separately from inferences.
- When asked to lint the wiki: check broken `[[links]]`, orphan pages, stale claims against code, missing `index.md` entries, and format compliance.

## Task Management Rules

- **Source of truth**: Once the user locks in one of the three plans in `[[tasks/executive-assessment-plan-comparison]]`, use that track's `backlog*.md`, `phases/phase-*.md`, and `executive-summary*.md` (plus the OpenBot `jamovi_mobile_tasks` table) as the active execution board.
- **User raw tasks**: Any markdown file placed in `docs/raw/tasks/` is immutable; ingest it into the active track's backlog and phase file.
- **Executing a task (`JM-xxx` / `JMK-xxx` / `JME-xxx`)**:
  1. Read the task specification and verify all dependencies are `Done`.
  2. Move the task to **In Progress** in the track's `backlog*.md` and `executive-summary*.md` (and sync `jamovi_mobile_tasks`).
  3. Implement the work and satisfy all observable **Acceptance Criteria**.
  4. Verify via actual tests/commands/QA checks before marking **Done**; never mark `Done` from code writing alone.
  5. Update status to **Done** in `backlog*.md`, the phase file, `executive-summary*.md`, and append an entry to `docs/wiki/log.md`.
