# AGENTS.md — keyboard/ (':keyboard')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `keyboard/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> keyboard (release by default)._
- Gradle: :keyboard / dir: keyboard/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt (settings/setup UI) + platform/ime/KeyboardService.kt (the actual IME entry)
- Deps: (none — zero network permission by design)
- Metadata: metadata_data/keyboard.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Private offline keyboard (IME) with Material You — no network permission at all, so keystrokes cannot leave the device.
**Key features:**
- Full IME (`platform/ime/KeyboardService`) with letters/symbols/numeric/phone/function rows, key popups, adjustable height (adaptive on wide/landscape displays), and suggestion strip
- Bottom row is `[page toggle][comma][space][period][enter]`: the page toggle taps to its labelled page and long-presses to emoji (small emoji corner hint; no dedicated emoji key), the space bar is five units and slides the text cursor by one character per 24dp of horizontal drag (a tap still types one space, a drag types none), and the comma/period keys long-press to bottom-row-specific punctuation sets (symbol pages keep `Layouts.SYMBOL_ALTERNATES`). Key alternates popups stay one row up to seven entries and wrap to two full-width rows (44dp cells, slide selects across both rows by finger X and Y) past that; the popup always starts with the key's own character
- Backspace deletes nothing on press: a tap deletes one character on release, holding still repeats the delete (350ms delay, then every 45ms), and a horizontal swipe past the touch slop selects text from the cursor position where the gesture started — one character per 24dp, either direction — and deletes the selection as one edit on release; sliding back to the start cancels and deletes nothing
- CJK + Indic composition: Han (Pinyin/Bopomofo), Kana (Romaji/JIS), Hangul, Ethiopic composers over `TextBeforeCursor`
- Emoji pages (adaptive grid on wide displays) + inline search, clipboard strip/page with sensitive-clip blurring and TalkBack password masking, voice-input strip (gated by `VoicePermissionActivity`)
- Password & incognito privacy: password fields, `IME_FLAG_NO_PERSONALIZED_LEARNING`, and `TYPE_TEXT_FLAG_NO_SUGGESTIONS` disable suggestions/composing; password and incognito fields skip recording recent emoji and treat captured clipboard items as sensitive (never written to disk, images refused)
**Architecture / data-flow:** System binds `platform/ime/KeyboardService` → `platform/ime/KeyboardState` + `Composer` routes pre-edit composition → `ui/` rows/pages render keys; `domain/` holds the layout catalogue, `data/` holds dictionaries (incl. Pinyin), `KeyboardPrefs`/`KeyboardSettings` (device-protected DataStore with corruption/range recovery), and `ClipboardStore` (cache-backed, off-main-thread I/O). `MainActivity` is only the setup/settings UI (`SetupScreen` in `AppScaffold`), not the keyboard.
**Entry points + reading order:** `platform/ime/KeyboardService.kt` → `platform/ime/KeyboardState.kt` → `platform/ime/Composer.kt` → `ui/KeyboardScreen.kt` → `domain/KeyboardLayouts.kt` (+ the `KeyboardLayouts*.kt` data).
**Gotchas:**
- No-network is a guarantee, not an accident — never add a network dep or permission here
- Never log typed keystrokes, clipboard text, or dictionary words
- Voice input needs `VoicePermissionActivity` before the strip can record

## Key files
### platform/ — IME service, state, composers, voice input
- com/vayunmathur/keyboard/platform/ime/KeyboardService.kt — IME entry + lifecycle/ViewTree owners
- com/vayunmathur/keyboard/platform/ime/KeyboardState.kt — Compose-observable IME state + `ImeActions`
- com/vayunmathur/keyboard/platform/ime/KeyboardActionHandler.kt — `ImeActions` delegate
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceEditorConfig.kt — `EditorInfo` mapping (field kind, password/incognito/no-suggestions flags, Enter action)
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceKeyOps.kt — char, backspace, enter, space, shift, suggestion commit
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceCursorOps.kt — space-bar cursor slide and backspace-swipe selection (both settle composition, then `setSelection` from the field's extracted text, clamped to its bounds; swipe release deletes the selection as one edit)
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceEditOps.kt — `InputConnection` mirror helpers, auto-cap, sound feedback
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceComposerOps.kt — composer sync, Chinese dictionary loading, composing rules
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceClipboardOps.kt — clipboard watcher, capture, image paste, wipe
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceEmojiOps.kt — emoji search + recents persistence
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceSetupOps.kt — live settings observation + nav-bar bottom inset
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceSubtypeOps.kt — framework subtype registration + layout switching
- com/vayunmathur/keyboard/platform/ime/KeyboardServiceVoiceOps.kt — dictation lifecycle + strip feedback
- com/vayunmathur/keyboard/platform/ime/Composer.kt + HanComposer.kt + KanaComposers.kt + HangulComposer.kt + EthiopicComposer.kt
- com/vayunmathur/keyboard/platform/ime/TextBeforeCursor.kt
- com/vayunmathur/keyboard/platform/VoiceInput.kt
- com/vayunmathur/keyboard/platform/VoicePermissionActivity.kt
### ui/ — rows, pages, keys, setup
- com/vayunmathur/keyboard/MainActivity.kt — setup/settings only
- com/vayunmathur/keyboard/ui/KeyboardScreen.kt
- com/vayunmathur/keyboard/ui/KeyboardLetters.kt
- com/vayunmathur/keyboard/ui/KeyboardSymbolPages.kt
- com/vayunmathur/keyboard/ui/KeyboardBottomRow.kt
- com/vayunmathur/keyboard/ui/FunctionKeys.kt + KeyButton.kt + CharKey.kt + ShiftKey.kt + SpaceKey.kt + RepeatKey.kt + KeyPopups.kt + KeyHaptics.kt + PressedKeyColor.kt + SpecialKeyColor.kt
- com/vayunmathur/keyboard/ui/SuggestionStrip.kt + CandidateStrip.kt
- com/vayunmathur/keyboard/ui/EmojiPage.kt + EmojiSearch.kt + EmojiSearchResults.kt
- com/vayunmathur/keyboard/ui/ClipboardPage.kt + ClipboardStrip.kt + ClipPreview.kt
- com/vayunmathur/keyboard/ui/VoiceStrip.kt
- com/vayunmathur/keyboard/ui/SetupScreen.kt
- com/vayunmathur/keyboard/ui/SetupStatusCard.kt
### domain/ + data/ — layouts, dictionaries, prefs, clipboard
- com/vayunmathur/keyboard/domain/KeyboardLayout.kt
- com/vayunmathur/keyboard/domain/KeyboardLayouts.kt — catalogue + `parseLayouts`
- com/vayunmathur/keyboard/domain/KeyboardLayoutsLatin.kt — layout data, Latin family
- com/vayunmathur/keyboard/domain/KeyboardLayoutsCyrillic.kt — layout data, Cyrillic family
- com/vayunmathur/keyboard/domain/KeyboardLayoutsOther.kt — layout data, remaining scripts
- com/vayunmathur/keyboard/domain/Layouts.kt
- com/vayunmathur/keyboard/data/Dictionary.kt
- com/vayunmathur/keyboard/data/PinyinDictionary.kt
- com/vayunmathur/keyboard/data/Emojis.kt
- com/vayunmathur/keyboard/data/Clipboard.kt
- com/vayunmathur/keyboard/data/KeyboardPrefs.kt

## Verify (this module only)
```
./gradlew :keyboard:compileDevKotlin :keyboard:lint :keyboard:lintVitalRelease :keyboard:testDevUnitTest
./gradlew :keyboard:checkMetadata
```
