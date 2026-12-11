package com.vayunmathur.passwords.domain

/** Singleton holding cbor state and operations. */
object Cbor {
    private const val TYPE_UNSIGNED_INT = 0x00
    private const val TYPE_NEGATIVE_INT = 0x01
    private const val TYPE_BYTE_STRING = 0x02
    private const val TYPE_TEXT_STRING = 0x03
    private const val TYPE_ARRAY = 0x04
    private const val TYPE_MAP = 0x05

    fun encode(data: Any): ByteArray = when (data) {
        is Boolean -> byteArrayOf((if (data) 0xF5 else 0xF4).toByte())
        is Number -> {
            val value = data.toLong()
            if (value >= 0) createArg(TYPE_UNSIGNED_INT, value)
            else createArg(TYPE_NEGATIVE_INT, -1 - value)
        }
        is ByteArray -> createArg(TYPE_BYTE_STRING, data.size.toLong()) + data
        // Length is the UTF-8 byte count, not String.length, which counts UTF-16 units.
        is String -> data.encodeToByteArray().let { createArg(TYPE_TEXT_STRING, it.size.toLong()) + it }
        is List<*> -> data.fold(createArg(TYPE_ARRAY, data.size.toLong())) { acc, i ->
            val item = requireNotNull(i) { "CBOR array elements must not be null" }
            acc + encode(item)
        }
        is Map<*, *> -> {
            val byteMap = data.entries.associate { (k, v) ->
                val key = requireNotNull(k) { "CBOR map keys must not be null" }
                val value = requireNotNull(v) { "CBOR map values must not be null" }
                encode(key) to encode(value)
            }
            val sortedKeys = byteMap.keys.sortedWith(Comparator { a, b ->
                // CTAP2 Canonical CBOR (§6): major type first, then shorter length, then bytewise lexical.
                val majorDiff = (a[0].toInt() and 0xE0) - (b[0].toInt() and 0xE0)
                if (majorDiff != 0) majorDiff
                else if (a.size != b.size) a.size - b.size
                else a.indices.firstNotNullOfOrNull { i ->
                    ((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)).takeIf { it != 0 }
                } ?: 0
            })
            sortedKeys.fold(createArg(TYPE_MAP, data.size.toLong())) { acc, key ->
                acc + key + byteMap.getValue(key)
            }
        }
        else -> throw IllegalArgumentException("Unsupported CBOR type: ${data::class}")
    }

    private fun createArg(type: Int, arg: Long): ByteArray {
        val t = type shl 5
        if (arg < 24L) return byteArrayOf(((t or arg.toInt()) and 0xFF).toByte())
        if (arg <= 0xFFL) return byteArrayOf(((t or 24) and 0xFF).toByte(), (arg and 0xFFL).toByte())
        if (arg <= 0xFFFFL) return byteArrayOf(
            ((t or 25) and 0xFF).toByte(),
            ((arg ushr 8) and 0xFFL).toByte(),
            (arg and 0xFFL).toByte()
        )
        if (arg <= 0xFFFF_FFFFL) return byteArrayOf(
            ((t or 26) and 0xFF).toByte(),
            ((arg ushr 24) and 0xFFL).toByte(),
            ((arg ushr 16) and 0xFFL).toByte(),
            ((arg ushr 8) and 0xFFL).toByte(),
            (arg and 0xFFL).toByte()
        )
        return byteArrayOf(
            ((t or 27) and 0xFF).toByte(),
            ((arg ushr 56) and 0xFFL).toByte(),
            ((arg ushr 48) and 0xFFL).toByte(),
            ((arg ushr 40) and 0xFFL).toByte(),
            ((arg ushr 32) and 0xFFL).toByte(),
            ((arg ushr 24) and 0xFFL).toByte(),
            ((arg ushr 16) and 0xFFL).toByte(),
            ((arg ushr 8) and 0xFFL).toByte(),
            (arg and 0xFFL).toByte()
        )
    }
}
