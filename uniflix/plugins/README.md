# UniFlix plugins

Installable JavaScript plugins are imported in-app (Addons → import `.js`).
This directory holds the plugins maintained with UniFlix; the app itself
ships with no provider installed.

## Shared plugin contract

Every maintained plugin follows the same contract, which the host
(`JsPluginManifest`, `JsPluginEngine`, `JsStreamProvider`) implements:

- Header, as the first line:
  `// @uniflix-plugin id=<id> name="<name>" version=<version>`
  with `id` matching `[a-z0-9][a-z0-9._-]*`. Versions are per-plugin;
  bump a plugin's version whenever its file changes.
- Four sync functions returning JSON strings (no promises):
  `login(config)`, `resolve(args)`, `servers()` and `alternates(args)`.
  `alternates(args)` re-runs `resolve(args)` and wraps the single result
  in a one-element array, returning `"[]"` on failure. `servers()`
  returns a one-element array with the plugin's display name.
- `login(config)` takes the addon config object and returns a flat
  string-to-string session map. The app merges that map into the stored
  addon config. `resolve(args)` signs in lazily from the same config
  when no usable session is stored yet.
- `resolve(args)` receives `tmdb`, `type` (`movie`/`series`), `season`,
  `episode`, `server`, `config` (a JSON string), `title` and `year`.
  Plugins take the catalog title from `args.title` only: the app supplies
  it through its keyless TMDB proxy, so no plugin takes, requires, or
  sends a TMDB key.
- `resolve(args)` returns an object with `streamUrl` and `title`, plus
  the optional DRM/stream fields the player consumes: `licenseUrl`,
  `drmScheme` (`"widevine"` when a licence URL is returned),
  `licenseHeaders`, `headers` and `subtitles`. An empty `licenseUrl`
  means a clear stream (or a stream whose licence is not a separate
  player request); the host only builds a DRM configuration when
  `licenseUrl` is non-empty. No maintained plugin returns `subtitles`.
- The only user input in every plugin is `username` + `password` from
  the addon detail screen's Sign in form (the same values may be set by
  hand as `{"username": "…", "password": "…"}` in the config JSON).
  Everything else in the config is a session value the plugin itself
  returns from `login()` (see the per-plugin tables) or an internal
  default.
- Errors surface the server's own text: failed requests throw with the
  response status and the response body text, and sign-in/playback
  failures carry the server's error code, detail, or body excerpt
  instead of a generic message.
- No file in this directory contains a viewer's credentials, a session
  token, or a private API key, and no plugin logs credentials. The only
  embedded constants are public identifiers distributed with the
  official apps (a client/project id, and — for Paramount+ — the
  official app's published `at`-token key/secret that every official
  install carries). Credentials and returned session values are stored
  only in the app's encrypted on-device database.

## max.js — Max (version 1.0.0)

Import `max.js`, type your Max email and password in its detail screen,
and tap **Sign in**. The plugin fetches the Bolt HMAC key from the labs
feature-flags endpoint (`POST /labs/api/v1/sessions/feature-flags/decisions`),
signs `POST /login` with that key (pure-JS SHA-256/HMAC), exchanges the
returned GI token at `GET /v2_token?realm=bolt` for a Bolt JWT pair,
then searches the CMS and plays via
`POST /playback-orchestrator/any/playback-orchestrator/v1/playbackInfo`
(DASH manifest + Widevine
licence URL, with the access token as a stream `Authorization` header).
If Max flags the sign-in with an Arkose security challenge
(`arkoseRequired`), the plugin surfaces that error — it cannot complete
an interactive challenge.

Session keys returned by `login()`: `accessToken`, `refreshToken`,
`deviceId`, `applicationSessionId`, `keyId`, `hmacKey`.

## disneyplus.js — Disney+ (version 0.1.1)

Import `disneyplus.js`, type your Disney+ email and password, and tap
**Sign in**. The plugin fetches the BAM bootstrap config, registers the
device and runs the MyDisney password login via GraphQL, exchanges the
device grant for a DSS access token,
then searches the config-templated explore endpoint and plays via the
config-templated media endpoint (DASH + Widevine licence URL from the
config's DRM endpoint, with `Authorization` and, when present,
`x-dss-client-api-key` licence headers). Server-triggered reCAPTCHA,
email-code, or consent steps cannot be completed in a plugin and are
surfaced from the server's error text.

