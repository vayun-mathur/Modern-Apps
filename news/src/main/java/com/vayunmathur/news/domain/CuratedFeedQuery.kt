package com.vayunmathur.news.domain

import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Optional extracted-article metadata attached to an article URL when available
 * locally (e.g. from cached reader extractions), enabling `author=` and body
 * snippet matching in [CuratedFeedQuery] without requiring Room/Android in `domain/`.
 */
data class ArticleExtra(
    val byline: String? = null,
    val snippet: String? = null,
)

/** Supported query fields in [CuratedFeedQuery]. */
enum class QueryField(
    val key: String,
) {
    SOURCE("source"),
    TOPIC("topic"),
    CONTAINS("contains"),
    TITLE("title"),
    AUTHOR("author"),
    LOCATION("location"),
    LANG("lang"),
    DATE("date"),
    AFTER("after"),
    BEFORE("before"),
    AGE("age"),
}

/** Supported comparison operators in [CuratedFeedQuery]. */
enum class QueryOp(
    val symbol: String,
) {
    EQ("="),
    GE(">="),
    LE("<="),
    GT(">"),
    LT("<"),
}

/** Result of parsing a curated-feed boolean query string. */
sealed interface ParseResult {
    data class Success(
        val expr: CuratedFeedExpr,
    ) : ParseResult

    data class Error(
        val message: String,
        val offset: Int,
    ) : ParseResult
}

/** Parsed AST for a boolean curated-feed query. */
sealed interface CuratedFeedExpr {
    data class And(
        val left: CuratedFeedExpr,
        val right: CuratedFeedExpr,
    ) : CuratedFeedExpr

    data class Or(
        val left: CuratedFeedExpr,
        val right: CuratedFeedExpr,
    ) : CuratedFeedExpr

    data class Not(
        val inner: CuratedFeedExpr,
    ) : CuratedFeedExpr

    data class TextPredicate(
        val field: QueryField,
        val value: String,
    ) : CuratedFeedExpr

    data class DatePredicate(
        val field: QueryField,
        val op: QueryOp,
        val dayStartEpochMs: Long,
        val nextDayStartEpochMs: Long,
        val rawDate: String,
    ) : CuratedFeedExpr

    data class AgePredicate(
        val op: QueryOp,
        val durationMs: Long,
        val rawDuration: String,
    ) : CuratedFeedExpr

    /**
     * Evaluates this query against [story]. Pass an explicit [nowEpochMs] so
     * `age` predicates stay 100% deterministic in tests.
     */
    fun matches(
        story: Story,
        nowEpochMs: Long,
        articleExtrasByUrl: Map<String, ArticleExtra> = emptyMap(),
    ): Boolean = CuratedFeedQuery.matches(this, story, nowEpochMs, articleExtrasByUrl)
}

/**
 * Pure-domain recursive-descent boolean query lexer, parser, and evaluator
 * for Curated Feeds.
 *
 * Grammar (precedence: `NOT` / `-` > `AND` / implicit space > `OR`):
 * ```
 * query    := or_expr EOF
 * or_expr  := and_expr ( 'OR' and_expr )*
 * and_expr := not_expr ( ('AND')? not_expr )*
 * not_expr := ('NOT' | '-') not_expr | primary
 * primary  := '(' or_expr ')' | field_predicate | bare_term
 * ```
 *
 * Supported fields:
 * - `source=<val>`: story source id, catalog display name, feed/article domain (case-insensitive substring)
 * - `topic=<val>`: story category slug/label (`world`, `us`, `technology`, `science`, `local`) or article topic tag
 * - `contains=<val>` (or bare term): story headline, summary, keywords, article titles, cached snippet
 * - `title=<val>`: story headline or any member article title
 * - `author=<val>`: extracted article byline when present in [ArticleExtra]
 * - `location=<val>`: source catalog region (city/state/country via [LocalNews] or substring) or US national outlets
 * - `lang=<val>` / `language=<val>`: BCP-47 language code or primary subtag
 * - `date=<YYYY-MM-DD>`, `date>=`, `date<=`, `date>`, `date<` (UTC calendar day bounds)
 * - `after=<YYYY-MM-DD>` (on or after UTC day start), `before=<YYYY-MM-DD>` (strictly before UTC day start)
 * - `age<=<Nm|Nh|Nd|Nw>` (and `<`, `>=`, `>`, `=`) evaluated against injected `nowEpochMs`
 */
