package com.vayunmathur.library.wearlink

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.wear.compose.material.MaterialTheme
import androidx.activity.compose.BackHandler
import androidx.wear.compose.material.Scaffold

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
                // Themed host: Wear Scaffold + theme background fill.
                // Without this the window's flat gray shows through
                // screens that only draw a ScalingLazyColumn.
                Scaffold {
                    Box(
                        modifier = Modifier.fillMaxSize()
                            .background(MaterialTheme.colors.background),
                    ) {
                        // Real back stack: system back pops one watch
                        // level at a time; only at the root does it
                        // fall through and finish the activity.
                        val backStack = remember { WearBackStack(initialRoute) }
                        var route by remember { mutableStateOf(backStack.current) }
                        BackHandler(enabled = backStack.depth > 1) {
                            if (backStack.pop()) route = backStack.current
                        }
                        Screen(route) { next ->
                            backStack.navigate(next)
                            route = backStack.current
                        }
                    }
                }
            }
        }
    }

    /** The store/bridge warm-up that used to sit between the permission request and setContent. */
    protected abstract fun createStore(): S

    @Composable
    protected abstract fun Screen(route: R, navigate: (R) -> Unit)
}
