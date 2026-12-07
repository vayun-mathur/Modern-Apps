package com.vayunmathur.home.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.tv.MaTvTheme
import com.vayunmathur.library.tv.TvAccent

/** TV hub theme: the shared always-dark TV theme on the blue accent. */
@Composable
fun HomeTvTheme(content: @Composable () -> Unit) {
    MaTvTheme(accent = TvAccent.Blue, content = content)
}
