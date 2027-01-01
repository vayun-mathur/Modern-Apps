# AGENTS.md — library/network/ (':library:network')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/network/` + allowed shared modules. Do not root-scan.

- Gradle: :library:network / dir: library/network/
- Package roots present: network (+ `util` for the connectivity monitor/banner)
- Entry files: NetworkClient.kt (no MainActivity/Route — library)
- Deps: (none — no project dependencies by design)
- Remote images: network apps build their own `Fetcher` from `NetworkClient`
  and hand it to `ImageLoader.Builder.remote()` in `:library:image`; the HTTP
  transport lives in the app, never in a library-to-library edge
- Metadata: metadata_data/library-network.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

### Relay server (backend, outside this repo)
Relay host: `api.maproj.org`, covered by the `TrustTier.FIRST_PARTY` OS-level pins (Cloudflare). Server checkout: `../location_share_server` (sibling of this repo root, `C:\Users\Vayun\Documents\code\location_share_server`). Live SSH: `ssh root@87.86.80.39`. Full details: root `AGENTS.md` → "Backend server (outside this repo)".

## Overview
**Purpose:** The ONLY network path in the repo — HTTP/2 pooled engine + streaming fallback + WebSocket + static mirror + connectivity monitoring. Apps declare their TLS CA and domain allowlist in Gradle via `networkSecurity { ... }` (`res/xml/network_security_config.xml`) and make requests directly through `NetworkClient`; never raw OkHttp, never `TrustAll` (that lives in apps' dev-only code, never here).
**How to use:** Declare the narrowest `networkSecurity { ... }` rules in the app's `build.gradle.kts` (`allowFirstParty(...)`, `allowDomains(..., trust = TrustTier.*)`, `allowSubdomains(...)`, `allowAnyHost(...)`, or default `blockAllPublicHttps()`). `common-conventions-app` / `common-conventions-wear` generate `res/xml/network_security_config.xml` and only the referenced `res/raw/nsc_ca_*.pem` root bundles from `build-logic/ca/` at build time. `NetworkClient` delegates 100% to Android's default `SSLSocketFactory` (`null` override — which enforces `network_security_config.xml` across every HTTP/2, `HttpURLConnection`, and WebSocket socket), with `NetworkClient.initWithFactory(...)` retained strictly as a unit-test seam for loopback TLS tests.
**Engines:**
- `PooledHttpEngine` (pure-Kotlin RFC 9113 HTTP/2 multiplexing + RFC 7541 HPACK + TLS ALPN connection pool, `MAX_REQUESTS_PER_HOST = 20`, and one shared stateless `RedirectCredentialPolicy` driven by `InitialOrigin` with a `crossedOrigin` latch) backs `execute`, `performRequest`, `performRequestBytes`, `performRequestBytesFull`, `callJson`, and `getJson` (streaming JSON decode directly off the response body stream) whenever `USE_POOLED_ENGINE` is true and `canServe(sslSocketFactory, useSystemTrust)` holds. Cleartext `http://`, proxied calls, and servers negotiating `http/1.1` delegate seamlessly per hop to `HttpUrlEngine`.
- `HttpUrlEngine` (`HttpURLConnection`) serves `stream`, `performRequestInputStream`, `getContentLength`, explicit or bare `SSLSocketFactory` calls, cleartext/HTTP/1.1 hops delegated by `PooledHttpEngine`, and the `USE_POOLED_ENGINE = false` fallback.
- Conditional GET: `execute` and `performRequest` accept optional `ifNoneMatch` and `ifModifiedSince`; `SimpleResponse` and `RawResponse` expose `isNotModified` (`304`), `etag`, and `lastModified`; `StaticMirror.getStaticIfChanged` returns `ConditionalResult.NotModified` / `Modified` / `Unavailable`.
**Entry points:** `NetworkClient.kt` → `PooledHttpEngine.kt` / `HttpUrlEngine.kt` → `StaticMirror.kt` → `Urls.kt`.
**Gotchas:** INTERNET permission is declared by consuming apps (or by `library/map`/`downloadservice` themselves), not here. `NativeHttpBridge` exposes JNI single/batch range fetches over `NetworkClient.execute`. Offline UI lives in `util/ConnectivityMonitor` (+ `ConnectivityCompose` banner in `:library:ui`).

## Key files
- com/vayunmathur/library/network/NetworkClient.kt — public HTTP entry point (delegating TLS trust to Android's OS-enforced `network_security_config.xml`, with `initWithFactory` test seam), conditional-GET helpers, and `RawResponse` HTTP/2 trailer accessors (`trailers`, `trailer()`, `trailerValues()`)
- com/vayunmathur/library/network/PooledHttpEngine.kt — pure-Kotlin HTTP/2 pooled engine, per-host concurrency limiter, and stateless redirect credential policy
- com/vayunmathur/library/network/Http2RequestMapper.kt — URL/origin parsing, redirect rules, deadline budgeting, and HTTP/2 request header mapping
- com/vayunmathur/library/network/Http2ConnectionPool.kt — TLS + ALPN (`h2`/`http/1.1`) connection pool with single-flight handshake coalescing and HTTP/1.1 fallback TTL cache
- com/vayunmathur/library/network/Http2Connection.kt — RFC 9113 multiplexed HTTP/2 connection (frame reader/writer, flow control, `PING`, `WINDOW_UPDATE`, `RST_STREAM`, `GOAWAY`)
- com/vayunmathur/library/network/Http2Stream.kt — per-stream response header latch, trailing `HEADERS` capture (`trailersSnapshot`), bounded streaming `InputStream`, and stream flow-control accounting
- com/vayunmathur/library/network/Http2Frame.kt — RFC 9113 frame header/payload wire codec and control-frame builders
- com/vayunmathur/library/network/HpackCodec.kt — RFC 7541 HPACK static/dynamic table decoder and encoder
- com/vayunmathur/library/network/HpackHuffman.kt — RFC 7541 Appendix B canonical Huffman encoder and trie decoder
- com/vayunmathur/library/network/HttpUrlEngine.kt — `HttpURLConnection` streaming/fallback engine + shared body draining/decompression
- com/vayunmathur/library/network/StaticMirror.kt — R2 static-first mirror + conditional-GET `getStaticIfChanged`
- com/vayunmathur/library/network/NativeHttpBridge.kt — Rust JNI bridge
- com/vayunmathur/library/network/NetworkRetry.kt — opt-in retry policy + `RetryAfter.kt`
- com/vayunmathur/library/network/Urls.kt — URL host/query helpers
- com/vayunmathur/library/network/StripeCardValidation.kt — pure-Kotlin card number (Luhn), expiry, CVC, brand detection, formatting, and card-digit redaction helpers
- com/vayunmathur/library/network/StripeClient.kt — pure-Kotlin Stripe PaymentIntent REST client (`createCardPaymentMethod`, `confirmPaymentIntent`, `confirmCardPayment`, `checkPaymentIntentAfterRedirect`, `retrievePaymentIntent`) and key/secret validation over `NetworkClient`
- com/vayunmathur/library/network/WebSocketClient.kt — pure Socket/SSLSocket RFC 6455 WebSocket
- com/vayunmathur/library/util/ConnectivityMonitor.kt
- com/vayunmathur/library/util/ConnectivityCompose.kt — `OfflineAware` banner

## Verify (this module only)
```
./gradlew :library:network:testDevUnitTest
./gradlew :library:network:lint
./gradlew :library:network:ktlintCheck
```
