# AGENTS.md — library/ink/ (':library:ink')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/ink/` + allowed shared modules. Do not root-scan.

- Gradle: :library:ink / dir: library/ink/
- Package roots present: (pure-Kotlin ink engine, canvas view, and serialization — one package)
- Entry files: InkCanvasView.kt (no MainActivity/Route — library)
- Deps: (none)
- Metadata: metadata_data/library-ink.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Pure-Kotlin pressure-sensitive stylus/finger ink engine — `InkCanvasView` capture, `InkCanvasRenderer` rendering, `StrokeGeometry` smoothing/ribbon generation, `InkEraser` segment hit-testing, and `InkSerialization` persistence. Used by `:notes` and `:photos`.
**How to use:** Embed `InkCanvasView`, render offscreen via `InkCanvasRenderer`, and persist strokes via `InkSerialization`; keep stroke data alongside the app's model, not in the view.
**Entry points:** `InkTypes.kt` → `StrokeGeometry.kt` → `InkCanvasRenderer.kt` → `InkCanvasView.kt` → `InkSerialization.kt`.
**Gotchas:** Palm rejection and stylus telemetry vary by device — test pressure/tilt curves with a hardware stylus when tuning brush feel.

## Key files
- com/vayunmathur/library/ink/InkTypes.kt — `InkBrush`, `InkBrushFamily`, `InkStroke`, `InkStrokeInput`, `InkBoundingBox`, `CanvasTextElement`
- com/vayunmathur/library/ink/StrokeGeometry.kt — centripetal Catmull-Rom smoothing, pressure/velocity width modulation, variable-width ribbon polygons
- com/vayunmathur/library/ink/InkCanvasRenderer.kt — `Canvas` renderer with per-stroke `Path` caching and brush-family styling
- com/vayunmathur/library/ink/InkCanvasView.kt — Compose `InkCanvasView` with incremental bitmap caching and low-latency live stroke overlay
- com/vayunmathur/library/ink/InkEraser.kt — exact segment-distance hit-testing for stroke erasing and selection
- com/vayunmathur/library/ink/InkSerialization.kt — backward-compatible JSON/byte serialization and `translate`

## Verify (this module only)
```
./gradlew :library:ink:testDevUnitTest
./gradlew :library:ink:lint
./gradlew :library:ink:ktlintCheck
```
