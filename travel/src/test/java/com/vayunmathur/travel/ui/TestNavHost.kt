package com.vayunmathur.travel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry

/**
 * Hosts [content] the way `MainNavigation` does for the nav result registry:
 * date/passenger fields read picker results from it, so bare page/form tests
 * must provide one or the fields crash on the missing registry.
 */
fun ComposeContentTestRule.setTravelContent(content: @Composable () -> Unit) {
    setContent {
        CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
            content()
        }
    }
}
