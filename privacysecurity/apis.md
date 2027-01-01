# First-Party Server & API Privacy

What our own servers (`maproj.org`, `maemail.org`, `brlyjgemzzwqb.org`, and Cloudflare R2 hosts) directly receive from your IP address across Modern Apps and MAOS. For third-party servers apps contact directly, see `privacysecurity/supply-chain-risks.md`.

---

## 1. Overview

- Every request carries your IP address, timing, and payload size alongside the data listed below.
- `static.maproj.org`, `data.maproj.org`, `ota.maproj.org`, and `education.maproj.org` serve static files directly from Cloudflare R2, so Cloudflare directly sees your IP address and the requested file or byte range.
- `api.maproj.org`, `maproj.org`, `git.maproj.org`, `cable.brlyjgemzzwqb.org`, `doh.maproj.org`, `rkp.maproj.org`, and `wv.maproj.org` sit behind Cloudflare (`findfamily.cc` and `vayunmathur.com` alias the same routes). `mail.maemail.org`, `dot.maproj.org:853`, and `supl.maproj.org:7275` accept direct connections.

---

## 2. Static Downloads (Cloudflare R2)

| App | Host | What the server directly receives from your IP |
| :--- | :--- | :--- |
| **`calculator`** | `static.maproj.org` | That your IP uses this app (shared global currency exchange rates). |
| **`news`** | `static.maproj.org` | That your IP uses this app (shared global news feed). |
| **`recipes`** | `data.maproj.org` | That your IP uses this app (shared offline recipe archive). |
| **`translate`** | `data.maproj.org` | That your IP uses this app (shared multilingual translation model). |
| **`networklocation`** | `data.maproj.org` | That your IP uses this app (shared global offline geocoder and Wi-Fi/cell databases). |
| **`watch`** | `static.maproj.org` | That your IP uses this app (shared watch repo index and companion APKs during setup). |
| **`updater`** (MAOS) | `ota.maproj.org` | That your IP runs MAOS, your device codename, update check timing (roughly every 6 hours), and OS build numbers when downloading an update. |
| **`education`** | `education.maproj.org` | That your IP uses this app and which lesson videos you stream. |
| **`podcasts`** | `static.maproj.org` | That your IP uses this app (shared catalog and offline search index) and which catalog podcast show IDs you open or refresh. |
| **`photos`** | `data.maproj.org` | That your IP uses this app and which geographic map areas you load on the photo map. |
| **`taxi`** | `data.maproj.org` | That your IP uses this app and which geographic map areas you load. |

---

## 3. End-to-End Encrypted Relays

Payloads are encrypted on device; our server directly receives routing metadata, payload sizes, and timing.

| App | Host | What the server directly receives from your IP |
| :--- | :--- | :--- |
| **`findfamily`** (Android, iOS & web share) | `wss://api.maproj.org/api/ws`, `data.maproj.org`, `maproj.org` | Opaque encrypted location and UWB payloads, random numeric user IDs, public keys, recipient IDs, message size and timing, optional tracker beacon secrets/epoch IDs, powered-off EIDs, web share link IDs, and which geographic map areas you load. |
| **`passwords`** | `wss://cable.brlyjgemzzwqb.org` | Phone and desktop IP addresses, random tunnel and routing IDs, session duration, and opaque encrypted frame sizes and timing. |
| **`office`** & **`games:voxels`** | `api.maproj.org`, `maproj.org` | Random device IDs, public keys, opaque channel IDs, opaque encrypted action blobs, and connection timing. |

---

## 4. Privacy Proxies & Interactive Services

