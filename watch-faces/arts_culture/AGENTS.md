# AGENTS.md — watch-faces/arts_culture/ (':watch-faces-artsculture')

> Resource-only Watch Face Format face. Global rules in root `AGENTS.md` apply.

- WFF v4 (Wear OS 6/API 36), `android:hasCode="false"`, no code/service.
- Face definition: `src/main/res/raw/watchface.xml`; metadata: `src/main/res/xml/watch_face_info.xml` + `res/drawable/preview.xml`.
- Signing/build types mirror `common-conventions-app` without applying it (dev is debug-signed, release needs the `RELEASE_*` properties, version from root `version.txt`); install via `./install --device=watch watch-faces-artsculture` (release) or `./install dev --device=watch watch-faces-artsculture`.
- Regenerate from `watch-faces/generate_wff.py`; verify with official wff-validator v4 + `./gradlew :watch-faces-artsculture:assembleDev :watch-faces-artsculture:lintVitalRelease`.
