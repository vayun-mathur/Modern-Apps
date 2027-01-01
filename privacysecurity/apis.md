# First-Party Server & API Privacy

What our own servers (`maproj.org`, `maemail.org`, `brlyjgemzzwqb.org`, and Cloudflare R2 hosts) receive alongside your IP address, and what they store, across Modern Apps and MAOS. For third-party servers apps contact directly, see `privacysecurity/supply-chain-risks.md`.

---

## 1. Overview

- **Identity:** Requests carry your IP address, timing, payload size, and the URL path, query parameters, or body sent by the app.
- **Static R2 hosts:** `static.maproj.org`, `data.maproj.org`, `ota.maproj.org`, and `education.maproj.org` serve static files directly from Cloudflare R2. Cloudflare sees your IP address and requested file path or byte range.
- **Dynamic API & relay hosts:** `api.maproj.org`, `maproj.org`, `git.maproj.org`, `cable.brlyjgemzzwqb.org`, `doh.maproj.org`, `rkp.maproj.org`, and `wv.maproj.org` sit behind Cloudflare (`findfamily.cc` and `vayunmathur.com` also alias these routes). `mail.maemail.org`, `dot.maproj.org:853`, and `supl.maproj.org:7275` accept direct connections.
- **Aggregate metrics:** Our server records hourly route counts and latency histograms (`endpoint_stats.json`, 24-hour rolling window), lifetime per-country counts from the two-letter country code (`country_stats.json`), per-minute host CPU/RAM/request totals (`resource_series.json`, 24-hour rolling window), and an in-memory 24-hour count of active FindFamily numeric IDs and SecureMail addresses.

---

## 2. Static Downloads (Cloudflare R2)

| App | Host | Data Sent With Your IP | App Reference |
| :--- | :--- | :--- | :--- |
| **`recipes`** | `data.maproj.org` | Static recipe archive paths (`/recipes/v1/*`). | `recipes/build.gradle.kts` |
| **`translate`** | `data.maproj.org` | Translation model file paths (`/models/madlad400/*`, `/models/nllb600/*`). | `translate/build.gradle.kts` |
| **`photos`** | `data.maproj.org` | Vector map tile byte ranges for the photo map. | `library/map/` |
| **`taxi`** | `data.maproj.org` | Vector map tile byte ranges. | `library/map/` |
| **`networklocation`** | `data.maproj.org` | Offline geocoder DB and coarse regional Wi-Fi/cell shard paths (`/geocoder/*`, `/wps/*`). | `networklocation/build.gradle.kts` |
| **`updater`** (MAOS) | `ota.maproj.org` | Device codename, release channel (`/<device>-<channel>`), and OTA package downloads roughly every 6 hours. | `updater/build.gradle.kts` |
| **`education`** | `education.maproj.org` | Course video paths (`/*.mp4`). | `education/build.gradle.kts` |
| **`watch`** | `static.maproj.org` | Watch bootstrap repo index and APK paths (`/fdroid-watch/repo/*`). | `watch/build.gradle.kts` |
| **`calculator`** | `static.maproj.org` | Shared global USD exchange-rate file (`rates/v1/currency.json`). | `calculator/src/main/java/com/vayunmathur/calculator/network/CurrencyApi.kt` |
| **`news`** | `static.maproj.org` | Shared global news feed (`news/v2/news.bin`, `news/v1/news.json`). Tapping an article opens the publisher directly. | `news/build.gradle.kts` |
| **`podcasts`** | `static.maproj.org` | Shared catalog, offline search index, and per-show feed JSON (`podcasts/v1/feeds/{id}.json`, showing subscribed catalog show IDs). Audio and private RSS feeds connect directly to publishers. | `podcasts/src/main/java/com/vayunmathur/podcasts/network/Networking.kt` |

---

## 3. End-to-End Encrypted Relays

Payloads are encrypted on device; our server sees routing metadata and ciphertext sizes/timing.

