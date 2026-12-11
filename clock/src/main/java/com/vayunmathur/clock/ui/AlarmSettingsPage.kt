package com.vayunmathur.clock.ui

import android.content.ActivityNotFoundException
import android.media.RingtoneManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.data.ClockPrefs
import com.vayunmathur.clock.ui.components.GRADUAL_OPTIONS
import com.vayunmathur.clock.ui.components.SNOOZE_OPTIONS
import com.vayunmathur.clock.ui.components.gradualLabel
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.SettingsPage
import com.vayunmathur.library.ui.ringtonePickerIntent
import com.vayunmathur.library.ui.ringtonePickerResult
import com.vayunmathur.library.ui.ringtoneTitle
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val TAG = "AlarmSettingsPage"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmSettingsPage(
    backStack: NavBackStack<Route>,
    ds: DataStoreUtils,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(ds) { ClockPrefs.from(ds) }

    val ringtone by remember(prefs) { prefs.defaultRingtoneFlow() }
        .collectAsState(initial = prefs.defaultRingtone())
    val vibrate by remember(prefs) { prefs.defaultVibrateFlow() }
        .collectAsState(initial = prefs.defaultVibrate())
    val snooze by remember(prefs) { prefs.defaultSnoozeMinutesFlow() }
        .collectAsState(initial = prefs.defaultSnoozeMinutes())
    val gradual by remember(prefs) { prefs.defaultGradualVolumeSecondsFlow() }
        .collectAsState(initial = prefs.defaultGradualVolumeSeconds())
    val soundTitle = stringResource(R.string.sound)

    val persist: (String, suspend () -> Unit) -> Unit = { label, block ->
        scope.launch {
            @Suppress("TooGenericExceptionCaught")
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Failed to persist alarm setting: $label", e)
                AppMessages.show(context.getString(R.string.error_save_failed))
            }
        }
    }

    val ringtoneLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                val picked = ringtonePickerResult(result.data)
                persist("ringtone") { prefs.setDefaultRingtone(picked) }
            }
        }

    AlarmSettingsContent(
        ringtoneUri = ringtone,
        vibrate = vibrate,
        snoozeMinutes = snooze,
        gradualVolumeSeconds = gradual,
        onNavigateBack = { backStack.pop() },
        onRingtoneClick = {
            try {
                ringtoneLauncher.launch(
                    ringtonePickerIntent(
                        ringtone,
                        RingtoneManager.TYPE_ALARM,
                        soundTitle,
                    ),
                )
            } catch (e: ActivityNotFoundException) {
                Log.status(TAG, "No ringtone picker activity available", e)
                AppMessages.show(context.getString(R.string.no_ringtone_picker_found))
            }
        },
        onVibrateChange = { persist("vibrate") { prefs.setDefaultVibrate(it) } },
        onSnoozeChange = { persist("snooze") { prefs.setDefaultSnoozeMinutes(it) } },
        onGradualChange = { persist("gradual") { prefs.setDefaultGradualVolumeSeconds(it) } },
    )
}

/**
 * The alarm-settings form itself, stateless: every value is passed in and every
 * change is reported through a callback, so the screen renders identically
 * from DataStore (in [AlarmSettingsPage]) or from literal fixtures (the
 * `src/screenshotTest` capture for `Route.AlarmSettings`). The DataStore reads,
 * the ringtone-picker launcher and the persistence writes stay in
 * [AlarmSettingsPage]; this composable only lays out the rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlarmSettingsContent(
    ringtoneUri: String?,
    vibrate: Boolean,
    snoozeMinutes: Int,
    gradualVolumeSeconds: Int,
    onNavigateBack: () -> Unit,
    onRingtoneClick: () -> Unit,
    onVibrateChange: (Boolean) -> Unit,
    onSnoozeChange: (Int) -> Unit,
    onGradualChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    SettingsPage(
        title = stringResource(R.string.alarm_settings),
        onNavigateBack = onNavigateBack,
    ) {
        Section(title = stringResource(R.string.defaults_for_new_alarms)) {
            Action(
                title = stringResource(R.string.sound),
                description = ringtoneTitle(context, ringtoneUri, RingtoneManager.TYPE_ALARM),
                onClick = onRingtoneClick,
            )
            Toggle(
                title = stringResource(R.string.vibrate),
                checked = vibrate,
                onCheckedChange = onVibrateChange,
            )
            Choice(
                title = stringResource(R.string.snooze_length),
                selected = snoozeMinutes,
                options = SNOOZE_OPTIONS,
                label = { context.getString(R.string.snooze_minutes_format, it) },
                onSelect = onSnoozeChange,
            )
            Choice(
                title = stringResource(R.string.gradually_increase_volume),
                selected = gradualVolumeSeconds,
                options = GRADUAL_OPTIONS,
                label = { gradualLabel(context, it) },
                onSelect = onGradualChange,
            )
        }
    }
}
