# AGENTS.md — watch-faces/ink/ (':watch-faces-ink')

> Resource-only Watch Face Format face. Global rules in root `AGENTS.md` apply.

- WFF v4 (Wear OS 6/API 36), `android:hasCode="false"`, no code/service.
- Package `com.vayunmathur.watch.watchfacepush.ink`: Watch Face Push faces for the Watch app (`com.vayunmathur.watch`) must be named `<client>.watchfacepush.<name>`; the Watch app pushes it via Watch Face Push; standalone `adb install` also works.
- Face definition: `src/main/res/raw/watchface.xml`; metadata: `src/main/res/xml/watch_face_info.xml`; fluid pool animation frames in `res/drawable/ink_anim_*.png` + WFF elements (solid-black `res/drawable/bg.png` placeholder), bitmap `res/drawable/preview.png`.
- Signing/build types mirror `common-conventions-app` without applying it (dev is debug-signed, release needs the `RELEASE_*` properties, version from root `version.txt`).
- Regenerate from `watch-faces/generate_wff.py`; verify with official wff-validator v4 + the Push validator (`watch-faces/apks/README.md`) + `./gradlew :watch-faces-ink:assembleDev :watch-faces-ink:lintVitalRelease`. The validated APK and its token live in `watch-faces/apks/`.