Session keys returned by `login()`: `accessToken`, `refreshToken`,
`deviceId`, `deviceAssertion`, `apiKey`, `configJson`, `expiresAt`
(millisecond epoch, stored as a string, like every login value).

## netflix.js — Netflix (version 0.3.0, experimental)

Import `netflix.js`, type your Netflix email and password, and tap
**Sign in**. The plugin builds an ESN, performs Widevine entity
authentication through the host CDM bridge
(`__udrm_widevine_keyrequest`), takes an MSL master token from the MSL
handshake, runs MSL user authentication with the email/password, then
plays via the MSL `licensedManifest` playback call. MSL headers and
payload chunks after the handshake are encrypted and signed through
the CDM crypto session (`__uwv_*`); the session keys never leave the
CDM. It returns the stream URL with an empty `licenseUrl`: no separate
licence URL is handed to the player. If a step is rejected, the
server's response text is surfaced verbatim (status + body excerpt).

Two config values cannot be derived inside the flow: `appKey` /
`appId` / `appKeyVersion` (the Widevine app-id HMAC triple, kept
behind runtime string decryption in the official app) and
`viewableId` (the Netflix title id; the app's title search is GraphQL
over NetflixId cookies, not an MSL method). Set them in the addon
settings alongside the email/password.

Session keys returned by `login()`: `esn`, `masterToken`,
`userIdToken`, `securityLevel`.

## paramountplus.js — Paramount+ (version 1.2.2)

Import `paramountplus.js`, type your Paramount+ email and password in
its detail screen, and tap **Sign in**. Credentials and the returned
session are stored only in the app's encrypted on-device database.

### How it works

Reverse-engineered from the official Android app (`com.cbs.app` 17.5.0):

1. Every `apps-api` request carries
   `?at=<AES-256-CBC(millis|appSecret)>`, built by `atToken()` with the
   official app's published key/secret; without it the API rejects the
   call.
2. Sign-in: `POST /apps-api/v2.1/{deviceType}/auth/login.json` as a
   form (`j_username`, `j_password`, `deviceId`). A failed sign-in
   comes back as `{success: false, errorCode: …}` and that code is
   surfaced. On success the session cookie is taken from the response's
   `Set-Cookie` headers; `login()` returns `{cookie, deviceId}` for the
   app to store. Playback re-signs-in automatically when no cookie is
   stored, and once more when a stored cookie's playback session fails.
3. Title lookup uses the app-supplied `args.title` only (see the shared
   contract). Search:
   `GET /apps-api/v3.0/{deviceType}/contentsearch/search.json?term=<title>`
   returns terms carrying `show_id` (series) or `movie_content_id`
   (movies). Episodes are matched exactly by season/episode through the
   show's Episodes section (`…/shows/{show_id}/menu.json` →
   `…/videos/config/{uniqueName}.json` →
   `…/videos/section/{id}.json?begin=&rows=`, paged to the section's
   `itemCount`).
4. Playback: `POST /apps-api/v3.4/{deviceType}/irdeto-control/session-token.json`
   (Topaz/Irdeto session request). The response carries `streamingUrl`,
   the Widevine licence URL (`url`), and `ls_session`, which is sent as
   a Bearer token in both the licence and stream headers (the stream
   request also carries the session cookie). A failed session surfaces
   the server reply — status, `success`/`invalidIp`/`isInVPN`/
   `rulesMatched` flags and body excerpt.

Session keys returned by `login()`: `cookie`, `deviceId`.

Optional config keys (internal defaults otherwise): `deviceType`
(default `androidphone`), `deviceId`, `appVersion` (default `17.5.0`)
and `licenseUrl`, used only as a fallback when the session response
carries no licence URL. UniFlix passes a returned licence URL to the
platform Widevine CDM, which still acquires the licence from
Paramount's server — DRM is honoured, not bypassed.

### Limits

- Matching is by catalog title + season/episode; a title Paramount+
  lists under a very different name will not match.
- Movie search relies on the same search response carrying a
  `movie_content_id`-bearing term; if the backend returns shows only
  for a movie query, the plugin reports no match instead of guessing.
- A Widevine title plays only when the session response (or the
  `licenseUrl` fallback) yields a licence endpoint valid for your
  session; otherwise the player surfaces the licence error. Clear
  streams play with no licence URL.
