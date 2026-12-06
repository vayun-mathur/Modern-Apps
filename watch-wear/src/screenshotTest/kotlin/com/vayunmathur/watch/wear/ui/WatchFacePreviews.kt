package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.watch.wear.R

private const val ROUND_FACE = "spec:width=227dp,height=227dp,dpi=320"

/** One screenshot per watch face: the face's picker preview, round-cropped. */
class WatchFacePreviews {

    @Composable
    private fun FaceShot(drawable: Int) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.Black)) {
            Image(painterResource(drawable), contentDescription = null, modifier = Modifier.fillMaxSize())
        }
    }

    @PreviewTest
    @Preview(name = "01-analog", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview01Analog() = FaceShot(R.drawable.face_analog_preview)

    @PreviewTest
    @Preview(name = "02-pilot", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview02Pilot() = FaceShot(R.drawable.face_pilot_preview)

    @PreviewTest
    @Preview(name = "03-concentric", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview03Concentric() = FaceShot(R.drawable.face_concentric_preview)

    @PreviewTest
    @Preview(name = "04-digital_bold", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview04DigitalBold() = FaceShot(R.drawable.face_digital_bold_preview)

    @PreviewTest
    @Preview(name = "05-modular", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview05Modular() = FaceShot(R.drawable.face_modular_preview)

    @PreviewTest
    @Preview(name = "06-analog_arcs", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview06AnalogArcs() = FaceShot(R.drawable.face_analog_arcs_preview)

    @PreviewTest
    @Preview(name = "07-analog_bold", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview07AnalogBold() = FaceShot(R.drawable.face_analog_bold_preview)

    @PreviewTest
    @Preview(name = "08-pilot_bold", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview08PilotBold() = FaceShot(R.drawable.face_pilot_bold_preview)

    @PreviewTest
    @Preview(name = "09-adventure", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview09Adventure() = FaceShot(R.drawable.face_adventure_preview)

    @PreviewTest
    @Preview(name = "10-field", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview10Field() = FaceShot(R.drawable.face_field_preview)

    @PreviewTest
    @Preview(name = "11-expedition", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview11Expedition() = FaceShot(R.drawable.face_expedition_preview)

    @PreviewTest
    @Preview(name = "12-pacific", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview12Pacific() = FaceShot(R.drawable.face_pacific_preview)

    @PreviewTest
    @Preview(name = "13-chronograph", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview13Chronograph() = FaceShot(R.drawable.face_chronograph_preview)

    @PreviewTest
    @Preview(name = "14-vista", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview14Vista() = FaceShot(R.drawable.face_vista_preview)

    @PreviewTest
    @Preview(name = "15-large_scale", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview15LargeScale() = FaceShot(R.drawable.face_large_scale_preview)

    @PreviewTest
    @Preview(name = "16-bold_utility", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview16BoldUtility() = FaceShot(R.drawable.face_bold_utility_preview)

    @PreviewTest
    @Preview(name = "17-reveal", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview17Reveal() = FaceShot(R.drawable.face_reveal_preview)

    @PreviewTest
    @Preview(name = "18-prime", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview18Prime() = FaceShot(R.drawable.face_prime_preview)

    @PreviewTest
    @Preview(name = "19-corsa", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview19Corsa() = FaceShot(R.drawable.face_corsa_preview)

    @PreviewTest
    @Preview(name = "20-rotation", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview20Rotation() = FaceShot(R.drawable.face_rotation_preview)

    @PreviewTest
    @Preview(name = "21-create", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview21Create() = FaceShot(R.drawable.face_create_preview)

    @PreviewTest
    @Preview(name = "22-active", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview22Active() = FaceShot(R.drawable.face_active_preview)

    @PreviewTest
    @Preview(name = "23-bedtime", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview23Bedtime() = FaceShot(R.drawable.face_bedtime_preview)

    @PreviewTest
    @Preview(name = "24-downtime", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview24Downtime() = FaceShot(R.drawable.face_downtime_preview)

    @PreviewTest
    @Preview(name = "25-school", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview25School() = FaceShot(R.drawable.face_school_preview)

    @PreviewTest
    @Preview(name = "26-track", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview26Track() = FaceShot(R.drawable.face_track_preview)

    @PreviewTest
    @Preview(name = "27-time_in_time", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview27TimeInTime() = FaceShot(R.drawable.face_time_in_time_preview)

    @PreviewTest
    @Preview(name = "28-abstract", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview28Abstract() = FaceShot(R.drawable.face_abstract_preview)

    @PreviewTest
    @Preview(name = "29-arts_culture", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview29ArtsCulture() = FaceShot(R.drawable.face_arts_culture_preview)

    @PreviewTest
    @Preview(name = "30-colorform", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview30Colorform() = FaceShot(R.drawable.face_colorform_preview)

    @PreviewTest
    @Preview(name = "31-shapes", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview31Shapes() = FaceShot(R.drawable.face_shapes_preview)

    @PreviewTest
    @Preview(name = "32-ink", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview32Ink() = FaceShot(R.drawable.face_ink_preview)

    @PreviewTest
    @Preview(name = "33-weave", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview33Weave() = FaceShot(R.drawable.face_weave_preview)

    @PreviewTest
    @Preview(name = "34-curry", device = ROUND_FACE, group = "wear")
    @Composable
    fun Preview34Curry() = FaceShot(R.drawable.face_curry_preview)
}
