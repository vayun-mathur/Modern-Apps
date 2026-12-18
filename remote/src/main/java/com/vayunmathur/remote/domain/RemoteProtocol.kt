package com.vayunmathur.remote.domain

/**
 * Android TV Remote Protocol v2 control wire contract (port 6466).
 *
 * Pure JVM implementation of `remotemessage.proto`: configuration handshake,
 * keepalive ping/pong, key injection, IME text batch edits, power/volume/app
 * status events, and app-link launching.
 */
object RemoteProtocol {
    const val SERVICE_TYPE = "_androidtvremote2._tcp."
    const val DEFAULT_REMOTE_PORT = 6466

    /** Supported feature mask (KEY | IME | POWER | VOLUME | APP_LINK). */
    const val SUPPORTED_FEATURES = 622

    private const val FIELD_CONFIGURE = 1
    private const val FIELD_SET_ACTIVE = 2
    private const val FIELD_ERROR = 3
    private const val FIELD_PING_REQUEST = 8
    private const val FIELD_PING_RESPONSE = 9
    private const val FIELD_KEY_INJECT = 10
    private const val FIELD_IME_KEY_INJECT = 20
    private const val FIELD_IME_BATCH_EDIT = 21
    private const val FIELD_IME_SHOW_REQUEST = 22
    private const val FIELD_START = 40
    private const val FIELD_SET_VOLUME_LEVEL = 50
    private const val FIELD_APP_LINK_LAUNCH = 90

    enum class KeyDirection(
        val wireValue: Int,
    ) {
        START_LONG(1),
        END_LONG(2),
        SHORT(3),
    }

    data class DeviceInfo(
        val model: String,
        val vendor: String,
        val unknown1: Int = 1,
        val unknown2: String = "1",
        val packageName: String = PairingProtocol.SERVICE_NAME,
        val appVersion: String = "1.0.0",
    )

    data class TextFieldStatus(
        val counterField: Int = 0,
        val value: String = "",
        val start: Int = 0,
        val end: Int = 0,
        val label: String = "",
    )

    data class EditInfo(
        val insert: Int = 1,
        val start: Int = 0,
        val end: Int = 0,
        val value: String = "",
    )

    sealed interface Message {
        data class Configure(
            val code1: Int,
            val deviceInfo: DeviceInfo,
        ) : Message

        data class SetActive(
            val active: Int,
        ) : Message

        data class Error(
            val value: Boolean,
        ) : Message

        data class PingRequest(
            val val1: Int,
            val val2: Int = 0,
        ) : Message

        data class PingResponse(
            val val1: Int,
        ) : Message

        data class KeyInject(
            val keyCode: Int,
            val direction: KeyDirection = KeyDirection.SHORT,
        ) : Message

        data class ImeKeyInject(
            val imeCounter: Int,
            val appPackage: String,
            val textFieldStatus: TextFieldStatus,
        ) : Message

        data class ImeBatchEdit(
            val imeCounter: Int,
            val fieldCounter: Int,
            val edits: List<EditInfo>,
        ) : Message

        data class ImeShowRequest(
            val textFieldStatus: TextFieldStatus,
        ) : Message

        data class Start(
            val started: Boolean,
        ) : Message

        data class SetVolumeLevel(
            val playerModel: String,
            val volumeMax: Int,
            val volumeLevel: Int,
            val volumeMuted: Boolean,
        ) : Message

        data class AppLinkLaunchRequest(
            val appLink: String,
        ) : Message

        data object Unknown : Message
    }

    fun encode(message: Message): ByteArray =
        ProtoWire
            .Writer()
            .apply {
                if (!writeControlMessage(message)) {
                    writeStateMessage(message)
                }
            }.toByteArray()

