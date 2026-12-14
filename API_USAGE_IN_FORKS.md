# API usage in forks

This document is the policy for any fork of the Modern-Apps apps (including
forks of FindFamily, Office and Voxels, and any other app in this repo) that
wants to use the project's hosted infrastructure. It is a policy document,
not an API reference: it says what a fork **may** connect to, what it
**must not** connect to, and how mirroring works for static files.

If a fork needs something this document does not allow, the fork must
self-host a replacement, drop the feature, or ask the project operator for
an explicit exception **before** shipping. Silence is not an exception.

## Identification: User-Agent (required for every allowed connection)

Every connection this document allows — the relay WebSockets and HTTP
endpoints in §1, and the developer mirror jobs in §2 — **must** send a
`User-Agent` header that identifies the fork. Anonymous, generic, or
impersonating User-Agents are not allowed: no empty `User-Agent`, no bare
library/platform defaults (for example a stock OkHttp, Python, or
`curl/x.y` string with nothing added), and never the upstream project's
name as if the fork were the upstream project.

The `User-Agent` must contain, in this order:

1. **The fork project's name** — its own name, under its own operator.
   A fork may not ship under the names "Modern-Apps", "FindFamily",
   "Office", or "Voxels" in any circumstance, and its `User-Agent`
   must never use those names either; ideally include its version;
2. **A contact email address** for the fork operator — a real mailbox
   the operator reads, so the project operator can reach a human about
   abuse, a misbehaving client, or a needed migration;
3. **Ideally, the fork project's URL** (its homepage, source repository,
   or documentation page).

Recommended shape (one header, product token + parenthesised details):

```
User-Agent: ExampleFamily/1.4.2 (Android; +https://example.org/examplefamily; contact: ops@example.org)
```

```
User-Agent: ExampleOfficeMirror/0.3 (+https://example.org/office-fork; contact: admin@example.net)
```

Rules:

- The **contact email is mandatory**; the URL is strongly recommended
  and expected unless the fork genuinely has no public page yet, in
  which case the email alone must carry the identification. Never invent
  a placeholder address (no `noreply@`, `admin@example.com`, or similar);
  use only a mailbox that actually reaches the fork operator.
- Use the same identity everywhere: the app's WebSocket/HTTP clients and
  the mirror job must all send the fork's `User-Agent`, so traffic from
  one fork is recognisable as one fork.
- Set it explicitly in code (for example on the networking entry point
  that owns the relay connection, and as `curl --user-agent '…'` /
  an equivalent header in the mirror job). Do not rely on a library
  default, and do not copy the upstream apps' `User-Agent` if they send
  one.
- Requests that arrive with no identifying `User-Agent`, a generic
  library default, or another project's name may be treated as
  unidentifiable traffic and blocked without notice. Identification is
  a courtesy that keeps a well-behaved fork reachable instead of
  blockable: if the operator needs to stop a broken client, they will
  contact the address in its `User-Agent` first when one is present.

## Client-only API access, and end-to-end encryption is non-negotiable

Two mandates apply to everything in §1, with no exceptions:

**1. API requests are made by the client, never by a server — ever.**
Every allowed `api.maproj.org` request (the three relay WebSockets and
the Office/Voxels HTTP endpoints) must be made directly by the fork's
client app running on the end user's device, talking straight to
`api.maproj.org`. A fork must never:

- proxy, relay, tunnel, or re-originate API requests through its own
  backend, mirror, gateway, or any other server-side component;
- make server-to-server calls to these APIs on behalf of users (no
  daemons, cron jobs, workers, or "sync services" holding relay
  connections or posting/reading payloads for users);
- pool, share, or multiplex many users' traffic behind one
  server-side connection, or terminate users' relay connections on
  fork-operated infrastructure and re-encrypt/re-send them onward.

