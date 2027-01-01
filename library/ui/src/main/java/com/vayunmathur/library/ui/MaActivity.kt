package com.vayunmathur.library.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import com.vayunmathur.library.rageshake.RageShakeCategory
import com.vayunmathur.library.rageshake.RageShakeHost
import com.vayunmathur.library.rageshake.RageShakeTrigger
import com.vayunmathur.library.util.AppMessages

/**
 * Shared activity shell for every Modern App.
 *
 * Every app used to repeat the same `onCreate`: `enableEdgeToEdge()` plus
 * `setContent { DynamicTheme { ... } }`. That shell lives here now, so an
 * app's `MainActivity` keeps only what is truly per-app: ViewModel wiring,
 * intent handling, permission gates and its navigation call.
 *
 * Apps override [Content] with what used to sit inside the theme wrapper,
 * and optionally [onCreateBeforeContent] with what used to run between
 * `super.onCreate` and `setContent` (network init, worker scheduling,
 * notification channels, intent capture). `onNewIntent` / `onStart` /
 * `onStop` / `onDestroy` overrides stay in the app untouched.
 *
 * Cold start shows the shared custom splash (the app's launcher icon on the
 * theme background, from `Theme.General` in `:library`) via
 * [installCustomSplash]: it is never held and has no exit animation, so the
 * first frame replaces it the moment that frame is ready.
 *
 * Apps with their own theme (a game theme, office's dark chrome, the TV
 * receiver theme) override [AppTheme]; the one TV activity without
 * edge-to-edge sets [edgeToEdge] to false.
 *
 * Every activity also gets shake-to-report for free: [RageShakeHost] wraps
 * [Content] and raises the rageshake dialog on a recognised shake.
 */
abstract class MaActivity : ComponentActivity() {
    /** False for the one TV activity that never drew edge-to-edge. */
    protected open val edgeToEdge: Boolean = true

    /**
     * When true, asks Android (API 31+) to hide non-system overlay windows
     * (`TYPE_APPLICATION_OVERLAY`) while this activity is visible, mitigating
     * tapjacking on sensitive UI. Apps opting in must declare
     * `android.permission.HIDE_OVERLAY_WINDOWS` in their manifest.
     */
    protected open val hideOverlayWindows: Boolean = false

    /**
     * When true, disables OS Recents overview screenshots on Android 13+
     * (`setRecentsScreenshotEnabled(false)`) so sensitive screens never leak
     * into the task switcher while still permitting normal user screenshots.
     */
    protected open val hideRecentsScreenshot: Boolean = false

    private val firstFrameGate = FirstFrameGate()

    override fun onCreate(savedInstanceState: Bundle?) {
        installCustomSplash()
        StartupTiming.mark(StartupMarks.ACTIVITY_CREATE)
        super.onCreate(savedInstanceState)
        applyWindowHardening(
            hideOverlayWindows = hideOverlayWindows,
            hideRecentsScreenshot = hideRecentsScreenshot,
        )
        if (edgeToEdge) applyEdgeToEdge()
        onCreateBeforeContent()
        StartupTiming.mark(StartupMarks.BEFORE_CONTENT)
        showContent()
    }

    /**
     * Queues [block] to run right after the first frame is drawn, so
     * non-essential startup work (companion sync, warm-ups) never delays
     * the frame the user first sees. Use instead of doing that work
     * synchronously in [onCreateBeforeContent].
     */
    protected fun deferAfterFirstFrame(block: () -> Unit) {
        firstFrameGate.defer(window.decorView, block)
    }

    /**
     * Signals time-to-fully-drawn for non-Compose readiness (e.g. a view
     * callback). Compose screens should prefer `FullyDrawnWhen(ready)`.
     * Call only once primary content is interactive; never at first frame.
     */
    protected fun signalFullyDrawn() {
        StartupTiming.onFullyDrawn(this)
    }

    /**
     * Applies edge-to-edge. Override for a custom style — the camera forces a
     * black navigation bar because its UI is always dark.
     */
    protected open fun applyEdgeToEdge() {
        enableEdgeToEdge()
    }

    /**
     * Runs after edge-to-edge setup and before composition. Default is a
     * no-op; override for per-app startup work that must precede composition.
     */
    protected open fun onCreateBeforeContent() {
    }

    /** The theme wrapper. Override for apps with their own theme. */
    @Composable
    protected open fun AppTheme(content: @Composable () -> Unit) {
        DynamicTheme(content = content)
    }

