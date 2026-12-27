# AGENTS.md — recipes/ (':recipes')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `recipes/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> recipes._
- Gradle: :recipes / dir: recipes/
- Package roots present: ui, data, domain, platform, network, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:network, :library:log, :library:xr
- Metadata: metadata_data/recipes.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline massive recipe book (MA Recipes) with built-in starter catalog, optional downloadable `.marecipes` SQLite+FTS5 archive, Cook Mode with inline step timers, portable Cooklang / Schema.org JSON-LD / Paprika import & export, grocery list sharing, and 1-tap meal logging to `:health` (Health Connect).
**Key features:**
- Instant offline browsing via curated built-in starter catalog (`domain/StarterRecipes`), seamlessly augmented by a downloadable read-only SQLite + FTS5 `.marecipes` dataset (`data/ArchiveDatabaseReader`) fetched from `https://data.maproj.org/recipes/v1/manifest.json` over `NetworkClient` + `TrustBundle.FIRST_PARTY` (`network/Networking`)
- Portable import & export in three open formats: Cooklang (`.cook` via `domain/CooklangCodec`), Schema.org Recipe JSON-LD (`.json` / `.jsonld` via `domain/JsonLdRecipeCodec`), and Paprika (`.paprikarecipe` gzipped JSON & `.paprikarecipes` ZIP archive with ZIP-slip and zip-bomb protection via `domain/PaprikaCodec`)
- 1-tap "Log to Health" sending scaled servings and nutrition macros to `:health` via `com.vayunmathur.library.intents.health.LogMealContract` (`ACTION_LOG_MEAL`), and 1-tap "Add to Groceries" sending a formatted checklist via `ACTION_SEND`
- Dynamic serving scaler (`0.5×`, `1×`, `2×`, custom) scaling both ingredient quantities (`domain/IngredientScaler`) and nutrition macros
- Dedicated Cook Mode (`ui/CookModeScreen`) keeping the screen awake (`FLAG_KEEP_SCREEN_ON`) with large step-by-step instructions and inline one-tap countdown timers parsed from step text (`domain/StepTimerParser`)
- Custom recipe creation/editing, favorites, star ratings, and personal kitchen notes stored in Room 3 (`:library:room`, SQLCipher-encrypted `recipes-db`)

## Offline `.marecipes` SQLite + FTS5 Schema
The downloaded archive lives at `filesDir/recipes/recipes.db` and is opened strictly read-only via `SQLiteDatabase.openDatabase(..., OPEN_READONLY)`. Dataset builders MUST emit this exact schema byte-for-byte:

```sql
CREATE TABLE recipes (
  id INTEGER PRIMARY KEY,
  title TEXT NOT NULL,
  description TEXT NOT NULL DEFAULT '',
  source TEXT NOT NULL DEFAULT '',
  cuisine TEXT NOT NULL DEFAULT '',
  category TEXT NOT NULL DEFAULT '',
  tags TEXT NOT NULL DEFAULT '',        -- comma-separated lowercase tags
  prep_minutes INTEGER NOT NULL DEFAULT 0,
  cook_minutes INTEGER NOT NULL DEFAULT 0,
  total_minutes INTEGER NOT NULL DEFAULT 0,
  servings REAL NOT NULL DEFAULT 1.0,
  ingredients_json TEXT NOT NULL,       -- JSON array of strings
  steps_json TEXT NOT NULL,             -- JSON array of strings
  calories_kcal REAL,
  protein_g REAL,
  carbs_g REAL,
  fat_g REAL,
  fiber_g REAL,
  sugar_g REAL,
  sodium_mg REAL,
  rating REAL,
  review_count INTEGER NOT NULL DEFAULT 0
);
CREATE VIRTUAL TABLE recipes_fts USING fts5(
  title, ingredients_json, tags, category,
  content='recipes', content_rowid='id', tokenize='porter unicode61'
);
```

Manifest endpoint: `https://data.maproj.org/recipes/v1/manifest.json` returning JSON with `version`, `url`, `sha256`, `sizeBytes`, and `recipeCount`. The downloader accepts raw SQLite or gzip-compressed SQLite streams, verifies SHA-256 and the SQLite header + `recipes` table on a `.part` sibling, and atomically swaps into `recipes.db`.

