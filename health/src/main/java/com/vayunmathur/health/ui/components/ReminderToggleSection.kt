package com.vayunmathur.health.ui.components

import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.health.R
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/**
 * The reminder toggle on the medication form.
 *
 * Literally just a toggle: when on, reminders fire per the medication's own
 * dosage timing and stop after its planned end date. There is no reminder
 * schedule or reminder end date to edit here.
 */
@Composable
fun ReminderToggleSection(
    draft: MedicalViewModel.MedicationDraft,
    onEdit: ((MedicalViewModel.MedicationDraft) -> MedicalViewModel.MedicationDraft) -> Unit,
    modifier: Modifier = Modifier,
    canUseFullScreenOverride: Boolean? = null,
) {
    val context = LocalContext.current
    var resumeEpoch by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeEpoch++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = draft.remindersEnabled,
                role = Role.Switch,
                onValueChange = { on -> onEdit { it.copy(remindersEnabled = on) } },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            stringResource(R.string.remind_me),
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Switch(
            checked = draft.remindersEnabled,
            onCheckedChange = null,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }

    if (!draft.remindersEnabled) return

    // On Android 14+ this is auto-granted only to calling and alarm apps, so a health app starts
    // without it and the reminder would quietly be a heads-up notification instead of a takeover.
    if (canUseFullScreenOverride == false || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val canUseFullScreen = canUseFullScreenOverride ?: remember(resumeEpoch) {
            context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() ?: true
        }
        if (!canUseFullScreen) {
            val settingsUnavailable = stringResource(R.string.full_screen_intent_settings_unavailable)
            Card(modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.full_screen_intent_needed)) },
                    trailingContent = {
                        TextButton(
                            onClick = {
                                ExternalIntents.launch(
                                    context = context,
                                    intent = Intent(
                                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                        "package:${context.packageName}".toUri(),
                                    ),
                                    failureMessage = settingsUnavailable,
                                )
                            },
                        ) { Text(stringResource(R.string.grant_full_screen)) }
                    },
                )
            }
        }
    }
}
