package com.vayunmathur.cast.tv.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.vayunmathur.cast.tv.R
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.tv.TvButton
import com.vayunmathur.library.tv.TvDimens
import com.vayunmathur.library.tv.TvIcon
import com.vayunmathur.library.tv.TvInitialFocus
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.ui.SpecialAccess

private const val TAG = "ReadyScreen"

private fun requestAutoOpenSafely(context: Context) {
    try {
        SpecialAccess.requestFullScreenIntent(context)
    } catch (e: ActivityNotFoundException) {
        Log.status(TAG, "full-screen intent settings unavailable on this TV; falling back to app details", e)
        openTvSettingsSafely(context, appDetailsSettingsIntent(context), Intent(Settings.ACTION_SETTINGS))
    } catch (e: SecurityException) {
        Log.status(TAG, "full-screen intent settings refused; falling back to app details", e)
        openTvSettingsSafely(context, appDetailsSettingsIntent(context), Intent(Settings.ACTION_SETTINGS))
    }
}

/**
 * The ambient idle screen: what the TV shows while it waits for a phone.
 *
 * Two columns that use the width, in the phone app's card language: on the left a card naming
 * this TV (the name the phone's device list shows, so matching it is the whole task) with its
 * ready status and network line, then the auto-open hint while it is still needed and the
 * privacy facts as a plain line; on the right one card with the three steps. Vertically
 * centred so the pair sits mid-screen. No glyph, no hero.
 *
 * Paints its own background: the theme deliberately paints nothing, because the same theme wraps
 * an overlay above a decoder surface that must stay transparent.
 */
@Composable
fun ReadyScreen(
    deviceName: String,
    networkLabel: String,
    modifier: Modifier = Modifier,
    showAutoOpenHint: Boolean? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.background)
            .padding(
                start = TvDimens.SafeHorizontal,
                end = TvDimens.SafeHorizontal,
                top = TvDimens.SafeVertical,
                bottom = TvDimens.SafeVertical,
            ),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DeviceCard(deviceName = deviceName, networkLabel = networkLabel)
            AutoOpenHintCard(showOverride = showAutoOpenHint)
            Text(
                text = stringResource(R.string.tv_privacy_facts),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HowToCard(deviceName = deviceName, modifier = Modifier.weight(1f))
    }
}

/** This TV: its name, its ready status, and the network line when the receiver could read it. */
@Composable
private fun DeviceCard(deviceName: String, networkLabel: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(scheme.surface, MaterialTheme.shapes.medium)
            .padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .background(scheme.primaryContainer, CircleShape)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                TvIcon { IconTv() }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = deviceName,
                style = MaterialTheme.typography.headlineSmall,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.tv_ready_title),
                style = MaterialTheme.typography.titleMedium,
                color = scheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (networkLabel.isNotBlank()) {
                Text(
                    text = stringResource(R.string.tv_network_line, networkLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The three "how to cast" steps, as compact numbered rows in one card. */
@Composable
private fun HowToCard(deviceName: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(scheme.surface, MaterialTheme.shapes.medium)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Step(
            number = "1",
            title = stringResource(R.string.tv_howto_step1_title),
        )
        Step(
            number = "2",
            title = stringResource(R.string.tv_howto_step2_title, deviceName),
        )
        Step(
            number = "3",
            title = stringResource(R.string.tv_howto_step3_title),
        )
    }
}

@Composable
private fun Step(number: String, title: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val stepDescription = stringResource(R.string.tv_howto_step_description, number, title)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = stepDescription },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(scheme.primaryContainer, CircleShape)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.titleMedium,
                color = scheme.primary,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * The one-tap grant for auto-open, styled as a dismissible-looking hint card rather than a
 * blocking wall: the TV has two things to ask for at most, and a permissions gate would sit
 * between a user and a screen whose job is to wait.
 *
 * Reprobed on every resume so a grant made in Settings clears this without reopening the app.
 * Nothing here is focusable until the grant button appears, so initial focus goes there.
 */
@Composable
private fun AutoOpenHintCard(showOverride: Boolean? = null) {
    val context = LocalContext.current
    if (showOverride == null) {
        val lifecycleOwner = LocalLifecycleOwner.current
        var canAutoOpen by remember { mutableStateOf(SpecialAccess.hasFullScreenIntent(context)) }
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    canAutoOpen = SpecialAccess.hasFullScreenIntent(context)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        if (canAutoOpen) return
    } else if (!showOverride) {
        return
    }
    val focusRequester = remember { FocusRequester() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(24.dp)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                TvIcon { IconLock() }
            }
            Text(
                text = stringResource(R.string.tv_auto_open_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        TvButton(
            text = stringResource(R.string.tv_auto_open_grant),
            onClick = { requestAutoOpenSafely(context) },
            primary = true,
            modifier = Modifier.focusRequester(focusRequester),
        )
    }
    TvInitialFocus(focusRequester)
}
