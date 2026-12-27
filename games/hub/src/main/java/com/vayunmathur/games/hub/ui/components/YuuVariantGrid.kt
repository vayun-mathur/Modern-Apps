package com.vayunmathur.games.hub.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Responsive grid of instant 2D [YuuPortrait] variant thumbnails for Yuu Studio.
 * When [includeNone] is true, slot 0 renders a "None" option and indices `1..count`
 * represent active styles.
 */
@Composable
fun YuuVariantGrid(
    sectionLabel: String,
    count: Int,
    selectedIndex: Int,
    columns: Int,
    configFor: (Int) -> YuuFaceConfig,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    includeNone: Boolean = false,
) {
    val total = if (includeNone) count + 1 else count
    val rows = (total + columns - 1) / columns
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(rows) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (col in 0 until columns) {
                    val i = row * columns + col
                    if (i < total) {
                        val isSelected = i == selectedIndex
                        val spokenLabel =
                            if (includeNone && i == 0) {
                                "$sectionLabel ${stringResource(R.string.none)}"
                            } else {
                                val displayIdx = if (includeNone) i else i + 1
                                stringResource(R.string.yuu_variant_option, sectionLabel, displayIdx)
                            }
                        Box(Modifier.weight(1f)) {
                            Card(
                                onClick = { onSelect(i) },
                                border =
                                    if (isSelected) {
                                        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                                    } else {
                                        null
                                    },
                                modifier =
                                    Modifier
                                        .aspectRatio(1f)
                                        .semantics {
                                            selected = isSelected
                                            contentDescription = spokenLabel
                                        },
                            ) {
                                if (includeNone && i == 0) {
                                    Box(
                                        modifier = Modifier.fillMaxSize().padding(4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.none),
                                            style = MaterialTheme.typography.labelMedium,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    YuuPortrait(
                                        config = configFor(i),
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
