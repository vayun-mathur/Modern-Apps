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
- Host security bounds every plugin runs under: fetches are HTTPS-only
  to public hosts (no loopback/private/link-local/CGNAT targets, and
  `localhost`/`.local`/`.internal`/`.home.arpa` names are rejected; a
  public hostname that resolves to a private address is not blocked),
  bodies and responses are capped at 8 MiB, a call is killed after 30 s,
  CDM sessions are closed when the call returns, and session saves cannot
  overwrite the stored username/password. A server reply that quotes a
  stored cookie or token back has that value redacted before the error
  is shown, persisted, or logged. Installing a plugin is a trust
  decision: the plugin sees its own addon's credentials by design.
- Host bindings (capabilities only, no provider logic): `__ufetch`,
  `__uwasm_embedded`/`__uwasm_new`/`__uwasm_alloc`/`__uwasm_write`/
  `__uwasm_read`/`__uwasm_call`/`__uwasm_free` (max 8 live instances,
  8 MiB per module/allocation), `__uaesgcm_open`, `__uaescbc_seal`,
  `__urand`, `__usha256`, `__uhmac_sha256`,
  `__udrm_widevine_keyrequest` (streaming key request only, never a
  provision request; max 4 open CDM sessions per call), the CDM
  CryptoSession family `__uwv_provide`/`__uwv_encrypt`/`__uwv_decrypt`/
  `__uwv_sign`/`__uwv_verify`/`__uwv_close` (session keys never leave
  the CDM), and `__usaveconfig(json)`.
- Session persistence: `__usaveconfig(json)` during a call, or a
  string-valued `session` field on the `resolve()` result, is forwarded
  to `AddonConfigSaver` — a per-addon serialised read-merge-write into
  the encrypted Room config (stored config re-read at write time, blank
  keys dropped, saves for a deleted addon dropped, bounded to 64
  entries / 128-char keys / 256K-char values, never overwriting
  `username`/`password`, no config value logged). Merely mutating the
  in-memory config copy inside `resolve()` does not persist.
- Resolution budget: `PluginRegistry` resolves the default addon first,
  then priority fallbacks, under one overall 60 s budget for the whole
  Detail resolve (each JS call is itself capped at 30 s); addons not
  reached inside the budget are reported as timed out, not tried.
- Sign-in UX: JS addon detail screens (phone and TV) offer
  username/password + Sign in, show a signed-in state derived from the
  saved session keys, and offer Sign out, which clears only those
  session keys (credentials and user-set options are kept). Netflix
  addons additionally get a labelled `viewableId` field on both detail
  screens, persisted by the same Save settings action.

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

## disneyplus.js — Disney+ (version 0.2.6)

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

## netflix.js — Netflix (version 0.3.2, experimental)

Import `netflix.js`, type your Netflix email and password, and tap
**Sign in**. The plugin builds an ESN, performs Widevine entity
authentication through the host CDM bridge
(`__udrm_widevine_keyrequest`), takes an MSL master token from the MSL
handshake, runs MSL user authentication with the email/password, then
plays via the MSL `licensedManifest` playback call. MSL headers and
payload chunks after the handshake are encrypted and signed through
the CDM crypto session (`__uwv_*`); the session keys never leave the
CDM. It returns the stream URL with an empty `licenseUrl`: no separate
licence URL is handed to the player, so Netflix titles cannot actually
play in UniFlix yet — the `licensedManifest` response's licence bytes
are bound to the CDM session that issued the challenge, which the host
closes before `resolve()` returns, and the player can only query a
licence URL with its own CDM session. Treat this plugin as
sign-in/MSL experimentation, not playback. If a step is rejected, the
server's response text is surfaced verbatim (status + body excerpt).

Two config values cannot be derived inside the flow: `appKey` /
`appId` / `appKeyVersion` (the Widevine app-id HMAC triple, kept
behind runtime string decryption in the official app) and
`viewableId` (the Netflix title id; the app's title search is GraphQL
over NetflixId cookies, not an MSL method). Set the app-key triple
in Advanced settings (JSON) on the Addon detail screen and Save
settings; set `viewableId` in the Netflix title ID field there.

Session keys returned by `login()`: `esn`, `masterToken`,
`userIdToken`, `securityLevel`.

## paramountplus.js — Paramount+ (version 1.6.1)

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

## Live verification (anonymous probes)

`src/test/java/com/vayunmathur/uniflix/data/LiveProbeTest.kt` replays the
plugins' anonymous (no-credential) calls and records the observed
status/shape per endpoint. It is off by default; re-run it with:

```
UNIFLIX_LIVE_PROBE=1 ./gradlew :uniflix:testDevUnitTest --tests "*LiveProbeTest*"
```

Results print as `LIVE-PROBE` lines and append to
`uniflix/build/live-probe-results.txt`. The probe takes its proxy from
`UNIFLIX_LIVE_PROXY`, the JVM proxy properties, or `https_proxy`/`http_proxy`,
and records transport failures separately from real HTTP responses: on a
CDN-filtered egress a transport failure is not evidence about an endpoint.
The only credential-shaped call it ever sends is Max `/login` with an
explicitly empty username/password body. Facts below were observed from a
datacenter egress proxy, so IP/geolocation values describe that egress,
not a viewer device.

