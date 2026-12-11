# AGENTS.md — games/minesweeper/ (':games:minesweeper')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/minesweeper/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> games/minesweeper (release by default)._
- Gradle: :games:minesweeper / dir: games/minesweeper/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: (none direct; achievements via :library)
- Metadata: metadata_data/games-minesweeper.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Classic mine-clearing — generated fields, safe-opening first tap, dig/flag modes, chord-on-satisfied-number. 100% offline.
**Game shape:** `ui/` board + home + config dialog → `platform/MinesweeperViewModel` (`SavedStateHandle` + debounced `InProgressField` persistence, `ON_PAUSE`/`ON_STOP` flush, cached `sizeStats`, async `achievements.json` loading on `Dispatchers.IO` with `onCleared()` teardown) → `domain/` generator + rules → `data/` models + `InProgressField` + `MinesweeperStatsRepository` (lazy SharedPreferences with `ClassCastException` and JSON corruption recovery); achievements via :library's `AchievementsManager` → `:sdk:games` → hub.
**Layout & accessibility:** `HomeScreen` uses `DesktopMaxWidthContainer` and places actions beside the 3 per-size statistics cards on `isExpandedWidth() || isCompactHeight()`. `GameBoardScreen` places HUD/controls beside `MineFieldGrid` on `isExpandedWidth() || isCompactHeight() || (isMediumWidth() && maxWidth > maxHeight)` (capped at 1080dp) and stacks on portrait phones. Interactive controls enforce >=48dp touch targets; board cells, mine counter, timer, tap-mode toggle, and stat cards carry contextual TalkBack labels; section labels expose `heading()` semantics; win/loss overlay, pre-start gesture hint, and config dialog mine summary announce via `LiveRegionMode.Polite`.
**Feedback:** A mine loss (dig or chord onto a mine) plays `res/raw/mine_explosion.wav` once via `platform/ExplosionSoundPlayer.kt` (`MediaPlayer.prepareAsync()` with `USAGE_GAME` attributes, thread-safe release) from `MinesweeperViewModel.publish`, gated on the device ringer mode (silent/vibrate stay silent; no in-game sound toggle). Safe reveals, flags, non-exploding chords and wins stay silent. The WAV is generated locally (seeded noise burst + pitch-falling thump rendered to PCM), not downloaded. Flag placement keeps its existing haptic in `MineFieldGrid`.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/GameScreen.kt` → `ui/GameBoardScreen.kt` → `platform/MinesweeperViewModel.kt` → `domain/FieldGenerator.kt`.
**Gotchas:** First tap must always safe-open an area — generator + open logic are coupled, test them together.

## Key files
### Root — entry + navigation
- com/vayunmathur/games/minesweeper/MainActivity.kt
- com/vayunmathur/games/minesweeper/Navigation.kt
- com/vayunmathur/games/minesweeper/Route.kt
### data/ + domain/ — models, stats, persistence, generation
- com/vayunmathur/games/minesweeper/data/InProgressField.kt
- com/vayunmathur/games/minesweeper/data/MinesweeperModels.kt
- com/vayunmathur/games/minesweeper/data/MinesweeperStatsRepository.kt
- com/vayunmathur/games/minesweeper/domain/FieldGenerator.kt
- com/vayunmathur/games/minesweeper/domain/MinesweeperRules.kt
### platform/ — ViewModel + achievements
- com/vayunmathur/games/minesweeper/platform/MinesweeperViewModel.kt
- com/vayunmathur/games/minesweeper/platform/MinesweeperUiContract.kt
- com/vayunmathur/games/minesweeper/platform/MinesweeperAchievementsManager.kt
- com/vayunmathur/games/minesweeper/platform/ExplosionSoundPlayer.kt — injectable explosion sound (`MediaPlayer.prepareAsync()` over `res/raw/mine_explosion.wav`, released on completion/error/teardown; ringer-mode gate)
- com/vayunmathur/games/minesweeper/platform/AppBackupAgent.kt
### ui/ — board + home + config
- com/vayunmathur/games/minesweeper/ui/GameBoardScreen.kt
- com/vayunmathur/games/minesweeper/ui/GameClock.kt
- com/vayunmathur/games/minesweeper/ui/GameScreen.kt
- com/vayunmathur/games/minesweeper/ui/HomeScreen.kt
- com/vayunmathur/games/minesweeper/ui/DisplayNames.kt
- com/vayunmathur/games/minesweeper/ui/components/MineFieldGrid.kt
- com/vayunmathur/games/minesweeper/ui/dialogs/GameConfigDialog.kt

## Verify (this module only)
```
./gradlew :games:minesweeper:compileDevKotlin
./gradlew :games:minesweeper:lint :games:minesweeper:lintVitalRelease
./gradlew :games:minesweeper:testDevUnitTest
./check games/minesweeper
./gradlew :games:minesweeper:checkMetadata
```
