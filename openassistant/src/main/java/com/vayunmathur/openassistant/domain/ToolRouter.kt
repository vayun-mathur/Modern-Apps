package com.vayunmathur.openassistant.domain

/** Output of routing a user query to the relevant subset of assistant tools. */
data class ToolRouteResult(
    val coreTools: List<ToolSpec>,
    val selectedTools: List<ToolSpec>,
    val allTools: List<ToolSpec>,
    val matchedPacks: Set<ToolDomainPack>,
    val isFallback: Boolean,
)

/**
 * Pure, zero-dependency, sub-millisecond on-device tool router over all 78 [ASSISTANT_TOOL_SPECS].
 *
 * Scores tools by exact tool-name match, snake_case token overlap, curated per-tool keywords and
 * phrases, math/URL surface signals, and workflow co-activation links. Preserves multi-domain
 * balance by guaranteeing representation from every matched domain pack before filling remaining
 * slots up to [topK], and always includes [CORE_TOOL_NAMES].
 */
object ToolRouter {
    const val DEFAULT_TOP_K: Int = 12

    private const val MIN_MATCH_SCORE = 3.0
    private const val PACK_MATCH_THRESHOLD = 4.0
    private const val EXACT_TOOL_NAME_BONUS = 20.0
    private const val TOOL_NAME_TOKEN_BONUS = 3.5
    private const val PHRASE_MATCH_BONUS = 8.0
    private const val EXACT_KEYWORD_BONUS = 5.0
    private const val STEM_KEYWORD_BONUS = 2.5
    private const val COMPANION_BONUS = 2.2
    private const val MATH_SIGNAL_BONUS = 6.0
    private const val URL_SIGNAL_BONUS = 9.0

    private val entriesByName: Map<String, ToolRouteEntry> = TOOL_ROUTE_ENTRIES.associateBy { it.name }
    private val coreNameSet: Set<String> = CORE_TOOL_NAMES.toSet()

    /** Returns the [ToolDomainPack] assigned to [toolName], or null if unknown. */
    fun packFor(toolName: String): ToolDomainPack? = entriesByName[toolName]?.pack

    /** Routes [query] over [specs], returning [CORE_TOOL_NAMES] plus up to [topK] domain tools. */
    fun route(
        query: String,
        specs: List<ToolSpec> = ASSISTANT_TOOL_SPECS,
        topK: Int = DEFAULT_TOP_K,
    ): ToolRouteResult {
        val specsByName = specs.associateBy { it.name }
        val coreTools = CORE_TOOL_NAMES.mapNotNull { specsByName[it] }
        val k = topK.coerceAtLeast(0)
        if (k == 0) {
            return ToolRouteResult(coreTools, emptyList(), coreTools, emptySet(), isFallback = true)
        }

        val normalized = normalizeText(query)
        val tokens = tokenize(normalized)
        val stems = tokens.map(::stem).toSet()
        val rawScores = HashMap<String, Double>(specs.size)

        for (spec in specs) {
            if (spec.name in coreNameSet) continue
            val score = scoreTool(spec, normalized, tokens, stems)
            if (score > 0.0) rawScores[spec.name] = score
        }
        applySurfaceSignals(query, normalized, tokens, rawScores)

        val scores = applyCompanionBoost(rawScores, specsByName)
        val matched = scores.filterValues { it >= MIN_MATCH_SCORE }

        if (matched.isEmpty()) {
            val fallback = buildFallbackSelection(specs, specsByName, k)
            return ToolRouteResult(
                coreTools = coreTools,
                selectedTools = fallback,
                allTools = coreTools + fallback,
                matchedPacks = emptySet(),
                isFallback = true,
            )
        }

        val selected = selectBalancedTopK(matched, specs, specsByName, k)
        val matchedPacks = selected.mapNotNull { entriesByName[it.name]?.pack }
            .filter { pack ->
                scores.entries.any { (name, s) ->
                    s >= PACK_MATCH_THRESHOLD && entriesByName[name]?.pack == pack
                }
            }
            .toSet()

        return ToolRouteResult(
            coreTools = coreTools,
            selectedTools = selected,
            allTools = coreTools + selected,
            matchedPacks = matchedPacks,
            isFallback = false,
        )
    }