The only server-side fetching this document allows anywhere is the
§2 daily mirror of static files to the fork's own servers — and static
files are not API calls. The moment a fork's server touches the relay
APIs for user traffic, the fork is out of policy, regardless of intent.

**2. Breaking end-to-end encryption in a fork is strictly prohibited.**
The relays are zero-knowledge by design: payloads are encrypted on the
sender's device and decrypted only on the recipient's device, and the
server (and any mirror) only ever sees ciphertext and public keys. A
fork must preserve this end to end. In particular, a fork must never:

- send plaintext locations, document content, world state, or any other
  payload content to the relay (or anywhere else) instead of the
  encrypted form;
- generate, hold, escrow, upload, or log users' private keys anywhere
  off the user's own device — keys are created on-device, stay
  on-device, and are never transmitted except as the public-key bundles
  the protocols already define;
- insert a server-side (or any third-party) component that can decrypt
  user payloads: no proxying through a backend that terminates the
  encryption, no "helpful" server-side decryption, transcoding,
  indexing, search, analytics, or content inspection of payloads, and
  no logging of decrypted content;
- weaken, replace, downgrade, or bypass the encryption or peer
  verification (including the post-quantum key bundles and invite/
  fingerprint checks) — for example by skipping verification to make
  pairing "just work", accepting unverified keys, or falling back to
  an unencrypted or classically-encrypted mode the upstream does not
  ship.

If a fork feature seems to require a server that can read user data, or
traffic routed through the fork's own servers, the feature must be
redesigned to work client-to-client over the relay, self-hosted
*without* access to plaintext (a dumb ciphertext relay of the fork's
own), or dropped. There is no exception process for breaking end-to-end
encryption.

## Summary

| Host | Rule for forks |
|---|---|
| `api.maproj.org` | **No connections at all**, except the three relay WebSockets below, plus the four HTTP endpoints each for Office and Voxels. Everything else is forbidden. |
| `static.maproj.org` | **Apps must never connect to it.** Fork developers may mirror files to their own servers, at most **once per day**, and only after checking that the file actually changed (hash check first, see below). |
| `data.maproj.org` | Same as `static.maproj.org`: no app connections ever; developer mirroring at most once per day, hash-check first. |
| Everything else (`maproj.org`, `findfamily.cc`, `*.vayunmathur.com`, `git.maproj.org`, `search.` / `scholar.` / `law.` / `patents.` / `agents.maproj.org`, `doh.` / `rkp.` / `wv.` / `supl.` / `dot.maproj.org`, `mail.maemail.org`, `ota.maproj.org`, …) | **No connections from forks at all**, for any reason. Self-host a replacement or drop the feature. |

The canonical API host is `api.maproj.org`. Legacy hosts that serve the
same relay paths (`findfamily.cc`, `api.findfamily.cc`, `api.vayunmathur.com`)
exist so already-released app versions keep working; forks must use
`api.maproj.org` only and must not add new dependencies on the legacy hosts.

## 1. `api.maproj.org` — WebSocket-only, with one HTTP exception

### 1.1 Allowed

A fork may connect to **exactly** these endpoints, and nothing else on
`api.maproj.org`:

