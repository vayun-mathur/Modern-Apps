# AGENTS.md — games/pipes/ (':games:pipes')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/pipes/` + allowed shared modules. Do not root-scan.

_Install: ./install games/pipes (release by default)._
- Gradle: :games:pipes / dir: games/pipes/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:work
- Metadata: metadata_data/games-pipes.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Numberlink-style pipe connection — connect colors to fill the board; packs + levels + shared daily board. 100% offline.
**Game shape:** `ui/` adaptive board + pack/level/daily/settings screens → `platform/PipesViewModel` → `domain/` board rules + progress codec + generator + solver → `data/` prefs + pack loader + stats/progress repos; dailies via `:library:work`; achievements via :library's `AchievementsManager` → `:sdk:games` → hub.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/PackScreen.kt` / `ui/LevelScreen.kt` / `ui/DailyLevelScreen.kt` / `ui/GameScreen.kt` → `platform/PipesViewModel.kt`.
**Gotchas:**
- Daily boards derive from the epoch day — same date must yield the same board on every device.
- `LevelPack.ensureLoaded(context)` parses bundled `assets/packs/*.json` on `Dispatchers.IO` and publishes `LevelPack.packsFlow`; `LevelPack.init(context)` stays synchronous for unit tests.
- All screens adapt to `WindowWidthClass` / `DesktopMaxWidthContainer` (multi-column pack cards, wider level grids, balanced tablet board/side panel) while keeping compact phone layouts intact.

## Key files
### Root — entry + navigation
- com/vayunmathur/games/pipes/MainActivity.kt
- com/vayunmathur/games/pipes/Navigation.kt
- com/vayunmathur/games/pipes/Route.kt
### data/ + domain/ — prefs, levels, rules, generation
- com/vayunmathur/games/pipes/data/PipesPrefs.kt — DataStore preferences owner (`pipes_colorblind`) with documented defaults and corruption recovery
- com/vayunmathur/games/pipes/data/PipeModels.kt — board/pack models, non-throwing JSON decoder (`parsePackJson`), and `LevelPack.packsFlow` / `ensureLoaded`
- com/vayunmathur/games/pipes/data/CompletedLevelsRepository.kt — per-level best scores and total-pipes counter (`level_stats`)
- com/vayunmathur/games/pipes/data/ProgressRepository.kt — capped in-progress board persistence (`pipes_progress`, max 30 levels) with corruption recovery
- com/vayunmathur/games/pipes/domain/BoardState.kt — pure `BoardState`, `BoardEdits`, and `BoardStatus`
- com/vayunmathur/games/pipes/domain/StrokeRules.kt — pure path extension, completion, and bridge straight-through validation
- com/vayunmathur/games/pipes/domain/ProgressCodec.kt — pure compact JSON codec for `SavedProgress`
- com/vayunmathur/games/pipes/domain/LevelGenerator.kt — carve-cover generator with `PipesDifficulty` tiers (CASUAL/STANDARD/EXPERT shaping flow length, turn rate, flow count and anti-greedy pressure), seeded split points, solver-verified UNIQUE boards, and `PipesLevelMetrics`/`generateSeeded` for deterministic generation. Harder tiers steer carves off edges, away from their start and alongside rival flows, then reject levels whose greedy fraction, interior-endpoint fraction or decoy adjacencies miss the tier gates. Generation is bounded per tier (500/1000/1200 attempts) and is an offline asset tool, never a runtime path
- com/vayunmathur/games/pipes/domain/GreedySolver.kt — deterministic no-backtracking greedy simulator (edge endpoints first, forced/uncontested extensions, same-flow corridors); `GreedyResult.filledFraction`/`solved` score how much of a level the greedy edge strategy fills
- com/vayunmathur/games/pipes/domain/NumberlinkSolver.kt — ZDD frontier solver classifying board uniqueness
- com/vayunmathur/games/pipes/domain/DailyLevels.kt — date-seeded 5-level daily pack selector
### platform/ — ViewModel + achievements
- com/vayunmathur/games/pipes/platform/PipesViewModel.kt
- com/vayunmathur/games/pipes/platform/PipesUiContract.kt
- com/vayunmathur/games/pipes/platform/PipesAchievementsManager.kt
- com/vayunmathur/games/pipes/platform/AppBackupAgent.kt
### ui/ — board, packs, daily, settings
- com/vayunmathur/games/pipes/ui/GameBoardScreen.kt
- com/vayunmathur/games/pipes/ui/GameBoard.kt
- com/vayunmathur/games/pipes/ui/BoardGeometry.kt
- com/vayunmathur/games/pipes/ui/BoardCellSemantics.kt
- com/vayunmathur/games/pipes/ui/GameScreen.kt
- com/vayunmathur/games/pipes/ui/LevelScreen.kt
- com/vayunmathur/games/pipes/ui/PackScreen.kt
- com/vayunmathur/games/pipes/ui/PackListScreen.kt
- com/vayunmathur/games/pipes/ui/DailyLevelScreen.kt
- com/vayunmathur/games/pipes/ui/SettingsPage.kt
- com/vayunmathur/games/pipes/ui/SettingsScreen.kt
- com/vayunmathur/games/pipes/ui/PipeRenderer.kt
- com/vayunmathur/games/pipes/ui/PipeColors.kt
- com/vayunmathur/games/pipes/ui/Theme.kt
- com/vayunmathur/games/pipes/ui/components/LevelThumbnail.kt

## Verify (this module only)
```
./gradlew :games:pipes:compileDevKotlin :games:pipes:lint :games:pipes:lintVitalRelease :games:pipes:testDevUnitTest
./gradlew :games:pipes:detekt :games:pipes:ktlintCheck
./gradlew :games:pipes:checkMetadata
```
