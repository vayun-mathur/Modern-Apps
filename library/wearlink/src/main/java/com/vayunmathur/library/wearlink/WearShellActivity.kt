package com.vayunmathur.library.wearlink

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.wear.compose.material.MaterialTheme

/**
 * Shared shell for every wear companion's main activity: create the
 * app's store (whose factory also bridges/publishes as that app's
 * warm-up), then compose the app's route screen inside the Wear Material
 * theme with the route state held here. No Bluetooth permission is
 * requested: sync runs over the Watch conduit client, and the Watch app
 * owns the Bluetooth grant. Concrete activities keep their manifest
 * names, their own route type and their own `when` over it; apps with
 * no route or store of their own use [Unit].
 */
abstract class WearShellActivity<R, S : Any>(private val initialRoute: R) : ComponentActivity() {

    protected lateinit var store: S
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = createStore()
        setContent {
            MaterialTheme {
                var route by remember { mutableStateOf(initialRoute) }
                Screen(route) { route = it }
            }
        }
    }

    /** The store/bridge warm-up that used to sit between the permission request and setContent. */
    protected abstract fun createStore(): S

    @Composable
    protected abstract fun Screen(route: R, navigate: (R) -> Unit)
}