object CuratedFeedQuery {
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L
    private const val WEEK_MS = 7L * DAY_MS
    private val ISO_DATE_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val AGE_PATTERN = Regex("^(\\d+)([mhdwMHDW])$")
    private val US_LOCATION_ALIASES = setOf("us", "usa", "u.s.", "u.s.a.", "united states", "united states of america")

    private enum class TokenKind {
        LPAREN,
        RPAREN,
        MINUS,
        OP,
        WORD,
        QUOTED,
    }

    private data class Token(
        val kind: TokenKind,
        val text: String,
        val offset: Int,
    )

    private sealed interface LexResult {
        data class Tokens(
            val list: List<Token>,
        ) : LexResult

        data class Error(
            val message: String,
            val offset: Int,
        ) : LexResult
    }

    /** Parses [input] into a [CuratedFeedExpr] or returns an actionable [ParseResult.Error] with character offset. */
    fun parse(input: String): ParseResult {
        if (input.isBlank()) {
            return ParseResult.Error("Query cannot be empty", 0)
        }
        val tokens =
            when (val lexed = lex(input)) {
                is LexResult.Error -> return ParseResult.Error(lexed.message, lexed.offset)
                is LexResult.Tokens -> lexed.list
            }
        if (tokens.isEmpty()) {
            return ParseResult.Error("Query cannot be empty", 0)
        }
        val parser = Parser(tokens, input.length)
        return parser.parseAll()
    }

    /** Evaluates [expr] against [story] using an explicit [nowEpochMs] timestamp for `age` predicates. */
    fun matches(
        expr: CuratedFeedExpr,
        story: Story,
        nowEpochMs: Long,
        articleExtrasByUrl: Map<String, ArticleExtra> = emptyMap(),
    ): Boolean =
        when (expr) {
            is CuratedFeedExpr.And ->
                matches(expr.left, story, nowEpochMs, articleExtrasByUrl) &&
                    matches(expr.right, story, nowEpochMs, articleExtrasByUrl)
            is CuratedFeedExpr.Or ->
                matches(expr.left, story, nowEpochMs, articleExtrasByUrl) ||
                    matches(expr.right, story, nowEpochMs, articleExtrasByUrl)
            is CuratedFeedExpr.Not -> !matches(expr.inner, story, nowEpochMs, articleExtrasByUrl)
            is CuratedFeedExpr.TextPredicate -> matchesText(expr, story, articleExtrasByUrl)
            is CuratedFeedExpr.DatePredicate -> matchesDate(expr, story)
            is CuratedFeedExpr.AgePredicate -> matchesAge(expr, story, nowEpochMs)
        }

    /** Inserts an operator or field-prefix snippet into [currentQuery] with clean spacing. */
    fun insertSnippet(
        currentQuery: String,
        snippet: String,
    ): String {
        val trimmedEnd = currentQuery.trimEnd()
        val isWordOp = snippet == "AND" || snippet == "OR" || snippet == "NOT"
        if (trimmedEnd.isEmpty()) {
            return if (isWordOp) "$snippet " else snippet
        }
        val needsLeadingSpace = !trimmedEnd.endsWith("(") && !trimmedEnd.endsWith("-")
        val prefix = if (needsLeadingSpace) "$trimmedEnd " else trimmedEnd
        return if (isWordOp) "$prefix$snippet " else "$prefix$snippet"
    }

