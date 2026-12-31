# AGENTS.md — news/ (':news')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `news/` + allowed shared modules. Do not root-scan.

_Install: ./install news_
- Gradle: :news / dir: news/
- Package roots present: ui, data, domain, platform, network, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:network, :library:room, :library:image, :library:xr
- Metadata: metadata_data/news.md (present)
- Rust: no / screenshotTest: yes (phone + large-tablet)

## Overview
**Purpose:** News reader. The feed comes exclusively from our server's merged
feed snapshot, distributed as static copies on R2 — the compact binary
`https://static.maproj.org/news/v2/news.bin` (preferred,
`domain/BinaryFeedParser`) and the JSON snapshot
`https://static.maproj.org/news/v1/news.json` (fallback when the binary
snapshot fails or is missing; `domain/ServerFeedParser`) — republished by
the server's background refresh on every cycle. There is no news endpoint on
the origin and no on-device source crawl. When the static feed fetch fails,
times out, is older than 1 hour, or parses empty, refresh keeps the cached
Room feed visible and surfaces the `feed_refresh_failed` notice. Binary
refreshes send conditional-GET headers (`If-None-Match` / `If-Modified-Since`)
persisted in `NewsPrefs` so an unchanged `news.bin` answers `304 Not Modified`
with zero body transfer (cached validators are ignored and cleared whenever
Room is empty). A `200` response whose `generated_at` matches the last-merged
stamp also skips parsing and the Room re-publish — the cached feed already
shows exactly those articles — and a batch identical to the cache writes
nothing. `CachedArticle` (Room v8) carries secondary indices on
`(publishedAtMillis)`, `(bookmarked, publishedAtMillis)`, and
`(sourceId, publishedAtMillis)`. `BinaryFeedParser.feedStamp` reads only
the leading header bytes from the gzip stream and
`BinaryFeedParser.parseChunked` filters articles by the device's
installed languages (`allowedLanguages`, persisted in
`ServerFeedCacheMeta.languages` so adding a device language triggers a
re-ingest), delivers freshly parsed articles directly to `NewsViewModel`
so cold launches render immediately before Room finishes persisting, and
writes changed rows inside a single Room write transaction (skipping
existence lookups when Room starts empty). On-device search scans the
loaded in-memory corpus directly for titles/keywords/sources (~5 ms) and
queries SQLite only for downloaded `CachedBody` rows (with a Room query
fallback when no in-memory corpus is supplied). Catalog lookups
(`SourceCatalog.byId`/`byName`/`localSourceIdsFor`/`searchableSources`/
`groupedLocalRegions`) are indexed and cached once at first use;
`NewsViewModel` uses a two-phase cold start (loading a bounded recent
window first to resolve `Route.Loading` before launching `refresh()` and
hydrating the full corpus in the background, and keeping `isRefreshing`
true on an empty DB so `"No articles yet."` never flashes during initial
load), observes bookmarks separately via `bookmarkedUrls` so bookmarking
does not reload the corpus, indexes stories by `id` and article URL for
O(1) story/search lookups, and runs category/location filtering via
`collectLatest` on `Dispatchers.Default` so chip taps cancel in-flight
work. `Story` precomputes its derived display and ranking fields once at
construction, and `ArticleExtractor` scores candidate DOM containers in a
single bottom-up O(N) pass that excludes chrome subtrees. Every source is
always in the corpus (no per-source toggle); category + search are the
filters, plus the device-language filter (`domain/DeviceLanguages`, applied in
`NewsViewModel` to feed and search stories): a story shows only when
any member article's language is among every language installed on
the device (the system locale list from Settings → Languages / region
settings, read in `platform/NewsViewModel.deviceLanguagePrimaries` —
all installed languages, not just the selected UI language; unknown
language always shows, and saved/bookmarked articles are never
filtered). An empty feed with a non-empty corpus then reports
`feed_empty_languages`, and
`domain/FeedRanking` orders the story feed client-side by a
freshness-decayed importance score, then newest first (search keeps
its relevance order): effective count (the server's
`story_independent`, Room v4, which counts verbatim wire copies once,
plus a curated-outlet bonus via `SourceCatalog.isCurated`, the
catalog's first 88 rows) multiplied by 0.5^(age/18h) against the
freshest story in the set, plus a small hero-image bonus and a 0.6x
demotion for entertainment-only stories (server `entertainment`
headline topic, binary topics bit 4); card labels still show the raw
source count.
Rank keys are computed once per story before sorting (a comparator
that rescans articles per comparison makes tab switches take minutes
at six-figure story counts).
The server feed enters Room uncapped: the whole published feed is
kept and nothing is pruned by article count (there is no article
maximum at any stage — server pool, published feed, or Room cache).
All tabs file by the story representative: Science/Technology by
its source tag or headline `topics` classification
(`FeedArticle.topics`, Room v3; `domain/TopicRelevance` blocks
entertainment/music/celebrity/sports false positives on Science),
World/US by its source, and Local by its source's region matching
the user's set location (`LocalNews.matches`: the source's
most-specific component must be among the chosen components, so a
city pick gets that city's outlets plus statewide ones — not every
outlet in the state; a state typed alone gets the whole state)
combined with `domain/LocalRelevance` geographic scoring that
excludes syndicated non-local world/national wire stories carried
by local metro outlets and ranks genuine local city/metro/civic
reporting first.
Every feed item is a story (`domain/Story`, mechanical grouping by
exact server `storyId` only — singletons included), shown as a card
labelled only with its source count ("1 source" / "N sources", no
lead-source name) and opening the story view. Article reading is always
on-device: publisher HTML is fetched directly and extracted locally. No account.
On-device search (feed screen) runs over the local corpus only — titles,
source names, feed keywords, downloaded bodies (`domain/NewsSearch`).
**Key features:**
- Curated custom feeds (`domain/CuratedFeed`, `domain/CuratedFeedQuery`,
  persisted as a JSON list in `NewsPrefs` under the backed-up `news`
  DataStore): users create, edit, select, and delete named feeds filtered
  by boolean queries (`AND`/implicit space, `OR`, `NOT`/`-`, parentheses
  with precedence `NOT > AND > OR`, quoted/unquoted values, and field
  predicates `source=`, `topic=`, `contains=`, `title=`, `author=`,
  `location=`, `lang=`, `date` with `=`/`>=`/`<=`/`>`/`<`, `after=`,
  `before=`, and `age` such as `age<=24h`/`age<=7d` evaluated against an
  injected `nowEpochMs`). Saved curated feeds appear as chips in
  `ui/FeedCategoryBar` alongside a `+ Curated` chip and an inline query
  strip with an Edit action; `Route.CuratedFeedEditorDialog` and
  `Route.DeleteCuratedFeedDialog` (`DialogPage()`) provide inline syntax
  validation, live match-count preview against loaded stories, quick-insert
  operator/field chips, and clickable loaded source/topic suggestions.
  `author=` matches extracted bylines loaded from cached `CachedBody`
  rows via `NewsDao.allBylines`.
