# Translations (self-hosted Translate tool)

## Flow

- Tool: https://git.maproj.org/translate (source:
  `location_share_server/src/handlers/translate/`). It replaces
  Hosted Weblate, whose rebase-onto-main repeatedly rewrote
  already-pushed commits until every push to `translate` became a
  non-fast-forward rejection and the repository locked.
- The tool discovers every module with an English
  `src/main/res/values/strings.xml` automatically — there is no
  per-module configuration. Each string is shown with the English
  context-definition comment from the source file.
- Translators sign in with GitHub (host-wide sign-in for
  git.maproj.org: OAuth app `git.maproj.org`, callback
  `https://git.maproj.org/github/callback`, session cookie
  `ma_git`). Contributions are authored by GitHub username; the
  operator bans accounts via `/srv/translate/banned.json`
  (JSON array of usernames) or `TRANSLATE_BANNED` on the server.
- Saves validate format placeholders against the English, commit
  once per page save, and push to the `translate` branch of the
  self-hosted primary. Clearing a field deletes the translation
  (the app falls back to English); the tool never invents a
  translation.
- Translations reach the apps when `translate` is merged into
  `main` in this repo (and `translate` fast-forwarded afterwards,
  as in the 2026-12-14 integration of the 949 pending Weblate
  commits).

## Merging translations

Merge `origin/translate` into `main`. Resolve per key, in this
order:

- A key deleted from the English source is deleted from every
  locale; a translator edit to such a key is dropped, never
  reintroduced (it would be an orphan `ExtraTranslation`).
- A key whose English text changed keeps the main-side source; the
  translation is retranslated against it.
- A wrong-sense translation deleted from `main` stays deleted.
- Otherwise the translator's value wins.