| App | Allowed endpoint(s) | What it does |
|---|---|---|
| FindFamily | `GET wss://api.maproj.org/api/ws` | The live relay socket. Binary frames: `SUB` (subscribes and registers the device's post-quantum ML-KEM-768 + ML-DSA-65 public-key bundle), `GETKEY` (look up a peer's bundle), `PUB` (publish an end-to-end-encrypted location or UWB payload), `MSG` (delivered payloads, redelivered until ACKed in reliable mode), plus tracker/report frames. This socket is the *only* server interaction the current FindFamily client has. |
| Office | `GET wss://api.maproj.org/office/ws` | Live document socket. JSON messages: `{"t":"sub",…}` subscribe to a channel, `{"t":"append",…}` append encrypted ops (also stored and fanned out), `{"t":"presence",…}` relay ephemeral presence (never stored). Server replies with `actions` / `presence` messages. |
| Office | `POST https://api.maproj.org/office/register` | Store this device's public-key bundle for document collaboration. |
| Office | `POST https://api.maproj.org/office/getkey` | Key-directory lookup: get another device's public-key bundle. |
| Office | `POST https://api.maproj.org/office/append` | Append encrypted document ops to a channel's append-only log; returns the new cursor. |
| Office | `POST https://api.maproj.org/office/pull` | Read document ops at or after a cursor (catching up after being offline). Unknown channels read empty. |
| Voxels | `GET wss://api.maproj.org/voxels/ws` | Live world socket: world ops plus ephemeral player presence, same JSON shape as the Office socket, separate namespace/storage. |
| Voxels | `POST https://api.maproj.org/voxels/register` | Store this device's public key for sealing multiplayer invites. |
| Voxels | `POST https://api.maproj.org/voxels/getkey` | Key-directory lookup for multiplayer peers. |
| Voxels | `POST https://api.maproj.org/voxels/append` | Append world ops; fanned out to subscribers, returns the cursor. |
| Voxels | `POST https://api.maproj.org/voxels/pull` | Read world ops at or after a cursor. Unknown channels read empty. |

All three relays are zero-knowledge: the server only ever sees ciphertext
and public keys. Forks must keep it that way — never send plaintext
locations, document content, or world state to the relay. See
"Client-only API access, and end-to-end encryption is non-negotiable"
above: these connections must come directly from the client app on the
user's device (never via a fork's server), and breaking the end-to-end
encryption is strictly prohibited.

**Maximum FindFamily update rate: one location update every 10 seconds.**
A FindFamily fork must not send location updates to the relay more often
than once per **10 seconds per recipient**. Fixes that arrive inside that
window (for example network, GPS and passive fixes landing at nearly the
same moment) must be coalesced on the client: do not send each one, and do
not queue them up to send in a burst later — the next update at or after
the window carries the newest position. This is a hard maximum rate, not
an average: no bursting, catch-up floods, or per-provider exemptions.
Other traffic on the socket (key lookups, UWB session setup, tracker
frames) is not a location update and is not counted against this rate,
but must still not be used to smuggle location updates past it.

Why Office and Voxels keep four HTTP endpoints: their WebSocket protocols
carry only live fan-out (`sub` / `append` / `presence`). There are no
register, key-lookup, or pull/catch-up messages on those sockets today, so
a WebSocket-only fork of Office or Voxels could not register, find peers,
or sync after being offline. FindFamily's socket already carries all of
that in its frames, so FindFamily forks are WebSocket-only with no
exception. If the Office/Voxels socket protocols are ever extended to cover
register/getkey/pull, the HTTP exception for that app ends and this table
will be updated.

### 1.2 Forbidden on `api.maproj.org`

Everything not listed in §1.1, including (non-exhaustively):

- FindFamily over HTTP: `POST /api/location/publish`, `/api/location/receive`,
  `/api/uwb/publish`, `/api/uwb/receive` (classic relay) and
  `POST /api/pqc/register`, `/api/pqc/getkey`, `/api/location/publish_pqc`,
  `/api/location/receive_pqc`, `/api/uwb/publish_pqc`,
  `/api/uwb/receive_pqc` (post-quantum relay). These exist only so released
  clients (notably iOS v2.6.11) keep working; they are marked outdated.
  Forks must use `GET /api/ws` instead. Do not build new code on them.
- Share-link plumbing: `POST /api/web_location` and `GET /view/:id`. A fork
  that wants web share links must self-host its own share page. (The
  `/ff/share`, `/of/share`, `/vx/share` bounce pages on `maproj.org` are
  browser pages, also not for forks; self-host an equivalent or drop the
  feature. The share id rides in the URL fragment, so a self-hosted bounce
  page learns nothing about who shared what.)
