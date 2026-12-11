# AGENTS.md — games/sudoku/ (':games:sudoku')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/sudoku/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> games/sudoku (release by default)._
- Gradle: :games:sudoku / dir: games/sudoku/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: (none direct; achievements via :library)
- Metadata: metadata_data/games-sudoku.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Classic sudoku — 6×6/9×9/12×12 generated boards, exactly one solution each; pencil marks, hints, undo, classic & answer-mode (3 lives) play. 100% offline.
**Game shape:** `ui/` board + home → `platform/SudokuViewModel` (puzzle generation on `Dispatchers.Default`, async `achievements.json` and stats loading on `Dispatchers.IO`, debounced + `ON_PAUSE` in-progress save, `onCleared()` coroutine/achievements teardown) → `domain/` generator + solver + answer-mode rules → `data/` models + `SudokuDataStore` (DataStore with `ReplaceFileCorruptionHandler` and `SudokuProgressCodec`) + `SudokuStatsRepository` (lazy `GameStatsStore` over `sudoku_stats`). Achievements report via `:library`'s `AchievementsManager` → `:sdk:games` → hub.
**Layout & accessibility:** `HomeScreen` uses a single column inside `DesktopMaxWidthContainer` on Compact/Medium screens and a two-column setup + statistics layout (`960.dp` max width) on `Expanded` screens with `heading()` semantics on section titles and merged-descendant stat cards. `GameBoardScreen` uses a side-by-side controls + square board layout (capped at `1040.dp` container / `600.dp` board) whenever `isCompactHeight() || isExpandedWidth()`, and a stacked column (`520.dp` max width) otherwise. Action controls enforce `>=48.dp` touch targets with cleared decorative icon semantics and `ToggleableState` on Notes; `NumberPad` keys expose `Role.Button` and remaining-count `stateDescription`; mistake/conflict cells, `HeartsRow`, `HintsUsed`, and result overlays announce updates via `LiveRegionMode.Polite`.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/GameBoardScreen.kt` → `platform/SudokuViewModel.kt` → `domain/SudokuGenerator.kt`.
**Gotchas:** Unique-solution guarantee is the product — generator changes must pass the solver's uniqueness check.

## Key files
### Root — entry + navigation
- com/vayunmathur/games/sudoku/MainActivity.kt
- com/vayunmathur/games/sudoku/Navigation.kt
- com/vayunmathur/games/sudoku/Route.kt
### data/ + domain/ — models, persistence, stats, generation
- com/vayunmathur/games/sudoku/data/SudokuDataStore.kt
- com/vayunmathur/games/sudoku/data/SudokuModels.kt
- com/vayunmathur/games/sudoku/data/SudokuStatsRepository.kt
- com/vayunmathur/games/sudoku/domain/AnswerMode.kt
- com/vayunmathur/games/sudoku/domain/SudokuGenerator.kt
- com/vayunmathur/games/sudoku/domain/SudokuSolver.kt
### platform/ — ViewModel + achievements
- com/vayunmathur/games/sudoku/platform/SudokuViewModel.kt
- com/vayunmathur/games/sudoku/platform/SudokuUiContract.kt
- com/vayunmathur/games/sudoku/platform/SudokuAchievementsManager.kt
- com/vayunmathur/games/sudoku/platform/AppBackupAgent.kt
### ui/ — board + home
- com/vayunmathur/games/sudoku/ui/GameBoardScreen.kt
- com/vayunmathur/games/sudoku/ui/GameClock.kt
- com/vayunmathur/games/sudoku/ui/GameScreen.kt
- com/vayunmathur/games/sudoku/ui/HomeScreen.kt
- com/vayunmathur/games/sudoku/ui/BoardSizeDisplayName.kt
- com/vayunmathur/games/sudoku/ui/DifficultyDisplayName.kt
- com/vayunmathur/games/sudoku/ui/components/NumberPad.kt
- com/vayunmathur/games/sudoku/ui/components/SudokuGrid.kt
- com/vayunmathur/games/sudoku/ui/components/TextFit.kt

## Verify (this module only)
```
./gradlew :games:sudoku:compileDevKotlin
./gradlew :games:sudoku:lint
./gradlew :games:sudoku:lintVitalRelease
./gradlew :games:sudoku:testDevUnitTest
./gradlew :games:sudoku:detekt
./gradlew :games:sudoku:ktlintCheck
./gradlew :games:sudoku:checkMetadata
```
