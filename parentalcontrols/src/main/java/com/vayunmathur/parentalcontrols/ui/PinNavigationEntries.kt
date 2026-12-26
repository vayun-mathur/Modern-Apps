package com.vayunmathur.parentalcontrols.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.Route
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.domain.PinGateTarget
import com.vayunmathur.parentalcontrols.platform.SupervisionViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ParentalControlsPinNav"

/** The PIN-setup destination; completion hands over to the pending gate. */
@Suppress("TooGenericExceptionCaught")
internal fun EntryProviderScope<Route>.pinSetupEntry(
    pin: ParentPin,
    pinVerified: MutableState<Boolean>,
    scope: CoroutineScope,
    backStack: NavBackStack<Route>,
    pendingAfterSetup: MutableState<PinGateTarget?>,
    onFinish: () -> Unit,
) {
    entry<Route.PinSetup>(metadata = detailPaneMetadata()) {
        // Defence in depth: setup is ungated only for first-run creation.
        // With a PIN already set it is a PIN change and needs the ManagePin
        // gate pass (pinVerified) that normally precedes this destination.
        if (pin.isSet() && !pinVerified.value) {
            LaunchedEffect(Unit) {
                if (backStack.backStack.lastOrNull() == Route.PinSetup) {
                    backStack.setLast(Route.PinGate(PinGateTarget.ManagePin))
                }
            }
        } else {
            val saveFailedText = stringResource(R.string.pin_save_failed)
            PinSetupScreen(
                actions =
                    PinSetupActions(
                        onSet = { entry ->
                            scope.launch {
                                val saved =
                                    try {
                                        withContext(Dispatchers.IO) { pin.set(entry) }
                                        true
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        Log.error(TAG, "could not save parent PIN", e)
                                        AppMessages.show(saveFailedText)
                                        false
                                    }
                                if (saved) {
                                    val after = pendingAfterSetup.value
                                    pendingAfterSetup.value = null
                                    pinVerified.value = false
                                    if (after != null) {
                                        backStack.setLast(Route.PinGate(after))
                                    } else if (backStack.backStack.size <= 1) {
                                        backStack.reset(Route.Dashboard)
                                    } else {
                                        backStack.pop()
                                    }
                                }
                            }
                            true
                        },
                        onCancel = { leaveGate(backStack, onFinish) },
                    ),
            )
        }
    }
}

/** The PIN-gate destination; verification applies the pending gated action. */
@Suppress("TooGenericExceptionCaught")
internal fun EntryProviderScope<Route>.pinGateEntry(
    viewModel: SupervisionViewModel,
    pin: ParentPin,
    scope: CoroutineScope,
    backStack: NavBackStack<Route>,
    pinVerified: MutableState<Boolean>,
    pendingControls: MutableState<Boolean?>,
    pendingAfterSetup: MutableState<PinGateTarget?>,
    onFinish: () -> Unit,
) {
    entry<Route.PinGate>(metadata = detailPaneMetadata()) { route ->
        var error by remember(route) { mutableStateOf<String?>(null) }
        var lockedOut by remember(route) { mutableStateOf(false) }
        LaunchedEffect(route) {
            lockedOut = withContext(Dispatchers.IO) { pin.isLockedOut() }
        }
        val wrongPin = stringResource(R.string.pin_wrong)
        val lockedOutText = stringResource(R.string.pin_locked_out)
        DisposableEffect(route) {
            onDispose {
                // Leaving without verifying (cancel, system back) drops the
                // pending gated action; a later gate must not apply it.
                if (!pinVerified.value) pendingControls.value = null
            }
        }
        PinGateScreen(
            error = error,
            lockedOut = lockedOut,
            actions =
                PinGateActions(
                    onVerify = { entry ->
                        scope.launch {
                            val (ok, nowLockedOut) =
                                try {
                                    withContext(Dispatchers.IO) {
                                        val matched = pin.verify(entry)
                                        matched to (!matched && pin.isLockedOut())
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.error(TAG, "PIN verification failed unexpectedly", e)
                                    false to false
                                }
                            if (ok) {
                                handlePinVerified(
                                    target = route.target,
                                    viewModel = viewModel,
                                    backStack = backStack,
                                    pinVerified = pinVerified,
                                    pendingControls = pendingControls,
                                    pendingAfterSetup = pendingAfterSetup,
                                    onFinish = onFinish,
                                )
                            } else {
                                lockedOut = nowLockedOut
                                error = if (nowLockedOut) lockedOutText else wrongPin
                            }
                        }
                        // The real answer arrives asynchronously; false keeps the entry.
                        false
                    },
                    onCancel = { leaveGate(backStack, onFinish) },
                ),
        )
    }
}

private fun handlePinVerified(
    target: PinGateTarget,
    viewModel: SupervisionViewModel,
    backStack: NavBackStack<Route>,
    pinVerified: MutableState<Boolean>,
    pendingControls: MutableState<Boolean?>,
    pendingAfterSetup: MutableState<PinGateTarget?>,
    onFinish: () -> Unit,
) {
    pinVerified.value = true
    when (target) {
        PinGateTarget.Controls -> {
            pendingControls.value?.let { viewModel.setControlsEnabled(it) }
            pendingControls.value = null
            pinVerified.value = false
            if (backStack.backStack.size <= 1) {
                backStack.reset(Route.Dashboard)
            } else {
                backStack.pop()
            }
        }
        PinGateTarget.ManagePin -> {
            pendingAfterSetup.value = null
            backStack.setLast(Route.PinSetup)
        }
        else -> {
            val editor = target.editorRoute()
            if (editor != null) {
                backStack.setLast(editor)
            } else {
                leaveGate(backStack, onFinish)
            }
        }
    }
}
