package com.vayunmathur.library.wearlink

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListAnchorType
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import com.vayunmathur.library.log.Log

private const val TAG = "WearPermissionsGate"
private const val POST_NOTIFICATIONS_PERMISSION = "android.permission.POST_NOTIFICATIONS"

private val WEAR_GATE_LIST_PADDING =
    PaddingValues(top = 34.dp, bottom = 44.dp, start = 12.dp, end = 12.dp)

private data class RuntimeLabelRule(
    val permissions: Set<String>,
    val nameRes: Int,
    val purposeRes: Int,
)

private val RUNTIME_LABEL_RULES =
    listOf(
        RuntimeLabelRule(
            setOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            R.string.wear_permission_name_location,
            R.string.wear_permission_purpose_location,
        ),
        RuntimeLabelRule(
            setOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            R.string.wear_permission_name_background_location,
            R.string.wear_permission_purpose_background_location,
        ),
        RuntimeLabelRule(
            setOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            ),
            R.string.wear_permission_name_bluetooth,
            R.string.wear_permission_purpose_bluetooth,
        ),
        RuntimeLabelRule(
            setOf(POST_NOTIFICATIONS_PERMISSION),
            R.string.wear_permission_name_notifications,
            R.string.wear_permission_purpose_notifications,
        ),
        RuntimeLabelRule(
            setOf(Manifest.permission.RECORD_AUDIO),
            R.string.wear_permission_name_microphone,
            R.string.wear_permission_purpose_microphone,
        ),
        RuntimeLabelRule(
            setOf(WearPermissionRequirement.RANGING_PERMISSION),
            R.string.wear_permission_name_ranging,
            R.string.wear_permission_purpose_ranging,
        ),
        RuntimeLabelRule(
            setOf(Manifest.permission.CALL_PHONE),
            R.string.wear_permission_name_phone,
            R.string.wear_permission_purpose_phone,
        ),
    )

private val KNOWN_RUNTIME_PERMISSIONS: Set<String> =
    RUNTIME_LABEL_RULES.flatMapTo(mutableSetOf()) { it.permissions }

/** Resolved title and reason string resources for one requirement step. */
internal data class WearPermissionLabelIds(
    val nameResIds: List<Int>,
    val purposeResIds: List<Int>,
)

/** Step progress shown on the Wear OS initial permissions screen. */
internal data class WearPermissionProgress(
    val currentStep: Int,
    val totalSteps: Int,
)

/** Pure label resolution for [requirement], testable without a UI host. */
internal fun wearPermissionLabelIds(requirement: WearPermissionRequirement): WearPermissionLabelIds =
    when (requirement) {
        is WearPermissionRequirement.Runtime -> runtimeLabelIds(requirement.permissions)
        WearPermissionRequirement.InstallPackages ->
            WearPermissionLabelIds(
                listOf(R.string.wear_permission_name_install_packages),
                listOf(R.string.wear_permission_purpose_install_packages),
            )
        WearPermissionRequirement.ExactAlarms ->
            WearPermissionLabelIds(
                listOf(R.string.wear_permission_name_exact_alarms),
                listOf(R.string.wear_permission_purpose_exact_alarms),
            )
        WearPermissionRequirement.FullScreenIntent ->
            WearPermissionLabelIds(
                listOf(R.string.wear_permission_name_full_screen_intent),
                listOf(R.string.wear_permission_purpose_full_screen_intent),
            )
    }

private fun runtimeLabelIds(permissions: Array<String>): WearPermissionLabelIds {
    val set = permissions.toSet()
    val names = mutableListOf<Int>()
    val purposes = mutableListOf<Int>()
    for (rule in RUNTIME_LABEL_RULES) {
        if (set.any { it in rule.permissions }) {
            names.add(rule.nameRes)
            purposes.add(rule.purposeRes)
        }
    }
    if (names.isEmpty() || (set - KNOWN_RUNTIME_PERMISSIONS).isNotEmpty()) {
        names.add(R.string.wear_permission_name_other)
        purposes.add(R.string.wear_permission_purpose_other)
    }
    return WearPermissionLabelIds(names, purposes)
}

