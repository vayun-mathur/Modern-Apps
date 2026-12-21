package com.vayunmathur.contacts.ui

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.domain.SimProfile
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import kotlinx.coroutines.launch

/**
 * Displays the user's own active physical SIM and eSIM phone numbers at the top of the
 * contact list. Tapping a row copies the number to the clipboard.
 */
@Composable
fun SimNumbersSection(
    profiles: List<SimProfile>,
    modifier: Modifier = Modifier,
) {
    val withNumbers = profiles.filter { it.hasPhoneNumber }
    if (withNumbers.isEmpty()) return
    val clipboard = LocalClipboard.current
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()
    val copiedMessage = stringResource(R.string.number_copied)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = stringResource(R.string.my_numbers),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier =
                Modifier
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .semantics { heading() },
        )
        withNumbers.forEachIndexed { index, profile ->
            val rawNumber = profile.phoneNumber.orEmpty()
            val formattedNumber = formatPhoneNumber(rawNumber)
            val baseLabel =
                if (profile.isEmbedded) {
                    stringResource(R.string.esim_label)
                } else {
                    stringResource(R.string.sim_slot_label, profile.slotNumber)
                }
            val secondary = profile.secondaryLabel(baseLabel)
            val subtitle = if (secondary != null) "$baseLabel — $secondary" else baseLabel

            Surface(
                shape = groupShape(index, withNumbers.size),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ListItem(
                    content = { Text(formattedNumber, fontWeight = FontWeight.Medium) },
                    supportingContent = { Text(subtitle) },
                    leadingContent = { IconSim() },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier =
                        Modifier.clickable {
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipEntry(ClipData.newPlainText(subtitle, rawNumber)),
                                )
                                messenger.show(copiedMessage)
                            }
                        },
                )
            }
        }
    }
}
