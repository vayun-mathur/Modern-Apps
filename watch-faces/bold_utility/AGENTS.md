# AGENTS.md — watch-faces/bold_utility/ (':watch-faces-boldutility')

> Resource-only Watch Face Format face. Global rules in root `AGENTS.md` apply.

- WFF v4 (Wear OS 6/API 36), `android:hasCode="false"`, no code/service.
- Face definition: `src/main/res/raw/watchface.xml`; metadata: `src/main/res/xml/watch_face_info.xml` + `res/drawable/preview.xml`.
- Regenerate from `watch-faces/generate_wff.py`; verify with official wff-validator v4 + `./gradlew :watch-faces-boldutility:assembleRelease`.
