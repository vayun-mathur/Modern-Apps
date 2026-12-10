package com.vayunmathur.health.ui.components

import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.vayunmathur.health.R
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.library.ui.Card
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
) {
    val context = LocalContext.current

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(R.string.remind_me))
        Switch(
            checked = draft.remindersEnabled,
            onCheckedChange = { on -> onEdit { it.copy(remindersEnabled = on) } },
        )
    }

    if (!draft.remindersEnabled) return

    // On Android 14+ this is auto-granted only to calling and alarm apps, so a health app starts
    // without it and the reminder would quietly be a heads-up notification instead of a takeover.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager != null && !manager.canUseFullScreenIntent()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.full_screen_intent_needed)) },
                    trailingContent = {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                            "package:${context.packageName}".toUri(),
                                        )
                                    )
                                }
                            }
                        ) { Text(stringResource(R.string.grant_full_screen)) }
                    },
                )
            }
        }
    }
}