    /**
     * Inserts `field=value` (quoting [value] when needed). If [currentQuery] already
     * ends with `field=` (ignoring trailing spaces), completes that prefix instead
     * of duplicating it.
     */
    fun insertFieldValue(
        currentQuery: String,
        field: String,
        value: String,
    ): String {
        val formattedValue = formatTokenValue(value)
        val trimmedEnd = currentQuery.trimEnd()
        val barePrefix = "$field="
        if (trimmedEnd.endsWith(barePrefix, ignoreCase = true)) {
            return "$trimmedEnd$formattedValue "
        }
        val predicate = "$barePrefix$formattedValue"
        if (trimmedEnd.isEmpty()) return "$predicate "
        val needsLeadingSpace = !trimmedEnd.endsWith("(") && !trimmedEnd.endsWith("-")
        return if (needsLeadingSpace) "$trimmedEnd $predicate " else "$trimmedEnd$predicate "
    }

    internal fun formatTokenValue(value: String): String {
        val needsQuotes =
            value.isEmpty() ||
                value.any { ch ->
                    ch.isWhitespace() ||
                        ch == '(' ||
                        ch == ')' ||
                        ch == '"' ||
                        ch == '=' ||
                        ch == '<' ||
                        ch == '>'
                }
        if (!needsQuotes) return value
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }

    private fun lex(input: String): LexResult {
        val tokens = ArrayList<Token>()
        var i = 0
        val n = input.length
        while (i < n) {
            val c = input[i]
            if (c.isWhitespace()) {
                i++
                continue
            }
            val prevKind = tokens.lastOrNull()?.kind
            when {
                c == '(' -> {
                    tokens.add(Token(TokenKind.LPAREN, "(", i))
                    i++
                }
                c == ')' -> {
                    tokens.add(Token(TokenKind.RPAREN, ")", i))
                    i++
                }
                c == '>' && i + 1 < n && input[i + 1] == '=' -> {
                    tokens.add(Token(TokenKind.OP, ">=", i))
                    i += 2
                }
                c == '<' && i + 1 < n && input[i + 1] == '=' -> {
                    tokens.add(Token(TokenKind.OP, "<=", i))
                    i += 2
                }
                c == '>' || c == '<' || c == '=' -> {
                    tokens.add(Token(TokenKind.OP, c.toString(), i))
                    i++
                }
                c == '-' && prevKind != TokenKind.OP -> {
                    tokens.add(Token(TokenKind.MINUS, "-", i))
                    i++
                }
                c == '"' -> {
                    val start = i
                    i++
                    val sb = StringBuilder()
                    var closed = false
                    while (i < n) {
                        val ch = input[i]
                        if (ch == '\\' && i + 1 < n) {
                            sb.append(input[i + 1])
                            i += 2
                        } else if (ch == '"') {
                            closed = true
                            i++
                            break
                        } else {
                            sb.append(ch)
                            i++
                        }
                    }
                    if (!closed) {
                        return LexResult.Error("Unterminated quote", start)
                    }
                    tokens.add(Token(TokenKind.QUOTED, sb.toString(), start))
                }
                else -> {
                    val start = i
                    while (i < n && !isDelimiter(input[i])) {
                        i++
                    }
                    tokens.add(Token(TokenKind.WORD, input.substring(start, i), start))
                }
            }
        }
        return LexResult.Tokens(tokens)
    }

    private fun isDelimiter(c: Char): Boolean =
        c.isWhitespace() || c == '(' || c == ')' || c == '"' || c == '=' || c == '<' || c == '>'