## Architecture / data-flow
- `Navigation`: starts on `Route.Loading` (`RecipesLoadingScreen`) via `rememberLoadingNavBackStack` until `RecipesViewModel.hasLoaded` flips true, then resolves to `Route.RecipeList`. SAF document pickers (import/export), `:health` meal-logging launch, and grocery sharing are owned at `Navigation` level. Dialogs (`DeleteRecipeDialog`, `ExportFormatDialog`, `RatingNotesDialog`, `CustomServingsDialog`) are `DialogPage()` routes.
- `domain/` is 100% pure Kotlin (zero Android/Compose imports): models, ingredient scaler, step timer parser, grocery formatter, ISO-8601 duration parser, Cooklang/JSON-LD/Paprika codecs, and built-in starter catalog.
- `data/`: `RecipesDatabase` (Room 3, `DB_NAME = "recipes-db"`), `RecipesRepository` (`RoomRepository` subclass merging user recipes, annotations, starter catalog, and read-only `ArchiveDatabaseReader`), and `RecipesPrefs` (single DataStore preferences owner with corruption recovery).
- `network/Networking.kt`: sole public network entry point, pinned to `TrustBundle.FIRST_PARTY` (`data.maproj.org`).
- `intents/RecipesIntentContract.kt`: validates incoming `ACTION_VIEW`/`ACTION_SEND` recipe files and constructs outbound `LogMealContract` and grocery `ACTION_SEND` intents.

## Android XR (same APK on headsets)
`MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`; on headsets it renders inside a spatial panel and on phones/tablets it renders directly.

## Key files
### Root — entry + navigation
- com/vayunmathur/recipes/MainActivity.kt
- com/vayunmathur/recipes/Route.kt
- com/vayunmathur/recipes/Navigation.kt
### domain/ — pure codecs, scaling, timers, starter catalog (no Android)
- com/vayunmathur/recipes/domain/RecipeModel.kt
- com/vayunmathur/recipes/domain/IngredientScaler.kt
- com/vayunmathur/recipes/domain/StepTimerParser.kt
- com/vayunmathur/recipes/domain/GroceryFormatter.kt
- com/vayunmathur/recipes/domain/IsoDurationParser.kt
- com/vayunmathur/recipes/domain/CooklangCodec.kt
- com/vayunmathur/recipes/domain/JsonLdRecipeCodec.kt
- com/vayunmathur/recipes/domain/PaprikaCodec.kt
- com/vayunmathur/recipes/domain/StarterRecipes.kt
### data/ — Room 3, read-only FTS5 archive, prefs, repository
- com/vayunmathur/recipes/data/RecipesPrefs.kt
- com/vayunmathur/recipes/data/UserRecipeEntity.kt
- com/vayunmathur/recipes/data/RecipesDatabase.kt
- com/vayunmathur/recipes/data/ArchiveDatabaseReader.kt
- com/vayunmathur/recipes/data/RecipesRepository.kt
### network/ + intents/ + platform/
- com/vayunmathur/recipes/network/Networking.kt
- com/vayunmathur/recipes/intents/RecipesIntentContract.kt
- com/vayunmathur/recipes/platform/RecipesUiContract.kt
- com/vayunmathur/recipes/platform/RecipesViewModel.kt
- com/vayunmathur/recipes/platform/ArchiveSyncOps.kt
- com/vayunmathur/recipes/platform/CookTimerController.kt
- com/vayunmathur/recipes/platform/RecipesImportExport.kt
### ui/ — browse, detail, Cook Mode, editor, archive, dialogs
- com/vayunmathur/recipes/ui/NavigationEntries.kt
- com/vayunmathur/recipes/ui/RecipesLoadingScreen.kt
- com/vayunmathur/recipes/ui/RecipeListScreen.kt
- com/vayunmathur/recipes/ui/RecipeDetailScreen.kt
- com/vayunmathur/recipes/ui/CookModeScreen.kt
- com/vayunmathur/recipes/ui/RecipeEditorScreen.kt
- com/vayunmathur/recipes/ui/ArchiveScreen.kt
- com/vayunmathur/recipes/ui/components/RecipeCard.kt
- com/vayunmathur/recipes/ui/components/RecipeDetailSections.kt
- com/vayunmathur/recipes/ui/components/NutritionMacroStrip.kt
- com/vayunmathur/recipes/ui/components/CookTimerBar.kt
- com/vayunmathur/recipes/ui/dialogs/DeleteRecipeDialogContent.kt
- com/vayunmathur/recipes/ui/dialogs/ExportFormatDialogContent.kt
- com/vayunmathur/recipes/ui/dialogs/RatingNotesDialogContent.kt
- com/vayunmathur/recipes/ui/dialogs/CustomServingsDialogContent.kt

## Verify (this module only)
```
./gradlew :recipes:metadata -PformFactor=phone
./gradlew :recipes:testDevUnitTest :recipes:compileDevAndroidTestKotlin :recipes:lint :recipes:lintVitalRelease :recipes:detekt :recipes:ktlintCheck -PformFactor=phone
```
