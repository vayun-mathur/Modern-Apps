package com.vayunmathur.library.map

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * L-MAP-1: a renderer failure must never be a silent flat rectangle.
 * [VectorMap]'s default fallback (no host lambda) draws the in-module
 * explanation, an explicit host fallback replaces it entirely, and the
 * surface overlay draws a fallback only in the Unavailable state.
 * Exercised at the [resolveMapFallback] / [MapFallbackOverlay] seams so
 * no GPU surface is needed.
 */
@RunWith(RobolectricTestRunner::class)
class MapFallbackTest {

    @get:Rule val rule = createComposeRule()

    private val unavailable =
        MapRenderState.Unavailable(MapRenderState.Reason.RendererLibraryMissing)

    @Test fun defaultFallbackComposesExplanationWhenUnavailable() {
        rule.setContent {
            MapFallbackOverlay(unavailable, resolveMapFallback(null, darkBasemap = false))
        }
        rule.onNodeWithText("The map can't be displayed on this device.", substring = true)
            .assertIsDisplayed()
    }

    @Test fun defaultFallbackDarkVariantComposes() {
        rule.setContent {
            MapFallbackOverlay(unavailable, resolveMapFallback(null, darkBasemap = true))
        }
        rule.onNodeWithText("The map can't be displayed on this device.", substring = true)
            .assertIsDisplayed()
    }

    @Test fun explicitFallbackReplacesDefaultEntirely() {
        rule.setContent {
            MapFallbackOverlay(
                unavailable,
                resolveMapFallback(
                    fallback = { BasicText("Host fallback") },
                    darkBasemap = false,
                ),
            )
        }
        rule.onNodeWithText("Host fallback").assertIsDisplayed()
        rule.onNodeWithText("The map can't be displayed on this device.", substring = true)
            .assertDoesNotExist()
    }

    @Test fun noFallbackDrawnWhileInitialisingOrRendering() {
        rule.setContent {
            MapFallbackOverlay(MapRenderState.Initialising, resolveMapFallback(null, false))
            MapFallbackOverlay(MapRenderState.Rendering, resolveMapFallback(null, false))
        }
        rule.onNodeWithText("The map can't be displayed on this device.", substring = true)
            .assertDoesNotExist()
    }

    @Test fun unavailableFallbackComposableDrawsTextDirectly() {
        rule.setContent { MapUnavailableFallback(darkBasemap = false) }
        rule.onNodeWithText("The map can't be displayed on this device.", substring = true)
            .assertIsDisplayed()
    }
}
