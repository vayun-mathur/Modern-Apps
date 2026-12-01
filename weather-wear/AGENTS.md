# AGENTS.md — weather-wear/ (':weather:wear')
> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `weather-wear/` + `weather/`.
- Gradle: :weather:wear (dir weather-wear/)
- Entry: ui/WearMainActivity.kt
## Why
Wear OS companion of :weather. Same applicationId + signing (WearLink handshake requires same cert). Sideload once via ADB.
## Protocol
The wire protocol lives in `:library:wearlink` at
`com.vayunmathur.library.wearlink.weather.WearWeatherProtocol` (shared by
`:weather` and `:weather:wear`; neither app module depends on the other).
Golden tests on each side pin the same JSON against that shared code.
- Snapshot/watch-state: WearLink data items; request-sync: message watch->phone only.
- Offline: renders locally stored snapshot; no network on watch.
- Units: protocol values stay Celsius / km/h; rendering converts to the watch's system regional preferences (`platform/WearSystemUnits`, formatting in `domain/WearWeatherFormatting`).
## Verify
./gradlew :weather:wear:assembleDev
./gradlew :weather:wear:testDebugUnitTest