- Built-in source metadata catalog (`domain/SourceCatalog`): bundled data
  asset `/source_catalog.tsv.br` loaded from the classpath (Brotli-compressed
  TSV generated by `scripts/generate_source_catalog.py` from
  `catalog/source_catalog.tsv`). Provides display names, curated-outlet
  ranking flags, category tags, default languages, and Local news regions
  client-side (the server feed carries no category or region fields). Edit
  the TSV data and regenerate the asset; do not add sources as code. New
  sources for the server catalog are proposed by `scripts/harvest_sources.py`
  (`--selftest` runs its offline fixtures). A missing or corrupt asset loads
  as an empty catalog (server feed and cached articles keep working; a
  malformed row drops only that source).
- Local category (`domain/LocalNews`, `SourceCatalog.matchesFeedFilter`):
  the Local chip is a filter to the user's manually set location
  (`Route.LocalLocation`, reached directly from the feed top bar or Local
  empty state and persisted by `NewsPrefs`; never device location), not
  the catalog's whole Local bucket. A source
  passes only when its catalog `region` matches the set location
  component-wise with the trailing country in agreement (a city pick
  also passes statewide outlets of its state, and vice versa). With no
  location set, or no matching downloaded source, Local is empty with
  an honest feed message — national/world/other-local news is never
  substituted. Search within Local applies the same filter. Catalog
  `region` is present on every Local-tagged source and on no other
  source; non-US outlets harvested under a same-named US state (e.g.
  `.ge` Georgia-country feeds) are World, not Local.