    private class Parser(
        private val tokens: List<Token>,
        private val inputLength: Int,
    ) {
        private var pos = 0

        fun parseAll(): ParseResult {
            val result = parseOr()
            if (result is ParseResult.Error) return result
            val expr = (result as ParseResult.Success).expr
            if (!isAtEnd()) {
                val extra = peek()
                return ParseResult.Error("Unexpected '${extra.text}'", extra.offset)
            }
            return ParseResult.Success(expr)
        }

        private fun parseOr(): ParseResult {
            var leftRes = parseAnd()
            if (leftRes is ParseResult.Error) return leftRes
            var left = (leftRes as ParseResult.Success).expr
            while (!isAtEnd() && isKeyword("OR")) {
                val opTok = advance()
                if (isAtEnd() || peek().kind == TokenKind.RPAREN || isBinaryKeyword()) {
                    return ParseResult.Error("Expected a term after '${opTok.text}'", opTok.offset)
                }
                val rightRes = parseAnd()
                if (rightRes is ParseResult.Error) return rightRes
                left = CuratedFeedExpr.Or(left, (rightRes as ParseResult.Success).expr)
            }
            return ParseResult.Success(left)
        }

        private fun parseAnd(): ParseResult {
            var leftRes = parseNot()
            if (leftRes is ParseResult.Error) return leftRes
            var left = (leftRes as ParseResult.Success).expr
            while (!isAtEnd()) {
                if (isKeyword("AND")) {
                    val opTok = advance()
                    if (isAtEnd() || peek().kind == TokenKind.RPAREN || isBinaryKeyword()) {
                        return ParseResult.Error("Expected a term after '${opTok.text}'", opTok.offset)
                    }
                    val rightRes = parseNot()
                    if (rightRes is ParseResult.Error) return rightRes
                    left = CuratedFeedExpr.And(left, (rightRes as ParseResult.Success).expr)
                } else if (canStartPrimaryOrNot()) {
                    val rightRes = parseNot()
                    if (rightRes is ParseResult.Error) return rightRes
                    left = CuratedFeedExpr.And(left, (rightRes as ParseResult.Success).expr)
                } else {
                    break
                }
            }
            return ParseResult.Success(left)
        }

        private fun parseNot(): ParseResult {
            if (!isAtEnd() && (peek().kind == TokenKind.MINUS || isKeyword("NOT"))) {
                val tok = advance()
                if (isAtEnd() || peek().kind == TokenKind.RPAREN || isBinaryKeyword()) {
                    return ParseResult.Error("Expected a term after '${tok.text}'", tok.offset)
                }
                val innerRes = parseNot()
                if (innerRes is ParseResult.Error) return innerRes
                return ParseResult.Success(CuratedFeedExpr.Not((innerRes as ParseResult.Success).expr))
            }
            return parsePrimary()
        }

        private fun parsePrimary(): ParseResult {
            if (isAtEnd()) {
                return ParseResult.Error("Expected a term", inputLength)
            }
            val tok = peek()
            return when (tok.kind) {
                TokenKind.LPAREN -> {
                    advance()
                    if (!isAtEnd() && peek().kind == TokenKind.RPAREN) {
                        return ParseResult.Error("Empty parentheses", tok.offset)
                    }
                    val inner = parseOr()
                    if (inner is ParseResult.Error) return inner
                    if (isAtEnd() || peek().kind != TokenKind.RPAREN) {
                        return ParseResult.Error("Missing closing ')'", tok.offset)
                    }
                    advance()
                    inner
                }
                TokenKind.RPAREN -> ParseResult.Error("Unexpected ')'", tok.offset)
                TokenKind.OP -> ParseResult.Error("Expected a field name before '${tok.text}'", tok.offset)
                TokenKind.MINUS -> ParseResult.Error("Unexpected '-'", tok.offset)
                TokenKind.QUOTED -> {
                    advance()
                    if (!isAtEnd() && peek().kind == TokenKind.OP) {
                        return ParseResult.Error("Field name cannot be quoted", tok.offset)
                    }
                    if (tok.text.isBlank()) {
                        return ParseResult.Error("Search term cannot be empty", tok.offset)
                    }
                    ParseResult.Success(CuratedFeedExpr.TextPredicate(QueryField.CONTAINS, tok.text))
                }
                TokenKind.WORD -> {
                    if (peekNext()?.kind == TokenKind.OP) {
                        parseFieldPredicate()
                    } else if (isBinaryKeyword()) {
                        ParseResult.Error("Unexpected operator '${tok.text}'", tok.offset)
                    } else {
                        advance()
                        ParseResult.Success(CuratedFeedExpr.TextPredicate(QueryField.CONTAINS, tok.text))
                    }
                }
            }
        }

        private fun parseFieldPredicate(): ParseResult {
            val fieldTok = advance()
            val opTok = advance()
            val field =
                resolveField(fieldTok.text)
                    ?: return ParseResult.Error(
                        "Unknown field '${fieldTok.text}'",
                        fieldTok.offset,
                    )
            val op =
                QueryOp.entries.firstOrNull { it.symbol == opTok.text }
                    ?: return ParseResult.Error("Unsupported operator '${opTok.text}'", opTok.offset)
            if (isAtEnd()) {
                return ParseResult.Error(
                    "Expected value after '${fieldTok.text}${opTok.text}'",
                    opTok.offset + opTok.text.length,
                )
            }
            val valTok = peek()
            if (valTok.kind != TokenKind.WORD && valTok.kind != TokenKind.QUOTED) {
                return ParseResult.Error(
                    "Expected value after '${fieldTok.text}${opTok.text}'",
                    valTok.offset,
                )
            }
            if (valTok.kind == TokenKind.WORD &&
                (
                    valTok.text.equals("AND", ignoreCase = true) ||
                        valTok.text.equals("OR", ignoreCase = true) ||
                        valTok.text.equals("NOT", ignoreCase = true)
                )
            ) {
                return ParseResult.Error(
                    "Expected value after '${fieldTok.text}${opTok.text}'",
                    valTok.offset,
                )
            }
            advance()
            if (valTok.text.isBlank()) {
                return ParseResult.Error("Value for '${fieldTok.text}' cannot be empty", valTok.offset)
            }
            return buildPredicate(field, op, valTok.text, opTok.offset, valTok.offset)
        }

        private fun buildPredicate(
            field: QueryField,
            op: QueryOp,
            value: String,
            opOffset: Int,
            valOffset: Int,
        ): ParseResult =
            when (field) {
                QueryField.DATE -> parseDatePredicate(field, op, value, valOffset)
                QueryField.AFTER, QueryField.BEFORE -> {
                    if (op != QueryOp.EQ) {
                        ParseResult.Error("Field '${field.key}' only supports '='", opOffset)
                    } else {
                        val effectiveOp = if (field == QueryField.AFTER) QueryOp.GE else QueryOp.LT
                        parseDatePredicate(field, effectiveOp, value, valOffset)
                    }
                }
                QueryField.AGE -> parseAgePredicate(op, value, valOffset)
                else -> {
                    if (op != QueryOp.EQ) {
                        ParseResult.Error("Field '${field.key}' only supports '='", opOffset)
                    } else {
                        ParseResult.Success(CuratedFeedExpr.TextPredicate(field, value))
                    }
                }
            }

        private fun parseDatePredicate(
            field: QueryField,
            op: QueryOp,
            raw: String,
            offset: Int,
        ): ParseResult {
            val trimmed = raw.trim()
            if (!ISO_DATE_PATTERN.matches(trimmed)) {
                return ParseResult.Error("Invalid date '$raw' (expected YYYY-MM-DD)", offset)
            }
            val date =
                runCatching { LocalDate.parse(trimmed) }.getOrNull()
                    ?: return ParseResult.Error("Invalid date '$raw' (expected YYYY-MM-DD)", offset)
            val startMs =
                date
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()
            val nextMs =
                date
                    .plusDays(1)
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()
            return ParseResult.Success(
                CuratedFeedExpr.DatePredicate(
                    field = field,
                    op = op,
                    dayStartEpochMs = startMs,
                    nextDayStartEpochMs = nextMs,
                    rawDate = trimmed,
                ),
            )
        }

        private fun parseAgePredicate(
            op: QueryOp,
            raw: String,
            offset: Int,
        ): ParseResult {
            val trimmed = raw.trim()
            val match =
                AGE_PATTERN.matchEntire(trimmed)
                    ?: return ParseResult.Error("Invalid age '$raw' (expected e.g. 24h or 7d)", offset)
            val amount =
                match.groupValues[1].toLongOrNull()
                    ?: return ParseResult.Error("Invalid age '$raw'", offset)
            if (amount <= 0L) {
                return ParseResult.Error("Age must be greater than zero", offset)
            }
            val unitMs =
                when (match.groupValues[2].lowercase()) {
                    "m" -> MINUTE_MS
                    "h" -> HOUR_MS
                    "d" -> DAY_MS
                    "w" -> WEEK_MS
                    else -> return ParseResult.Error("Invalid age unit in '$raw'", offset)
                }
            val durationMs =
                runCatching { Math.multiplyExact(amount, unitMs) }.getOrNull()
                    ?: return ParseResult.Error("Age value too large: '$raw'", offset)
            return ParseResult.Success(CuratedFeedExpr.AgePredicate(op, durationMs, trimmed.lowercase()))
        }

        private fun resolveField(raw: String): QueryField? =
            when (raw.lowercase()) {
                "source" -> QueryField.SOURCE
                "topic" -> QueryField.TOPIC
                "contains" -> QueryField.CONTAINS
                "title" -> QueryField.TITLE
                "author" -> QueryField.AUTHOR
                "location" -> QueryField.LOCATION
                "lang", "language" -> QueryField.LANG
                "date" -> QueryField.DATE
                "after" -> QueryField.AFTER
                "before" -> QueryField.BEFORE
                "age" -> QueryField.AGE
                else -> null
            }

        private fun isAtEnd(): Boolean = pos >= tokens.size

        private fun peek(): Token = tokens[pos]

        private fun peekNext(): Token? = tokens.getOrNull(pos + 1)

        private fun advance(): Token = tokens[pos++]

        private fun isKeyword(word: String): Boolean {
            if (isAtEnd()) return false
            val tok = peek()
            return tok.kind == TokenKind.WORD &&
                tok.text.equals(word, ignoreCase = true) &&
                peekNext()?.kind != TokenKind.OP
        }

        private fun isBinaryKeyword(): Boolean = isKeyword("AND") || isKeyword("OR")

        private fun canStartPrimaryOrNot(): Boolean {
            if (isAtEnd()) return false
            val tok = peek()
            return when (tok.kind) {
                TokenKind.LPAREN, TokenKind.MINUS, TokenKind.QUOTED -> true
                TokenKind.WORD -> !isBinaryKeyword()
                TokenKind.RPAREN, TokenKind.OP -> false
            }
        }
    }

