plugins {
    id("common-conventions-library")
}

android {
    // Distinct from :library:e2ee-openpgp's Android namespace so apps linking
    // both do not collide in manifest merging. Kotlin sources stay in
    // `package com.vayunmathur.e2ee` so JNI entry points
    // (`Java_com_vayunmathur_e2ee_PqcNative_*`) and consumer imports are
    // unaffected.
    namespace = "com.vayunmathur.e2ee.p2p"
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addStaticSourceDirectory(
            layout.buildDirectory.dir("rustJniLibs").get().asFile.absolutePath
        )
    }
}

// Native post-quantum crypto (Rust: fips203 ML-KEM-768 + fips204 ML-DSA-65).
// See library/e2ee-p2p/src/main/rust/. Replaces Bouncy Castle; keys cross as DER,
// byte-compatible with the previously-deployed BC encoding.
// OpenPGP (rPGP) used to live in this crate too; it moved to :library:e2ee-openpgp's
// `e2ee_pgp` crate so non-mail apps don't link the PGP cipher suite (#873).
// armeabi-v7a as well as arm64: :cast:tv runs on 32-bit-userspace Google TV hardware
// and links this .so. Phone apps filter it back out via their arm64-only abiFilters.
// `-PemulatorAbi=x86_64` additionally builds x86_64 so consumers (notably
// :games:voxels' on-emulator screenshot capture) can run on an x86_64 emulator.
rustNativeLib(
    "e2ee_pqc",
    "e2ee-pqc",
    extraAbis = listOf(ABI_ARMV7) + if (providers.gradleProperty("emulatorAbi").orNull == ABI_X86_64) {
        listOf(ABI_X86_64)
    } else {
        emptyList()
    },
    // Non-empty features opts e2ee_pqc out of multi-crate BatchCargoBuild (`-Pmodernapps.batchCargo=true`)
    // so Cargo workspace feature unification from std crates (`subtle/std`, `zeroize/std`, `digest/std`)
    // cannot inject `libstd` into this `#![no_std]` Android cdylib (`E0152` duplicate `panic_impl`).
    features = listOf("android-nostd"),
)

// Only the classes below actually load a native library: PqcTest drives
// Pqc.generateKem/generateDsa/encryptTo/signWith directly (libe2ee_pqc via
// PqcNative), and E2eeHkdfIdentityTest's identity tests mint and reload a
// PqcIdentity through the same bridge (its HKDF/AES/security-code tests
// are pure, but the class cannot be split below class granularity).
// InviteFingerprintTest is pure hashing over a fixed bundle and never
// touches Pqc. Quarantine the loaders into testDebugUnitTestNative
// (forkEvery = 1); InviteFingerprintTest batches 20-per-JVM in
// testDebugUnitTest, which depends on the quarantine task so the usual
// invocation still runs everything. No isolatedClasses: no
// DataStore/ViewModel or process-wide singleton here.
rustNativeTests {
    nativeClasses.addAll(
        listOf(
            "com.vayunmathur.e2ee.E2eeHkdfIdentityTest",
            "com.vayunmathur.e2ee.PqcTest",
        )
    )
}
