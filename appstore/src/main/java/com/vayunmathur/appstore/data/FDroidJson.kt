package com.vayunmathur.appstore.data

import android.util.JsonReader
import android.util.JsonToken
import java.io.IOException

/**
 * Scalar JsonReader helpers for the F-Droid index-v2 streaming parser.
 *
 * Extracted from [FDroidRepository] so the repository object stays under
 * detekt's TooManyFunctions cap. All functions are internal top-level:
 * same module, no behavior change.
 */

internal fun readLocalizedString(reader: JsonReader): String? {
    return when (reader.peek()) {
        JsonToken.STRING -> reader.nextString()
        JsonToken.BEGIN_OBJECT -> readLocalizedObject(reader)
        else -> {
            reader.skipValue()
            null
        }
    }
}

private fun readLocalizedObject(reader: JsonReader): String? {
    var first: String? = null
    var enUs: String? = null
    var en: String? = null
    reader.beginObject()
    while (reader.hasNext()) {
        val locale = reader.nextName()
        if (reader.peek() != JsonToken.STRING) {
            reader.skipValue()
            continue
        }
        val v = reader.nextString()
        if (first == null) first = v
        if (locale == LOCALE_US) enUs = v
        if (locale == LOCALE_EN) en = v
    }
    reader.endObject()
    return enUs ?: en ?: first
}

internal fun readIconName(reader: JsonReader): String? {
    // icon can be: { "en-US": { "96": {"name":...} } } or { "en-US": {"name":...} }
    return try {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var found: String? = null
        reader.beginObject()
        while (reader.hasNext() && found == null) {
            reader.nextName() // locale
            found = findFirstNameInAnyNested(reader)
        }
        while (reader.hasNext()) {
            reader.nextName()
            reader.skipValue()
        }
        reader.endObject()
        found
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}

internal fun findFirstNameInAnyNested(reader: JsonReader): String? {
    // searches recursively for first object containing key "name" = String
    return when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> findNameInObject(reader)
        JsonToken.BEGIN_ARRAY -> findNameInArray(reader)
        else -> {
            reader.skipValue()
            null
        }
    }
}

private fun findNameInObject(reader: JsonReader): String? {
    var found: String? = null
    reader.beginObject()
    while (reader.hasNext()) {
        val key = reader.nextName()
        found = if (found == null) {
            readNameOrNested(reader, key)
        } else {
            // The name is already in hand, but the value still has to be consumed —
            // leaving it on the stream desyncs the reader and everything after this
            // object misparses (every icon-bearing package dropped from the index).
            reader.skipValue()
            found
        }
    }
    reader.endObject()
    return found
}

private fun readNameOrNested(reader: JsonReader, key: String): String? {
    if (key == "name" && reader.peek() == JsonToken.STRING) {
        return reader.nextString()
    }
    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
        return findFirstNameInAnyNested(reader)
    }
    reader.skipValue()
    return null
}

private fun findNameInArray(reader: JsonReader): String? {
    reader.beginArray()
    var found: String? = null
    while (reader.hasNext() && found == null) {
        found = findFirstNameInAnyNested(reader)
    }
    while (reader.hasNext()) reader.skipValue()
    reader.endArray()
    return found
}

/**
 * index-v2 `screenshots`: `{ phone: { "en-US": [ { name, sha256, size }, … ] }, … }`.
 *
 * Both the phone set and the TV set are read. The phone set keeps its old behaviour —
 * the phone screenshots, falling back to whichever set exists when there is none — so
 * the carousel never jumps between aspect ratios. The TV set is returned alongside for
 * the TV UI; empty when the source publishes none.
 */
internal data class ScreenshotSets(val phone: List<String>, val tv: List<String>)

internal fun readScreenshotsV2(reader: JsonReader, repoBase: String): List<String> =
    readScreenshotSetsV2(reader, repoBase).phone

