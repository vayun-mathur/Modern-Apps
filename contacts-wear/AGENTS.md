# AGENTS.md — contacts-wear/ (':contacts-wear')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside
> `contacts-wear/` + `contacts/` (phone side) only.

- Gradle: :contacts-wear / dir: contacts-wear/
- applicationId: `com.vayunmathur.contacts` — MUST stay equal to `:contacts`;
  WearLink's handshake requires same signing on phone and watch (same package kept).
- Package: `com.vayunmathur.contacts.wear` (domain/data/sync/ui/platform)
- Protocol: the wire protocol lives in `:library:wearlink` at
  `com.vayunmathur.library.wearlink.contacts.WearContactsProtocol` (shared by
  `:contacts` and `:contacts-wear`; neither app module depends on the other).
  Each side's `WearContactsProtocolTest` pins the same golden JSON against
  that shared code.
- Verify: `./gradlew :contacts-wear:assembleDev :contacts-wear:testDebugUnitTest`
  (wear convention has no `dev` testBuildType wiring beyond its build types;
  use the test task Gradle registers for the module.)