- Diagnostics: `POST /api/problem` (outdated; current apps log on-device).
- Search and catalog: `GET /api/search`, `GET /api/dearrow/thumbnail`,
  `GET /api/skipSegments`, `GET /api/branding`, `GET /api/currency/rates`,
  `GET /api/tmdb/*`. Where these have static successors, §2 mirroring is
  the fork path; otherwise self-host or drop the feature.
- Maps and weather origins: `GET /maps/traffic`, `GET /api/transit/stoptimes`,
  `GET /wx/v1/bundle`, `GET /wx/v1/current`, `GET /data_spatial/*`. Map and
  weather data reach forks through §2 mirroring (planet archives and
  weather packs), not through these origin APIs.
- Travel and stays: `GET /api/travel/*`, `GET|POST /api/stays/*`.
- eSIM store and payments: `POST|GET /esim/v1/*` (including `stripe-*`,
  `nowpay-*` and the webhooks).
- Shop: `GET|POST|PUT /shop/v1/*`.
- MAOS attestation: `POST /attest/v1/challenge`, `POST /attest/v1/submit`,
  `GET /attest/v1/status`.
- Developer push: `POST /dev/register`, `GET /dev/ws` (and every admin
  route on `maproj.org` under the dashboard prefix).
- Removed endpoints that no longer exist and must not be re-introduced in
  fork clients: `POST /api/register`, `POST /api/getkey`,
  `POST /api/request_sharing/*`, `GET /api/food/*`, `GET /api/wikidata/*`,
  `GET /news.json`, `GET /api/news.json`.

## 2. `static.maproj.org` and `data.maproj.org` — mirror, never connect

### 2.1 The rule

1. **Apps must not connect to `static.maproj.org` or `data.maproj.org`
   ever.** No app binary, in any fork, may contain a code path that fetches
   from either host at runtime — no exceptions for "small" files,
   manifests, or fallback paths. If an app needs this data, it reads the
   fork's own mirrored copy.
2. **App developers may mirror files** from these hosts **to servers they
   operate themselves**, and the apps then read the fork's own servers.
3. **At most once per day.** Each file may be checked/copied at most once
   per 24 hours. Run the mirror on a daily schedule (for example a single
   nightly cron job); do not poll hourly, do not mirror on app launch, and
   do not let individual app installs trigger mirror runs.
4. **Check whether the file changed before copying it** (§2.2). Downloading
   an unchanged file wastes the project's bandwidth and is a policy
   violation even inside the once-a-day allowance.
5. Serve mirrored files to your apps exactly as downloaded. In particular,
   signed F-Droid indexes and APKs must be served byte-for-byte; re-signing
   or repacking breaks client-side signature verification.

### 2.2 How to check the hash before copying

Every object on both hosts is a plain object behind a CDN and answers a
`HEAD` request with an `ETag` validator. Use the `ETag` as the change
check: treat it as an **opaque string** (for multi-part uploads it is not
an MD5 of the content), store it next to your mirrored copy, and only
download when it differs.

Step by step, per file:

1. Send `HEAD https://static.maproj.org/<path>` (or
   `https://data.maproj.org/<path>`) and read the `ETag` response header
   (note `Content-Length` and `Last-Modified` too, as a sanity check).
2. Compare the `ETag` with the one you recorded when you last mirrored
   this file (for example in a `.etag` sidecar file, or a small state file
   mapping path → ETag + SHA-256).
3. **If the ETag is unchanged, stop.** Do not send a `GET`; the file has
   not changed. This is the normal case on most days for most files.
4. If the ETag differs (or you have no recorded ETag yet), download with a
   conditional request: `GET` with `If-None-Match: <recorded ETag>`. If
   the server answers `304 Not Modified`, the file has not actually
   changed — keep your existing copy and stop.