internal fun readScreenshotSetsV2(reader: JsonReader, repoBase: String): ScreenshotSets {
    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
        reader.skipValue()
        return ScreenshotSets(emptyList(), emptyList())
    }
    var phone: List<String> = emptyList()
    var tv: List<String> = emptyList()
    var fallback: List<String> = emptyList()
    reader.beginObject()
    while (reader.hasNext()) {
        val kind = reader.nextName()
        val shots = readLocalizedFileList(reader, repoBase)
        when (kind) {
            SCREENSHOT_PHONE -> phone = shots
            SCREENSHOT_TV -> tv = shots
            else -> if (fallback.isEmpty()) fallback = shots
        }
    }
    reader.endObject()
    return ScreenshotSets(phone = phone.ifEmpty { fallback }, tv = tv)
}

/** `{ "en-US": [ { "name": "/pkg/en-US/phoneScreenshots/1.png" }, … ], … }`. */
private fun readLocalizedFileList(reader: JsonReader, repoBase: String): List<String> {
    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
        reader.skipValue()
        return emptyList()
    }
    var enUs: List<String>? = null
    var en: List<String>? = null
    var first: List<String>? = null
    reader.beginObject()
    while (reader.hasNext()) {
        val locale = reader.nextName()
        val names = readFileNameArray(reader).map { repoBase + "/" + it.trimStart('/') }
        if (first == null) first = names
        when (locale) {
            LOCALE_US -> enUs = names
            LOCALE_EN -> en = names
        }
    }
    reader.endObject()
    return enUs ?: en ?: first ?: emptyList()
}

/** `[ { "name": …, "sha256": …, "size": … }, … ]` reduced to the names. */
internal fun readFileNameArray(reader: JsonReader): List<String> {
    if (reader.peek() != JsonToken.BEGIN_ARRAY) {
        reader.skipValue()
        return emptyList()
    }
    val names = mutableListOf<String>()
    reader.beginArray()
    while (reader.hasNext()) {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            continue
        }
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() == "name") {
                nextStringOrNull(reader)?.let { names.add(it) }
            } else {
                reader.skipValue()
            }
        }
        reader.endObject()
    }
    reader.endArray()
    return names
}

/** Keys of an object whose values are of no interest, e.g. v2's anti-feature map. */
internal fun readObjectKeys(reader: JsonReader): List<String> {
    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
        reader.skipValue()
        return emptyList()
    }
    val keys = mutableListOf<String>()
    reader.beginObject()
    while (reader.hasNext()) {
        keys.add(reader.nextName())
        reader.skipValue()
    }
    reader.endObject()
    return keys
}

internal fun readStringArray(reader: JsonReader): List<String> {
    return try {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            reader.skipValue()
            return emptyList()
        }
        val list = mutableListOf<String>()
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() == JsonToken.STRING) {
                list.add(reader.nextString())
            } else {
                reader.skipValue()
            }
        }
        reader.endArray()
        list
    } catch (_: IOException) {
        emptyList()
    } catch (_: IllegalStateException) {
        emptyList()
    }
}

