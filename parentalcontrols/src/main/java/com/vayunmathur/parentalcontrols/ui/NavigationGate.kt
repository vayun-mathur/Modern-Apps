package com.vayunmathur.parentalcontrols.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.parentalcontrols.Route
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.domain.PinGateTarget

/**
 * The stack a cold start lands on: a gated route starts at its gate (or setup),
 * while the dashboard root starts on [Route.Loading] until [hasLoaded] emits.
 */
@Composable
internal fun rememberInitialBackStack(
    initialRoute: Route,
    initialTarget: PinGateTarget?,
    pinIsSet: Boolean,
    hasLoaded: Boolean,
): NavBackStack<Route> {
    val rootTarget: Route
    val extra: List<Route>
    val startReady: Boolean
    when {
        initialTarget != null && pinIsSet -> {
            rootTarget = Route.PinGate(initialTarget)
            extra = emptyList()
            startReady = true
        }
        initialTarget != null -> {
            rootTarget = Route.PinSetup
            extra = emptyList()
            startReady = true
        }
        initialRoute == Route.PinSetup && pinIsSet -> {
            // PIN setup with a PIN already set is a PIN *change*: it must pass
            // the ManagePin gate first, never land straight on the setup form
            // (an explicit PIN-setup intent to the exported host would otherwise
            // overwrite the verifier with no old-PIN check).
            rootTarget = Route.Dashboard
            extra = listOf(Route.PinGate(PinGateTarget.ManagePin))
            startReady = hasLoaded
        }
        initialRoute == Route.PinSetup -> {
            rootTarget = Route.Dashboard
            extra = listOf(Route.PinSetup)
            startReady = hasLoaded
        }
        initialRoute == Route.Dashboard || initialRoute == Route.Loading -> {
            rootTarget = Route.Dashboard
            extra = emptyList()
            startReady = hasLoaded
        }
        else -> {
            rootTarget = Route.Dashboard
            extra = listOf(initialRoute)
            startReady = hasLoaded
        }
    }
    return rememberLoadingNavBackStack(
        loading = Route.Loading,
        ready = startReady,
        target = { rootTarget },
        extra = extra,
    )
}

/**
 * Re-challenge on return, mirroring the former PinGatedActivity: backgrounding after
 * verified content was shown revokes the verification, and a gated top
 * destination is swapped back to its gate before it can render again.
 */
@Composable
internal fun RechallengeEffect(
    lifecycleOwner: LifecycleOwner,
    pinVerified: MutableState<Boolean>,
    backgroundedAfterContent: MutableState<Boolean>,
    backStack: NavBackStack<Route>,
) {
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE ->
                        if (pinVerified.value) backgroundedAfterContent.value = true
                    Lifecycle.Event.ON_RESUME ->
                        if (backgroundedAfterContent.value) {
                            backgroundedAfterContent.value = false
                            pinVerified.value = false
                            // Dismiss any transient child dialog (e.g. DailyLimitPickerDialog) over a
                            // gated editor so it cannot remain open and mutate rules without re-verifying.
                            if (backStack.last() == Route.DailyLimitPickerDialog && backStack.backStack.size > 1) {
                                backStack.pop()
                            }
                            val top = backStack.last()
                            PinGateTarget.forRoute(top)?.let { backStack.setLast(Route.PinGate(it)) }
                        }
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Keeps [WindowManager.LayoutParams.FLAG_SECURE] applied on the host activity window while
 * [secure] is true (any PIN prompt or PIN setup route is on the stack), restoring the previous
 * state on dispose so screenshots and Recents previews cannot capture parent PIN entry.
 */
@Composable
internal fun SecureWindowEffect(
    context: Context,
    secure: Boolean,
) {
    DisposableEffect(context, secure) {
        val window = context.findActivity()?.window
        val hadFlag =
            window != null &&
                (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (secure && window != null && !hadFlag) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (secure && window != null && !hadFlag) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

/** Applies a route handed in from outside the host, through the gate when gated. */
@Composable
internal fun ExternalRouteEffect(
    externalRoute: Route?,
    hasLoaded: Boolean,
    backStack: NavBackStack<Route>,
    pin: ParentPin,
    pinVerified: MutableState<Boolean>,
    pendingAfterSetup: MutableState<PinGateTarget?>,
    onExternalRouteConsumed: () -> Unit,
) {
    LaunchedEffect(externalRoute) {
        val route = externalRoute ?: return@LaunchedEffect
        val gatedTarget = PinGateTarget.forRoute(route)
        when {
            route == Route.Loading -> Unit
            route == Route.Dashboard ->
                backStack.reset(if (hasLoaded) Route.Dashboard else Route.Loading)
            gatedTarget != null ->
                requestGated(backStack, pin, pinVerified, pendingAfterSetup, gatedTarget)
            route == Route.PinSetup ->
                if (pin.isSet()) {
                    pinVerified.value = false
                    pushOrReplaceDetail(backStack, Route.PinGate(PinGateTarget.ManagePin))
                } else {
                    requestSetup(backStack, pendingAfterSetup, null)
                }
            else -> pushOrReplaceDetail(backStack, route)
        }
        onExternalRouteConsumed()
    }
}

/**
 * Pushes a detail/gate/setup destination, replacing any currently open detail pane above the
 * dashboard so switching controls on a two-pane tablet never stacks stale editors.
 */
internal fun pushOrReplaceDetail(
    backStack: NavBackStack<Route>,
    route: Route,
) {
    if (backStack.backStack.lastOrNull() == Route.DailyLimitPickerDialog && backStack.backStack.size > 1) {
        backStack.pop()
    }
    backStack.pushOrReplace(route) { it != Route.Dashboard && it != Route.Loading }
}

/** Opens [target] behind its gate, or behind PIN setup when no PIN exists yet. */
internal fun requestGated(
    backStack: NavBackStack<Route>,
    pin: ParentPin,
    pinVerified: MutableState<Boolean>,
    pendingAfterSetup: MutableState<PinGateTarget?>,
    target: PinGateTarget,
) {
    pinVerified.value = false
    if (pin.isSet()) {
        pushOrReplaceDetail(backStack, Route.PinGate(target))
    } else {
        pendingAfterSetup.value = target
        pushOrReplaceDetail(backStack, Route.PinSetup)
    }
}

/** Opens PIN setup, handing over to [after]'s gate when it completes. */
internal fun requestSetup(
    backStack: NavBackStack<Route>,
    pendingAfterSetup: MutableState<PinGateTarget?>,
    after: PinGateTarget?,
) {
    pendingAfterSetup.value = after
    pushOrReplaceDetail(backStack, Route.PinSetup)
}

/** Leaves a gate/setup destination: finishes the host at the graph root. */
internal fun leaveGate(
    backStack: NavBackStack<Route>,
    onFinish: () -> Unit,
) {
    if (backStack.backStack.size <= 1) onFinish() else backStack.pop()
}

/** Redirects an unverified gated entry back to its gate before it can render. */
@Composable
internal fun GateRedirect(
    pinVerified: Boolean,
    backStack: NavBackStack<Route>,
    target: PinGateTarget,
) {
    if (!pinVerified) {
        LaunchedEffect(Unit) {
            if (backStack.backStack.lastOrNull() == target.editorRoute()) {
                backStack.setLast(Route.PinGate(target))
            }
        }
    }
}
