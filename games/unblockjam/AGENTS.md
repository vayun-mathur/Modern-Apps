# AGENTS.md — games/unblockjam/ (':games:unblockjam')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/unblockjam/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> games/unblockjam (release by default)._
- Gradle: :games:unblockjam / dir: games/unblockjam/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:work
- Metadata: metadata_data/games-unblockjam.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Rush Hour sliding-block jam — 250 graded levels with optimal-move records + solver-checked daily level. 19 languages. 100% offline.
**Game shape:** Board rendering and TalkBack/keyboard accessibility live in `ui/components/` (`GameBoard`, `GameBlock`, `ExitChevrons`, `BlockAccessibility`) + theme in `ui/`; drag gestures (`platform/BlockDragGestures`) and single-cell stepping (`platform/BlockStep`) feed `platform/UnblockJamViewModel` → `domain/RushHourSolver` + `data/` level packs, daily generator, stats, and in-progress board persistence; dailies via `:library:work`; achievements via :library's AchievementsManager → `:sdk:games` → hub.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `platform/UnblockJamViewModel.kt` → `domain/RushHourSolver.kt`.
**Startup & layout:** Shipped pack JSON assets load off the main thread via `LevelPack.ensureLoaded` (`packsFlow`), while `PackScreen` and `LevelScreen` adapt across phone, foldable, and tablet/desktop widths via `WindowWidthClass`, `paneContentMargin()`, and `DesktopMaxWidthContainer`.
**Gotchas:** Level solvability + optimal-move counts come from the solver — level-pack edits must re-run it.

## Key files
### Root — entry + navigation
- com/vayunmathur/games/unblockjam/MainActivity.kt
- com/vayunmathur/games/unblockjam/Navigation.kt
- com/vayunmathur/games/unblockjam/Route.kt
### data/ + domain/ — levels, persistence, and solver
- com/vayunmathur/games/unblockjam/data/LevelData.kt
- com/vayunmathur/games/unblockjam/data/DailyLevelGenerator.kt
- com/vayunmathur/games/unblockjam/data/CompletedLevelsRepository.kt
- com/vayunmathur/games/unblockjam/data/InProgressBoards.kt
- com/vayunmathur/games/unblockjam/domain/RushHourSolver.kt
### platform/ — ViewModel, gestures, stepping, and achievements
- com/vayunmathur/games/unblockjam/platform/UnblockJamViewModel.kt
- com/vayunmathur/games/unblockjam/platform/GameUiContract.kt
- com/vayunmathur/games/unblockjam/platform/BlockDragGestures.kt
- com/vayunmathur/games/unblockjam/platform/BlockStep.kt
- com/vayunmathur/games/unblockjam/platform/UnblockJamAchievementsManager.kt
- com/vayunmathur/games/unblockjam/platform/AppBackupAgent.kt
### ui/ — theme and board components
- com/vayunmathur/games/unblockjam/ui/Theme.kt
- com/vayunmathur/games/unblockjam/ui/Color.kt
- com/vayunmathur/games/unblockjam/ui/Type.kt
- com/vayunmathur/games/unblockjam/ui/components/GameBoard.kt
- com/vayunmathur/games/unblockjam/ui/components/GameBlock.kt
- com/vayunmathur/games/unblockjam/ui/components/ExitChevrons.kt
- com/vayunmathur/games/unblockjam/ui/components/BlockAccessibility.kt
- com/vayunmathur/games/unblockjam/ui/components/PackCard.kt
- com/vayunmathur/games/unblockjam/ui/components/LevelTile.kt
- com/vayunmathur/games/unblockjam/ui/dialogs/DailyReminderDialog.kt
- com/vayunmathur/games/unblockjam/ui/dialogs/DailyReminderDialogPage.kt

## Verify (this module only)
```
./gradlew :games:unblockjam:compileDevKotlin :games:unblockjam:lint :games:unblockjam:lintVitalRelease :games:unblockjam:testDevUnitTest
./gradlew :games:unblockjam:detekt :games:unblockjam:ktlintCheck
```
