plugins {
    id("common-conventions-library")
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addStaticSourceDirectory(
            layout.buildDirectory.dir("rustJniLibs").get().asFile.absolutePath,
        )
    }
}

// Pure-Rust seccomp-BPF explicit syscall allowlist (libma_seccomp.so).
// Builds arm64-v8a + armeabi-v7a (filtered by -PformFactor), plus x86_64 when
// -PemulatorAbi=x86_64 is passed. Host JVM tests never load libma_seccomp.so
// (kernel seccomp enforcement is proved directly in Rust via `cargo test -p ma_seccomp`),
// and affectsTestBatching = false keeps non-Rust apps on their forkEvery = 20 batching.
rustNativeLib(
    crate = "ma_seccomp",
    remapLabel = "ma-seccomp",
    extraAbis = listOf(ABI_ARMV7),
    hostTests = false,
    affectsTestBatching = false,
)
