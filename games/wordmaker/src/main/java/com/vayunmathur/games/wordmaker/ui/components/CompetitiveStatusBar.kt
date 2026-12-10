package com.vayunmathur.games.wordmaker.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.game.formatDuration

@Composable
fun CompetitiveStatusBar(
    score: Int,
    remainingTimeMs: Long,
) {
    val totalSeconds = (remainingTimeMs / 1000L).toInt()
    val timeColor = if (totalSeconds <= URGENT_SECONDS) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.competitive_score, score),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = formatDuration(totalSeconds),
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            color = timeColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Where the countdown turns red, which is about as long as one more word takes. */
private const val URGENT_SECONDS = 10
