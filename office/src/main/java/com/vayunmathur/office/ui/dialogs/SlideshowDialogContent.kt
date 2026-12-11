package com.vayunmathur.office.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.odf.OdfSlide
import com.vayunmathur.office.R
import com.vayunmathur.office.ui.SlideCanvas
import com.vayunmathur.office.ui.slideBounds

/** Stateless full-screen slideshow over [slides], starting at [startIndex]. */
@Composable
fun SlideshowDialogContent(
    slides: List<OdfSlide>,
    startIndex: Int,
    onSlideChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (slides.isEmpty()) {
        onDismiss()
        return
    }
    var index by rememberSaveable(startIndex) { mutableIntStateOf(startIndex.coerceIn(0, slides.size - 1)) }
    // Slides may shrink via a live merge while the slideshow is open.
    index = index.coerceIn(0, slides.size - 1)
    val prevLabel = stringResource(R.string.prev)
    val nextLabel = stringResource(R.string.next)
    Dialog(
        onDismissRequest = { onSlideChange(index); onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val slide = slides[index]
            val (refW, refH) = slideBounds(slide)
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio((refW / refH).coerceIn(0.5f, 3f))
                    .align(Alignment.Center)
                    .background(Color.White),
            ) {
                SlideCanvas(slide, refW, refH)
            }
            // Tap zones
            Row(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics { contentDescription = prevLabel }
                        .clickable(role = Role.Button, onClickLabel = prevLabel) {
                            if (index > 0) {
                                index--
                                onSlideChange(index)
                            }
                        },
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics { contentDescription = nextLabel }
                        .clickable(role = Role.Button, onClickLabel = nextLabel) {
                            if (index < slides.size - 1) {
                                index++
                                onSlideChange(index)
                            } else {
                                onSlideChange(index)
                                onDismiss()
                            }
                        },
                )
            }
            Text(
                "${index + 1} / ${slides.size}",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
            )
            TextButton(
                onClick = { onSlideChange(index); onDismiss() },
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            ) { Text(stringResource(R.string.close_search), color = Color.White) }
        }
    }
}
