package com.vayunmathur.openassistant.service.car

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.annotations.RequiresCarApi
import androidx.car.app.validation.HostValidator

/**
 * Car App Library entry point for OpenAssistant's voice-only Android Auto
 * experience.
 *
 * Declared in the manifest with `androidx.car.app.CarAppService` and category
 * `androidx.car.app.category.POI` so both stock Android Auto and MA Auto's
 * universal host discover and launch it. Input and output are strictly voice-only.
 */
class OpenAssistantCarAppService : CarAppService() {
    // Dev/MA Auto posture matching maps, music, weather, and communicate.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = OpenAssistantCarSession()

    @RequiresCarApi(PER_DISPLAY_SESSION_API)
    override fun onCreateSession(sessionInfo: SessionInfo): Session = OpenAssistantCarSession()

    @RequiresCarApi(APP_THEME_API)
    @ExperimentalCarApi
    override fun getCarAppThemeSource(): Int = CarAppService.THEME_SOURCE_APP

    private companion object {
        /** Car-app API level for per-display sessions. */
        const val PER_DISPLAY_SESSION_API = 6

        /** Car-app API level for app-provided themes. */
        const val APP_THEME_API = 9
    }
}
