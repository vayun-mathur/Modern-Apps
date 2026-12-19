# AGENTS.md — games/nonogram/ (':games:nonogram')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/nonogram/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> games/nonogram (release by default)._
- Gradle: :games:nonogram / dir: games/nonogram/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:work
- Metadata: metadata_data/games-nonogram.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Picture-logic puzzles — fill from number clues to reveal the picture; gated levels + shared daily board; every puzzle solvable by reasoning alone. 100% offline.
**Game shape:** `ui/` board + daily reminder dialog → `platform/NonogramViewModel` → `domain/` generator + solver → `data/` store; dailies via `:library:work`; achievements load asynchronously off-main (`achievements.json` on `Dispatchers.IO`) into `NonogramAchievementsManager` (managed `SupervisorJob` backfill scope, torn down in `onCleared`) → `:sdk:games` → hub.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/NonogramGameScreen.kt` → `platform/NonogramViewModel.kt` → `domain/NonogramGenerator.kt`.
**Storage & state:** `data/NonogramDataStore.kt` owns the `"settings"` Preferences DataStore with `ReplaceFileCorruptionHandler` recovery, `IOException` fallback, and clamped defaults; `NonogramViewModel` persists generation retry attempts in `SavedStateHandle`; `NonogramGameScreen` preserves restart confirmation dialogs and `NonogramBoard` preserves zoom via `rememberSaveable`.
**Adaptive layout & accessibility:** `NonogramGameScreen` renders board and controls side by side inside `DesktopMaxWidthContainer` on `Expanded` windows and medium/compact-height landscape windows (widening the board and side panel on tall `Expanded` tablets) and caps controls width in portrait; win/out-of-hearts banners use polite live regions and headings, hearts use a polite live region, clues carry row/column descriptions and completed states, zoomed boards expose a TalkBack zoom-reset action, and controls enforce >=48dp touch targets.
**Clue greying:** `domain/NonogramClues.kt` derives per-clue greyed state from the placed fills (display-only, recomputed by `ui/components/BoardClues.kt`, never persisted). A clue greys only as part of an exact prefix/suffix run match.
**Auto-crosses:** When a row/column's placed fills equal its clue sum, `NonogramClues.withAutoCrosses` (applied by the ViewModel on every commit and on load) fills its remaining blank cells into `NonogramGameState.autoCrossed` — real persisted cell state, kept apart from the player's own `crossed` so re-derivation never removes a manual cross. Noting an auto-crossed cell promotes it to a manual cross.
**Gotchas:** Solvability-by-reasoning is the guarantee — generator changes must pass the solver check.

## Key files
### Root — entry + navigation
- com/vayunmathur/games/nonogram/MainActivity.kt
- com/vayunmathur/games/nonogram/Navigation.kt
- com/vayunmathur/games/nonogram/Route.kt
### data/ + domain/ — puzzles + generation
- com/vayunmathur/games/nonogram/data/NonogramModels.kt
- com/vayunmathur/games/nonogram/data/NonogramPuzzle.kt
- com/vayunmathur/games/nonogram/data/NonogramDataStore.kt
- com/vayunmathur/games/nonogram/domain/NonogramGenerator.kt — picture-like generation (`NonogramDifficulty` EASY/STANDARD/HARD: themed shapes, grown blobs, symmetry, noise, per-tier fill bands), degenerate-board rejection, solver-verified unique line-solvable puzzles, and `NonogramMetrics`
- com/vayunmathur/games/nonogram/domain/NonogramSolver.kt
- com/vayunmathur/games/nonogram/domain/NonogramClues.kt
- com/vayunmathur/games/nonogram/domain/NonogramMoves.kt
- com/vayunmathur/games/nonogram/domain/NonogramStrokes.kt
### platform/ — ViewModel + achievements
- com/vayunmathur/games/nonogram/platform/NonogramViewModel.kt
- com/vayunmathur/games/nonogram/platform/NonogramUiContract.kt
- com/vayunmathur/games/nonogram/platform/NonogramAchievementsManager.kt
- com/vayunmathur/games/nonogram/platform/AppBackupAgent.kt
### ui/ — board + reminder dialog
- com/vayunmathur/games/nonogram/ui/NonogramGameScreen.kt
- com/vayunmathur/games/nonogram/ui/NonogramGamePage.kt
- com/vayunmathur/games/nonogram/ui/dialogs/DailyReminderDialog.kt
- com/vayunmathur/games/nonogram/ui/dialogs/DailyReminderDialogPage.kt
- com/vayunmathur/games/nonogram/ui/components/NonogramBoard.kt

## Verify (this module only)
```
./gradlew :games:nonogram:compileDevKotlin
./gradlew :games:nonogram:testDevUnitTest
./gradlew :games:nonogram:lint
./gradlew :games:nonogram:checkMetadata
```
