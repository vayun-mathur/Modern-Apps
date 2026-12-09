# UniFlix plugins

UniFlix ships with no provider installed. A provider arrives as a
JavaScript plugin file (`.js`) that the viewer imports in the app.
This directory holds the plugins maintained with UniFlix.

## Setup guide

### Import a plugin

1. Open **Addons**.
2. Tap **Import .js** and pick the plugin file (for example `max.js`).
3. The plugin appears in the addon list. Tap it to open its detail
   screen.
4. On TV, the same import action sits on the addon detail screen. A TV
   with no file picker shows "No file picker is available on this TV,
   so a .js plugin can't be imported here." — import on a device with
   a file picker instead.

### Sign in on the detail screen

Every maintained plugin uses the same detail-screen fields:

- **Username or email** and **Password**: the viewer's own account
  credentials for that provider. **Sign in** stays disabled until both
  fields hold text. The same values sit in the config JSON as
  `{"username": "…", "password": "…"}` when set by hand.
- **Sign in** runs the plugin's sign-in and saves the returned session
  on this device.
- Success reads **Signed in — session saved on this device.** The
  addon list card reads **Signed in**. The app also shows
  "Signed in to <provider>".
- **Not signed in.** means no saved session key sits in the addon's
  config yet; it says nothing about whether the typed credentials are
  correct.
- **Sign out** clears only the saved session keys. The username,
  password and user-set options stay saved, so signing back in needs
  no re-typing. Sign out is a local action; it makes no server-side
  logout call.
- **Advanced settings (JSON, optional)** plus **Save settings** stores
  the optional per-provider keys below. Session keys land there
  automatically at sign-in; no viewer edits them by hand.
- A failure appears as a message and stays on the detail screen as
  **Last error** until a later action succeeds.

Credentials and returned session values sit only in the app's
encrypted on-device database. No plugin file in this directory holds
a viewer's credentials, a session token, or a private API key, and no
plugin logs credentials.

### Max — `max.js` (version 1.2.2)

1. Import `max.js`, open its detail screen, type the Max email and
   password, and tap **Sign in**.
2. Success is the **Signed in** state above. Playback then searches
   the provider catalog and plays with a Widevine licence.

Optional config key: `profileId` in Advanced settings (JSON). The
plugin selects the account's default profile on its own when no
profile is set.

Limits: Max flags some sign-ins with an Arkose security challenge.
The plugin fetches a fred data-exchange blob for the challenge. On
a phone, the app shows that challenge in-app; complete it there
and sign-in retries automatically with the solved token. On TV, the
app asks you to complete the challenge on your phone instead.

### Disney+ — `disneyplus.js` (version 0.3.13)

1. Import `disneyplus.js`, open its detail screen, type the Disney+
   email and password, and tap **Sign in**.
2. Success is the **Signed in** state above. Playback then searches
   the provider catalog and plays with a Widevine licence.
3. The plugin selects the active, default, or first profile on its
   own after sign-in; the detail screen has no profile or PIN field.

Optional config keys: `region` and `configUrl` in Advanced settings
(JSON). An empty `region` follows the session's own region.

Limits: Disney+ runs a reCAPTCHA check for some accounts and
sign-in contexts. The plugin cannot complete that check, so such a
sign-in stays blocked in UniFlix. Email-code and consent steps carry
the same limit.

### Netflix — `netflix.js` (version 0.3.6, experimental)

Netflix titles cannot play in UniFlix yet. This plugin covers
sign-in and playback experimentation only: its playback call returns
licence bytes bound to a short-lived device session instead of a
licence address the player asks with its own session, so the player
has no playable stream to open.

Setup takes three values beyond the shared sign-in fields:

1. Import `netflix.js` and open its detail screen.
2. In **Advanced settings (JSON)**, set the app-key keys and tap
   **Save settings**: `appKey`, `appId` and `appKeyVersion`. Sign in
   refuses to run without `appKey` (see the exact error below). The
   app ships none of these values.
3. In the **Netflix title ID (viewableId)** field, set the title id —
   the number in the title's `netflix.com/title/<id>` link, or the
   bare number — and save it with **Save settings** on the same
   screen. One saved `viewableId` names one title.
