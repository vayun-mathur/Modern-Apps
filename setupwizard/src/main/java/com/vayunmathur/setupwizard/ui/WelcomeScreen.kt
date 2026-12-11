package com.vayunmathur.setupwizard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconAccessibility
import com.vayunmathur.library.ui.IconLanguage
import com.vayunmathur.library.ui.IconShield
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SetupAction
import com.vayunmathur.library.ui.SetupScaffold
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.setupwizard.R
import com.vayunmathur.setupwizard.platform.SetupUiState

private val MIN_TOUCH_TARGET = 48.dp

/**
 * The first step: what this device is, what language it speaks, and - if the bootloader is
 * unlocked - that none of the rest of it can be trusted.
 *
 * [onEmergencyCall] is null on a device that cannot place calls, which hides the button rather
 * than showing one that opens nothing.
 */
@Composable
fun WelcomeScreen(
    state: SetupUiState,
    onAccessibility: () -> Unit,
    onEmergencyCall: (() -> Unit)?,
    onNext: () -> Unit,
    onOpenLanguagePicker: () -> Unit,
) {
    val wide = isMediumWidth()
    val languageLabel = state.language.ifBlank { stringResource(R.string.english_united_states) }
    val chooseLanguageAction = stringResource(R.string.choose_your_language)
    val accessibilityLabel = stringResource(R.string.accessibility)
    val accessibilityAction = stringResource(R.string.open_accessibility_settings)

    SetupScaffold(
        title = stringResource(R.string.welcome_to_modern_apps_os),
        subtitle =
            stringResource(
                if (state.isPrimaryUser) {
                    R.string.lets_setup_your_device
                } else {
                    R.string.lets_setup_your_profile
                },
            ),
        icon = { IconShield(modifier = Modifier.clearAndSetSemantics {}) },
        primaryAction = SetupAction(stringResource(R.string.next), onNext),
        secondaryAction =
            onEmergencyCall?.let {
                SetupAction(stringResource(R.string.emergency_call), it)
            },
    ) {
        if (state.bootloaderUnlocked) UnlockedBootloaderNotice()

        if (wide) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                verticalAlignment = Alignment.Top,
            ) {
                EntryCard(
                    label = languageLabel,
                    onClickLabel = chooseLanguageAction,
                    icon = { IconLanguage(modifier = Modifier.clearAndSetSemantics {}) },
                    onClick = onOpenLanguagePicker,
                    modifier = Modifier.weight(1f),
                )
                EntryCard(
                    label = accessibilityLabel,
                    onClickLabel = accessibilityAction,
                    icon = { IconAccessibility(modifier = Modifier.clearAndSetSemantics {}) },
                    onClick = onAccessibility,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            EntryRow(
                label = languageLabel,
                onClickLabel = chooseLanguageAction,
                icon = { IconLanguage(modifier = Modifier.clearAndSetSemantics {}) },
                onClick = onOpenLanguagePicker,
            )
            EntryRow(
                label = accessibilityLabel,
                onClickLabel = accessibilityAction,
                icon = { IconAccessibility(modifier = Modifier.clearAndSetSemantics {}) },
                onClick = onAccessibility,
            )
        }
    }
}

/**
 * Shown above everything else when the bootloader is unlocked, in the error colours, because
 * every promise the rest of this screen makes is void while it is.
 *
 * The URL is plain text on purpose: there is no browser to open during setup, so it is
 * something to read off onto another device.
 */
@Composable
private fun UnlockedBootloaderNotice() {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                },
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalAlignment = Alignment.Top,
        ) {
            IconWarning(
                modifier = Modifier.clearAndSetSemantics {},
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    stringResource(R.string.oem_unlocked_warning),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.visit_this_link_on_another_device),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(R.string.oem_lock_url),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun EntryCard(
    label: String,
    onClickLabel: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        EntryRow(
            label = label,
            onClickLabel = onClickLabel,
            icon = icon,
            onClick = onClick,
            modifier = Modifier.padding(horizontal = Spacing.md),
        )
    }
}

@Composable
private fun EntryRow(
    label: String,
    onClickLabel: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
                .then(modifier)
                .padding(vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        icon()
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
    }
}
