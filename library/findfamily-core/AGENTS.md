# AGENTS.md — library/findfamily-core (':library:findfamily-core')

KMP shared brain for FindFamily (Android `findfamily/` + iOS `apple/FindFamily/`).
Canonical behaviour: `docs/specs/findfamily-spec.md`. commonMain stays platform-free;
SHA-256 / RNG are expect/actual (JCE on Android/JVM, shell bridge on iOS).
Verify: `./gradlew :library:findfamily-core:testDebugUnitTest` (or jvmTest).