### Paramount+

| Endpoint (anonymous, no cookie) | Observed |
|---|---|
| `GET /apps/user/ip.json` without `at` | 200 `{"success":true,"ip":…,"region":"US"}` — `at` is not required here, and the live reply does carry `region` (the decompiled serializer lists only `success`/`ip`). |
| `GET /apps/user/ip.json` with `at` | 200, same `{ip, region, success}` shape. |
| `GET /apps-api/v3.0/{deviceType}/contentsearch/search.json?term=…` without `at` | 400 with an empty body — `at` is required. |
| Same, with `at` | 200 `{queryTerm, success, terms}`; 10 terms for a sample title (5 `show`, 5 `movie`); term keys include `term_type`, `show_id`, `cms_id`, `title`, `type`. Content search works with no session cookie. |
| Same URL with a `/content` segment inserted (`{content}` non-empty) | 404 `{"status":404,"error":"Not Found","path":"/api/content/ext/v3.0/…"}` — the `{content}` template segment is empty in practice; the plugin's URL is the served one. |
| `POST /apps-api/v3.4/{deviceType}/irdeto-control/session-token.json` without `at` | 400 with an empty body. |
| Same, with `at`, no cookie | 200 `{"isLoggedIn":false,"errors":"User is not logged in please log in.","success":false}` — the anonymous failure shape carries `isLoggedIn` and a string `errors`, with no `message`, `invalidIp`, or `ls_session` keys. Playback success shapes and geo/rule failure texts still need an authenticated session to observe. |

### Max

| Endpoint | Observed |
|---|---|
| `POST /labs/api/v1/sessions/feature-flags/decisions` unsigned, body `{"projectId":…}` | 400 `{"errors":[{"status":"400","code":"invalid.token","message":"Token is missing or not valid"}],"empty":false,"httpStatusCode":400}` — the `config-hmac` flag is not returned to this unsigned call from this egress, so the full flag shape stays unverified here (it may need a token this probe does not have, or the egress is rejected). |
| `POST /login` with an empty-credential body, unsigned | 404 with an empty body. The labs-signed variant is skipped automatically when the labs key is unavailable, so the signed error shape (`errors[0].code` etc.) stays credential/key-gated. |

### Disney+

| Endpoint (anonymous) | Observed |
|---|---|
| `GET client-sdk-configs.bamgrid.com/bam-sdk/v7.0/{clientId}/android/v27.0.0/google/handset/prod.json` | 200, ~100 KB. Top keys `{application, commonHeaders, commonValues, logger, services}`; 37 services. `commonValues` is only `{platformId: android}` — there is no DSS `apiKey` value in the document, only `{apiKey}` placeholders in endpoint headers, so the plugin's embedded key is still required. |
| Bootstrap `explore.search` | `GET https://disney.api.edge.bamgrid.com/explore/{version}/search` |
| Bootstrap `content.getSearchResults` | `GET https://disney.content.edge.bamgrid.com/svc/search/{partner}/version/{apiVersion}/region/{region}/audience/k-{kidsModeEnabled},l-true/maturity/{impliedMaturityRating}/language/{appLanguage}/queryType/{queryType}/pageSize/{pageSize}/query/{query}` |
| Bootstrap `content.getDmcSeasons` / `getDmcEpisodes` | `GET …/svc/content/DmcSeasons/version/{apiVersion}/region/{region}/audience/…/language/{appLanguage}/encodedSeriesId/{encodedSeriesId}` / `GET …/svc/content/DmcEpisodes/version/{apiVersion}/region/{region}/audience/…/language/{appLanguage}/seasonId/{seasonId}/pageSize/{pageSize}/page/{page}` |
| Bootstrap `media.mediaPayload` | `POST https://disney.playback.edge.bamgrid.com/v7/playback/{scenario}`; media extras give `playbackEncryptionDefault=ctr`, `mediaQualityDefault=regular`. |
| Bootstrap `drm.widevineLicense` | `POST https://disney.playback.edge.bamgrid.com/widevine/v1/obtain-license` — the online licence href lives in the bootstrap `drm` service. |
| `GET login.disney.com/api/graphql/` `getSiteConfig` (countryCode US) | 200 `data.getSiteConfig.security.reCAPTCHA = {"enabled":true,"siteKey":…}` — reCAPTCHA is on for this client/country. Adding `x-disney-identity-language-preference: en_US` (which the plugin sends) instead returns `data:null` with a GuestController `INVALID_VALUE` error. |
| `GET global.edge.bamgrid.com/jgc/v8/client/DTCI-DISNEYPLUS.GC.AND-PROD/` | 404 `NotFound` — no `apiKey` is delivered here anonymously. |

Search/media *responses* (cursor fields, payload shapes) still need an
authenticated DSS token; only their href templates are settled above.

### Netflix

No anonymous probe exists by design: every API/playback call is an MSL
message whose entity authentication is a Widevine CDM challenge bound to a
server-registered ESN, and the plugin host has no MediaDrm bridge. Nothing
about Netflix playback can be settled without credentials and a CDM.