    private fun matchesText(
        pred: CuratedFeedExpr.TextPredicate,
        story: Story,
        articleExtrasByUrl: Map<String, ArticleExtra>,
    ): Boolean {
        val needle = pred.value.trim().lowercase()
        if (needle.isEmpty()) return false
        return when (pred.field) {
            QueryField.SOURCE -> matchesSource(story, needle)
            QueryField.TOPIC -> matchesTopic(story, needle)
            QueryField.CONTAINS -> matchesContains(story, needle, articleExtrasByUrl)
            QueryField.TITLE -> matchesTitle(story, needle)
            QueryField.AUTHOR -> matchesAuthor(story, needle, articleExtrasByUrl)
            QueryField.LOCATION -> matchesLocation(story, pred.value.trim(), needle)
            QueryField.LANG -> matchesLang(story, needle)
            QueryField.DATE, QueryField.AFTER, QueryField.BEFORE, QueryField.AGE -> false
        }
    }

    private fun matchesSource(
        story: Story,
        needle: String,
    ): Boolean =
        story.articles.any { article ->
            if (article.sourceId.lowercase().contains(needle)) return@any true
            val catalog = SourceCatalog.byId(article.sourceId)
            if (catalog != null) {
                if (catalog.name.lowercase().contains(needle)) return@any true
                val feedHost = extractHost(catalog.feedUrl)
                if (feedHost != null && feedHost.contains(needle)) return@any true
            }
            val articleHost = extractHost(article.url)
            articleHost != null && articleHost.contains(needle)
        }

