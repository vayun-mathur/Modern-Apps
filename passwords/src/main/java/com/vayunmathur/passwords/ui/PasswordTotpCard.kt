package com.vayunmathur.passwords.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.tryOrDefault
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.domain.TOTP

/** TOTP card for the password detail screen: generated code with a countdown ring. */
@Composable
fun PasswordTotpCard(password: Password, now: () -> Long, onCopy: (String) -> Unit) {
    val copyTotpLabel = stringResource(R.string.copy_totp_action)
    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(
                stringResource(R.string.section_totp),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(8.dp))

            val secret = password.totpSecret
            if (secret.isNullOrBlank()) {
                Text(stringResource(R.string.totp_not_configured))
            } else {
                val period = remember(secret) { TOTP.periodSeconds(secret) }
                val periodMs = period * 1000L
                val nowMs = now()
                val timeStep = Math.floorDiv(nowMs, periodMs)
                // Imported/synced secrets may not decode to a key; show placeholder, not a crash.
                val currentCode = remember(secret, timeStep) {
                    tryOrDefault("----") { TOTP.generate(secret, timeStep * period) }
                }
                val secondsRemaining = ((periodMs - Math.floorMod(nowMs, periodMs)) / 1000L).toInt()

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            currentCode,
                            style = MaterialTheme.typography.displayMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.totp_refreshes_in, secondsRemaining),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Box(contentAlignment = Alignment.Center) {
                        IconButton(
                            onClick = { onCopy(currentCode) },
                            modifier = Modifier.semantics {
                                contentDescription = copyTotpLabel
                                onClick(label = copyTotpLabel, action = null)
                            },
                        ) {
                            IconCopy()
                        }
                    }
                }
            }
        }
    }
}