5. On a `200` download, write to a temporary file, then:
   - compute the content hash yourself, e.g. `sha256sum <file>`;
   - where the content carries its own integrity data, verify it
     (F-Droid signed indexes verify against the repo signing key; the
     weather manifest `wx/v1/latest.json` names the current generation
     and pack layout; the planet `.mamaps` archives are self-describing);
   - record the new `ETag` and your computed SHA-256 alongside the copy;
   - atomically move the temporary file into place (`rename`), so your
     apps never read a half-downloaded file.
6. For multi-file sets, copy the data files first and the index/manifest
   last (F-Droid: APKs and icons before `index-v2.json` / `entry.jar`;
   weather: packs before `latest.json`), so your users never see an index
   that points at files you have not mirrored yet.
7. For very large files (the planet archives on `data.maproj.org`), still
   start with the `HEAD` ETag check; when a download is needed, resume
   with HTTP `Range` requests rather than restarting. Never parallel-flood
   either host with many simultaneous connections — a single sequential
   daily job is the expected shape.

Minimal example mirror script (`bash` + `curl`) for one file:

```bash
#!/usr/bin/env bash
# Mirror one static file, at most once a day, only when it changed.
set -euo pipefail

UA="YourFork/1.0 (+https://your-project.example/; contact: you@your-domain.example)"  # your fork's User-Agent (see Identification above)

SRC="https://static.maproj.org/wx/v1/latest.json"   # file to mirror
DST="/srv/mirror/wx/v1/latest.json"                # your server's copy
STATE="${DST}.etag"                                # recorded validator

mkdir -p "$(dirname "$DST")"
old_etag="$(cat "$STATE" 2>/dev/null || true)"

# 1–3. Hash check first: HEAD, compare ETag, stop when unchanged.
new_etag="$(curl -fsSI --user-agent "$UA" "$SRC" | awk 'tolower($1)=="etag:" {print $2}' | tr -d '\r')"
if [ -n "$old_etag" ] && [ "$new_etag" = "$old_etag" ] && [ -f "$DST" ]; then
    echo "unchanged (ETag $new_etag) — not copying"
    exit 0
fi

# 4–5. Changed: conditional GET to a temp file, hash it, install atomically.
tmp="$(mktemp "${DST}.tmp.XXXXXX")"
curl -fsSL --user-agent "$UA" -H "If-None-Match: ${old_etag:-\"none\"}" -o "$tmp" "$SRC"
sha256sum "$tmp"   # record this next to the copy if you keep a hash log
chmod 0644 "$tmp"
mv "$tmp" "$DST"
printf '%s' "$new_etag" > "$STATE"
echo "mirrored $SRC -> $DST"
```

Notes:

- Run this (or its equivalent per file) from one daily cron/systemd timer
  on the mirror host. Stagger different files within the same run; do not
  run per-file timers that could each fire daily at different hours and
  multiply the request count against the origin.
- `ETag` comparison is an exact string comparison (including the quotes
  the header carries). Do not strip, recompute, or compare against an MD5
  you compute yourself — that comparison is invalid for multi-part
  objects.
- Your own computed SHA-256 is for *your* integrity log (did the bytes
  arrive intact, did the mirror change). The *change* decision is always
  the ETag check above.
- There are no published `.sha256` sidecar files on these hosts today.
  Do not invent sidecar URLs (for example `<file>.sha256`) and poll them;
  use the ETag check.

### 2.3 What is published there

On `static.maproj.org` (mirroring candidates for forks):

- `fdroid/repo`, `fdroid-watch/repo`, `fdroid-spatial/repo`,
  `fdroid-tv/repo`, `proprietary/repo`, `watchfaces/repo` — signed F-Droid
  repositories (indexes, icons, APKs).
- `news/v1/news.json` (and `news/v2/news.bin`) — the merged news feed.
- `wx/v1/` — weather packs (`latest.json` manifest, `run.wxp`,
  `hist/<day>.wxp`, `geo.wxp`).
