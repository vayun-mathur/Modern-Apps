package com.vayunmathur.speech.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.speech.R
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

private const val TTS_UI_TAG = "TtsTestSection"
internal const val DEFAULT_TTS_CODE = "en"
private const val DEFAULT_TTS_SAMPLE = "Hello, this voice runs entirely on this device."

@Composable
internal fun TtsTestSection(
    enabled: Boolean,
    languages: List<TtsVoiceUiState>,
    selectedCode: String,
    onSelect: (String) -> Unit,
    status: String,
    isError: Boolean,
    onStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    // Hold the engine across recompositions and release it when leaving the screen.
    val engine = remember { mutableStateOf<TextToSpeech?>(null) }
    val requestId = remember { AtomicInteger(0) }
    DisposableEffect(Unit) {
        onDispose {
            requestId.incrementAndGet()
            engine.value?.shutdown()
            engine.value = null
        }
    }

    // One sample sentence per language the bundle covers so each script exercises its own codepoints.
    val samples = remember { ttsSamples() }

    TtsTestCard(
        enabled = enabled,
        languages = languages,
        selectedCode = selectedCode,
        onSelect = onSelect,
        status = status,
        isError = isError,
        onSpeak = {
            speakSample(
                context = context,
                engine = engine,
                requestId = requestId,
                languages = languages,
                selectedCode = selectedCode,
                samples = samples,
                onStatus = onStatus,
            )
        },
    )
}

private fun ttsSamples(): Map<String, String> =
    mapOf(
        DEFAULT_TTS_CODE to DEFAULT_TTS_SAMPLE,
        "ar" to "مرحبا، هذا الصوت يعمل بالكامل على هذا الجهاز.",
        "bg" to "Здравейте, този глас работи изцяло на това устройство.",
        "cs" to "Dobrý den, tento hlas běží celý na tomto zařízení.",
        "da" to "Hej, denne stemme kører helt på denne enhed.",
        "de" to "Hallo, diese Stimme läuft vollständig auf diesem Gerät.",
        "el" to "Γεια σας, αυτή η φωνή λειτουργεί εξ ολοκλήρου σε αυτή τη συσκευή.",
        "es" to "Hola, esta voz funciona por completo en este dispositivo.",
        "et" to "Tere, see hääl töötab täielikult selles seadmes.",
        "fi" to "Hei, tämä ääni toimii kokonaan tässä laitteessa.",
        "fr" to "Bonjour, cette voix fonctionne entièrement sur cet appareil.",
        "hi" to "नमस्ते, यह आवाज़ पूरी तरह इस उपकरण पर चलती है।",
        "hr" to "Zdravo, ovaj glas radi u cijelosti na ovom uređaju.",
        "hu" to "Üdvözlöm, ez a hang teljesen ezen a készüléken fut.",
        "id" to "Halo, suara ini berjalan sepenuhnya di perangkat ini.",
        "it" to "Ciao, questa voce funziona interamente su questo dispositivo.",
        "ja" to "こんにちは。この音声はすべてこの端末で動いています。",
        "ko" to "안녕하세요. 이 음성은 전부 이 기기에서 동작합니다.",
        "lt" to "Sveiki, šis balsas veikia visiškai šiame įrenginyje.",
        "lv" to "Sveiki, šī balss darbojas pilnībā šajā ierīcē.",
        "nl" to "Hallo, deze stem werkt volledig op dit apparaat.",
        "pl" to "Cześć, ten głos działa całkowicie na tym urządzeniu.",
        "pt" to "Olá, esta voz funciona inteiramente neste dispositivo.",
        "ro" to "Bună, această voce rulează complet pe acest dispozitiv.",
        "ru" to "Здравствуйте, этот голос работает полностью на этом устройстве.",
        "sk" to "Dobrý deň, tento hlas beží celý na tomto zariadení.",
        "sl" to "Zdravo, ta glas deluje popolnoma na tej napravi.",
        "sv" to "Hej, den här rösten körs helt på den här enheten.",
        "tr" to "Merhaba, bu ses tamamen bu cihazda çalışıyor.",
        "uk" to "Вітаю, цей голос працює повністю на цьому пристрої.",
        "vi" to "Xin chào, giọng nói này chạy hoàn toàn trên thiết bị này.",
    )