    @Composable
    protected abstract fun Content()

    /** Trigger the in-app rageshake report dialog from an activity without importing `:library:rageshake`. */
    protected fun requestRageshake() {
        RageShakeTrigger.request()
    }

    private fun showContent() {
        setContent {
            AppTheme {
                RageShakeHost(
                    onPostCrashDetected = { prompt, action ->
                        AppMessages.show(
                            text = prompt,
                            actionLabel = action,
                            duration = AppMessages.Duration.Long,
                            onAction = { RageShakeTrigger.request(RageShakeCategory.CRASH) },
                        )
                    },
                ) {
                    Content()
                }
            }
        }
        StartupTiming.mark(StartupMarks.CONTENT_SET)
        firstFrameGate.attach(this, window.decorView)
    }
}

/**
 * Same shell as [MaActivity] on `FragmentActivity`, for the two apps whose
 * biometric unlock needs a fragment host (passwords, photos).
 *
 * passwords additionally defers composition until its biometric gate
 * succeeds, so automatic composition is opt-out: set [autoSetContent] to
 * false and call [showContent] from the unlock callback.
 */
abstract class MaFragmentActivity : FragmentActivity() {
    protected open val edgeToEdge: Boolean = true

    /** False when the app calls [showContent] itself once it is ready. */
    protected open val autoSetContent: Boolean = true

    /** See [MaActivity.hideOverlayWindows]. */
    protected open val hideOverlayWindows: Boolean = false

    /** See [MaActivity.hideRecentsScreenshot]. */
    protected open val hideRecentsScreenshot: Boolean = false

    private val firstFrameGate = FirstFrameGate()

    override fun onCreate(savedInstanceState: Bundle?) {
        installCustomSplash()
        StartupTiming.mark(StartupMarks.ACTIVITY_CREATE)
        super.onCreate(savedInstanceState)
        applyWindowHardening(
            hideOverlayWindows = hideOverlayWindows,
            hideRecentsScreenshot = hideRecentsScreenshot,
        )
        if (edgeToEdge) applyEdgeToEdge()
        onCreateBeforeContent()
        StartupTiming.mark(StartupMarks.BEFORE_CONTENT)
        if (autoSetContent) showContent()
    }

    /** See [MaActivity.deferAfterFirstFrame]. */
    protected fun deferAfterFirstFrame(block: () -> Unit) {
        firstFrameGate.defer(window.decorView, block)
    }

    /** See [MaActivity.signalFullyDrawn]. */
    protected fun signalFullyDrawn() {
        StartupTiming.onFullyDrawn(this)
    }

    /** Applies edge-to-edge; override for a custom style. See [MaActivity.applyEdgeToEdge]. */
    protected open fun applyEdgeToEdge() {
        enableEdgeToEdge()
    }

    protected open fun onCreateBeforeContent() {
    }

    @Composable
    protected open fun AppTheme(content: @Composable () -> Unit) {
        DynamicTheme(content = content)
    }

    @Composable
    protected abstract fun Content()

    /** Trigger the in-app rageshake report dialog from an activity without importing `:library:rageshake`. */
    protected fun requestRageshake() {
        RageShakeTrigger.request()
    }

    protected fun showContent() {
        setContent {
            AppTheme {
                RageShakeHost(
                    onPostCrashDetected = { prompt, action ->
                        AppMessages.show(
                            text = prompt,
                            actionLabel = action,
                            duration = AppMessages.Duration.Long,
                            onAction = { RageShakeTrigger.request(RageShakeCategory.CRASH) },
                        )
                    },
                ) {
                    Content()
                }
            }
        }
        StartupTiming.mark(StartupMarks.CONTENT_SET)
        firstFrameGate.attach(this, window.decorView)
    }
}

/**
 * Installs the Android 12+ splash for a shared-shell activity. Must run
 * before `super.onCreate`. The splash is never kept on screen (the first
 * frame dismisses it as soon as it is ready — no artificial hold), and the
 * exit listener removes the splash view immediately instead of playing the
 * system exit animation: the splash background is the window background, so
 * an instant removal is invisible, while any fade would only linger.
 */
private fun ComponentActivity.installCustomSplash() {
    val splash = installSplashScreen()
    splash.setKeepOnScreenCondition { false }
    splash.setOnExitAnimationListener { provider -> provider.remove() }
}
