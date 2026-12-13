# FindFamily canonical behaviour spec (one app, two shells)

One app: Android `findfamily/` + iOS `apple/FindFamily/` over
`library/findfamily-core` (KMP). Where the builds disagreed, this spec picks
one winner; both shells conform or declare the feature unsupported.

## 1. Identity & crypto
PQC-only (ML-KEM-768 + ML-DSA-65 bundle `[4B kemLen][kemPub][dsaPub]`).
Classic RSA peers read as "needs update". Android Rust `libe2ee_pqc` and iOS
Swift FIPS 203/204 are conformance-tested against the same BC vectors until
the iOS XCFramework link lands; neither may invent its own framing.

## 2. Invite links (canonical)
`https://maproj.org/ff/share#id=<base26>&k=<fingerprint>` bouncing to
`findfamily://add/<base26>?k=<fingerprint>`. The `k=` fingerprint
(SHA-256 `ff-invite-v1`, 16 bytes, base64url) is always sent and always
verified fail-closed against the relay bundle on connect; the verified
bundle is pinned on the user row. Security code (SHA-256 x4000 safety
number) is shown on both platforms. Legacy links without `k=` still parse.

## 3. Pairing & people
Accepting creates the row `sendingEnabled=true`; inbound unknown senders
become AWAITING_REQUEST with sharing off. Per-person sharing toggle +
time auto-toggle (15m..1w) + waypoint-arrival toggle on both. Delete-person
exists on both (iOS behaviour wins; Android's "no delete" is retired).

## 4. Location wire
`LocationValueCompatible` carries `pairId`, `reportedAt`, `source`.
Unrecognised `source` decodes UNKNOWN and is dropped, never guessed LIVE.
`reportedAt` is clamped to +5min at ingest. New sources stay supplementary
to LIVE. Sender platform tag (`android`/`ios`) rides every heartbeat.

## 5. Places, alerts, history
Waypoint enter `< range`, exit hysteresis 1.2x, accuracy gate 100m.
No-show alerts (expectedAt + grace, fire-once) exist on both. History is
kept 7 days on both.

## 6. Platform-only (capability-declared, never faked)
Android: Wear watch experience, XR panel, QS tiles, powered-off crowd
finding, dev trackers. iOS: none beyond iPad layout. A shell without the
capability says so; it does not emulate it.