/** Pure step calculation ignoring empty runtime placeholders (such as pre-API-33 notifications). */
internal fun wearPermissionProgress(
    requirements: List<WearPermissionRequirement>,
    missingCount: Int,
): WearPermissionProgress {
    val total = requirements.count { it !is WearPermissionRequirement.Runtime || it.permissions.isNotEmpty() }
    val safeTotal = total.coerceAtLeast(missingCount).coerceAtLeast(1)
    val current = (safeTotal - missingCount + 1).coerceIn(1, safeTotal)
    return WearPermissionProgress(currentStep = current, totalSteps = safeTotal)
}

/**
 * Wear OS initial permissions gate.
 *
 * Blocks composition of [content] until every [WearPermissionRequirement] in
 * [requirements] is granted, stepping through missing requirements one at a
 * time in list order on a round-safe Wear OS screen (`ScalingLazyColumn`,
 * rotary crown scrolling, `PositionIndicator`, and optional `TimeText`).
 *
 * Behaviour:
 * - Checked synchronously on launch and on every `ON_RESUME` (covers grants
 *   made in system Settings as well as runtime revocations).
 * - Requests fire only on tapping the Grant button; no system dialog pops up
 *   unsolicited on launch.
 * - Permanent denial of ordinary runtime permissions falls back to App
 *   Settings (`ACTION_APPLICATION_DETAILS_SETTINGS`) so the Grant button never
 *   becomes a dead tap.
 * - Ordered step-by-step display guarantees prerequisites such as foreground
 *   location are granted before background location is requested.
 */
@Composable
fun WearPermissionsGate(
    requirements: List<WearPermissionRequirement>,
    modifier: Modifier = Modifier,
    showTimeText: Boolean = true,
    onAllGranted: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val latestOnAllGranted by rememberUpdatedState(onAllGranted)
    if (requirements.isEmpty()) {
        LaunchedEffect(Unit) { latestOnAllGranted() }
        content()
        return
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumeEpoch by remember { mutableIntStateOf(0) }
    var runtimeEpoch by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) resumeEpoch++
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val missing =
        remember(requirements, resumeEpoch, runtimeEpoch) {
            requirements.filterNot { it.isGranted(context) }
        }
    if (missing.isEmpty()) {
        LaunchedEffect(Unit) { latestOnAllGranted() }
        content()
        return
    }

    val active = missing.first()
    val progress = wearPermissionProgress(requirements, missing.size)
    WearPermissionsGateScreen(
        requirement = active,
        progress = progress,
        showTimeText = showTimeText,
        modifier = modifier,
        onRuntimeResult = { runtimeEpoch++ },
    )
}

private data class GateStepUi(
    val name: String,
    val purpose: String,
    val progress: WearPermissionProgress,
)

@Composable
private fun WearPermissionsGateScreen(
    requirement: WearPermissionRequirement,
    progress: WearPermissionProgress,
    showTimeText: Boolean,
    modifier: Modifier,
    onRuntimeResult: () -> Unit,
) {
    val context = LocalContext.current
    val runtimeLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { result ->
            handleRuntimePermissionResult(context, result)
            onRuntimeResult()
        }

    val onRequest: () -> Unit = {
        requestRequirement(
            context = context,
            requirement = requirement,
            launchRuntime = { permissions -> runtimeLauncher.launch(permissions) },
            onAlreadyGranted = onRuntimeResult,
        )
    }

    val labelIds = remember(requirement) { wearPermissionLabelIds(requirement) }
    val step =
        GateStepUi(
            name = labelIds.nameResIds.map { stringResource(it) }.joinToString(", "),
            purpose = labelIds.purposeResIds.map { stringResource(it) }.joinToString(", "),
            progress = progress,
        )

    WearPermissionsGateLayout(
        step = step,
        showTimeText = showTimeText,
        modifier = modifier,
        onGrantClick = onRequest,
    )
}

