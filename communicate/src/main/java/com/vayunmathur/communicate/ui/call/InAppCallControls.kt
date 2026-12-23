package com.vayunmathur.communicate.ui.call

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallState
import com.vayunmathur.communicate.data.deviceCountryIso
import com.vayunmathur.communicate.data.findContactName
import com.vayunmathur.communicate.data.formatUnsavedCallerDetails
import com.vayunmathur.communicate.data.hasPermission
import com.vayunmathur.communicate.domain.unsavedCallNumberOrNull
import com.vayunmathur.communicate.ui.initialsFor
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface CallContactCheck {
    data object Pending : CallContactCheck
    data object NotSaved : CallContactCheck
    data class Saved(val displayName: String) : CallContactCheck
}

/** Peer identity, offline caller details (for unsaved numbers), and call status. */
@Composable
internal fun CallHeader(state: InAppCallState, showMonogram: Boolean) {
    val context = LocalContext.current
    val unsavedNumber = remember(state.peerId, state.peerName) {
        unsavedCallNumberOrNull(state.peerId, state.peerName)
    }
    val canReadContacts = remember(context) {
        context.hasPermission(Manifest.permission.READ_CONTACTS)
    }
    val contactCheck by produceState<CallContactCheck>(
        initialValue = if (unsavedNumber != null && canReadContacts) {
            CallContactCheck.Pending
        } else {
            CallContactCheck.NotSaved
        },
        unsavedNumber,
        canReadContacts,
    ) {
        if (unsavedNumber == null || !canReadContacts) {
            value = CallContactCheck.NotSaved
        } else {
            val savedName = withContext(Dispatchers.IO) {
                CommunicateRepository.findContactName(context, unsavedNumber)
            }
            value = if (savedName != null) {
                CallContactCheck.Saved(savedName)
            } else {
                CallContactCheck.NotSaved
            }
        }
    }
    val displayName = (contactCheck as? CallContactCheck.Saved)?.displayName ?: state.peerName
    val region = remember(context) { deviceCountryIso(context) }
    val callerDetails = remember(unsavedNumber, contactCheck, region) {
        if (unsavedNumber != null && contactCheck is CallContactCheck.NotSaved) {
            formatUnsavedCallerDetails(context, unsavedNumber, region)
        } else {
            null
        }
    }

    if (showMonogram) {
        Box(
            modifier = Modifier
                .size(132.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                initialsFor(displayName),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(Spacing.xl))
    }
    Text(
        displayName,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    if (!callerDetails.isNullOrBlank()) {
        Spacer(Modifier.height(Spacing.xs))
        Text(
            callerDetails,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
    Spacer(Modifier.height(Spacing.sm))
    Text(
        callStatusText(state),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (state.phase == InAppCallPhase.Active && state.connectedAtMs > 0L) {
        Spacer(Modifier.height(Spacing.xs))
        CallDuration(state.connectedAtMs)
    }
}

internal const val PRIMARY_ACTION = 72

internal const val SECONDARY_ACTION = 56
