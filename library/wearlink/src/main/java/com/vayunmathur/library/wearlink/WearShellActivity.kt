package com.vayunmathur.library.wearlink

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.SwipeToDismissBox
import com.vayunmathur.library.log.BreadcrumbBuffer
import com.vayunmathur.library.log.LogBuffer

/**
 * Retains [WearShellActivity]'s [WearBackStack] across configuration changes
 * without requiring subclasses to make their generic route type [R]
 * `Parcelable` or `Serializable`.
 */
internal class WearShellBackStackViewModel : ViewModel() {
    private var stack: WearBackStack<Any?>? = null

    @Suppress("UNCHECKED_CAST")
    fun <R> backStack(initialRoute: R): WearBackStack<R> {
        val existing = stack
        if (existing != null) return existing as WearBackStack<R>
        val created = WearBackStack<Any?>(initialRoute)
        stack = created
        return created as WearBackStack<R>
    }
}

/**
 * Shared shell for every wear companion's main activity: create the
 * app's store (whose factory also bridges/publishes as that app's
 * warm-up), gate on any watch-specific [requiredPermissions] via
 * [WearPermissionsGate], then compose the app's route screen inside
 * the Wear Material theme with the route state retained across
 * configuration changes in a [ViewModel]. No Bluetooth permission is
 * requested here: sync runs over the Watch conduit client, and the
 * Watch app owns the Bluetooth grant. Concrete activities keep their
 * manifest names, their own route type and their own `when` over it;
 * apps with no route or store of their own use [Unit].
 */
abstract class WearShellActivity<R, S : Any>(
    private val initialRoute: R,
) : ComponentActivity() {
    protected lateinit var store: S
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = createStore()
        val backStack =
            ViewModelProvider(this)[WearShellBackStackViewModel::class.java]
                .backStack(initialRoute)
        val permissions = requiredPermissions()
        setContent {
            MaterialTheme {
                Scaffold {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colors.background),
                    ) {
                        WearPermissionsGate(
                            requirements = permissions,
                            onAllGranted = { onPermissionsGranted() },
                        ) {
                            // Real back stack retained across config changes:
                            // system back and swipe-to-dismiss pop one watch
                            // level at a time; at the root, system back / edge
                            // swipe falls through and finishes the activity.
                            var route by remember { mutableStateOf(backStack.current) }
                            var depth by remember { mutableIntStateOf(backStack.depth) }
                            val popOne = {
                                if (backStack.pop()) {
                                    route = backStack.current
                                    depth = backStack.depth
                                }
                            }
                            BackHandler(enabled = depth > 1) {
                                popOne()
                            }
                            key(depth, route) {
                                SwipeToDismissBox(
                                    onDismissed = {
                                        if (backStack.pop()) {
                                            route = backStack.current
                                            depth = backStack.depth
                                        } else {
                                            finish()
                                        }
                                    },
                                    hasBackground = depth > 1,
                                ) { isBackground ->
                                    if (isBackground) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .fillMaxSize()
                                                    .background(MaterialTheme.colors.background),
                                        )
                                    } else {
                                        LaunchedEffect(route) {
                                            val name = route?.let { it::class.simpleName } ?: "Root"
                                            BreadcrumbBuffer.updateRouteStack(listOf(name))
                                        }
                                        Screen(route) { next ->
                                            backStack.navigate(next)
                                            route = backStack.current
                                            depth = backStack.depth
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        filesDir?.let { LogBuffer.persistSnapshot(it) }
    }

    /** The store/bridge warm-up that runs on activity creation. */
    protected abstract fun createStore(): S

    /**
     * Watch permissions that must be granted before [Screen] composes.
     * Subclasses that need no watch permissions leave this empty.
     */
    protected open fun requiredPermissions(): List<WearPermissionRequirement> = emptyList()

    /**
     * Called once every requirement in [requiredPermissions] is granted (and
     * again if revoked while backgrounded and later re-granted).
     */
    protected open fun onPermissionsGranted() {}

    @Composable
    protected abstract fun Screen(
        route: R,
        navigate: (R) -> Unit,
    )
}
