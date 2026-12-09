package com.vayunmathur.watch.wear.service

import android.view.SurfaceHolder
import androidx.wear.watchface.ComplicationSlotsManager
import androidx.wear.watchface.WatchFace
import androidx.wear.watchface.WatchFaceService
import androidx.wear.watchface.WatchFaceType
import androidx.wear.watchface.WatchState
import androidx.wear.watchface.style.CurrentUserStyleRepository

/** Base service wiring one [WatchFaceSpec] to a system watch face. */
abstract class WatchWatchFaceService(private val spec: WatchFaceSpec) : WatchFaceService() {
    override suspend fun createWatchFace(
        surfaceHolder: SurfaceHolder,
        watchState: WatchState,
        complicationSlotsManager: ComplicationSlotsManager,
        currentUserStyleRepository: CurrentUserStyleRepository,
    ): WatchFace {
        val renderer = WatchFaceRenderer(
            applicationContext, spec, surfaceHolder, currentUserStyleRepository, watchState,
        )
        return WatchFace(if (spec.isDigital) WatchFaceType.DIGITAL else WatchFaceType.ANALOG, renderer)
    }
}

class AnalogWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ANALOG)
class PilotWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PILOT)
class ConcentricWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CONCENTRIC)
class DigitalBoldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.DIGITAL_BOLD)
class ModularWatchFaceService : WatchWatchFaceService(WatchFaceSpec.MODULAR)
class AnalogArcsWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ANALOG_ARCS)
class AnalogBoldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ANALOG_BOLD)
class PilotBoldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PILOT_BOLD)
class AdventureWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ADVENTURE)
class FieldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.FIELD)
class ExpeditionWatchFaceService : WatchWatchFaceService(WatchFaceSpec.EXPEDITION)
class PacificWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PACIFIC)
class ChronographWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CHRONOGRAPH)
class VistaWatchFaceService : WatchWatchFaceService(WatchFaceSpec.VISTA)
class LargeScaleWatchFaceService : WatchWatchFaceService(WatchFaceSpec.LARGE_SCALE)
class BoldUtilityWatchFaceService : WatchWatchFaceService(WatchFaceSpec.BOLD_UTILITY)
class RevealWatchFaceService : WatchWatchFaceService(WatchFaceSpec.REVEAL)
class PrimeWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PRIME)
class CorsaWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CORSA)
class RotationWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ROTATION)
class CreateWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CREATE_FACE)
class ActiveWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ACTIVE)
class BedtimeWatchFaceService : WatchWatchFaceService(WatchFaceSpec.BEDTIME)
class DowntimeWatchFaceService : WatchWatchFaceService(WatchFaceSpec.DOWNTIME)
class SchoolWatchFaceService : WatchWatchFaceService(WatchFaceSpec.SCHOOL)
class TrackWatchFaceService : WatchWatchFaceService(WatchFaceSpec.TRACK)
class TimeInTimeWatchFaceService : WatchWatchFaceService(WatchFaceSpec.TIME_IN_TIME)
class AbstractWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ABSTRACT)
class ArtsCultureWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ARTS_CULTURE)
class ColorformWatchFaceService : WatchWatchFaceService(WatchFaceSpec.COLORFORM)
class ShapesWatchFaceService : WatchWatchFaceService(WatchFaceSpec.SHAPES)
class InkWatchFaceService : WatchWatchFaceService(WatchFaceSpec.INK)
class WeaveWatchFaceService : WatchWatchFaceService(WatchFaceSpec.WEAVE)
class CurryWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CURRY)
