# AGENTS.md — games/chess/ (':games:chess')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/chess/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> games/chess (release by default)._
- Gradle: :games:chess / dir: games/chess/
- Package roots present: data, intents, network, platform
- Entry files: MainActivity.kt, Route.kt (screens live at module root, not ui/)
- Deps: :library:ml, :library:network
- Metadata: metadata_data/games-chess.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Chess — local 2-player, human-like Maia3 AI (4 levels, `:library:ml`), online play via the Lichess Board API + PKCE OAuth (`:library:network`, OS-enforced `TrustTier.FIRST_PARTY`), ~50k offline Lichess puzzles by rating, and staged Learn mode. 20 languages.
**Game shape:** Root-level screens (`ChessGameScreens`, `ChessOnlineScreens`, `ChessPuzzleScreens`, `ChessLearnScreens`, shared `BoardGrid`) → `util/*ViewModel` / `platform/OnlineChessViewModel` → `data/` models/lessons/puzzles/tokens & `network/LichessApi`; achievements via `:library`'s `AchievementsManager` → `:sdk:games` → hub.
**Entry points:** `Route` → `MainActivity.kt` → `ChessGameScreens.kt` / `ChessOnlineScreens.kt` / `ChessPuzzleScreens.kt` / `ChessLearnScreens.kt`; external `modernapps://lichess-callback` redirects validate through `intents/LichessOAuthRedirect.kt`.
**Gotchas:**
- `util/` is NOT a closed package root — don't add more files there
- Screens are at module root (not `ui/`) — follow this layout here, don't "fix" it
- Lichess OAuth tokens are Keystore-sealed (`platform/TokenSealer.kt`) in `datastore_default` via `data/LichessTokenStore.kt`; never persist OAuth tokens, PKCE verifiers, or CSRF state into `SavedStateHandle` or logs.

## Key files
### Root — entry + screens (flat layout, no ui/)
- com/vayunmathur/games/chess/MainActivity.kt
- com/vayunmathur/games/chess/Route.kt
- com/vayunmathur/games/chess/BoardGrid.kt
- com/vayunmathur/games/chess/ChessGameScreens.kt
- com/vayunmathur/games/chess/ChessOnlineScreens.kt
- com/vayunmathur/games/chess/ChessLearnScreens.kt
- com/vayunmathur/games/chess/ChessPuzzleScreens.kt
### intents/ — exported deep-link contract
- com/vayunmathur/games/chess/intents/LichessOAuthRedirect.kt — validates `modernapps://lichess-callback` scheme/host/path/action/param bounds
### data/ — models, lessons, puzzles, Lichess token persistence
- com/vayunmathur/games/chess/data/LichessTokenStore.kt
- com/vayunmathur/games/chess/data/ChessModel.kt
- com/vayunmathur/games/chess/data/ChessFen.kt
- com/vayunmathur/games/chess/data/ChessMoveRules.kt
- com/vayunmathur/games/chess/data/Learn.kt
- com/vayunmathur/games/chess/data/Puzzle.kt
### network/ — Lichess Board API client & models
- com/vayunmathur/games/chess/network/LichessApi.kt
- com/vayunmathur/games/chess/network/LichessModels.kt
### platform/ — Lichess sign-in flow, token sealing, online ViewModel
- com/vayunmathur/games/chess/platform/LichessAuthManager.kt
- com/vayunmathur/games/chess/platform/TokenSealer.kt
- com/vayunmathur/games/chess/platform/OnlineChessViewModel.kt
### util/ — ViewModels + Maia AI
- com/vayunmathur/games/chess/util/ChessViewModel.kt
- com/vayunmathur/games/chess/util/LearnViewModel.kt
- com/vayunmathur/games/chess/util/PuzzleViewModel.kt
- com/vayunmathur/games/chess/util/ChessUiContract.kt
- com/vayunmathur/games/chess/util/MaiaEngine.kt — bundled human-like AI
- com/vayunmathur/games/chess/util/ChessApi.kt
- com/vayunmathur/games/chess/util/ChessAchievementsManager.kt
- com/vayunmathur/games/chess/util/AppBackupAgent.kt

## Verify (this module only)
```
./gradlew :games:chess:compileDevKotlin
./gradlew :games:chess:lint
./gradlew :games:chess:lintVitalRelease
./gradlew :games:chess:testDevUnitTest
./gradlew :games:chess:detekt
```
