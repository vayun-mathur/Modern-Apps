package com.vayunmathur.home.platform

import com.vayunmathur.library.log.NativeLoader

/**
 * Guarded wrapper for the vendored CHIP controller native library.
 *
 * This is the only `System.loadLibrary` caller for CHIP in :home (via
 * [NativeLoader], which never throws). The vendored artifact is
 * connectedhomeip's `libCHIPController.so`, built from the pinned
 * upstream source in this repo under `src/main/jniLibs/<abi>/` (arm64-v8a
 * and armeabi-v7a for 32-bit Google TV) with its `libc++_shared.so`
 * runtime beside it; see home/AGENTS.md for provenance and checksums.
 * [available] is true only when the library actually loads on this
 * device; every Matter transport behind it reports unavailability
 * instead of failing when it does not.
 */
object ChipControllerNative {
    /** Vendored library name (libCHIPController.so, upstream's output name). */
    const val LIBRARY_NAME: String = "CHIPController"

    val available: Boolean = NativeLoader.load(LIBRARY_NAME, "ChipControllerNative")
}
