import org.gradle.api.provider.Property

/** arm64-v8a: every phone/tablet target and the Apple-Silicon emulator. */
const val ABI_ARM64 = "arm64-v8a"

/** armeabi-v7a: 32-bit-userspace devices, notably Google TV boxes. */
const val ABI_ARMV7 = "armeabi-v7a"

/**
 * 64-bit x86, which no shipping device uses — it is what the Android emulator runs on an
 * x86_64 host.
 *
 * No app should package this: `arm64-v8a` covers every phone and tablet, and on Apple
 * Silicon the emulator is arm64 too. It exists so a native module can be *tested* in an
 * emulator on an x86_64 host, where the alternative is a full-system QEMU translation of an
 * arm64 image. Enabled across apps and libraries via `-PemulatorAbi=x86_64` (which adds
 * [ABI_X86_64] to both `ndk.abiFilters` and `rustNativeLib` builds), so release builds
 * without that property never build or carry it.
 */
const val ABI_X86_64 = "x86_64"

/**
 * Per-app ABI declaration retained for existing app build files. The
 * mandatory `-PformFactor` in `common-conventions-app` alone determines
 * the packaged ABI set (arm64 for phone/spatial, armeabi-v7a for watch,
 * both for tv), so this declaration no longer changes it:
 *
 * ```
 * nativeAbis { armv7 = true }
 * ```
 */
interface NativeAbisExtension {
    /**
     * Historical marker that the app also runs on 32-bit-userspace devices
     * (the onn 4K Streaming Box and most Google TV hardware report only
     * `armeabi-v7a,armeabi`). Packaging is governed by `-PformFactor`
     * (watch and tv builds carry [ABI_ARMV7]); native (Rust) dependencies
     * opt in separately via `rustNativeLib`'s `extraAbis`, since
     * `abiFilters` only filters what was built.
     */
    val armv7: Property<Boolean>
}