    private fun ProtoWire.Writer.writeControlMessage(message: Message): Boolean =
        when (message) {
            is Message.Configure -> {
                writeMessageField(FIELD_CONFIGURE, writeEmpty = true) {
                    writeInt32Field(1, message.code1)
                    writeMessageField(2, writeEmpty = true) {
                        writeStringField(1, message.deviceInfo.model)
                        writeStringField(2, message.deviceInfo.vendor)
                        writeInt32Field(3, message.deviceInfo.unknown1)
                        writeStringField(4, message.deviceInfo.unknown2)
                        writeStringField(5, message.deviceInfo.packageName)
                        writeStringField(6, message.deviceInfo.appVersion)
                    }
                }
                true
            }
            is Message.SetActive -> {
                writeMessageField(FIELD_SET_ACTIVE, writeEmpty = true) { writeInt32Field(1, message.active) }
                true
            }
            is Message.Error -> {
                writeMessageField(FIELD_ERROR, writeEmpty = true) { writeBoolField(1, message.value) }
                true
            }
            is Message.PingRequest -> {
                writeMessageField(FIELD_PING_REQUEST, writeEmpty = true) {
                    writeInt32Field(1, message.val1)
                    writeInt32Field(2, message.val2)
                }
                true
            }
            is Message.PingResponse -> {
                writeMessageField(FIELD_PING_RESPONSE, writeEmpty = true) { writeInt32Field(1, message.val1) }
                true
            }
            is Message.KeyInject -> {
                writeMessageField(FIELD_KEY_INJECT, writeEmpty = true) {
                    writeInt32Field(1, message.keyCode)
                    writeInt32Field(2, message.direction.wireValue)
                }
                true
            }
            else -> false
        }

    private fun ProtoWire.Writer.writeStateMessage(message: Message) {
        when (message) {
            is Message.ImeBatchEdit ->
                writeMessageField(FIELD_IME_BATCH_EDIT, writeEmpty = true) {
                    writeInt32Field(1, message.imeCounter)
                    writeInt32Field(2, message.fieldCounter)
                    message.edits.forEach { edit ->
                        writeMessageField(3, writeEmpty = true) {
                            writeInt32Field(1, edit.insert)
                            writeMessageField(2, writeEmpty = true) {
                                writeInt32Field(1, edit.start)
                                writeInt32Field(2, edit.end)
                                writeStringField(3, edit.value)
                            }
                        }
                    }
                }
            is Message.Start ->
                writeMessageField(FIELD_START, writeEmpty = true) { writeBoolField(1, message.started) }
            is Message.SetVolumeLevel ->
                writeMessageField(FIELD_SET_VOLUME_LEVEL, writeEmpty = true) {
                    writeStringField(3, message.playerModel)
                    writeInt32Field(6, message.volumeMax)
                    writeInt32Field(7, message.volumeLevel)
                    writeBoolField(8, message.volumeMuted)
                }
            is Message.AppLinkLaunchRequest ->
                writeMessageField(FIELD_APP_LINK_LAUNCH, writeEmpty = true) { writeStringField(1, message.appLink) }
            is Message.ImeKeyInject ->
                writeMessageField(FIELD_IME_KEY_INJECT, writeEmpty = true) {
                    writeMessageField(1, writeEmpty = true) {
                        writeInt32Field(1, message.imeCounter)
                        writeStringField(12, message.appPackage)
                    }
                    writeTextFieldStatus(2, message.textFieldStatus)
                }
            is Message.ImeShowRequest ->
                writeMessageField(FIELD_IME_SHOW_REQUEST, writeEmpty = true) {
                    writeTextFieldStatus(2, message.textFieldStatus)
                }
            else -> Unit
        }
    }

    fun decode(bytes: ByteArray): Message {
        val reader = ProtoWire.Reader(bytes)
        var decoded: Message = Message.Unknown
        while (reader.hasRemaining() && decoded == Message.Unknown) {
            val (field, wire) = reader.readTag() ?: break
            decoded = decodeControlField(field, reader)
                ?: decodeStateField(field, reader)
                ?: run {
                    reader.skipField(wire)
                    Message.Unknown
                }
        }
        return decoded
    }