- Room-cached feed + extracted article bodies (offline reading) and
  bookmarks: saving/bookmarking an article immediately persists the
  bookmark row and launches an off-main background prefetch
  (`NewsRepository.prefetchArticleBody`, deduplicating in-flight
  fetches with `articleBody` and failing silently when offline) so
  saved articles open offline even when never opened online.
- Multi-stage article extraction in `domain/ArticleExtractor` over a
  tolerant HTML5-style DOM (`domain/HtmlDom`, with implicit `<p>`/`<li>`
  auto-closing and block-boundary-only spacing), full HTML5 named/numeric
  entity decoding and BOM/HTTP/meta charset sniffing (`domain/HtmlEntities`),
  token-aware chrome and multilingual boilerplate filtering
  (`domain/ArticleBoilerplate`), and structured-data extraction
  (`domain/StructuredArticleExtractor`: JSON-LD `NewsArticle`/`@graph`/
  `LiveBlogPosting`, Arc `Fusion.globalContent`, and Next.js `__NEXT_DATA__`);
  reader with text size, serif/sans, and an `Open in browser` fallback
  beside `Retry` in the extraction error state (plus a top-bar browser
  action), strictly validating `http`/`https` URLs (`isValidBrowserUrl`)
  and launching via `ExternalIntents.launch`. DOM scoring skips chrome subtrees, supports
  leaf prose `<div>` containers, multi-sibling text-block aggregation,
  React Streaming SSR `<div hidden id="S:...">` Suspense chunks, CJK
  character weighting, and title-overlap re-ranking, while protecting
  explicit `articleBody` containers and metered `<p class="paywall">` /
  `subscriber-preview` / `subscriber-only` wrappers. Quality selection
  keeps DOM formatting when coverage matches and promotes JSON-LD or SSR
  hydration when DOM is empty, truncated, or off-topic.
  `data/NewsRepository.articleBody` follows advertised `<link rel="amphtml">`
  URLs plus AMP/`?output=1` variants for short extractions and never caches
  or returns an empty body (it throws, so the reader shows its error/retry
  state instead of a blank page)

