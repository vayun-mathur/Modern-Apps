package com.vayunmathur.watch.wear.service

import android.view.SurfaceHolder
import androidx.wear.watchface.ComplicationSlotsManager
import androidx.wear.watchface.WatchFace
import androidx.wear.watchface.WatchFaceService
import androidx.wear.watchface.WatchFaceType
import androidx.wear.watchface.WatchState
import androidx.wear.watchface.style.CurrentUserStyleRepository

/** Base service wiring one [WatchFaceSpec] to a system watch face. */
abstract class WatchWatchFaceService(
    private val spec: WatchFaceSpec,
) : WatchFaceService() {
    override suspend fun createWatchFace(
        surfaceHolder: SurfaceHolder,
        watchState: WatchState,
        complicationSlotsManager: ComplicationSlotsManager,
        currentUserStyleRepository: CurrentUserStyleRepository,
    ): WatchFace {
        val renderer =
            WatchFaceRenderer(
                applicationContext,
                spec,
                surfaceHolder,
                currentUserStyleRepository,
                watchState,
            )
        return WatchFace(if (spec.isDigital) WatchFaceType.DIGITAL else WatchFaceType.ANALOG, renderer)
    }
}

/** Watch-face service for the Analog redraw. */
class AnalogWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ANALOG)

/** Watch-face service for the Pilot redraw. */
class PilotWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PILOT)

/** Watch-face service for the Concentric redraw. */
class ConcentricWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CONCENTRIC)

/** Watch-face service for the Digital Bold redraw. */
class DigitalBoldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.DIGITAL_BOLD)

/** Watch-face service for the Modular redraw. */
class ModularWatchFaceService : WatchWatchFaceService(WatchFaceSpec.MODULAR)

/** Watch-face service for the Analog Arcs redraw. */
class AnalogArcsWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ANALOG_ARCS)

/** Watch-face service for the Analog Bold redraw. */
class AnalogBoldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ANALOG_BOLD)

/** Watch-face service for the Pilot Bold redraw. */
class PilotBoldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PILOT_BOLD)

/** Watch-face service for the Adventure redraw. */
class AdventureWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ADVENTURE)

/** Watch-face service for the Field redraw. */
class FieldWatchFaceService : WatchWatchFaceService(WatchFaceSpec.FIELD)

/** Watch-face service for the Expedition redraw. */
class ExpeditionWatchFaceService : WatchWatchFaceService(WatchFaceSpec.EXPEDITION)

/** Watch-face service for the Pacific redraw. */
class PacificWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PACIFIC)

/** Watch-face service for the Chronograph redraw. */
class ChronographWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CHRONOGRAPH)

/** Watch-face service for the Vista redraw. */
class VistaWatchFaceService : WatchWatchFaceService(WatchFaceSpec.VISTA)

/** Watch-face service for the Large Scale redraw. */
class LargeScaleWatchFaceService : WatchWatchFaceService(WatchFaceSpec.LARGE_SCALE)

/** Watch-face service for the Bold Utility redraw. */
class BoldUtilityWatchFaceService : WatchWatchFaceService(WatchFaceSpec.BOLD_UTILITY)

/** Watch-face service for the Reveal redraw. */
class RevealWatchFaceService : WatchWatchFaceService(WatchFaceSpec.REVEAL)

/** Watch-face service for the Prime redraw. */
class PrimeWatchFaceService : WatchWatchFaceService(WatchFaceSpec.PRIME)

/** Watch-face service for the Corsa redraw. */
class CorsaWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CORSA)

/** Watch-face service for the Rotation redraw. */
class RotationWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ROTATION)

/** Watch-face service for the Create parametric redraw. */
class CreateWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CREATE_FACE)

/** Watch-face service for the Active redraw. */
class ActiveWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ACTIVE)

/** Watch-face service for the Bedtime Mode redraw. */
class BedtimeWatchFaceService : WatchWatchFaceService(WatchFaceSpec.BEDTIME)

/** Watch-face service for the Downtime redraw. */
class DowntimeWatchFaceService : WatchWatchFaceService(WatchFaceSpec.DOWNTIME)

/** Watch-face service for the School redraw. */
class SchoolWatchFaceService : WatchWatchFaceService(WatchFaceSpec.SCHOOL)

/** Watch-face service for the Track redraw. */
class TrackWatchFaceService : WatchWatchFaceService(WatchFaceSpec.TRACK)

/** Watch-face service for the TimeInTime redraw. */
class TimeInTimeWatchFaceService : WatchWatchFaceService(WatchFaceSpec.TIME_IN_TIME)

/** Watch-face service for the Abstract redraw. */
class AbstractWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ABSTRACT)

/** Watch-face service for the Arts & Culture visual redraw. */
class ArtsCultureWatchFaceService : WatchWatchFaceService(WatchFaceSpec.ARTS_CULTURE)

/** Watch-face service for the Colorform redraw. */
class ColorformWatchFaceService : WatchWatchFaceService(WatchFaceSpec.COLORFORM)

/** Watch-face service for the Shapes redraw. */
class ShapesWatchFaceService : WatchWatchFaceService(WatchFaceSpec.SHAPES)

/** Watch-face service for the Ink redraw. */
class InkWatchFaceService : WatchWatchFaceService(WatchFaceSpec.INK)

/** Watch-face service for the Weave redraw. */
class WeaveWatchFaceService : WatchWatchFaceService(WatchFaceSpec.WEAVE)

/** Watch-face service for the Stephen Curry visual redraw. */
class CurryWatchFaceService : WatchWatchFaceService(WatchFaceSpec.CURRY)