internal fun nextStringOrNull(reader: JsonReader): String? {
    return try {
        when (reader.peek()) {
            JsonToken.STRING -> reader.nextString()
            JsonToken.NULL -> {
                reader.nextNull()
                null
            }
            JsonToken.NUMBER -> reader.nextString()
            else -> {
                reader.skipValue()
                null
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}

internal fun nextLongOrNull(reader: JsonReader): Long? {
    return try {
        when (reader.peek()) {
            JsonToken.NUMBER -> reader.nextLong()
            JsonToken.STRING -> reader.nextString().toLongOrNull()
            JsonToken.NULL -> {
                reader.nextNull()
                null
            }
            else -> {
                reader.skipValue()
                null
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}

internal fun nextIntOrNull(reader: JsonReader): Int? {
    return try {
        when (reader.peek()) {
            JsonToken.NUMBER -> reader.nextInt()
            JsonToken.STRING -> reader.nextString().toIntOrNull()
            JsonToken.NULL -> {
                reader.nextNull()
                null
            }
            else -> {
                reader.skipValue()
                null
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}

private const val LOCALE_US = "en-US"
private const val LOCALE_EN = "en"
private const val SCREENSHOT_PHONE = "phone"
private const val SCREENSHOT_TV = "tv"

/**
 * index-v2 per-version `features`: `[ { "name": "android.hardware.camera" }, … ]`.
 *
 * fdroidserver emits only the names that are present in the APK's `<uses-feature>`
 * tags; entries without a name carry nothing to filter on and are dropped. A missing
 * or malformed array means "the index says nothing", which is an empty list — the
 * verdict then stays unknown rather than incompatible.
 */
internal fun readFeatureNamesV2(reader: JsonReader): List<String> =
    readNamedObjectEntriesV2(reader)

/**
 * index-v2 per-version `usesPermission` / `usesPermissionSdk23`:
 * `[ { "name": "android.permission.INTERNET" }, { "name": "…", "maxSdkVersion": 28 }, … ]`.
 *
 * Only the non-blank permission names are kept; optional attributes such as
 * `maxSdkVersion` are skipped cleanly so the streaming reader stays aligned.
 */
internal fun readPermissionNamesV2(reader: JsonReader): List<String> =
    readNamedObjectEntriesV2(reader)

internal fun readTargetSdkV2(reader: JsonReader): Int? {
    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
        reader.skipValue()
        return null
    }
    reader.beginObject()
    var target: Int? = null
    while (reader.hasNext()) {
        if (reader.nextName() == "targetSdkVersion") {
            target = nextIntOrNull(reader)
        } else {
            reader.skipValue()
        }
    }
    reader.endObject()
    return target
}

internal fun readSignerShaV2(reader: JsonReader): List<String> {
    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
        reader.skipValue()
        return emptyList()
    }
    reader.beginObject()
    var signers: List<String> = emptyList()
    while (reader.hasNext()) {
        if (reader.nextName() == "sha256") {
            signers = readStringArray(reader)
        } else {
            reader.skipValue()
        }
    }
    reader.endObject()
    return signers
}

/**
 * index-v2 per-version `trackers`:
 * `[ { "name": "Google Firebase Analytics", "categories": ["Analytics"] }, … ]`.
 *
 * Distinguishes scanned-clean (`[]` -> `emptyList()`) from unscanned (`null` or
 * non-array -> `null`). Non-object elements, entries without a non-blank `name`,
 * and unknown fields are skipped cleanly so the streaming reader never desyncs.
 */
internal fun readTrackersV2(reader: JsonReader): List<AppTracker>? =
    when (reader.peek()) {
        JsonToken.NULL -> {
            reader.nextNull()
            null
        }
        JsonToken.BEGIN_ARRAY -> readTrackerArrayV2(reader)
        else -> {
            reader.skipValue()
            null
        }
    }

private fun readTrackerArrayV2(reader: JsonReader): List<AppTracker> {
    val trackers = mutableListOf<AppTracker>()
    reader.beginArray()
    while (reader.hasNext()) {
        readOneTrackerV2(reader)?.let { trackers.add(it) }
    }
    reader.endArray()
    return trackers
}

private fun readOneTrackerV2(reader: JsonReader): AppTracker? {
    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
        reader.skipValue()
        return null
    }
    var name: String? = null
    var categories: List<String> = emptyList()
    reader.beginObject()
    while (reader.hasNext()) {
        when (reader.nextName()) {
            "name" -> name = nextStringOrNull(reader)?.trim()?.takeIf { it.isNotEmpty() }
            "categories" -> {
                categories =
                    readStringArray(reader)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
            }
            else -> reader.skipValue()
        }
    }
    reader.endObject()
    return name?.let { AppTracker(name = it, categories = categories) }
}

private fun readNamedObjectEntriesV2(reader: JsonReader): List<String> {
    if (reader.peek() != JsonToken.BEGIN_ARRAY) {
        reader.skipValue()
        return emptyList()
    }
    val names = mutableListOf<String>()
    reader.beginArray()
    while (reader.hasNext()) {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            continue
        }
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() == "name") {
                nextStringOrNull(reader)?.takeIf { it.isNotBlank() }?.let { names.add(it) }
            } else {
                reader.skipValue()
            }
        }
        reader.endObject()
    }
    reader.endArray()
    return names
}