| App | Host(s) | Metadata & Payload Sent With Your IP | Stored on Server |
| :--- | :--- | :--- | :--- |
| **`findfamily`** (Android, iOS & `/view/:id` web share) | `wss://api.maproj.org/api/ws`, `data.maproj.org`, `maproj.org` | Encrypted location/UWB payloads plus random numeric user IDs, public keys, recipient IDs, message size, timing, optional tracker beacon secrets/epoch IDs, powered-off EIDs, and `/view/:id` share link IDs. Map tiles come from `data.maproj.org`. Older clients also use `/api/pqc/*`, `/api/location/*_pqc`, `/api/uwb/*_pqc`, and `/api/web_location`. | Public keys in SQLite (`ff_pqc_keys.db`, `ff_keys.db`); offline encrypted queues on disk (`queues/`, deleted on delivery or cleared every 23 hours); tracker registrations, 7-day sightings, and powered-off EIDs in memory. |
| **`passwords`** | `wss://cable.brlyjgemzzwqb.org` | Cross-device passkey QR bridge (`/cable/new/:tunnel_id`, `/cable/connect/:routing_id/:tunnel_id`): phone and desktop IPs, random tunnel/routing IDs, session duration, and encrypted frame sizes/timing. | Memory only (pending tunnels up to 180 s; active sessions up to 600 s). |
| **`office`** & **`games:voxels`** | `api.maproj.org`, `maproj.org` | Random device IDs, public keys, opaque channel IDs, encrypted action blobs, and live presence timing (`/office/*`, `/voxels/*`). | Public keys and encrypted action logs in SQLite (`office_keys.db`, `office_log.db`, `voxels_keys.db`, `voxels_log.db`); live presence in memory. |
| **`everysync`** | `api.maproj.org`, `maproj.org` | Random device IDs, opaque vault channel IDs, and encrypted vault envelopes (`/personal/*`, `/personal/ws`; `everysync/src/main/java/com/vayunmathur/everysync/network/remote/RelaySync.kt`). | Encrypted vault relay format matching `office` / `games:voxels`. |

---

## 4. Privacy Proxies & Interactive Services

