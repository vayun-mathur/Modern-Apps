package com.vayunmathur.library.rageshake

/** Triage category recorded in the Rageshake zip manifest. */
enum class RageShakeCategory(
    val wireValue: String,
) {
    CRASH("crash"),
    FREEZE("freeze"),
    UI("ui"),
    SYNC("sync"),
    OTHER("other"),
}
