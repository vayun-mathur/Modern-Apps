package com.vayunmathur.auto.platform

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.RemoteException
import androidx.car.app.CarContext
import androidx.car.app.IAppHost
import androidx.car.app.ICarHost
import androidx.car.app.ISurfaceCallback
import androidx.car.app.constraints.IConstraintHost
import androidx.car.app.media.IMediaPlaybackHost
import androidx.car.app.navigation.INavigationHost
import androidx.car.app.serialization.Bundleable
import androidx.car.app.suggestion.ISuggestionHost
import com.vayunmathur.auto.intents.AutoEntryIntents
import com.vayunmathur.library.log.Log
import java.security.InvalidParameterException
import java.util.concurrent.atomic.AtomicReference

/**
 * Host-side AIDL binder implementations owned by [HostSession].
 *
 * Implements the restricted `androidx.car.app` host binder interfaces because
 * there is no public host-side API; RestrictedApi is a false positive here.
 */
@SuppressLint("RestrictedApi")
internal object HostSessionBinders {
    private const val TAG = "MaAuto.HostSession"
    private const val CONTENT_LIMIT_DEFAULT = 6

    fun createCarHost(
        appContext: Context,
        component: ComponentName,
        hostLookup: (String?) -> IBinder,
    ): ICarHost.Stub =
        object : ICarHost.Stub() {
            override fun startCarApp(intent: Intent?) {
                val validated =
                    AutoEntryIntents.sanitizeCarHostLaunch(
                        intent = intent,
                        hostPackageName = appContext.packageName,
                    ) ?: run {
                        if (intent != null) {
                            Log.status(TAG, "rejected unsafe startCarApp intent from $component")
                        }
                        return
                    }
                try {
                    appContext.startActivity(validated)
                } catch (e: android.content.ActivityNotFoundException) {
                    Log.status(TAG, "startCarApp target not found for $component", e)
                } catch (e: SecurityException) {
                    Log.status(TAG, "startCarApp denied for $component", e)
                }
            }

            override fun getHost(hostType: String?): IBinder = hostLookup(hostType)

            override fun finish() = Unit

            override fun getInterfaceVersion(): Int = ICarHost.VERSION
        }

    fun resolveHostBinder(
        hostType: String?,
        binders: Map<String, IBinder>,
    ): IBinder = binders[hostType] ?: throw InvalidParameterException("Invalid host type: $hostType")

    fun createAppHost(
        onInvalidate: () -> Unit,
        onSurfaceCallback: (ISurfaceCallback?) -> Unit,
    ): IAppHost.Stub =
        object : IAppHost.Stub() {
            override fun invalidate() = onInvalidate()

            override fun showToast(
                text: CharSequence?,
                duration: Int,
            ) {
                Log.status(TAG, "car toast: $text")
            }

            override fun setSurfaceCallback(callback: ISurfaceCallback?) = onSurfaceCallback(callback)

            override fun sendLocation(location: android.location.Location?) = Unit

            override fun showAlert(alert: Bundleable?) {
                Log.status(TAG, "car alert shown (not rendered)")
            }

            override fun dismissAlert(alertId: Int) = Unit

            override fun openMicrophone(request: Bundleable?): Bundleable =
                throw RemoteException("openMicrophone not supported")

            override fun getInterfaceVersion(): Int = IAppHost.VERSION
        }

    fun createNavHost(
        component: ComponentName,
        voiceCapabilities: AtomicReference<Boolean>,
        onStarted: () -> Unit,
        onEnded: () -> Unit,
    ): INavigationHost.Stub =
        object : INavigationHost.Stub() {
            override fun navigationStarted() {
                Log.status(TAG, "$component navigation started")
                onStarted()
            }

            override fun navigationEnded() {
                Log.status(TAG, "$component navigation ended")
                onEnded()
            }

            override fun updateTrip(trip: Bundleable?) = Unit

            override fun setVoiceAssistantCapabilities(capabilities: Bundleable?) {
                Log.status(TAG, "$component voice-assistant capabilities received")
                voiceCapabilities.set(capabilities != null)
            }

            override fun getInterfaceVersion(): Int = INavigationHost.VERSION
        }

    fun createConstraintHost(): IConstraintHost.Stub =
        object : IConstraintHost.Stub() {
            override fun getContentLimit(contentLimitType: Int): Int = CONTENT_LIMIT_DEFAULT

            override fun isAppDrivenRefreshEnabled(): Boolean = false

            override fun getInterfaceVersion(): Int = IConstraintHost.VERSION
        }

    fun createMediaHost(
        component: ComponentName,
        mediaToken: AtomicReference<Boolean>,
    ): IMediaPlaybackHost.Stub =
        object : IMediaPlaybackHost.Stub() {
            override fun registerMediaSessionToken(token: Bundleable?) {
                Log.status(TAG, "$component media playback token registered")
                mediaToken.set(token != null)
            }

            override fun getInterfaceVersion(): Int = IMediaPlaybackHost.VERSION
        }

    fun createSuggestionHost(component: ComponentName): ISuggestionHost.Stub =
        object : ISuggestionHost.Stub() {
            override fun updateSuggestions(suggestions: Bundleable?) {
                Log.status(TAG, "$component suggestions updated")
            }

            override fun getInterfaceVersion(): Int = ISuggestionHost.VERSION
        }

    fun hostServiceMap(
        appHost: IAppHost.Stub,
        navHost: INavigationHost.Stub,
        constraintHost: IConstraintHost.Stub,
        mediaHost: IMediaPlaybackHost.Stub,
        suggestionHost: ISuggestionHost.Stub,
    ): Map<String, IBinder> =
        mapOf(
            CarContext.APP_SERVICE to appHost.asBinder(),
            CarContext.NAVIGATION_SERVICE to navHost.asBinder(),
            CarContext.CONSTRAINT_SERVICE to constraintHost.asBinder(),
            CarContext.MEDIA_PLAYBACK_SERVICE to mediaHost.asBinder(),
            CarContext.SUGGESTION_SERVICE to suggestionHost.asBinder(),
        )
}