    private fun scoreTool(
        spec: ToolSpec,
        normalized: String,
        tokens: Set<String>,
        stems: Set<String>,
    ): Double {
        var score = 0.0
        if (normalized.contains(spec.name)) {
            score += EXACT_TOOL_NAME_BONUS
        }
        val nameParts = spec.name.split('_').filter { it.length > 2 && it !in NAME_STOPWORDS }
        for (part in nameParts) {
            if (part in tokens) {
                score += TOOL_NAME_TOKEN_BONUS
            } else if (stem(part) in stems) {
                score += TOOL_NAME_TOKEN_BONUS * 0.6
            }
        }
        val meta = entriesByName[spec.name] ?: return score
        for (phrase in meta.phrases) {
            if (containsPhrase(normalized, phrase)) {
                score += PHRASE_MATCH_BONUS
            }
        }
        for (kw in meta.keywords) {
            if (kw in tokens) {
                score += EXACT_KEYWORD_BONUS
            } else if (kw.length > 4 && stem(kw) in stems) {
                score += STEM_KEYWORD_BONUS
            }
        }
        return score
    }

    private fun applySurfaceSignals(
        rawQuery: String,
        normalized: String,
        tokens: Set<String>,
        scores: MutableMap<String, Double>,
    ) {
        if (rawQuery.contains("http://", ignoreCase = true) ||
            rawQuery.contains("https://", ignoreCase = true) ||
            rawQuery.contains("www.", ignoreCase = true)
        ) {
            scores["web_read"] = (scores["web_read"] ?: 0.0) + URL_SIGNAL_BONUS
            scores["news_read_article"] = (scores["news_read_article"] ?: 0.0) + URL_SIGNAL_BONUS * 0.6
        }
        if (hasMathExpression(rawQuery, tokens)) {
            scores["calculator_evaluate"] = (scores["calculator_evaluate"] ?: 0.0) + MATH_SIGNAL_BONUS
        }
        if (normalized.contains("deg") || normalized.contains("°") ||
            (tokens.any { it in UNIT_TOKENS } && tokens.any { it.any(Char::isDigit) })
        ) {
            scores["calculator_convert_unit"] =
                (scores["calculator_convert_unit"] ?: 0.0) + MATH_SIGNAL_BONUS
        }
    }

    private fun applyCompanionBoost(
        rawScores: Map<String, Double>,
        specsByName: Map<String, ToolSpec>,
    ): Map<String, Double> {
        val boosted = HashMap(rawScores)
        for ((name, score) in rawScores) {
            if (score < PACK_MATCH_THRESHOLD) continue
            val entry = entriesByName[name] ?: continue
            val bonus = (score * 0.35).coerceAtMost(COMPANION_BONUS * 2.0).coerceAtLeast(COMPANION_BONUS)
            for (companion in entry.companions) {
                if (companion in coreNameSet || companion !in specsByName) continue
                boosted[companion] = (boosted[companion] ?: 0.0) + bonus
            }
        }
        return boosted
    }