    private fun decodeControlField(
        field: Int,
        reader: ProtoWire.Reader,
    ): Message? =
        when (field) {
            FIELD_CONFIGURE -> decodeConfigure(reader.readBytes())
            FIELD_SET_ACTIVE -> decodeSetActive(reader.readBytes())
            FIELD_ERROR -> decodeError(reader.readBytes())
            FIELD_PING_REQUEST -> decodePingRequest(reader.readBytes())
            FIELD_PING_RESPONSE -> decodePingResponse(reader.readBytes())
            FIELD_KEY_INJECT -> decodeKeyInject(reader.readBytes())
            else -> null
        }

    private fun decodeStateField(
        field: Int,
        reader: ProtoWire.Reader,
    ): Message? =
        when (field) {
            FIELD_IME_KEY_INJECT -> decodeImeKeyInject(reader.readBytes())
            FIELD_IME_BATCH_EDIT -> decodeImeBatchEdit(reader.readBytes())
            FIELD_IME_SHOW_REQUEST -> decodeImeShowRequest(reader.readBytes())
            FIELD_START -> decodeStart(reader.readBytes())
            FIELD_SET_VOLUME_LEVEL -> decodeSetVolumeLevel(reader.readBytes())
            FIELD_APP_LINK_LAUNCH -> decodeAppLinkLaunch(reader.readBytes())
            else -> null
        }

    private fun ProtoWire.Writer.writeTextFieldStatus(
        fieldNumber: Int,
        status: TextFieldStatus,
    ) {
        writeMessageField(fieldNumber, writeEmpty = true) {
            writeInt32Field(1, status.counterField)
            writeStringField(2, status.value)
            writeInt32Field(3, status.start)
            writeInt32Field(4, status.end)
            writeStringField(6, status.label)
        }
    }