| App | Host(s) | Data Sent With Your IP | Stored on Server |
| :--- | :--- | :--- | :--- |
| **`weather`** | `static.maproj.org`, `api.maproj.org` | Byte-range reads of `wx/v1/*` weather packs (revealing coarse grid tile). Open-ocean or uncovered coordinates call `api.maproj.org/wx/v1/bundle` with exact latitude and longitude (`weather/src/main/java/com/vayunmathur/weather/network/WeatherApi.kt`). | Static packs on R2; fallback handled in memory. |
| **`youpipe`** | `static.maproj.org`, `api.maproj.org` | 4-hex-character SHA-256 prefix shards (`sb/v1/branding/<4hex>.json`, 1-in-65,536 bucket) for DeArrow metadata (`youpipe/src/main/java/com/vayunmathur/youpipe/network/Extractor.kt`). On-demand custom thumbnails call `api.maproj.org/api/dearrow/thumbnail?videoID=&time=` with the video ID and timestamp. | Rendered thumbnail JPEGs cached on disk (`dearrow_cache/<videoID>/<ms>.jpg`, without IP). |
| **`appstore`** | `static.maproj.org`, `api.maproj.org` | Static F-Droid, mirror, watch-face, and proprietary repo indexes and APKs on `static.maproj.org`. Opt-in Play proxy (`/api/play/*`) sends search queries, viewed package IDs, installed Play package list (up to 200), requested download package IDs, and proxied icon URLs. | Requested Play package IDs and aggregate counts in `proprietary/demand.json` (60-day retention, without IP); verified free APKs cached to R2; search/detail/image caches in memory. |
| **`maps`** | `data.maproj.org`, `static.maproj.org`, `api.maproj.org` | Offline map archives from `data.maproj.org`; 1°×1° static traffic tiles from `static.maproj.org/traffic/v1/*`; live traffic fallback (`api.maproj.org/maps/traffic`) sends viewport bounds; live transit departures (`api.maproj.org/api/transit/stoptimes`) sends transit stop ID. | Shared traffic cache on disk (`traffic_cache/`, without IP); 20 s transit cache in memory. |
| **`openassistant`** | `data.maproj.org`, `api.maproj.org` | Model downloads (`/models/gemma4/*`) from `data.maproj.org`. When web search or page reading runs, sends search queries (`/api/search`, `/api/search/news`) or target URLs (`/api/search/read?url=`). | 30 min search cache and 10 min page-read cache in memory; failed upstream searches log the query text without IP. |
| **`web`** | `api.maproj.org` | Search query (`GET /api/search?q=`) when Modern Apps Search is selected. | 30 min search cache in memory; failed upstream searches log the query text without IP. |
| **`fooddelivery`** | `api.maproj.org`, `data.maproj.org` | `/food/v1/*`: restaurant search filters and location, viewed establishments/dishes, cart items and kitchen notes, order status polls, and proxied image URLs. Map tiles come from `data.maproj.org`. | Short caches in memory (30 s–15 min). |
| **`shop`** | `api.maproj.org` | `/shop/v1/*`: product search queries, country, viewed merchant domain and product/SKU IDs, checkout cart items, proxied image URLs, and opaque order-tracking tokens. | Merchant directory and order tracking records (merchant, tracking token, status, carrier/tracking numbers, totals) in `shop_orders.json` (120-day retention, or 60 days after delivery/cancellation). |
| **`securemail`** | `mail.maemail.org`, `api.maproj.org` | `mail.maemail.org`: `@maemail.org` address(es), public PGP key, sender/recipient email addresses, message size/timing, and PGP/MIME ciphertext (or plaintext for unencrypted mail). `api.maproj.org/api/mail/wkd`: queried recipient email or PGP fingerprint. | `mail_keys.json` (address to public key), `mail_queue.json` (undelivered mail until picked up), `mail_outbox.json` (outbound SMTP retry queue); 15 min SHA-256-keyed WKD cache in memory. Warning logs on auth, queue, or federation events include the email address without IP or message body. |
| **`wallet`** | `api.maproj.org` | Opt-in boarding-pass refresh sends airline carrier, flight number, date, origin, and destination (`api.maproj.org/api/travel/flight-status`; `wallet/src/main/java/com/vayunmathur/wallet/network/Networking.kt`). | Transient request only; passes, cards, and IDs stay on device. |
| **`globalesim`** | `static.maproj.org`, `api.maproj.org` | Static rate card (`rates/v1/esim.json`) from `static.maproj.org` (`globalesim/src/main/java/com/vayunmathur/globalesim/network/EsimApi.kt`). `/esim/v1/*`: anonymous client-generated UUID (`SIM ID`), top-up amounts, and eSIM status/transfer actions. | `esim_accounts.json`: anonymous UUID mapped to ICCID, activation code, credit balance ledger, and pending crypto invoice. |
| **`travel`** | `api.maproj.org` | `/api/travel/*` and `/api/stays/*`: flight/hotel search routes, dates, and guest counts; booking requests send traveler names, date of birth, email, phone, loyalty numbers, and booking reference. | Booked trips (including traveler details and booking reference) in `travel_trips.json`; unbooked drafts cleared after 24 hours; search caches in memory. |
| **`uniflix`** | `static.maproj.org`, `api.maproj.org` | Page-1 catalog lists (`tmdb/v1/*`) from `static.maproj.org`; page 2+ browsing, search queries, title/season details, and proxied posters from `api.maproj.org/api/tmdb/*` (`uniflix/src/main/java/com/vayunmathur/uniflix/data/TmdbApi.kt`). | Shared TMDB response and image cache on disk (`tmdb_cache/`, without IP) and in memory. |
| **`rageshake`** (manual browser upload) | `git.maproj.org` | When you manually upload a saved `rageshake.zip` at `git.maproj.org/rageshake`: zip contents (app logs, device/OS info, description, optional screenshot, attachments, and reporter handle). | Stored verbatim on disk (`rageshakes/<id>.zip` + `index.json`, newest 200 kept). |

---

## 5. MAOS Network Services