4. Type the Netflix email and password and tap **Sign in**. Success
   is the **Signed in** state above; it confirms the sign-in session,
   not playback.

### Paramount+ — `paramountplus.js` (version 1.6.8)

1. Import `paramountplus.js`, open its detail screen, type the
   Paramount+ email and password, and tap **Sign in**.
2. Success is the **Signed in** state above. Playback then searches
   by catalog title and season/episode and plays with a Widevine
   licence when the playback session returns a licence address;
   clear streams play with no licence address.
3. With no saved cookie and no saved credentials, playback uses the
   anonymous Topaz endpoint (`anonymous-session-token.json`) instead
   of the signed-in one (`session-token.json`): free/clear titles can
   play with no sign-in at all, while a paid title fails asking you
   to sign in in the addon settings first (see Troubleshooting).

Optional config keys: `deviceType` (default `androidphone`),
`appVersion` (default `17.5.0`) and `licenseUrl` in Advanced settings
(JSON). `licenseUrl` acts only as a fallback when a playback session
returns no licence address.

Limits: title matching follows the catalog title plus
season/episode. When the catalog year is known and several
same-title candidates exist, each candidate's year is fetched
from its detail reply (show premiere date; movie video detail)
and the exact-year candidate plays; candidates that cannot be
told apart are reported as an ambiguous match instead of one
playing at random. A title the provider lists under a very
different name finds no match, and a movie query whose search
returns shows only reports no match.

## Errors a viewer sees, and what each means

Sign-in and playback failures show the provider's own error text on
the detail screen. The exact texts below name the step that fails.

### Any plugin

- "Enter your <provider> email and password, then Sign in" — the
  sign-in runs with an empty username or password. Fill both fields.
- "The addon failed without an error message." — the plugin fails
  without text of its own.
