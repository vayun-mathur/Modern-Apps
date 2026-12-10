package com.vayunmathur.networklocation.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Store-listing images for `:networklocation`, rendered from Compose previews instead
 * of an instrumented test on a device (the privileged provider needs a platform-signed
 * install and cannot run here).
 *
 * `./gradlew :networklocation:metadata` renders these and copies the PNGs into
 * `metadata_data/photos/networklocation/`, where `release.sh` picks them up.
 *
 * Each preview must carry @PreviewTest as well as @Preview and be a member of a class
 * (not a top-level function) or the screenshot engine silently skips it. Both captures
 * render the deterministic first state of their route on a clean install — no offline
 * databases on disk and no location permission granted — so the output is reproducible
 * from a clean checkout with no literals beyond the screens' own fixed copy.
 */
class MetadataPreviews {

    @PreviewTest
    @Preview(name = "1-setup", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Setup() {
        DynamicTheme(darkTheme = true) {
            SetupScreen(onReady = {})
        }
    }

    @PreviewTest
    @Preview(name = "2-status", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Status() {
        DynamicTheme(darkTheme = true) {
            StatusScreen()
        }
    }

    @PreviewTest
    @Preview(name = "3-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3Loading() {
        DynamicTheme(darkTheme = true) {
            NetworkLocationLoadingScreen()
        }
    }
}
