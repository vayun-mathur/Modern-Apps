# AGENTS.md — library/network/ (':library:network')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/network/` + allowed shared modules. Do not root-scan.

- Gradle: :library:network / dir: library/network/
- Package roots present: network (+ `util` for the connectivity monitor/banner)
- Entry files: NetworkClient.kt + TrustBundle.kt (no MainActivity/Route — library)
- Deps: (none — no project dependencies by design)
- Remote images: network apps build their own `Fetcher` from `NetworkClient`
  and hand it to `ImageLoader.Builder.remote()` in `:library:image`; the HTTP
  transport lives in the app, never in a library-to-library edge
- Metadata: metadata_data/library-network.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

### Relay server (backend, outside this repo)
Relay host: `api.maproj.org`, covered by the `FIRST_PARTY` bundle pins (Cloudflare). Server checkout: `../location_share_server` (sibling of this repo root, `C:\Users\Vayun\Documents\code\location_share_server`). Live SSH: `ssh root@87.86.80.39`. Full details: root `AGENTS.md` → "Backend server (outside this repo)".

## Overview
**Purpose:** The ONLY network path in the repo — pinned-TLS HTTP/2 pooled engine + streaming fallback + WebSocket + static mirror + connectivity monitoring. Apps call `NetworkClient.init(context, TrustBundle.*)` first, then go through `NetworkClient`; never raw OkHttp, never `TrustAll` (that lives in apps' dev-only code, never here).
**How to use:** `NetworkClient.init()` in `MainActivity.onCreateBeforeContent` with the narrowest bundle (`FIRST_PARTY` own relay / `STANDARD` public APIs / `EXTENDED` + `ESIM` special hosts / `SYSTEM` user-entered hosts like web browser). `init()` is non-blocking on the main thread: it records `(appCtx, bundle)` immediately and resolves/caches `BundledTrust` lazily on first trust read or `Dispatchers.IO` request, failing closed with `IllegalStateException` if a non-SYSTEM bundle cannot be built.
**Engines:**
- `PooledHttpEngine` (shared `OkHttpClient` with HTTP/2 multiplexing, connection pooling, `maxRequestsPerHost = 20`, and one stateless `RedirectCredentialInterceptor` driven by `InitialOrigin` request tags) backs `execute`, `performRequest`, `performRequestBytes`, `performRequestBytesFull`, `callJson`, and `getJson` (streaming JSON decode directly off `ResponseBody.byteStream()`) whenever `USE_POOLED_ENGINE` is true and `canServe(sslSocketFactory, useSystemTrust)` holds.
- `HttpUrlEngine` (`HttpURLConnection`) serves `stream`, `performRequestInputStream`, `getContentLength`, explicit or bare `SSLSocketFactory` calls, and the `USE_POOLED_ENGINE = false` fallback.
- Conditional GET: `execute` and `performRequest` accept optional `ifNoneMatch` and `ifModifiedSince`; `SimpleResponse` and `RawResponse` expose `isNotModified` (`304`), `etag`, and `lastModified`; `StaticMirror.getStaticIfChanged` returns `ConditionalResult.NotModified` / `Modified` / `Unavailable`.
**Entry points:** `NetworkClient.kt` → `TrustBundle.kt` → `PooledHttpEngine.kt` / `HttpUrlEngine.kt` → `StaticMirror.kt` → `Urls.kt`.
**Gotchas:** INTERNET permission is declared by consuming apps (or by `library/map`/`downloadservice` themselves), not here. `NativeHttpBridge` exposes JNI single/batch range fetches over `NetworkClient.execute`. Offline UI lives in `util/ConnectivityMonitor` (+ `ConnectivityCompose` banner in `:library:ui`).

## Key files
- com/vayunmathur/library/network/NetworkClient.kt — public HTTP entry point, lazy fail-closed trust init, conditional-GET helpers
- com/vayunmathur/library/network/TrustBundle.kt — pinned root bundle definitions
- com/vayunmathur/library/network/BundledTrust.kt — DER asset loading + per-bundle keystore cache
- com/vayunmathur/library/network/PooledHttpEngine.kt — shared OkHttp HTTP/2 pooled engine + stateless redirect credential interceptor
- com/vayunmathur/library/network/HttpUrlEngine.kt — `HttpURLConnection` streaming/fallback engine + shared body draining/decompression
- com/vayunmathur/library/network/StaticMirror.kt — R2 static-first mirror + conditional-GET `getStaticIfChanged`
- com/vayunmathur/library/network/NativeHttpBridge.kt — Rust JNI bridge
- com/vayunmathur/library/network/NetworkRetry.kt — opt-in retry policy + `RetryAfter.kt`
- com/vayunmathur/library/network/Urls.kt — URL host/query helpers
- com/vayunmathur/library/network/WebSocketClient.kt — pure Socket/SSLSocket RFC 6455 WebSocket
- com/vayunmathur/library/util/ConnectivityMonitor.kt
- com/vayunmathur/library/util/ConnectivityCompose.kt — `OfflineAware` banner

## Verify (this module only)
```
./gradlew :library:network:testDevUnitTest
./gradlew :library:network:lint
./gradlew :library:network:ktlintCheck
```