- `sb/v1/segments/<prefix>.json`, `sb/v1/branding/<prefix>.json`,
  `sb/v1/manifest.json` — SponsorBlock/DeArrow shards, named by the first
  four hex digits of `sha256(videoID)`.
- `tmdb/v1/<path>.json` — cached TMDB catalog pages.
- `rates/v1/currency.json`, `rates/v1/esim.json` — hourly-refreshed rate
  snapshots.
- `psds/…`, `android/certificate_transparency/…` — MAOS device data files.

On `data.maproj.org`:

- `planet*.mamaps` — offline map archives (also the FindFamily basemap).
- `geocoder/…`, `wps/…` — offline location databases.

The older origin repo addresses `https://maproj.org/fdroid/repo/*` and
`https://maproj.org/proprietary/repo/*` serve the same signed bytes for
already-configured external F-Droid clients and are marked outdated.
Forks must not add them; mirror the `static.maproj.org` repos instead.

## 3. Everything else is forbidden

For the avoidance of doubt, forks must not connect to any other project
host or service, including: the `maproj.org` website and admin surfaces,
`findfamily.cc` (use `api.maproj.org`), `git.maproj.org` (clone from the
public source mirrors instead), the `search.` / `scholar.` / `law.` /
`patents.` / `agents.maproj.org` websites, the MAOS device services
(`doh.`, `rkp.`, `wv.`, `supl.`, `dot.maproj.org`), the MAOS installer and
factory images (`maproj.org/os/install`, `ota.maproj.org`), and
`mail.maemail.org`. If a fork's feature depends on one of these, the fork
self-hosts its own equivalent or removes the feature.

Do not scrape the websites as a substitute for a forbidden API, and do
not probe for undocumented endpoints: if it is not listed as allowed in
§1.1 or §2, it is not allowed.

## 4. Fork checklist

Before shipping a fork, verify:

- [ ] Searching the fork's code for `api.maproj.org`, `findfamily.cc`,
      `vayunmathur.com`, `maproj.org`, `static.maproj.org` and
      `data.maproj.org` finds only: the §1.1 endpoints the app actually
      uses, and (outside app code) the developer's daily mirror job.
      For example:
      `grep -RnE 'api\.maproj\.org|findfamily\.cc|vayunmathur\.com|static\.maproj\.org|data\.maproj\.org' <app-source>`
- [ ] No app code path fetches from `static.maproj.org` or
      `data.maproj.org` at runtime; the apps read the fork's own mirror.
- [ ] The mirror job runs at most once per day, does the `HEAD`/ETag
      check before every `GET`, handles `304`, and installs files
      atomically with indexes/manifests copied last.
- [ ] FindFamily forks use only `wss://api.maproj.org/api/ws`; Office and
      Voxels forks use only their WebSocket plus their four HTTP endpoints.
- [ ] FindFamily forks send location updates at most once per 10 seconds
      per recipient, coalescing faster-arriving fixes client-side with
      no bursts or catch-up floods.
- [ ] Relay traffic stays end-to-end encrypted; only ciphertext and
      public keys ever reach the relay.
- [ ] Every allowed connection (app relay clients and the mirror job)
      sends the fork's identifying `User-Agent`: fork project name,
      a real monitored contact email, and ideally the project URL.
      No empty, generic-default, placeholder, or upstream-impersonating
      User-Agents anywhere.
- [ ] All `api.maproj.org` requests are made directly by the client app
      on the user's device. No fork server, backend, daemon, or worker
      proxies, re-originates, or makes relay API calls for users, ever
      (the §2 static mirror job is the only server-side fetch allowed).
- [ ] End-to-end encryption is intact end to end: payloads are encrypted
      on the sender's device and decrypted only on recipients' devices,
      private keys never leave the device, no component anywhere can
      decrypt user payloads, and key/fingerprint verification is neither
      weakened, downgraded, nor bypassed.