    private fun decodeConfigure(bytes: ByteArray): Message.Configure {
        val reader = ProtoWire.Reader(bytes)
        var code1 = 0
        var info = DeviceInfo(model = "", vendor = "")
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> code1 = reader.readVarint().toInt()
                2 -> info = decodeDeviceInfo(reader.readBytes())
                else -> reader.skipField(wire)
            }
        }
        return Message.Configure(code1 = code1, deviceInfo = info)
    }

    private fun decodeDeviceInfo(bytes: ByteArray): DeviceInfo {
        val reader = ProtoWire.Reader(bytes)
        var model = ""
        var vendor = ""
        var u1 = 0
        var u2 = ""
        var pkg = ""
        var ver = ""
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> model = reader.readString()
                2 -> vendor = reader.readString()
                3 -> u1 = reader.readVarint().toInt()
                4 -> u2 = reader.readString()
                5 -> pkg = reader.readString()
                6 -> ver = reader.readString()
                else -> reader.skipField(wire)
            }
        }
        return DeviceInfo(model, vendor, u1, u2, pkg, ver)
    }

    private fun decodeSetActive(bytes: ByteArray): Message.SetActive {
        val reader = ProtoWire.Reader(bytes)
        var active = 0
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> active = reader.readVarint().toInt()
                else -> reader.skipField(wire)
            }
        }
        return Message.SetActive(active)
    }

    private fun decodeError(bytes: ByteArray): Message.Error {
        val reader = ProtoWire.Reader(bytes)
        var value = false
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> value = reader.readVarint() != 0L
                else -> reader.skipField(wire)
            }
        }
        return Message.Error(value)
    }

    private fun decodePingRequest(bytes: ByteArray): Message.PingRequest {
        val reader = ProtoWire.Reader(bytes)
        var v1 = 0
        var v2 = 0
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> v1 = reader.readVarint().toInt()
                2 -> v2 = reader.readVarint().toInt()
                else -> reader.skipField(wire)
            }
        }
        return Message.PingRequest(v1, v2)
    }

    private fun decodePingResponse(bytes: ByteArray): Message.PingResponse {
        val reader = ProtoWire.Reader(bytes)
        var v1 = 0
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> v1 = reader.readVarint().toInt()
                else -> reader.skipField(wire)
            }
        }
        return Message.PingResponse(v1)
    }

    private fun decodeKeyInject(bytes: ByteArray): Message.KeyInject {
        val reader = ProtoWire.Reader(bytes)
        var keyCode = 0
        var dir = KeyDirection.SHORT
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> keyCode = reader.readVarint().toInt()
                2 -> {
                    val v = reader.readVarint().toInt()
                    dir = KeyDirection.entries.firstOrNull { it.wireValue == v } ?: KeyDirection.SHORT
                }
                else -> reader.skipField(wire)
            }
        }
        return Message.KeyInject(keyCode, dir)
    }

    private fun decodeImeKeyInject(bytes: ByteArray): Message.ImeKeyInject {
        val reader = ProtoWire.Reader(bytes)
        var counter = 0
        var pkg = ""
        var status = TextFieldStatus()
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> {
                    val appReader = ProtoWire.Reader(reader.readBytes())
                    while (appReader.hasRemaining()) {
                        val (af, aw) = appReader.readTag() ?: break
                        when (af) {
                            1 -> counter = appReader.readVarint().toInt()
                            12 -> pkg = appReader.readString()
                            else -> appReader.skipField(aw)
                        }
                    }
                }
                2 -> status = decodeTextFieldStatus(reader.readBytes())
                else -> reader.skipField(wire)
            }
        }
        return Message.ImeKeyInject(counter, pkg, status)
    }

    private fun decodeImeBatchEdit(bytes: ByteArray): Message.ImeBatchEdit {
        val reader = ProtoWire.Reader(bytes)
        var imeCounter = 0
        var fieldCounter = 0
        val edits = mutableListOf<EditInfo>()
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> imeCounter = reader.readVarint().toInt()
                2 -> fieldCounter = reader.readVarint().toInt()
                3 -> edits += decodeEditInfo(reader.readBytes())
                else -> reader.skipField(wire)
            }
        }
        return Message.ImeBatchEdit(imeCounter, fieldCounter, edits)
    }

    private fun decodeEditInfo(bytes: ByteArray): EditInfo {
        val reader = ProtoWire.Reader(bytes)
        var insert = 0
        var start = 0
        var end = 0
        var value = ""
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> insert = reader.readVarint().toInt()
                2 -> {
                    val objReader = ProtoWire.Reader(reader.readBytes())
                    while (objReader.hasRemaining()) {
                        val (of, ow) = objReader.readTag() ?: break
                        when (of) {
                            1 -> start = objReader.readVarint().toInt()
                            2 -> end = objReader.readVarint().toInt()
                            3 -> value = objReader.readString()
                            else -> objReader.skipField(ow)
                        }
                    }
                }
                else -> reader.skipField(wire)
            }
        }
        return EditInfo(insert, start, end, value)
    }

    private fun decodeImeShowRequest(bytes: ByteArray): Message.ImeShowRequest {
        val reader = ProtoWire.Reader(bytes)
        var status = TextFieldStatus()
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                2 -> status = decodeTextFieldStatus(reader.readBytes())
                else -> reader.skipField(wire)
            }
        }
        return Message.ImeShowRequest(status)
    }

    private fun decodeTextFieldStatus(bytes: ByteArray): TextFieldStatus {
        val reader = ProtoWire.Reader(bytes)
        var counter = 0
        var value = ""
        var start = 0
        var end = 0
        var label = ""
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> counter = reader.readVarint().toInt()
                2 -> value = reader.readString()
                3 -> start = reader.readVarint().toInt()
                4 -> end = reader.readVarint().toInt()
                6 -> label = reader.readString()
                else -> reader.skipField(wire)
            }
        }
        return TextFieldStatus(counter, value, start, end, label)
    }

    private fun decodeStart(bytes: ByteArray): Message.Start {
        val reader = ProtoWire.Reader(bytes)
        var started = false
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> started = reader.readVarint() != 0L
                else -> reader.skipField(wire)
            }
        }
        return Message.Start(started)
    }

    private fun decodeSetVolumeLevel(bytes: ByteArray): Message.SetVolumeLevel {
        val reader = ProtoWire.Reader(bytes)
        var model = ""
        var max = 0
        var level = 0
        var muted = false
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                3 -> model = reader.readString()
                6 -> max = reader.readVarint().toInt()
                7 -> level = reader.readVarint().toInt()
                8 -> muted = reader.readVarint() != 0L
                else -> reader.skipField(wire)
            }
        }
        return Message.SetVolumeLevel(model, max, level, muted)
    }

    private fun decodeAppLinkLaunch(bytes: ByteArray): Message.AppLinkLaunchRequest {
        val reader = ProtoWire.Reader(bytes)
        var link = ""
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> link = reader.readString()
                else -> reader.skipField(wire)
            }
        }
        return Message.AppLinkLaunchRequest(link)
    }
}