| App | Host | What the server directly receives from your IP |
| :--- | :--- | :--- |
| **`weather`** | `static.maproj.org`, `data.maproj.org`, `api.maproj.org` | Which geographic weather grid areas and map areas you load; exact latitude and longitude when querying uncovered coordinates such as open ocean. |
| **`youpipe`** | `static.maproj.org`, `api.maproj.org` | 4-hex-character SHA-256 video ID prefix buckets for DeArrow thumbnail metadata; video ID and timestamp when fetching a custom thumbnail. |
| **`appstore`** | `static.maproj.org`, `api.maproj.org` | Which open-source, mirror, watch-face, or proprietary repository indexes and APKs you download; with the opt-in Play proxy enabled, your search queries, viewed package IDs, installed Play package IDs (up to 200), requested download package IDs, and proxied icon URLs. |
| **`maps`** | `data.maproj.org`, `static.maproj.org`, `api.maproj.org` | That your IP uses this app (shared offline map archive and updates); which 1°×1° geographic traffic areas you load, viewport coordinates for live traffic fallback, and transit stop IDs you check for live departures. |
| **`openassistant`** | `data.maproj.org`, `api.maproj.org` | That your IP uses this app (shared Gemma 4 model pack); when web search or page reading runs, your search queries and requested web page URLs. |
| **`web`** | `api.maproj.org` | Your search queries when Modern Apps Search is selected. |
| **`fooddelivery`** | `api.maproj.org`, `data.maproj.org` | Restaurant search filters and location, viewed establishments and dishes, cart items and kitchen notes, order status polls, proxied image URLs, and which geographic map areas you load. |
| **`shop`** | `api.maproj.org` | Product search queries, country, viewed merchant domains and product/SKU IDs, checkout cart items, proxied image URLs, and opaque order-tracking tokens. |
| **`securemail`** | `mail.maemail.org`, `api.maproj.org` | Your `@maemail.org` address(es), public PGP key, sender and recipient email addresses, message size and timing, PGP/MIME ciphertext (or plaintext for unencrypted mail), and recipient emails or PGP fingerprints looked up via WKD. |
| **`globalesim`** | `static.maproj.org`, `api.maproj.org` | That your IP uses this app (shared rate card); your random client-generated account UUID, top-up amounts, and eSIM status or transfer actions. |
| **`travel`** | `api.maproj.org` | Flight and hotel search routes, dates, and guest counts; when booking, traveler names, date of birth, email, phone number, loyalty numbers, and booking reference. |
| **`uniflix`** | `static.maproj.org`, `api.maproj.org` | That your IP uses this app (shared page-1 catalog lists); search queries, page 2+ browsing, viewed movie/show/season IDs, and proxied poster paths. |
| **`rageshake`** (manual browser upload) | `git.maproj.org` | When you manually upload a saved `rageshake.zip`: app logs, device and OS info, description, optional screenshot and attachments, and reporter handle. |

---

## 5. MAOS Network Services

| Service | Host | What the server directly receives from your IP |
| :--- | :--- | :--- |
| **DNS over TLS** (opt-in) | `dot.maproj.org:853` | Your DNS queries and session timing/byte counts. |
| **DNS over HTTPS** (opt-in) | `doh.maproj.org` | Your DNS queries. |
| **Assisted GPS (SUPL)** | `supl.maproj.org:7275` | Your A-GPS assistance session and session timing/byte counts. |
| **Remote Key Provisioning** | `rkp.maproj.org` | Hardware attestation certificate signing requests. |
| **Widevine Provisioning** | `wv.maproj.org` | Widevine DRM provisioning requests. |
| **Connectivity & Time Check** | `maproj.org` | That a MAOS device at your IP checked network connectivity and time. |
| **GNSS Assistance & CT Logs** | `static.maproj.org` | That a MAOS device at your IP fetched shared GNSS satellite assistance files or Certificate Transparency logs. |
| **Hardware Attestation** (manual) | `api.maproj.org`, `maproj.org` | Hardware attestation certificate chain (verified boot key, bootloader lock state, and OS patch levels). |

---

## 6. Offline, Local-Network & Third-Party-Only Apps

**52 Android APKs** (plus watch-face APKs) operate outside our first-party servers:

- **37 offline APKs:** `astronomy`, `books`, `calendar`, `camera`, `clock`, `contacts`, `emergency`, `files`, `flashcards`, `games/arrows`, `games/logicgate`, `games/minesweeper`, `games/nonogram`, `games/pipes`, `games/solitaire`, `games/sudoku`, `games/unblockjam`, `games/wordmaker`, `health`, `keyboard`, `launcher`, `logviewer`, `measure`, `music`, `notes`, `parentalcontrols`, `pdf`, `rageshake`, `recorder`, `rewind`, `screentime`, `setupwizard`, `speech`, `things`, `todo`, `tuner`, and `watch:wear` (all data stays on device).
- **8 local-network or VPN-tunnel APKs:** `auto`, `cast`, `games/hub`, `games/kart`, `home`, `remote`, `share`, and `vpn` (USB, local LAN, or user-imported WireGuard tunnel only).
- **7 third-party-only APKs:** `backup`, `code`, `communicate` (+ `:communicate-dev`), `email`, `euicc`, `games/chess`, and `musichoarder` (see `privacysecurity/supply-chain-risks.md`).