@Composable
private fun WearPermissionsGateLayout(
    step: GateStepUi,
    showTimeText: Boolean,
    modifier: Modifier,
    onGrantClick: () -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (e: IllegalStateException) {
            Log.dev(TAG, "Permissions list focus requester not yet attached", e)
        }
    }

    val gateTitle = stringResource(R.string.wear_permission_gate_title)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        timeText = { if (showTimeText) WearCurvedTitle(title = gateTitle) },
        vignette = { if (showTimeText) Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colors.background),
        ) {
            ScalingLazyColumn(
                state = listState,
                contentPadding = WEAR_GATE_LIST_PADDING,
                autoCentering = null,
                anchorType = ScalingLazyListAnchorType.ItemStart,
                rotaryScrollableBehavior = null,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .rotaryScrollable(
                            behavior = RotaryScrollableDefaults.behavior(scrollableState = listState),
                            focusRequester = focusRequester,
                        ),
            ) {
                wearGateItems(
                    step = step,
                    includeBodyHeader = !showTimeText,
                    onGrantClick = onGrantClick,
                )
            }
        }
    }
}

private fun androidx.wear.compose.foundation.lazy.ScalingLazyListScope.wearGateItems(
    step: GateStepUi,
    includeBodyHeader: Boolean,
    onGrantClick: () -> Unit,
) {
    if (includeBodyHeader) {
        item {
            ListHeader {
                Text(
                    text = stringResource(R.string.wear_permission_gate_title),
                    modifier = Modifier.semantics { heading() },
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (step.progress.totalSteps > 1) {
        item {
            Text(
                text =
                    stringResource(
                        R.string.wear_permission_step,
                        step.progress.currentStep,
                        step.progress.totalSteps,
                    ),
                style = MaterialTheme.typography.caption2,
                color = MaterialTheme.colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
    }
    item {
        Text(
            text = step.name,
            style = MaterialTheme.typography.title3,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        )
    }
    item {
        Text(
            text = step.purpose,
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        )
    }
    item {
        WearFilledButton(
            label = stringResource(R.string.wear_permission_grant),
            onClick = onGrantClick,
        )
    }
}

private fun requestRequirement(
    context: Context,
    requirement: WearPermissionRequirement,
    launchRuntime: (Array<String>) -> Unit,
    onAlreadyGranted: () -> Unit,
) {
    when (requirement) {
        is WearPermissionRequirement.Runtime -> {
            if (requirement.isGranted(context)) {
                onAlreadyGranted()
            } else {
                try {
                    launchRuntime(requirement.permissions)
                } catch (e: ActivityNotFoundException) {
                    Log.status(TAG, "Permission prompt activity unavailable", e)
                    WearSpecialAccess.openAppSettings(context)
                } catch (e: SecurityException) {
                    Log.status(TAG, "Permission prompt launch denied", e)
                    WearSpecialAccess.openAppSettings(context)
                }
            }
        }
        WearPermissionRequirement.InstallPackages -> WearSpecialAccess.requestInstallPackages(context)
        WearPermissionRequirement.ExactAlarms -> WearSpecialAccess.requestExactAlarms(context)
        WearPermissionRequirement.FullScreenIntent -> WearSpecialAccess.requestFullScreenIntent(context)
    }
}

private fun handleRuntimePermissionResult(
    context: Context,
    result: Map<String, Boolean>,
) {
    if (result.isEmpty() || result.values.all { it }) return
    val activity = context.findActivity()
    val anyPermanentlyDenied =
        result.any { (perm, granted) ->
            !granted &&
                perm != Manifest.permission.ACCESS_BACKGROUND_LOCATION &&
                isPermanentlyDenied(activity, perm)
        }
    if (anyPermanentlyDenied) {
        WearSpecialAccess.openAppSettings(context)
    }
}

private fun isPermanentlyDenied(
    activity: Activity?,
    permission: String,
): Boolean = activity == null || !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
