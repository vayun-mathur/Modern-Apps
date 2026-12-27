package com.vayunmathur.photos.domain

/** Launch mode chosen from the viewer Edit dropdown for photo and video editing. */
enum class EditorLaunchMode(val wireValue: String) {
    Simple("simple"),
    Advanced("advanced"),
    ;

    /** Shared intent extra key and wire-value decoding. */
    companion object {
        const val EXTRA_KEY: String = "edit_mode"

        fun fromWireValue(raw: String?): EditorLaunchMode = when (raw?.lowercase()) {
            Simple.wireValue -> Simple
            else -> Advanced
        }
    }
}
