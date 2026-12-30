# Documentation Index

Project documentation for Modern-Apps. Root-level entry points stay at the repository root (`README.md`, `AGENTS.md`, `CONTRIBUTING.md`, `SPEC.md`), and per-module instructions live beside each module (`<module>/AGENTS.md`).

## `docs/architecture/`

Repo-wide architecture, conventions, and cross-platform status:

- [`api-usage-in-forks.md`](architecture/api-usage-in-forks.md) — Policy for API keys and backend endpoints in forks.
- [`cross-platform-status.md`](architecture/cross-platform-status.md) — EverySync cross-platform core, system sinks, and shell status.
- [`device-runs.md`](architecture/device-runs.md) — Pixel 8 device-run guidelines and OOM avoidance.
- [`form-factors.md`](architecture/form-factors.md) — Full app × form-factor matrix (Phone, Wear OS, TV, XR, iOS, desktop).
- [`i18n-weblate.md`](architecture/i18n-weblate.md) — Localization workflow for the self-hosted Translate tool.
- [`package-structure.md`](architecture/package-structure.md) — Normative package and code-structure mandate enforced by lint.

## `docs/hardware/`

Hardware designs for companion devices:

- [`findfamily-uwb-tracker-design.md`](hardware/findfamily-uwb-tracker-design.md) — FindFamily custom DIY UWB item-tracker design and protocol.
- [`findfamily-uwb-tracker-hardware.md`](hardware/findfamily-uwb-tracker-hardware.md) — FindFamily custom UWB tracker hardware BOM, pinmap, and board notes.
- [`scale.md`](hardware/scale.md) — Smart scale hardware design (AFE4300PNR + nRF52840 + ETA9741) for Things.

## `docs/specs/`

Protocol contracts, format specs, and integration checklists:

- [`apple-e2e-checklist.md`](specs/apple-e2e-checklist.md) — EverySync Apple manual end-to-end verification checklist.
- [`apple-ios-actuals.md`](specs/apple-ios-actuals.md) — Kotlin/Native iOS platform actuals notes for `everysync-core`.
- [`apple-ipc-contract.md`](specs/apple-ipc-contract.md) — Apple App-Group SQLite envelope IPC contract (Passwords, Notes, Hub).
- [`apple-xcframework-build.md`](specs/apple-xcframework-build.md) — `EverysyncCore.xcframework` build steps and memory discipline.
- [`communicate-voice.md`](specs/communicate-voice.md) — Google Voice web RPC and SIP-over-WebSocket endpoint documentation.
- [`communicate-whatsapp.md`](specs/communicate-whatsapp.md) — WhatsApp endpoint and protocol documentation.
- [`communicate-whatsapp-coverage.md`](specs/communicate-whatsapp-coverage.md) — WhatsApp feature reverse-engineering coverage matrix.
- [`findfamily-spec.md`](specs/findfamily-spec.md) — Canonical FindFamily cross-platform behaviour spec (Android + iOS).
- [`mavpn.md`](specs/mavpn.md) — `.mavpn` WireGuard provider bundle format (`mavpn/1`).
- [`pdf-spec-coverage.md`](specs/pdf-spec-coverage.md) — ISO 32000-1 PDF renderer spec coverage matrix.
- [`share-protocol-contract.md`](specs/share-protocol-contract.md) — Share Kotlin ↔ Rust JNI protocol contract (Quick Share / Nearby Connections).

## `docs/audits/`

Cross-app design audits and backlogs:

- [`openassistant-intents-audit.md`](audits/openassistant-intents-audit.md) — OpenAssistant cross-app tool catalog, context-budget caps, and intent contract audit.
- [`sound-haptics-audit.md`](audits/sound-haptics-audit.md) — Cross-app sound and haptics audit and shared `library/sound` proposal.

## `docs/structure/`

Build-free structure ratchet manifests checked by `./check structure` (`tools/structure_check.py`):

- [`structure/README.md`](structure/README.md) — Ratchet rules and regeneration commands (`wear-protocol-pairs.tsv`, `generated-sources.tsv`, `exceptions.tsv`, `line-budget.json`).

## `privacysecurity/`

Security, privacy, supply-chain risk, and attack-surface documentation (see [`../privacysecurity/`](../privacysecurity/)).