    private fun selectBalancedTopK(
        matched: Map<String, Double>,
        specs: List<ToolSpec>,
        specsByName: Map<String, ToolSpec>,
        k: Int,
    ): List<ToolSpec> {
        val specOrder = specs.withIndex().associate { (i, s) -> s.name to i }
        val rankedNames = matched.keys.sortedWith(
            compareByDescending<String> { matched[it] ?: 0.0 }
                .thenBy { specOrder[it] ?: Int.MAX_VALUE },
        )

        val picked = LinkedHashSet<String>(k)
        // Reserve the top tool(s) from every strongly matched domain pack for multi-domain queries.
        val byPack = LinkedHashMap<ToolDomainPack, MutableList<String>>()
        for (name in rankedNames) {
            val pack = entriesByName[name]?.pack ?: ToolDomainPack.SYSTEM_DEVICE_GAMES
            if ((matched[name] ?: 0.0) >= PACK_MATCH_THRESHOLD) {
                byPack.getOrPut(pack) { mutableListOf() }.add(name)
            }
        }
        if (byPack.size > 1) {
            val perPackReserve = (k / byPack.size).coerceAtLeast(1).coerceAtMost(3)
            for (round in 0 until perPackReserve) {
                for (packTools in byPack.values) {
                    if (picked.size >= k) break
                    if (round < packTools.size) picked.add(packTools[round])
                }
            }
        }
        for (name in rankedNames) {
            if (picked.size >= k) break
            picked.add(name)
        }
        return picked.mapNotNull { specsByName[it] }
    }

    private fun buildFallbackSelection(
        specs: List<ToolSpec>,
        specsByName: Map<String, ToolSpec>,
        k: Int,
    ): List<ToolSpec> {
        val chosen = LinkedHashSet<String>(k)
        for (name in FALLBACK_TOOL_NAMES) {
            if (chosen.size >= k) break
            if (name !in coreNameSet && name in specsByName) chosen.add(name)
        }
        for (spec in specs) {
            if (chosen.size >= k) break
            if (spec.name !in coreNameSet) chosen.add(spec.name)
        }
        return chosen.mapNotNull { specsByName[it] }
    }

    private fun normalizeText(input: String): String {
        val out = StringBuilder(input.length)
        var prevSpace = true
        for (ch in input) {
            val lower = ch.lowercaseChar()
            if (lower in 'a'..'z' || lower in '0'..'9' || lower == '_') {
                out.append(lower)
                prevSpace = false
            } else if (!prevSpace) {
                out.append(' ')
                prevSpace = true
            }
        }
        return out.toString().trim()
    }

    private fun tokenize(normalized: String): Set<String> {
        if (normalized.isEmpty()) return emptySet()
        return normalized.split(' ').filter { it.isNotEmpty() }.toSet()
    }

    private fun containsPhrase(normalized: String, phrase: String): Boolean {
        val idx = normalized.indexOf(phrase)
        if (idx < 0) return false
        val beforeOk = idx == 0 || normalized[idx - 1] == ' '
        val after = idx + phrase.length
        val afterOk = after == normalized.length || normalized[after] == ' '
        return beforeOk && afterOk
    }

    private fun stem(word: String): String = when {
        word.length > 5 && word.endsWith("ing") -> word.dropLast(3)
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 4 && word.endsWith("es") -> word.dropLast(2)
        word.length > 4 && word.endsWith("ed") -> word.dropLast(2)
        word.length > 3 && word.endsWith('s') && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private fun hasMathExpression(raw: String, tokens: Set<String>): Boolean {
        var digits = 0
        var hasOp = false
        for (ch in raw) {
            if (ch in '0'..'9') digits++
            if (ch == '+' || ch == '*' || ch == '/' || ch == '^' || ch == '%' || ch == '×' || ch == '÷') {
                hasOp = true
            }
        }
        if (digits >= 2 && hasOp) return true
        return digits >= 1 && ("plus" in tokens || "minus" in tokens || "times" in tokens || "divided" in tokens)
    }

    private val NAME_STOPWORDS = setOf(
        "get", "set", "add", "new", "find", "list", "read", "open", "make", "start", "place",
        "create", "remove", "search", "send", "play", "from", "with", "local", "recent", "latest",
        "summary", "detail", "top", "v2", "name",
    )

    private val UNIT_TOKENS = setOf(
        "miles", "mile", "mi", "km", "kilometers", "kilometer", "meters", "meter", "feet", "foot",
        "ft", "inches", "inch", "pounds", "pound", "lbs", "lb", "kg", "kilograms", "grams", "oz",
        "ounces", "celsius", "fahrenheit", "kelvin", "liters", "gallons", "cups", "mph", "kph",
    )
}