## Architecture / data-flow
`ui/` feed/reader/saved → `platform/NewsViewModel` (persists active
category filter and search query in `SavedStateHandle`, runs story
grouping/filtering/ranking and search on `Dispatchers.Default`) →
`data/NewsRepository` (Room via `library/room`; static feed fetch +
on-device article body fetch/extraction) + `data/NewsPrefs` (DataStore
owner with `ReplaceFileCorruptionHandler` recovery to documented defaults) →
`network/Networking` (the single networking entry point, `NetworkClient`
with `TrustBundle.SYSTEM` — publisher hosts are arbitrary, so no reduced
bundle can cover them; SYSTEM also covers static.maproj.org, whereas
FIRST_PARTY would break publisher fetches; `fetchText` rejects non-HTTP(S)
URLs and control characters, sends standard non-identifying browser headers
with `gzip, deflate, br`, follows redirects with a per-request host-scoped
session cookie jar, retries transient 5xx/429/I/O failures once, and decodes
bodies via `HtmlEntities.decodeHtmlBytes`; the static feed goes through
`Networking.fetchServerFeedBytesConditional` → `StaticMirror.getStaticIfChanged`
(`news.bin`, `304 Not Modified` when unchanged) with fallback to
`Networking.fetchServerFeedText` → `StaticMirror.getStatic` (`news.json`,
R2 only, no origin fallback)) → `domain/` parsers and extractor (pure, no Android
imports). Startup holds `Route.Loading` (`ui/NewsLoadingScreen.kt`, keeping
the search bar, Saved/Location actions, and category filter chips visible
inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` with a
clean empty body) via `rememberLoadingNavBackStack` until
`NewsViewModel.hasLoaded` flips true on the first Room cache and
local-location emission, then crossfades (`LoadingPage()`) to `Route.Feed`.
On medium/expanded widths `MainNavigation` pairs `Feed`/`Saved`
(`ListPage`, with detail placeholders on `Feed` and `Saved`) beside
`Story`/`Reader`/`LocalLocation` (`ListDetailPage`), replacing open detail
entries in place; standalone wide feeds use an adaptive multi-column grid
and detail/reader/saved/location screens cap measure with
`DesktopMaxWidthContainer`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost` inside `OfflineAware`: on headsets with spatial UI the news UI renders in a spatial panel; everywhere else it renders directly, unchanged. News has no watch or TV routing, so no other entry point is affected.

## Entry points + reading order
`Route` (`Loading` / `Feed` / `Story` / `Reader(url)` / `Saved` / `LocalLocation` / `CuratedFeedEditorDialog(feedId)` / `DeleteCuratedFeedDialog(feedId, feedName)`) → `MainActivity.kt`
→ `Navigation.kt` → `ui/NewsLoadingScreen.kt` + `ui/FeedScreen.kt` + `ui/FeedCategoryBar.kt` + `ui/dialogs/CuratedFeedEditorDialog.kt` → `platform/NewsViewModel.kt` + `platform/NewsCorpusIndex.kt` → `data/NewsRepository.kt` + `data/NewsPrefs.kt`
→ `domain/CuratedFeedQuery.kt` + `domain/BinaryFeedParser.kt` + `domain/ServerFeedParser.kt` + `domain/ArticleExtractor.kt`.

## Gotchas
- Backup: the Room DB is a re-derivable feed/body cache and is excluded
  from platform backup (`data_extraction_rules.xml` allowlists only
  `datastore/news.preferences_pb`); the server-feed stamp and HTTP
  conditional-GET validators (`ETag`, `Last-Modified`) live in the
  separate non-backed-up `news_feed_cache` DataStore (and are ignored
  and cleared whenever Room is empty) so stale validators cannot
  suppress the first merge into an empty DB.
- Selection is navigation: the article URL lives in `Route.Reader`, never
  in ViewModel state that swaps list→detail.
- A failing static feed refresh leaves the cached feed visible and shows
  the `feed_refresh_failed` notice.
- Extraction quality is judged by `ExtractedArticle.bodyChars`; truncated
  extractions usually mean the source changed its markup or paywall.

## Screenshot coverage
Every `Route` leaf (`Loading`/`Feed`/`Story`/`Reader`/`Saved`/`LocalLocation`/`CuratedFeedEditorDialog`/`DeleteCuratedFeedDialog`) has a capture in `src/screenshotTest` named `<n>-<route-key>`; the fatal `RouteScreenshotCoverage` lint enforces it (no exemptions here). Dialog UI (`CuratedFeedEditorDialog`, `DeleteCuratedFeedDialog`) uses `Route` destinations with `DialogPage()` metadata, never screen-local dialog state. Convention: `docs/screenshot-coverage.md`.

## Verify (this module only)
```
./gradlew :news:compileDevKotlin -PformFactor=phone
./gradlew :news:testDevUnitTest -PformFactor=phone
./gradlew :news:lint -PformFactor=phone
```