    private fun matchesTopic(
        story: Story,
        needle: String,
    ): Boolean {
        val allowSubstring = needle.length >= 3
        val categoryHit =
            story.categories.any { cat ->
                val name = cat.name.lowercase()
                val label = cat.label.lowercase()
                name == needle ||
                    label == needle ||
                    (allowSubstring && (name.contains(needle) || label.contains(needle)))
            }
        if (categoryHit) return true
        return story.articles.any { article ->
            article.topics.any { rawTopic ->
                val t = rawTopic.trim().lowercase()
                t == needle || (allowSubstring && t.contains(needle))
            }
        }
    }

    private fun matchesContains(
        story: Story,
        needle: String,
        articleExtrasByUrl: Map<String, ArticleExtra>,
    ): Boolean {
        if (story.title.lowercase().contains(needle)) return true
        if (story.oneLiner?.lowercase()?.contains(needle) == true) return true
        return story.articles.any { article ->
            article.title.lowercase().contains(needle) ||
                article.keywords.any { it.lowercase().contains(needle) } ||
                articleExtrasByUrl[article.url]?.snippet?.lowercase()?.contains(needle) == true
        }
    }

    private fun matchesTitle(
        story: Story,
        needle: String,
    ): Boolean =
        story.title.lowercase().contains(needle) ||
            story.articles.any { it.title.lowercase().contains(needle) }