- A provider request failure carries its HTTP status and a body
  excerpt (for example "Disney+ request failed (403) for <address>:
  …"). The status and excerpt come from the provider's reply.

### Max

- Arkose challenge — Max flags the login (the server codes
  `arkoseRequired` and `arkose.required` both land here). On a phone
  the app shows the challenge in-app and sign-in retries
  automatically once you complete it; on TV the app asks you to
  complete the challenge on your phone.
- "Max needs a security check but the labs config did not include
  the Arkose site key — try again" — Max flagged the login but the
  labs config carried no Arkose site key or API domain, so no
  challenge can be shown. Try again later.
- "Max sign-in failed: arkose challenge token was rejected or
  expired — try Sign in again and complete the new challenge" — the
  solved challenge token did not hold. Sign in again and complete
  the new challenge.
- "Max sign-in failed: arkoseRequired — Max asked for a security
  challenge this plugin cannot complete; sign in once in the official
  Max app, then try again" — Max reports Arkose as disabled for this
  sign-in (in the labs config or the fred data exchange), so no
  in-app challenge is offered. Signing in once in the official app
  may clear the flag.
- "Max sign-in failed: the selected profile is PIN-locked; unlock it
  in the official Max app, then try again" and the "default profile"
  variant — the profile the plugin must use carries a PIN. The
  plugin never asks for or guesses a profile PIN.
- "Max session was revoked; sign in again in the addon settings" and
  "Max session expired; sign in again in the addon settings" — the
  saved session is dead and automatic recovery exhausts its one
  re-login. Sign in again on the detail screen.
- "Max has no match for '<title>'" — the provider catalog holds no
  title under the catalog name the app supplies.

### Disney+

- "Disney+ asked for a reCAPTCHA check — this plugin cannot complete
  that sign-in" — Disney+ demands a reCAPTCHA check for this sign-in.
  No field in the app completes it; the sign-in stays blocked.
- "Disney+ email or password is incorrect" — the provider rejects
  the credentials. Check the email and password and try again.
- "Disney+ does not accept that email address" — the provider
  rejects the email itself.
- "Disney+ sign-in needs a one-time verification code — this plugin
  cannot complete that step" — the account demands an email or
  one-time code step.
- "Disney+ account is blocked or locked; sign in on disneyplus.com
  to resolve it" — the account itself blocks sign-in.
- "Disney+ sign-in is temporarily throttled; wait a few minutes and
  try again" and "Disney+ sign-in service is temporarily unavailable;
  try again later" — the provider side refuses or fails the attempt
  for now.
- "Disney+ sign-in session expired; try signing in again" — the
  sign-in attempt itself expires before it completes.
- Any other Disney+ failure reads "Disney+ sign-in failed: …" with
  the provider's message and code.

### Netflix

- "Netflix app key is not configured: add appId, appKeyVersion and
  appKey (base64, from a live trace) in Advanced settings (JSON),
  then Save settings; the APK does not ship them." — the app-key
  triple is missing. Add the three keys and save before signing in.
- "Netflix viewableId missing: set Netflix title ID (viewableId) on
  the Addon detail screen to its netflix.com/title/<id> URL or bare
  id, then Save settings" — playback runs with no saved title id.
- "Netflix returned licence bytes (licenseResponseBase64) bound to
  the CDM session that issued the challenge; UniFlix's player uses
  its own session, so no playable stream URL is available for this
  title" — the known Netflix playback limit above, not a sign-in
  problem.
- "Netflix playback error: …" — the playback reply's structured
  error (display message/detail with its code fields).
- "Netflix returned no stream URL for '<title>': …" — the playback
  reply carries no stream address.
- "Netflix master token expired at … and no email/password is
  configured to renew it: sign in again in the addon settings" — the
  saved session expires with no credentials to renew it.
- Other Netflix failures carry the server status, its error code and
  message text, or a body excerpt.

### Paramount+

- "Paramount+ sign-in failed: …" followed by the provider's error
  code (a wrong password arrives as `INVALID_CREDENTIALS`) — check
  the email and password.
- "Paramount+ sign-in failed: too many login attempts, try again
  later" — the provider locks further attempts for now.
- "Paramount+ episode S<season>E<episode> … matched only a
  non-full-episode item …; no playable full episode with those
  numbers exists" — the numeric episode match is a clip or
  preview, not the full episode. No title plays.
- "Paramount+ ambiguous title match for '<title>' (<year>): …
  candidates are indistinguishable: …; refusing to play one at
  random" — several provider titles match the catalog title and
  year and cannot be told apart. No title plays.
- "Paramount+ sign-in failed (…): no session cookie returned" — the
  provider answers without the session cookie playback needs.
- "stored Paramount+ session is not signed in …; sign in again in
  the addon settings" — the health check's login/status call did not
  confirm the saved cookie. Sign in again on the detail screen.
- A playback-session failure shows the reply status with its
  `success`, `invalidIp`, `isInVPN` and `rulesMatched` flags: the
  provider refuses the session for network or region reasons.

### From the player

Playback failures map to provider-actionable text:

- "This provider rejected the playback licence (HTTP …). Your
  sign-in may have expired — sign in again from Addons, then retry."
  — the licence request fails. Sign in again, then retry.
- "Could not obtain a playback licence from this provider. Sign in
  again from Addons, then retry." — the licence step fails with no
  HTTP status to show.
- "This provider rejected the stream (HTTP 401)" or "(HTTP 403)" —
  the stream request itself refuses the saved session.
- "This provider no longer offers this stream (HTTP 404). Try
  another server."
- "This provider is rate-limiting playback (HTTP 429). Wait a
  moment, then retry."
- "This provider's streaming server failed (HTTP …). Try again
  later." for HTTP 500–599.
- "This provider returned a stream format this player cannot read."
- "The stream timed out. Check your connection, then retry." and
  "The stream could not be loaded. Check your connection, then
  retry."
- "Playback failed. Try another server, or sign in again from Addons
  and retry." covers the rest.

## Troubleshooting

- **A plugin update arrives as a new `.js` file.** Re-import the file
  from **Import .js** (on TV, the import button on the addon detail
  screen). A file whose plugin id matches an installed plugin
  replaces its source in place and reports "Updated <name> v<version>";
  the saved config, sign-in, enabled state and order all stay.
  **Refresh manifest** on a JS addon only reminds the viewer to
  re-import the `.js` file.
- **The session expires.** Playback first recovers on its own:
  Paramount+ signs in again when no cookie sits in the config (only
  when credentials are saved — with neither cookie nor credentials
  it uses the anonymous Topaz endpoint above) and
  once more when a stored cookie's playback session fails in an
  auth-shaped way; Disney+ exchanges or refreshes its token and
  signs in again when no usable token remains; Max refreshes its
  token and allows one re-login per playback attempt; Netflix renews
  its tokens inside a playback call and saves the renewal. When
  recovery ends in a "session expired", "session was revoked", or
  player licence error above, sign in again on the detail screen.
- **Max asks for a security challenge.** On a phone, complete the
  in-app challenge the app shows and sign-in retries automatically.
  On TV, complete the challenge on your phone when the TV asks, then
  sign in again.
- **A profile carries a PIN.** Max names a PIN-locked selected or
  default profile at sign-in (exact texts above); unlock it in the
  official Max app, then try again. No plugin asks for a profile PIN.
  Disney+ picks its profile automatically, and a profile step the
  provider refuses surfaces as provider error text.
- **Sign in succeeds and playback still fails.** Read the player
  text: a licence or 401/403 failure points at the saved session, a
  404 or no-match failure points at the title, and the Netflix
  licence-bytes text names the known Netflix limit.
- **The wrong title plays or no title matches.** Matching follows
  the catalog title, year, season and episode the app supplies. A
  provider listing under a very different name finds no match by
  design.

## Live verification (anonymous probes)

`src/test/java/com/vayunmathur/uniflix/data/LiveProbeTest.kt` replays
the plugins' anonymous (no-credential) calls and records the observed
status and key shape per endpoint. It is off by default; re-run it with:

```
UNIFLIX_LIVE_PROBE=1 ./gradlew :uniflix:testDevUnitTest --tests "*LiveProbeTest*"
```

Results print as `LIVE-PROBE` lines and append to
`uniflix/build/live-probe-results.txt`. Token and HMAC key values are
never recorded — only key shapes and presence. Transport failures are
recorded separately from real HTTP responses: on a filtered egress a
transport failure is not evidence about an endpoint. Facts below were
observed 2026-12-06 from a datacenter egress proxy, so IP and routing
values describe that egress, not a viewer device.

### Max (plugin-shaped chain)

| Call (anonymous) | Observed 2026-12-06 |
|---|---|
| `GET /v2_token?realm=bolt` with no disco headers (control) | 500 `server.error` ("no request context present") — the bare call is refused. |
| Same, with the plugin's full disco header set (`User-Agent`, `x-disco-client`, `x-disco-params`, the GUID-derived android-id `x-device-info` string, `x-wbd-time-zone: UTC`, `x-fingerprint-id`) | 200 `{data}` with attributes `{anonymous, realm, token}` — the header set is load-bearing, and the anonymous token chain the plugin ships still works live. |
| `POST /session-context/headwaiter/v1/bootstrap` with the anon token, plugin-shaped headers, body `{}` | 200; top keys `{apiGroups, content, endpoints, id, routing}`, routing `homeMarket=amer`, `tenant=beam`. |
| `POST /labs/api/v1/sessions/feature-flags/decisions` with the anon token after bootstrap | 200; `config-hmac` present, its `config` is an object with keys `{id, key}`, both non-empty strings (values never recorded). |

### Paramount+ (anonymous session)

| Call (anonymous, no cookie) | Observed 2026-12-06 |
|---|---|
| `POST /apps-api/v3.4/{deviceType}/irdeto-control/anonymous-session-token.json` with `at`, plugin-shaped body (including the `ip.json` lookup fields) | 200 `{documentId, playbackSessionId, success}` with `success=true` for the probed title — no `streamingUrl` or `ls_session` key in this reply, so this reply alone gives the plugin no stream address for that title. |
| `POST …/irdeto-control/session-token.json` (the signed-in variant) with `at`, no cookie | 200 `{errors, isLoggedIn, success}` with `success=false`, `isLoggedIn=false` — the auth-shaped failure the plugin re-signs-in on. |
| `GET /apps-api/v3.0/{deviceType}/login/status.json` with `at`, no cookie | 200 `{errors, isLoggedIn, success}` with `success=false`, `isLoggedIn=false` — the anonymous shape the health probe distinguishes a dead stored cookie from; without `at` an empty 400. |

Disney+ profile switching stays account-gated: no anonymous probe
covers it, because a profile switch needs an authenticated account
session the probe never holds.

## Plugin contract (for plugin authors)

The host (`JsPluginManifest`, `JsPluginEngine`, `JsStreamProvider`)
implements this contract for every maintained plugin:

- Header, as the first line:
  `// @uniflix-plugin id=<id> name="<name>" version=<version>`
  with `id` matching `[a-z0-9][a-z0-9._-]*`. Versions are per-plugin;
  a plugin's version bumps whenever its file changes.
- Four sync functions returning JSON strings (no promises):
  `login(config)`, `resolve(args)`, `servers()`, optional `probe(config)` and
  `alternates(args)`. `alternates(args)` re-runs `resolve(args)` and
  wraps the single result in a one-element array, returning `"[]"`
  on failure (Netflix instead surfaces the `resolve()` failure; the
  host maps a thrown alternates call to an empty list either way).
  `servers()` returns a one-element array with the
  plugin's display name.
- `probe(config)` is optional: it returns `{ok, stage, detail}`
  (optional string-valued `session`, persisted like `resolve`'s) and
  must be search-only — session validity plus resolving a known title's
  id, never a playback, manifest or licence fetch — so it finishes well
  inside the host's 30 s call cap. The maintained plugins probe as:
  Paramount+ verified stored cookie (login/status check) / credential
  sign-in (or anonymous) then a content search for "Star Trek"; Max session then a search for
  "The Sopranos"; Disney+ session then a search for "Moana"; Netflix
  reports a corrupt saved master token or missing app keys without a
  network call, passes with no network call when a valid unexpired
  token and the app keys are present, and otherwise makes one sign-in
  attempt when credentials and the app keys are saved (the host
  persists a successful probe sign-in's session).
  A plugin with no `probe` gets the host fallback: `login()` when
  credentials are stored, otherwise `servers()`.
- `login(config)` takes the addon config object and returns a flat
  string-to-string session map. The app merges that map into the
  stored addon config. `resolve(args)` signs in lazily from the same
  config when no usable session sits in the config yet.
- `resolve(args)` receives `tmdb`, `type` (`movie`/`series`),
  `season`, `episode`, `server`, `config` (a JSON string), `title`
  and `year`. Plugins take the catalog title from `args.title` only:
  the app supplies it through its keyless TMDB proxy, so no plugin
  takes, requires, or sends a TMDB key.
- `resolve(args)` returns an object with `streamUrl` and `title`,
  plus the optional DRM/stream fields the player consumes:
  `licenseUrl`, `drmScheme` (`"widevine"` when a licence URL comes
  back), `licenseHeaders`, `headers` and `subtitles`. An empty
  `licenseUrl` means a clear stream (or a stream whose licence is
  no separate player request); the host builds a DRM configuration
  only when `licenseUrl` is non-empty. No maintained plugin returns
  `subtitles`.
- User input beyond credentials sits in the detail screen's labelled
  Netflix `viewableId` field and the optional Advanced-settings keys
  each provider section above names. Everything else in the config
  is a session value the plugin itself returns from `login()` (the
  per-plugin tables below), a refreshed-session save, or an internal
  default.
- Errors surface the server's own text: failed requests throw with
  the response status and the response body text, and sign-in and
  playback failures carry the server's error code, detail, or body
  excerpt where the plugin maps no named text of its own.
- No file in this directory holds a viewer's credentials, a session
  token, or a private API key, and no plugin logs credentials. The
  only embedded constants are public identifiers distributed with
  the official apps (a client/project id, and — for Paramount+ — the
  official app's published `at`-token key/secret that every official
  install carries). Credentials and returned session values sit only
  in the app's encrypted on-device database.
- Host security bounds every plugin runs under: fetches are
  HTTPS-only to public hosts (no loopback/private/link-local/CGNAT
  targets, and `localhost`/`.local`/`.internal`/`.home.arpa` names
  are rejected; a public hostname that resolves to a private address
  is not blocked), bodies and responses are capped at 8 MiB, a call
  is killed after 30 s, CDM sessions close when the call returns,
  and session saves never overwrite the stored username/password. A
  server reply that quotes a stored cookie or token back has that
  value redacted before the error shows, persists, or logs.
  Installing a plugin is a trust decision: the plugin sees its own
  addon's credentials by design.
- Host bindings (capabilities only, no provider logic): `__ufetch`,
  `__uwasm_embedded`/`__uwasm_new`/`__uwasm_alloc`/`__uwasm_write`/
  `__uwasm_read`/`__uwasm_call`/`__uwasm_free` (max 8 live instances,
  8 MiB per module/allocation), `__uaesgcm_open`, `__uaescbc_seal`,
  `__urand`, `__usha256`, `__uhmac_sha256`,
  `__udrm_widevine_keyrequest` (returns a streaming `keyRequest`
  and a distinct `provisionRequest`, plus `duid`/`sessionId`/
  `securityLevel` — maintained plugins use only the streaming
  request; max 4 open CDM sessions per call), the CDM
  CryptoSession family `__uwv_provide`/`__uwv_encrypt`/`__uwv_decrypt`/
  `__uwv_sign`/`__uwv_verify`/`__uwv_close` (session keys never leave
  the CDM), and `__usaveconfig(json)`.
- Session persistence: `__usaveconfig(json)` during a call, or a
  string-valued `session` field on the `resolve()` result, forwards
  to `AddonConfigSaver` — a per-addon serialised read-merge-write
  into the encrypted Room config (stored config re-read at write
  time, blank keys dropped, saves for a deleted addon dropped,
  bounded to 64 entries / 128-char keys / 256K-char values, never
  overwriting `username`/`password`, no config value logged).
  Merely mutating the in-memory config copy inside `resolve()`
  persists nothing.
- Resolution budget: `PluginRegistry` resolves the default addon
  first, then priority fallbacks, under one overall 60 s budget for
  the whole Detail resolve (each JS call is itself capped at 30 s);
  addons the budget never reaches count as timed out, not tried.
- Sign-in UX: JS addon detail screens (phone and TV) offer
  username/password + Sign in, show a signed-in state derived from
  the saved session keys, and offer Sign out, which clears only
  those session keys (credentials and user-set options stay).
  Netflix addons additionally get a labelled `viewableId` field on
  both detail screens, which the same Save settings action persists.

Session keys `login()` returns, per plugin:

| Plugin | Session keys |
|---|---|
| Max | `accessToken`, `refreshToken`, `deviceId`, `applicationSessionId`, `keyId`, `hmacKey`, `anonToken`, `homeMarket`, `tenant`, `sessionState`, `fingerprintId`, `arkoseSiteKey`, `arkoseApiDomain`, and `profileId` when a profile is selected |
| Disney+ | `accessToken`, `refreshToken`, `profileId`, `deviceId`, `deviceAssertion`, `apiKey`, `configJson`, `region`, `expiresAt` (millisecond epoch, stored as a string, like every login value) |
| Netflix | `esn`, `masterToken`, `userIdToken`, `securityLevel` |
| Paramount+ | `cookie`, `deviceId` |

The signed-in state derives from `ADDON_SIGNIN_KEYS` in
`platform/AddonSessionState.kt` — the token/cookie/master-token
family in that table (`cookie`, `accessToken`, `refreshToken`,
`masterToken`, `userIdToken`, `esn`, `securityLevel`,
`applicationSessionId`) — gated by any parseable expiry the config
carries: a Disney+ `expiresAt` gates its access/refresh pair, a
Netflix master-token `expiration` (in its base64 `tokendata`)
gates its session, and an expired Max JWT access token still
counts when a refresh token is saved. Ancillary saved state
(`expiresAt`, `profileId`, `apiKey`, `configJson`,
`deviceAssertion`, `keyId`, `hmacKey`, `deviceId`, `region`) alone
never reads as signed in, and an unparseable expiry counts by
presence rather than hiding the session.
