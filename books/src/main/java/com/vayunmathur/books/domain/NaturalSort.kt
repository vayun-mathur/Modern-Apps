package com.vayunmathur.books.domain

/**
 * Natural alphanumeric comparator for comic page paths (`page2.jpg` < `page10.jpg`) and book titles.
 *
 * Digit runs are compared by numeric magnitude without fixed-width integer overflow; text runs are
 * compared case-insensitively with exact-case tie-breaking for deterministic ordering.
 */
object NaturalSort : Comparator<String> {
    override fun compare(
        a: String,
        b: String,
    ): Int {
        var i = 0
        var j = 0
        val lenA = a.length
        val lenB = b.length
        while (i < lenA && j < lenB) {
            val charA = a[i]
            val charB = b[j]
            if (charA.isAsciiDigit() && charB.isAsciiDigit()) {
                val endA = scanDigits(a, i)
                val endB = scanDigits(b, j)
                val numCmp = compareDigitRuns(a.substring(i, endA), b.substring(j, endB))
                if (numCmp != 0) return numCmp
                i = endA
                j = endB
            } else {
                val lowerA = charA.lowercaseChar()
                val lowerB = charB.lowercaseChar()
                if (lowerA != lowerB) return lowerA.compareTo(lowerB)
                i++
                j++
            }
        }
        val lengthCmp = lenA.compareTo(lenB)
        return if (lengthCmp != 0) lengthCmp else a.compareTo(b)
    }

    private fun scanDigits(
        text: String,
        start: Int,
    ): Int {
        var idx = start
        while (idx < text.length && text[idx].isAsciiDigit()) idx++
        return idx
    }

    private fun compareDigitRuns(
        runA: String,
        runB: String,
    ): Int {
        val trimA = runA.trimStart('0')
        val trimB = runB.trimStart('0')
        val lenCmp = trimA.length.compareTo(trimB.length)
        if (lenCmp != 0) return lenCmp
        val lexCmp = trimA.compareTo(trimB)
        if (lexCmp != 0) return lexCmp
        return runA.length.compareTo(runB.length)
    }

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
}