    private fun matchesAuthor(
        story: Story,
        needle: String,
        articleExtrasByUrl: Map<String, ArticleExtra>,
    ): Boolean =
        story.articles.any { article ->
            articleExtrasByUrl[article.url]?.byline?.lowercase()?.contains(needle) == true
        }

    private fun matchesLocation(
        story: Story,
        rawValue: String,
        needle: String,
    ): Boolean =
        story.articles.any { article ->
            val region = SourceCatalog.regionOf(article.sourceId)
            if (region != null) {
                if (region.lowercase().contains(needle) || LocalNews.matches(region, rawValue)) {
                    return@any true
                }
            }
            needle in US_LOCATION_ALIASES && NewsCategory.US in SourceCatalog.categoriesOf(article.sourceId)
        }

    private fun matchesLang(
        story: Story,
        needle: String,
    ): Boolean {
        val hasSubtag = '-' in needle || '_' in needle
        val normalizedNeedle = needle.replace('_', '-')
        val primaryNeedle = DeviceLanguages.primaryLanguage(normalizedNeedle)
        return story.articles.any { article ->
            val rawLang = article.language ?: SourceCatalog.byId(article.sourceId)?.language ?: return@any false
            val normalized = rawLang.trim().replace('_', '-').lowercase()
            if (hasSubtag) {
                normalized == normalizedNeedle
            } else {
                val primary = DeviceLanguages.primaryLanguage(normalized)
                (primaryNeedle != null && primary == primaryNeedle) || normalized == normalizedNeedle
            }
        }
    }

    private fun matchesDate(
        pred: CuratedFeedExpr.DatePredicate,
        story: Story,
    ): Boolean {
        val ts = storyTimestamp(story)
        if (ts <= 0L) return false
        return when (pred.op) {
            QueryOp.EQ -> ts >= pred.dayStartEpochMs && ts < pred.nextDayStartEpochMs
            QueryOp.GE -> ts >= pred.dayStartEpochMs
            QueryOp.LE -> ts < pred.nextDayStartEpochMs
            QueryOp.GT -> ts >= pred.nextDayStartEpochMs
            QueryOp.LT -> ts < pred.dayStartEpochMs
        }
    }

    private fun matchesAge(
        pred: CuratedFeedExpr.AgePredicate,
        story: Story,
        nowEpochMs: Long,
    ): Boolean {
        val ts = storyTimestamp(story)
        if (ts <= 0L) return false
        val ageMs = (nowEpochMs - ts).coerceAtLeast(0L)
        return when (pred.op) {
            QueryOp.LE, QueryOp.EQ -> ageMs <= pred.durationMs
            QueryOp.LT -> ageMs < pred.durationMs
            QueryOp.GE -> ageMs >= pred.durationMs
            QueryOp.GT -> ageMs > pred.durationMs
        }
    }

    private fun storyTimestamp(story: Story): Long =
        if (story.latestMillis > 0L) story.latestMillis else story.firstSeenMillis

    private fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val afterScheme =
            url.indexOf("://").let { idx ->
                if (idx >= 0) url.substring(idx + 3) else url
            }
        val hostPort =
            afterScheme
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
        val host = hostPort.substringBefore(':').lowercase()
        return host.removePrefix("www.").takeIf { it.isNotBlank() }
    }
}
