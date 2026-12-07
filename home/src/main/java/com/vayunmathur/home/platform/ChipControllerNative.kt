package com.vayunmathur.home.platform

import com.vayunmathur.library.log.NativeLoader

/**
 * Guarded wrapper for the vendored CHIP controller native library.
 *
 * This is the only `System.loadLibrary` caller for CHIP in :home (via
 * [NativeLoader], which never throws). No CHIP SDK is vendored in this
 * build — there is no published, checksum-pinnable Android controller
 * AAR the repo can take today (see home/AGENTS.md) — so [available] is
 * false and every Matter transport behind it reports unavailability
 * instead of failing. When an owner-approved artifact is vendored, its
 * `libchip_controller.so` per ABI (including armeabi-v7a for 32-bit
 * Google TV) lands beside this wrapper and [available] turns true with
 * no call-site change.
 */
object ChipControllerNative {
    /** Expected vendored library name (libchip_controller.so). */
    const val LIBRARY_NAME: String = "chip_controller"

    val available: Boolean = NativeLoader.load(LIBRARY_NAME, "ChipControllerNative")
}
