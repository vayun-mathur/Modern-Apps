package com.vayunmathur.findfamily.core

/** Base26 (A=0..Z=25) userid encoding used in invite links. */
object Base26 {
    fun encode(id: Long): String {
        require(id >= 0) { "id must be non-negative" }
        if (id == 0L) return "A"
        var v = id; val out = StringBuilder()
        while (v > 0) { out.append(('A'.code + (v % 26).toInt()).toChar()); v /= 26 }
        return out.reverse().toString()
    }
    fun decode(s: String): Long? {
        val t = s.trim().uppercase()
        if (t.isEmpty() || t.length > 14 || !t.all { it in 'A'..'Z' }) return null
        var v = 0L
        for (c in t) { val d = c.code - 'A'.code; if (v > (Long.MAX_VALUE - d) / 26) return null; v = v * 26 + d }
        return v
    }
}