| Service | Host | Data Sent With Your IP | Stored / Logged |
| :--- | :--- | :--- | :--- |
| **DNS over TLS** (opt-in) | `dot.maproj.org:853` (direct) | Client IP, session timing/byte counts, and DNS wire stream relayed to `1.1.1.1:853`. | Container logs record client IP:port, byte counts, and duration. |
| **DNS over HTTPS** (opt-in) | `doh.maproj.org/dns-query` | DNS query wire bytes relayed to `cloudflare-dns.com`. | Shared in-memory DNS cache (up to 300 s, without IP). |
| **Assisted GPS (SUPL)** | `supl.maproj.org:7275` (direct) | Client IP, session timing/byte counts, and A-GPS assistance stream relayed to `supl.google.com:7275`. | Container logs record client IP:port, byte counts, and duration. |
| **Remote Key Provisioning** | `rkp.maproj.org/v1/*` | Hardware attestation CSR forwarded to `remoteprovisioning.googleapis.com` without your IP. | Memory transit only. |
| **Widevine Provisioning** | `wv.maproj.org/*` | Widevine CDM provisioning request forwarded to `www.googleapis.com` without your IP. | Memory transit only. |
| **Connectivity & Time Check** | `maproj.org/generate_204` | Bare `204` connectivity/time check. | Aggregate route count only. |
| **GNSS Assistance & CT Logs** | `static.maproj.org` (R2) | Requested `/psds/*` and `/android/certificate_transparency/*` paths at Cloudflare edge. | Static R2. |
| **Hardware Attestation** (manual) | `api.maproj.org/attest/v1/*`, `maproj.org/attest` | Hardware attestation certificate chain (verified boot key, lock state, patch levels). | Memory only (sessions 10 min; verdicts 6 hours). |

---

## 6. Offline, Local-Network & Third-Party-Only Apps

The remaining **52 Android APKs** (plus watch-face APKs) operate outside our first-party servers:

- **37 offline APKs:** `astronomy`, `books`, `calendar`, `camera`, `clock`, `contacts`, `emergency`, `files`, `flashcards`, `games/arrows`, `games/logicgate`, `games/minesweeper`, `games/nonogram`, `games/pipes`, `games/solitaire`, `games/sudoku`, `games/unblockjam`, `games/wordmaker`, `health`, `keyboard`, `launcher`, `logviewer`, `measure`, `music`, `notes`, `parentalcontrols`, `pdf`, `rageshake`, `recorder`, `rewind`, `screentime`, `setupwizard`, `speech`, `things`, `todo`, `tuner`, and `watch:wear` (all data stays on device).
- **8 local-network or VPN-tunnel APKs:** `auto`, `cast`, `games/hub`, `games/kart`, `home`, `remote`, `share`, and `vpn` (USB, local LAN, or user-imported WireGuard tunnel only).
- **7 third-party-only APKs:** `backup`, `code`, `communicate` (+ `:communicate-dev`), `email`, `euicc`, `games/chess`, and `musichoarder` (see `privacysecurity/supply-chain-risks.md`).

---

## 7. On-Disk Server Retention Summary

| On-Disk File / Dir | Stored Contents | Retention |
| :--- | :--- | :--- |
| `endpoint_stats.json`, `resource_series.json` | Aggregate hourly route counts/latency; per-minute host CPU/RAM/requests | 24-hour rolling window |
| `country_stats.json` | Lifetime request count per two-letter country code | Indefinite |
| `ff_pqc_keys.db`, `ff_keys.db` | Random FindFamily numeric ID to public key | Persistent |
| `queues/` | Offline encrypted FindFamily location/UWB payloads | Deleted on delivery, or cleared every 23 hours |
| `office_keys.db`, `office_log.db`, `voxels_keys.db`, `voxels_log.db` | Device IDs to public keys; encrypted collaboration/world action logs | Persistent |
| `mail_keys.json`, `mail_queue.json`, `mail_outbox.json` | `@maemail.org` public keys; undelivered and outbound mail queues | Keys persistent; queues deleted on delivery |
| `esim_accounts.json` | Anonymous UUID to ICCID, activation code, credit ledger, pending crypto invoice | Persistent |
| `travel_trips.json` | Booked flight/hotel trips (traveler details and booking reference) | Booked trips persistent; unbooked drafts cleared after 24 hours |
| `shop_orders.json` | Order tracking records (merchant, tracking token, status, shipments, totals) | 120 days (60 days after delivery/cancellation) |
| `proprietary/demand.json` | Requested Play package IDs and aggregate counts | 60 days after last request |
| `dearrow_cache/`, `tmdb_cache/`, `traffic_cache/` | Shared media and API response caches (without IP) | Refreshed on TTL |
| `rageshakes/<id>.zip`, `index.json` | Manually uploaded bug reports | Newest 200 reports |
| Container logs (`dot-proxy`, `supl-proxy`) | Direct client IP:port, bytes transferred, and session duration | Container log rotation |
| Container logs (warning edge cases) | Failed upstream search query text; SecureMail address on auth/queue/federation warnings | Container log rotation |