/** Standard Android TV key codes sent in [RemoteProtocol.Message.KeyInject]. */
object TvKeyCode {
    const val HOME = 3
    const val BACK = 4
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val SPACE = 62
    const val ENTER = 66
    const val DEL = 67
    const val MENU = 82
    const val SEARCH = 84
    const val MEDIA_PLAY_PAUSE = 85
    const val MEDIA_STOP = 86
    const val MEDIA_NEXT = 87
    const val MEDIA_PREVIOUS = 88
    const val MEDIA_REWIND = 89
    const val MEDIA_FAST_FORWARD = 90
    const val VOLUME_MUTE = 164
    const val CHANNEL_UP = 166
    const val CHANNEL_DOWN = 167
    const val CAPTIONS = 175
    const val SETTINGS = 176
    const val TV_INPUT = 178

    /**
     * Best-effort ASCII character to Android `KEYCODE_*` mapping used as a fallback
     * when the TV has not reported an active IME batch-edit field.
     */
    fun keyCodeForAscii(ch: Char): Int? =
        when (ch) {
            in '0'..'9' -> 7 + (ch - '0')
            in 'a'..'z' -> 29 + (ch - 'a')
            in 'A'..'Z' -> 29 + (ch - 'A')
            ' ' -> SPACE
            ',' -> 55
            '.' -> 56
            '-' -> 69
            '=' -> 70
            '/' -> 76
            '@' -> 77
            '\n' -> ENTER
            else -> null
        }

    /** Formats a known Android TV foreground package name into a short display label. */
    fun friendlyAppName(packageName: String): String =
        when (packageName) {
            "" -> ""
            "com.google.android.youtube.tv" -> "YouTube"
            "com.netflix.ninja" -> "Netflix"
            "com.amazon.amazonvideo.livingroom" -> "Prime Video"
            "com.disney.disneyplus" -> "Disney+"
            "com.spotify.tv.android" -> "Spotify"
            "com.plexapp.android" -> "Plex"
            "tv.twitch.android.app" -> "Twitch"
            "org.jellyfin.androidtv" -> "Jellyfin"
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            -> "Home"
            "com.android.vending" -> "Play Store"
            "com.android.tv.settings" -> "Settings"
            else ->
                packageName.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
        }
}

/** Quick-launch app-link presets supported by Google TV's `RemoteAppLinkLaunchRequest`. */
data class TvQuickApp(
    val name: String,
    val appLink: String,
)

object TvQuickApps {
    val PRESETS: List<TvQuickApp> =
        listOf(
            TvQuickApp("YouTube", "https://www.youtube.com"),
            TvQuickApp("Netflix", "https://www.netflix.com/title"),
            TvQuickApp("Prime Video", "https://app.primevideo.com"),
            TvQuickApp("Disney+", "https://www.disneyplus.com"),
            TvQuickApp("Spotify", "https://open.spotify.com"),
            TvQuickApp("Plex", "https://app.plex.tv"),
            TvQuickApp("Twitch", "https://www.twitch.tv"),
            TvQuickApp("Play Store", "https://play.google.com/store"),
        )
}
