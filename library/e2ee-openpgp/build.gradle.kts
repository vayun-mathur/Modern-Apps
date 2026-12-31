plugins {
    id("common-conventions-library")
}

android {
    // Distinct from :library:e2ee-p2p's Android namespace so apps linking both
    // (e.g. :securemail, which pulls :library:e2ee-p2p transitively via
    // :library:ui -> :library:rageshake) do not collide in manifest merging.
    // Kotlin sources stay in `package com.vayunmathur.e2ee` so JNI entry points
    // (`Java_com_vayunmathur_e2ee_PgpNative_*`) and consumer imports
    // (`com.vayunmathur.e2ee.Pgp`) are unaffected.
    namespace = "com.vayunmathur.e2ee.openpgp"
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addStaticSourceDirectory(
            layout.buildDirectory.dir("rustJniLibs").get().asFile.absolutePath
        )
    }
}

// Native OpenPGP (Rust: rPGP, RFC 9580 Ed25519 + X25519). Split out of
// :library:e2ee-p2p's `e2ee_pqc` crate (#873): only :securemail uses OpenPGP,
// and rPGP's cipher suite materially grows the .so for every other e2ee-p2p
// consumer (office, cast, findfamily, everysync, backup, voxels, ...).
// Phone-app only, so arm64-v8a alone (no :cast:tv 32-bit requirement here).
rustNativeLib("e2ee_pgp", "e2ee-pgp")