@Suppress("TooGenericExceptionCaught")
private fun speakSample(
    context: Context,
    engine: MutableState<TextToSpeech?>,
    requestId: AtomicInteger,
    languages: List<TtsVoiceUiState>,
    selectedCode: String,
    samples: Map<String, String>,
    onStatus: (String, Boolean) -> Unit,
) {
    if (languages.isEmpty()) {
        onStatus(context.getString(R.string.status_voices_unavailable), true)
        return
    }
    val chosen =
        languages.firstOrNull { it.code == selectedCode }
            ?: languages.first()
    val bcp47 = chosen.bcp47
    val sample = samples[chosen.code] ?: DEFAULT_TTS_SAMPLE

    val id = requestId.incrementAndGet()
    onStatus(context.getString(R.string.status_loading), false)
    engine.value?.shutdown()
    engine.value = null

    val mainHandler = Handler(Looper.getMainLooper())
    var ttsRef: TextToSpeech? = null
    val created =
        try {
            TextToSpeech(
                context,
                { st ->
                    runOnMain(mainHandler) {
                        val instance = ttsRef
                        if (requestId.get() != id) {
                            instance?.shutdown()
                            return@runOnMain
                        }
                        if (st == TextToSpeech.SUCCESS && instance != null) {
                            instance.language = Locale.forLanguageTag(bcp47)
                            val speakResult =
                                instance.speak(
                                    sample,
                                    TextToSpeech.QUEUE_FLUSH,
                                    null,
                                    "sample",
                                )
                            if (speakResult == TextToSpeech.ERROR) {
                                onStatus(context.getString(R.string.status_tts_speak_failed), true)
                            } else {
                                onStatus("", false)
                            }
                        } else {
                            instance?.shutdown()
                            if (engine.value === instance) engine.value = null
                            onStatus(context.getString(R.string.status_engine_failed), true)
                        }
                    }
                },
                context.packageName,
            )
        } catch (e: Exception) {
            Log.error(TTS_UI_TAG, "TextToSpeech init failed", e)
            onStatus(context.getString(R.string.status_engine_failed), true)
            return
        }
    ttsRef = created
    engine.value = created
}

private fun runOnMain(
    mainHandler: Handler,
    block: () -> Unit,
) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        block()
    } else {
        mainHandler.post(block)
    }
}

@Composable
private fun TtsTestCard(
    enabled: Boolean,
    languages: List<TtsVoiceUiState>,
    selectedCode: String,
    onSelect: (String) -> Unit,
    status: String,
    isError: Boolean,
    onSpeak: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.try_the_voice),
                modifier = Modifier.semantics { heading() },
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (languages.isNotEmpty()) {
                VoiceLanguageDropdown(
                    enabled = enabled,
                    languages = languages,
                    selectedCode = selectedCode,
                    onSelect = onSelect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Button(
                enabled = enabled,
                onClick = onSpeak,
            ) {
                Text(
                    stringResource(R.string.speak_sample),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (status.isNotBlank()) {
                Text(
                    status,
                    modifier =
                        Modifier.semantics {
                            liveRegion = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite
                        },
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The voice-language picker, built from [OutlinedButton] + [DropdownMenu] rather than the
 * library's `ExposedDropdownMenu` wrapper.
 */
@Composable
private fun VoiceLanguageDropdown(
    enabled: Boolean,
    languages: List<TtsVoiceUiState>,
    selectedCode: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = languages.firstOrNull { it.code == selectedCode }
    val selectorState =
        stringResource(
            if (expanded) R.string.tts_language_selector_expanded else R.string.tts_language_selector,
        )
    Box(modifier) {
        OutlinedButton(
            enabled = enabled,
            onClick = { expanded = true },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics {
                        role = Role.DropdownList
                        stateDescription = selectorState
                    },
        ) {
            Text(
                selected?.displayLabel() ?: selectedCode,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconArrowDropDown(modifier = Modifier.clearAndSetSemantics {})
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            languages.forEach { voice ->
                SelectableDropdownMenuItem(
                    selected = voice.code == selectedCode,
                    onClick = {
                        onSelect(voice.code)
                        expanded = false
                    },
                    text = {
                        Text(
                            voice.menuLabel(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    selectedLeadingIcon = { IconCheck(modifier = Modifier.clearAndSetSemantics {}) },
                )
            }
        }
    }
}

private fun TtsVoiceUiState.displayLabel(): String =
    if (nativeName == englishName) nativeName else "$nativeName ($englishName)"

private fun TtsVoiceUiState.menuLabel(): String =
    if (nativeName == englishName) "$nativeName ($code)" else "$nativeName · $englishName ($code)"
