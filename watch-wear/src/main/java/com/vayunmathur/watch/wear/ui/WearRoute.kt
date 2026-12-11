package com.vayunmathur.watch.wear.ui

/** Navigation destinations for the Watch (wear) app. */
sealed interface WearRoute {
    val key: String

    /** Startup loading destination shown while conduit or face state initializes. */
    data object Loading : WearRoute {
        override val key: String = KEY_LOADING
    }

    /** Conduit link status, Bluetooth permission action, and registered apps list. */
    data object Status : WearRoute {
        override val key: String = KEY_STATUS
    }

    /** Face catalogue: taps open the system picker for the user to confirm the switch. */
    data object Faces : WearRoute {
        override val key: String = KEY_FACES
    }

    /** Key serialization helpers for saving and restoring [WearRoute] entries. */
    companion object {
        private const val KEY_LOADING = "loading"
        private const val KEY_STATUS = "status"
        private const val KEY_FACES = "faces"

        fun fromKey(key: String?): WearRoute =
            when (key) {
                KEY_LOADING -> Loading
                KEY_FACES -> Faces
                else -> Status
            }
    }
}
