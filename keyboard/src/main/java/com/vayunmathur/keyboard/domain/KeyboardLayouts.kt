package com.vayunmathur.keyboard.domain

/**
 * The catalogue of layouts the user can enable in settings.
 *
 * The rule every entry keeps is that you can write the language with it: each layout carries
 * its script's whole alphabet across its rows, its shift layer and its long-press alternates.
 * Where a letter would not fit that is checked against Unicode rather than assumed.
 *
 * Where a standard national layout exists and is known, the rows reproduce it, so muscle memory
 * from a physical keyboard carries over. Where it is not — the scripts marked "alphabetical" —
 * the rows are the script's alphabet in order, split across a base and a shift layer: learnable,
 * complete, and honest about what it is. Those are the first ones to replace as speakers of
 * those languages report what the real fingering should be.
 *
 * Korean, Chinese, Japanese and Ethiopic are typed through the composition engines in
 * [com.vayunmathur.keyboard.platform.ime.Composer]: for those the rows are only half the story, since
 * what a key produces depends on the keys around it.
 */
object KeyboardLayouts {
    /** Used when nothing is stored yet, and as the fallback for an unknown persisted id. */
    val DEFAULT: KeyboardLayout by lazy { ALL.first() }

    fun byId(id: String): KeyboardLayout? = byId[id]

    /**
     * Every layout, in picker order: Latin first (most users), then Cyrillic, then the
     * remaining scripts.
     */
    val ALL: List<KeyboardLayout> by lazy {
        latinKeyboardLayouts + cyrillicKeyboardLayouts + otherScriptKeyboardLayouts
    }

    private val byId: Map<String, KeyboardLayout> by lazy { ALL.associateBy { it.id } }
}

/**
 * Parses one layout per line from the catalogue data in `KeyboardLayouts*.kt`.
 *
 * Fields are `|`-separated, in [KeyboardLayout] order: id, name, description, rows,
 * shifted rows, alternates, alternates mode, `E` when the English dictionary applies,
 * composer kind, comma and period (the last two only when they differ from `,` and `.`,
 * and trailing empty fields are omitted). Rows are `~`-separated, or `*` for the shared
 * English QWERTY rows. Alternates are `key=value` pairs separated by `~`; the mode says
 * how they combine with the shared Latin set: `P` plain (the pairs are the whole map),
 * `L` Latin (the pairs override [Layouts.LATIN_ALTERNATES]) and `F` like `L` but filtered
 * to keys the layout actually has, since long-pressing an absent key can never fire.
 * Blank lines and lines starting with `#` are comments.
 */
internal fun parseLayouts(data: String): List<KeyboardLayout> =
    data.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith('#') }
        .map { line ->
            val fields = line.split('|')
            val rows = parseRows(fields[3])
            KeyboardLayout(
                id = fields[0],
                name = fields[1],
                description = fields[2],
                rows = rows,
                shiftedRows = fields.getOrElse(4) { "" }.ifEmpty { null }?.let { parseRows(it) },
                alternates = parseAlternates(fields, rows),
                englishDictionary = fields.getOrElse(7) { "" } == "E",
                composer = fields.getOrElse(8) { "" }.ifEmpty { null }?.let { ComposerKind.valueOf(it) },
                comma = fields.getOrElse(9) { "" }.ifEmpty { "," },
                period = fields.getOrElse(10) { "" }.ifEmpty { "." },
            )
        }.toList()

private fun parseRows(encoded: String): List<String> =
    if (encoded == "*") Layouts.LETTER_ROWS else encoded.split('~')

private fun parseAlternates(fields: List<String>, rows: List<String>): Map<Char, String> {
    val encoded = fields.getOrElse(5) { "" }
    val own = if (encoded.isEmpty()) {
        emptyMap()
    } else {
        encoded.split('~').associate { entry -> entry[0] to entry.substring(2) }
    }
    return when (fields.getOrElse(6) { "" }) {
        "L" -> Layouts.LATIN_ALTERNATES + own
        "F" -> (Layouts.LATIN_ALTERNATES + own).filterKeys { it in rows.joinToString("").toSet() }
        else -> own
    }
}
