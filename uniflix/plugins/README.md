# UniFlix plugins

Installable JavaScript plugins are imported in-app (Addons → import `.js`).
This directory holds the plugins maintained with UniFlix; the app itself
ships with no provider installed.

## paramountplus.js — Paramount+

Plays Paramount+ in UniFlix with your own subscription session. Import
`paramountplus.js`, then set its per-addon config JSON:

```json
{
  "tmdbApiKey": "<your TMDB api key>",
  "cookie": "<Cookie header from your signed-in paramountplus.com session>",
  "deviceType": "androidphone",
  "licenseUrl": ""
}
```

- `tmdbApiKey` (required): the plugin receives only a TMDB id, so it looks
  the title up on TMDB, then searches Paramount+ by title.
- `cookie` (required for locked/subscription titles): the session cookie
  from your own signed-in Paramount+ account. It is stored only in the
  addon's config on your device and sent only to paramountplus.com.
- `licenseUrl` (optional): licence endpoint for Widevine DASH titles.
  Clear streams need none. UniFlix passes this to the platform Widevine
  CDM, which still acquires the licence from Paramount's server — DRM is
  honoured, not bypassed.

### How it works

Reverse-engineered from the official Android app (`com.cbs.app` 17.5.0,
decompiled with jadx):

1. `GET api.themoviedb.org/3/{tv|movie}/{tmdbId}` — title lookup.
2. `GET www.paramountplus.com/apps-api/v3.0/{deviceType}/vod/search.json?query=<title>`
   — search. Episode results carry `contentId`, `seriesTitle`,
   `seasonNumber` and `episodeNumber`, so a series request is matched
   exactly by season/episode.
3. `GET www.paramountplus.com/apps-api/v4.0/{deviceType}/streaming-url.json?contentId=…`
   — stream URL (fallback: `/apps-api/v2.0/{deviceType}/video/cid/{contentId}.json`).

The official app establishes a session first
(`POST /apps-api/v3.1/{deviceType}/platform/start.json`, then identity
login) and plays premium titles through a DRM session service that
returns a `streamingUrl` plus a session token for the Widevine licence
request. Anonymous calls to `apps-api` are rejected (HTTP 400), which is
why a signed-in `cookie` is needed for locked content.

### Limits

- Matching is by TMDB title + season/episode; a title Paramount+ lists
  under a very different name will not match.
- Movie search relies on the same search response carrying a
  `contentId`-bearing entry; if the backend returns episodes only for a
  movie query, the plugin reports no match instead of guessing.
- A Widevine title plays only when `licenseUrl` points at a licence
  endpoint valid for your session; otherwise the player surfaces the
  licence error. Free/clear streams play with no licence URL.
