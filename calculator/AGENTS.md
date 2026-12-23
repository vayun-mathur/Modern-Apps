# AGENTS.md — calculator/ (':calculator')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `calculator/` + allowed shared modules. Do not root-scan.

_Install: ./install calculator (dev by default)._
- Gradle: :calculator / dir: calculator/
- Package roots present: ui, data, widget, domain, platform, network, intents
- Entry files: MainActivity.kt + Route.kt + Navigation.kt (tab destinations: Calculator, Graph, Units)
- Deps: :library:network, :library:widgets, :library:xr
- Metadata: metadata_data/calculator.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Modern Material You calculator — scientific/basic modes, function graphing with analysis, and a multi-category unit converter with live currency rates.
**Key features:**
- Collapsible Simple / Advanced keypad modes toggled by a pill switcher above the keypad, defaulting to Simple Mode on first launch and persisted in `CalculatorPrefs`: Simple Mode displays a 5×4 basic keypad (`AC`, `%`, `⌫`, `÷`, digits, `×`, `−`, `+`, `0`, `.`, and a double-wide `=` that evaluates) stretched vertically to fill the keypad area while omitting scientific rows, `ans`, and `nCr`; Advanced Mode reveals the full 8×5 scientific keypad with multi-line expression history (tapping a line reuses its result, long-pressing loads its expression for in-place editing, and assigned variables show above the input and survive AC)
- Variables instead of an M register: the `var` key opens a dropup listing every assignable single letter with current values; selecting one inserts just its name (variable names are entered only this way — the 2nd layer shifts function/operator keys only and digit keys always emit digits). Variable names are lowercase-only: an uppercase letter in an expression is always a unit symbol, never a variable. Assignable letters are `a`–`z` except the prohibited set in `Expression.prohibitedSingleLetterVariableNames`, derived case-sensitively from the engine's reserved meanings: `e` (Euler), `x`/`t` (graph free variable) and every single-letter unit token/alias in `UnitRegistry.parseTokens` whose exact spelling is lowercase (`c`/`g`/`h`/`k`/`l`/`m`/`s`); today that leaves `a`/`b`/`d`/`f`/`i`/`j`/`n`/`o`/`p`/`q`/`r`/`u`/`v`/`w`/`y`/`z` assignable, so a letter whose only reserved form is capital (`A` ampere, `B` byte, `F` farad, `J` joule, `N` newton, `V` volt, `W` watt) is assignable in lowercase while its capital keeps the unit meaning (`a` the variable vs `2A` two amperes). A prohibited letter keeps its original meaning everywhere and can never be assigned: it is absent from the dropup and a `<letter>=…` line is rejected like other invalid assignments (an uppercase `<Letter>=…` line is likewise never an assignment); a pre-existing assignment to a now-prohibited letter is ignored (its line still evaluates, the variable is dropped) on the next re-evaluation. Picking a name, then the literal `=` key, a value and Enter assigns (`d=5`); a name alone plus Enter reads its value; any other line plus Enter evaluates as a plain expression. Only a leading `<name>=<expr>` line assigns on Enter, and reserved names (`e`, multi-letter `ans`/`pi`/`tau`/`phi`/`theta`, functions, multi-letter unit tokens) can never be assigned. The literal `=` key is a regular key in the top section and never submits; the accent Enter key (filled return icon, bottom-right) submits
- Graph page: plots functions with root / intercept / min-max / intersection detection
- Unit converter across many categories incl. live currency rates (`CurrencyApi` over `:library:network`, cached offline in `CalculatorPrefs`) with a searchable currency picker (code, currency name, country/region) and last-updated rate timestamp
- Home-screen widgets for both calculator and unit converter (`:library:widgets` Glance)
**Architecture / data-flow:** Single-screen `MainActivity` hosting `ui/` pages (`CalculatorPage`, `GraphPage`, `UnitConverterPage`) over a `platform/` ViewModel + pure `domain/` expression/graph/units helpers; widget receivers in `widget/` share the same logic. Internet is used only for currency rates.
**Entry points + reading order:** `MainActivity.kt` → `ui/CalculatorPage.kt` → `platform/CalculatorViewModel.kt` + `platform/CalculatorUiContract.kt` → `domain/Expression.kt` / `domain/GraphAnalysis.kt` / `domain/UnitRegistry.kt` → `widget/CalculatorGlanceWidget.kt`.
**Gotchas:**
- There is no M memory register and no MC/MR/M+/M- keys; state that must persist across AC lives in assigned variables (`CalculatorTab.variables`), re-derived by re-evaluating history lines in order on every Enter
- Currency rates are the only network call — everything else must stay offline-safe

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the calculator UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry
- com/vayunmathur/calculator/MainActivity.kt
- com/vayunmathur/calculator/Route.kt + Navigation.kt
### ui/ — keypad, graph, converter pages
- com/vayunmathur/calculator/ui/CalculatorPage.kt
- com/vayunmathur/calculator/ui/CalculatorScreen.kt
- com/vayunmathur/calculator/ui/CalculatorDisplay.kt — readout, inline history stack, and output-unit chips
- com/vayunmathur/calculator/ui/CalculatorKeypad.kt — 8×5 Advanced/Scientific keypad rows and key buttons
- com/vayunmathur/calculator/ui/CalculatorSimpleKeypad.kt — `Simple | Advanced` pill mode toggle and 5×4 stretched Simple Mode keypad
- com/vayunmathur/calculator/ui/CalculatorLandscape.kt
- com/vayunmathur/calculator/ui/CalculatorVariablePicker.kt — the `var` key + variable dropup
- com/vayunmathur/calculator/ui/CalculatorDialogs.kt (unit-picker sheet; its absolute-time date/time pickers stay local — see the DIALOG LOCAL EXCEPTION in the file)
- com/vayunmathur/calculator/ui/CalculatorWidgetSettingsActivity.kt — keypad widget configuration screen (`SettingsPage`)
- com/vayunmathur/calculator/ui/GraphPage.kt — `GraphPage` binding and `GraphCanvas`
- com/vayunmathur/calculator/ui/GraphFunctionEditors.kt — function list editor rows
- com/vayunmathur/calculator/ui/GraphScreen.kt
- com/vayunmathur/calculator/ui/CurrencyDropdown.kt — searchable currency picker dropdown (code, currency name, country/region) with pinned last-updated rate timestamp
- com/vayunmathur/calculator/ui/UnitConverterPage.kt
- com/vayunmathur/calculator/ui/UnitConverterScreen.kt
### data/ — preferences owner
- com/vayunmathur/calculator/data/CalculatorPrefs.kt — single DataStore preferences owner (`DataStoreUtils` with corruption recovery) for persisted keypad mode (Simple default vs Advanced), converter category, unit-pair selection shared with the units widget, and offline currency-rate snapshots
### platform/ — ViewModel + UI contract (domain/ — pure engine)
- com/vayunmathur/calculator/platform/CalculatorViewModel.kt — Activity-scoped ViewModel backed by `SavedStateHandle` (survives tab switches and process death for angle mode, input/history/variables, graph functions/viewport, and converter input)
- com/vayunmathur/calculator/platform/CalculatorUiContract.kt — `CalculatorUiState.variables` (name → formatted value), `CalculatorActions.insertVariable`/`evaluate`, `UnitConverterUiState.currencyUpdatedMillis`
- com/vayunmathur/calculator/platform/CalculatorTab.kt — input/history/variables, multi-line re-evaluation, assignment on Enter
- com/vayunmathur/calculator/domain/CurrencySearch.kt — multi-field currency filtering (ISO code, currency name, country/region) and rate-timestamp normalisation
- com/vayunmathur/calculator/domain/Expression.kt — expression parsing/eval; named variables, `Expression.assignableVariableNames`, `Expression.isVariableNameAvailable`
- com/vayunmathur/calculator/domain/GraphAnalysis.kt — root/intercept/min-max/intersection
- com/vayunmathur/calculator/domain/UnitRegistry.kt
- com/vayunmathur/calculator/network/CurrencyApi.kt — only network call
- com/vayunmathur/calculator/domain/Formatting.kt
### intents/ — assistant IPC (validated contracts over the engines above)
- com/vayunmathur/calculator/intents/CalculatorContract.kt — caps + validation (expression ≤200 ch, result ≤100 ch); evaluation reuses `domain/Expression`, conversion reuses `domain/UnitRegistry` + live currency category
- com/vayunmathur/calculator/intents/EvaluateIntent.kt — `calculator_evaluate` (scalar result)
- com/vayunmathur/calculator/intents/ConvertUnitIntent.kt — `calculator_convert_unit` (the app's one network call, live rates, only for currency pairs)
### widget/ — Glance widgets sharing the same logic
- com/vayunmathur/calculator/widget/CalculatorGlanceWidget.kt — keypad widget, key action callback, and receiver
- com/vayunmathur/calculator/widget/UnitsGlanceWidget.kt — unit converter widget, category actions, and receiver

## Verify (this module only)
```
./gradlew :calculator:compileDevKotlin
./gradlew :calculator:lint :calculator:lintVitalRelease :calculator:testDevUnitTest
./gradlew :calculator:checkMetadata
```
