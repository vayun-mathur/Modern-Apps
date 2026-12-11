package com.vayunmathur.calculator.domain

import kotlin.math.E
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.acosh
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.atanh
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/** Degrees in a half circle — the radian/degree scale factor. */
private const val DEGREES_IN_HALF_CIRCLE = 180.0

/** Radicand of the golden ratio: phi = (1 + sqrt(5)) / 2. */
private const val PHI_RADICAND = 5.0

/** Factor scaling tau to pi: tau = 2 * pi. */
private const val TAU_FACTOR = 2.0

/** Maximum recursive-descent nesting depth before failing with [ExpressionError]. */
private const val MAX_PARSE_DEPTH = 256

/** Maximum expression length accepted by [Expression.parse] to guard against OOM/ANR. */
internal const val MAX_EXPRESSION_LENGTH = 2_000

/** Symbol chars that can start an implicit-multiplication factor (`2pi`, `2√x`, `2θ`). */
private val IMPLICIT_FACTOR_CHARS = setOf('√', 'π', 'θ')

/** Function names evaluated by [Expression.Call.evalTrig]. */
private val TRIG_FUNCTIONS = setOf("sin", "cos", "tan", "asin", "acos", "atan", "sec", "csc", "cot")

/** Function names evaluated by [Expression.Call.evalHyperbolic]. */
private val HYPERBOLIC_FUNCTIONS = setOf("sinh", "cosh", "tanh", "asinh", "acosh", "atanh")

/** Single-argument function names evaluated by [Expression.Call.evalSingle]. */
private val SINGLE_ARG_FUNCTIONS =
    setOf("sqrt", "√", "cbrt", "exp", "ln", "log2", "floor", "ceil", "round", "sign", "gamma", "fact")

/** Two-argument function names evaluated by [Expression.Call.evalPair]. */
private val PAIR_FUNCTIONS = setOf("root", "mod", "atan2", "ncr", "npr", "gcd", "lcm")

/** Reserved lowercase names that can never be assigned as variables. */
private val RESERVED_VARIABLE_NAMES =
    setOf("theta", "ans", "pi", "tau", "phi", "abs", "log", "max", "min") +
        TRIG_FUNCTIONS +
        HYPERBOLIC_FUNCTIONS +
        SINGLE_ARG_FUNCTIONS +
        PAIR_FUNCTIONS

/** Whether trigonometric functions interpret/return angles in degrees or radians. */
enum class AngleMode { RADIANS, DEGREES }

/** Thrown when an expression cannot be tokenised or parsed. */
class ExpressionError(
    message: String,
) : Exception(message)

/** Values supplied at evaluation time: the free variable, angle mode, last answer and named variables. */
class EvalContext(
    val variable: Double,
    val angle: AngleMode,
    val ans: Double,
    val variables: Map<String, Quantity> = emptyMap(),
)

/**
 * A parsed, reusable mathematical expression. Parsing happens once (via [parse]); the
 * tree can be [eval]'d many times with different values of the free variable (`x` for
 * Cartesian graphs, `θ`/`t` for polar), which keeps graphing and analysis cheap.
 *
 * Supported: `+ - * / ^ %`, unary minus, postfix `!` (factorial, via the gamma
 * function), implicit multiplication (`2x`, `3(x+1)`, `2sin(x)`), `|x|` bars,
 * scientific notation (`1.5E3`), the constants `pi`/`π`/`e`/`tau`/`phi`, the free
 * variable (`x`/`t`/`θ`/`theta`), `ans` (previous answer), named variables supplied
 * at parse/eval time (see [Expression.parse]), a large unary-function
 * library, and multi-argument functions: `log(b,x)`, `root(n,x)`, `nCr(n,r)`,
 * `nPr(n,r)`, `mod(a,b)`, `gcd(a,b)`, `lcm(a,b)`, `atan2(y,x)`, `max(…)`, `min(…)`.
 */
class Expression private constructor(
    private val root: Node,
) {
    /**
     * Evaluate for a given free-variable value, [angle] mode and [ans], returning the numeric
     * magnitude only ([Quantity.baseValue], so an absolute temperature is its kelvin).
     * Preserves the graphing path and every dimensionless caller: for a
     * dimensionless expression this is exactly the number, so nothing downstream changes.
     */
    fun eval(
        variable: Double = 0.0,
        angle: AngleMode = AngleMode.RADIANS,
        ans: Double = 0.0,
        variables: Map<String, Quantity> = emptyMap(),
    ): Double = evalQuantity(variable, angle, ans, variables).baseValue

    /** Evaluate to a full [Quantity], carrying units through the calculation. */
    fun evalQuantity(
        variable: Double = 0.0,
        angle: AngleMode = AngleMode.RADIANS,
        ans: Double = 0.0,
        variables: Map<String, Quantity> = emptyMap(),
    ): Quantity = root.eval(EvalContext(variable, angle, ans, variables))

    /** Parses expression text into an [Expression]. */
    companion object {
        /**
         * Parses [input]. Identifiers in [knownVariables] (matched case-sensitively:
         * variable names are lowercase-only, so an uppercase letter is never a
         * variable reference) become named-variable references resolved from the map
         * passed at evaluation time; any other unknown identifier still fails, so graph
         * expressions and other callers that pass no names keep their current error
         * behaviour.
         */
        fun parse(
            input: String,
            knownVariables: Set<String> = emptySet(),
        ): Expression =
            Expression(
                Parser(
                    input,
                    knownVariables.filter { isVariableNameAvailable(it) }.toSet(),
                ).parse(),
            )

        /**
         * Single letters that can never be calculator variables, derived
         * from the engine's own reserved meanings — not an invented list:
         * `e` (Euler's constant in [Parser.parseIdentifier]), `x`/`t` (the
         * free variable, also `theta`), plus every single-letter token or
         * alias in [UnitRegistry.parseTokens] whose exact spelling is
         * lowercase (the parser's unit table is case-sensitive and variable
         * names are lowercase-only, so only a lowercase unit spelling can
         * collide with a variable: `c` Celsius alias, `g` gram, `h` hour,
         * `k` kelvin alias, `l` litre alias, `m` metre, `s` second). A
         * letter whose only reserved spelling is capital (`A` ampere, `B`
         * byte, `F` farad, `J` joule, `N` newton, `V` volt, `W` watt) stays
         * assignable in lowercase because `a` and `A` are different symbols:
         * the lowercase letter is a variable, the capital is the unit. A
         * prohibited letter keeps its original meaning everywhere; it is
         * never shadowed by a variable, in the calculator tab or anywhere else.
         */
        val prohibitedSingleLetterVariableNames: Set<String> =
            buildSet {
                add("e")
                add("t")
                add("x")
                for (key in UnitRegistry.parseTokens.keys) {
                    if (key.length == 1 && key[0] in 'a'..'z') add(key)
                }
            }

        /**
         * The single-letter variables the variable dropup offers: every
         * letter `a`–`z` except [prohibitedSingleLetterVariableNames].
         * Every entry passes [isVariableNameAvailable].
         */
        val assignableVariableNames: List<String> =
            ('a'..'z').map { it.toString() }.filter { it !in prohibitedSingleLetterVariableNames }

        /**
         * Whether [name] may be assigned as a calculator variable: a plain
         * lowercase identifier that is not reserved — a prohibited single
         * letter (see [prohibitedSingleLetterVariableNames]), the multi-letter
         * constants (`pi`/`tau`/`phi`/`theta`), `ans`, a function name, or
         * a multi-letter unit token. Variable names are lowercase-only: any
         * uppercase letter makes [name] unavailable, because an uppercase
         * letter in an expression is a unit symbol (or constant/function
         * spelling), never a variable. Any other lowercase single letter
         * is allowed.
         */
        fun isVariableNameAvailable(name: String): Boolean {
            if (!isLowercaseIdentifier(name)) return false
            if (name in prohibitedSingleLetterVariableNames || name in RESERVED_VARIABLE_NAMES) return false
            return name.length == 1 || name !in UnitRegistry.parseTokens
        }

        private fun isLowercaseIdentifier(name: String): Boolean {
            val first = name.firstOrNull() ?: return false
            val validStart = first.isLetter() || first == '_'
            return validStart && name.all { it.isLetterOrDigit() || it == '_' } && name == name.lowercase()
        }

        internal fun resolveBuiltinSymbol(name: String): Node? =
            when (name) {
                "x", "t", "theta" -> Var
                "ans" -> Ans
                "pi" -> Num(PI)
                "tau" -> Num(TAU_FACTOR * PI)
                "e" -> Num(E)
                "phi" -> Num((1 + sqrt(PHI_RADICAND)) / 2)
                else -> null
            }
    }

    // ---- AST ----

    internal sealed interface Node {
        fun eval(ctx: EvalContext): Quantity
    }

    private class Num(
        val value: Double,
    ) : Node {
        override fun eval(ctx: EvalContext) = Quantity.scalar(value)
    }

    private object Var : Node {
        override fun eval(ctx: EvalContext) = Quantity.scalar(ctx.variable)
    }

    private object Ans : Node {
        override fun eval(ctx: EvalContext) = Quantity.scalar(ctx.ans)
    }

    /** A user-assigned variable (e.g. `a` from a `a = 5` line), resolved at evaluation time. */
    private class NamedVar(
        val name: String,
    ) : Node {
        override fun eval(ctx: EvalContext): Quantity =
            ctx.variables[name] ?: throw ExpressionError("Unknown symbol '$name'")
    }

    private class UnitNode(
        val unit: UnitDef,
    ) : Node {
        override fun eval(ctx: EvalContext) = Quantity(unit.factorToBase, unit.dimension, unit.offsetK)
    }

    /** An absolute point in time, written `#<epochSeconds>` (inserted by the date/time pickers). */
    private class InstantLit(
        val epochSeconds: Double,
    ) : Node {
        override fun eval(ctx: EvalContext) = Quantity(epochSeconds, Dimension.TIME, instant = true)
    }

    private class Neg(
        val operand: Node,
    ) : Node {
        override fun eval(ctx: EvalContext) = -operand.eval(ctx)
    }

    private class Fact(
        val operand: Node,
        val count: Int = 1,
    ) : Node {
        override fun eval(ctx: EvalContext): Quantity {
            var current = operand.eval(ctx).requireScalar("Factorial")
            repeat(count) { current = factorial(current) }
            return Quantity.scalar(current)
        }
    }

    /**
     * Left-associative binary chain (`a + b - c`, `a * b / c`) evaluated iteratively so long
     * flat expressions never build deep left-skewed ASTs that overflow the stack during [eval].
     */
    private class BinaryChain(
        val first: Node,
        val steps: List<Pair<Char, Node>>,
    ) : Node {
        override fun eval(ctx: EvalContext): Quantity {
            var acc = first.eval(ctx)
            for ((op, rhs) in steps) {
                acc = applyBinary(op, acc, rhs.eval(ctx))
            }
            return acc
        }
    }

    private class Binary(
        val op: Char,
        val left: Node,
        val right: Node,
    ) : Node {
        override fun eval(ctx: EvalContext): Quantity = applyBinary(op, left.eval(ctx), right.eval(ctx))
    }

    private class Call(
        val name: String,
        val args: List<Node>,
    ) : Node {
        override fun eval(ctx: EvalContext): Quantity {
            // `abs` is the one function that keeps its argument's dimension; everything else is
            // defined on plain numbers, so its arguments must be dimensionless.
            if (name == "abs") {
                if (args.size != 1) throw ExpressionError("abs expects 1 argument")
                return args[0].eval(ctx).abs()
            }
            val a = args.map { it.eval(ctx).requireScalar(name) }
            return Quantity.scalar(evaluateScalar(a, ctx.angle))
        }

        /** Dispatch a dimensionless call to its function group. */
        private fun evaluateScalar(
            a: List<Double>,
            angle: AngleMode,
        ): Double =
            when {
                name in TRIG_FUNCTIONS -> evalTrig(singleArg(a), angle)
                name in HYPERBOLIC_FUNCTIONS -> evalHyperbolic(singleArg(a))
                name in SINGLE_ARG_FUNCTIONS -> evalSingle(singleArg(a))
                name in PAIR_FUNCTIONS -> evalPair(a, angle)
                name == "log" -> if (a.size == 2) ln(a[1]) / ln(a[0]) else log10(singleArg(a))
                name == "max" -> a.maxOrNull() ?: throw ExpressionError("max expects at least 1 argument")
                name == "min" -> a.minOrNull() ?: throw ExpressionError("min expects at least 1 argument")
                else -> throw ExpressionError("Unknown function '$name'")
            }

        private fun singleArg(a: List<Double>): Double {
            if (a.size != 1) throw ExpressionError("$name expects 1 argument")
            return a[0]
        }

        private fun toRad(
            v: Double,
            angle: AngleMode,
        ) = if (angle == AngleMode.DEGREES) v * PI / DEGREES_IN_HALF_CIRCLE else v

        private fun fromRad(
            v: Double,
            angle: AngleMode,
        ) = if (angle == AngleMode.DEGREES) v * DEGREES_IN_HALF_CIRCLE / PI else v

        private fun evalTrig(
            x: Double,
            angle: AngleMode,
        ): Double =
            when (name) {
                "sin" -> sin(toRad(x, angle))
                "cos" -> cos(toRad(x, angle))
                "tan" -> tan(toRad(x, angle))
                "asin" -> fromRad(asin(x), angle)
                "acos" -> fromRad(acos(x), angle)
                "atan" -> fromRad(atan(x), angle)
                "sec" -> 1.0 / cos(toRad(x, angle))
                "csc" -> 1.0 / sin(toRad(x, angle))
                else -> 1.0 / tan(toRad(x, angle)) // "cot"
            }

        private fun evalHyperbolic(x: Double): Double =
            when (name) {
                "sinh" -> sinh(x)
                "cosh" -> cosh(x)
                "tanh" -> tanh(x)
                "asinh" -> asinh(x)
                "acosh" -> acosh(x)
                else -> atanh(x) // "atanh"
            }

        private fun evalSingle(x: Double): Double =
            when (name) {
                "sqrt", "√" -> sqrt(x)
                "cbrt" -> cbrt(x)
                "exp" -> exp(x)
                "ln" -> ln(x)
                "log2" -> log2(x)
                "floor" -> floor(x)
                "ceil" -> ceil(x)
                "round" -> round(x)
                "sign" -> sign(x)
                "gamma" -> gamma(x)
                else -> factorial(x) // "fact"
            }

        private fun evalPair(
            a: List<Double>,
            angle: AngleMode,
        ): Double {
            require2(a)
            return when (name) {
                "root" -> realRoot(a[0], a[1])
                "mod" -> a[0] % a[1]
                "atan2" -> fromRad(atan2(a[0], a[1]), angle)
                "ncr" -> combinations(a[0], a[1])
                "npr" -> permutations(a[0], a[1])
                "gcd" -> gcd(a[0], a[1])
                else -> lcm(a[0], a[1]) // "lcm"
            }
        }

        private fun require2(a: List<Double>) {
            if (a.size != 2) throw ExpressionError("$name expects 2 arguments")
        }
    }

    /**
     * Recursive-descent parser. Precedence (low → high):
     * expr → term (('+'|'-') term)*
     * term → factor (('*'|'/'|'%'|implicit) factor)*
     * factor → ('+'|'-') factor | power
     * power → postfix ('^' factor)?          (right associative)
     * postfix → primary ('!')*                (factorial)
     * primary → number | const | var | ans | func '(' args ')' | '(' expr ')' | '|' expr '|'
     */
    private class Parser(
        input: String,
        private val knownVariables: Set<String> = emptySet(),
    ) {
        private val src = input
        private var pos = 0

        /** How many `|…|` pairs enclose the position being parsed. See [parseTerm]. */
        private var barDepth = 0

        /** Recursion depth guard to turn pathological nesting into [ExpressionError] instead of StackOverflowError. */
        private var depth = 0

        private inline fun <T> withDepth(block: () -> T): T {
            if (++depth > MAX_PARSE_DEPTH) throw ExpressionError("Expression too deeply nested")
            return try {
                block()
            } finally {
                depth--
            }
        }

        fun parse(): Node {
            if (src.length > MAX_EXPRESSION_LENGTH) {
                throw ExpressionError("Expression too long (max $MAX_EXPRESSION_LENGTH characters)")
            }
            val node = parseExpr()
            skipSpaces()
            if (pos < src.length) throw ExpressionError("Unexpected '${src[pos]}'")
            return node
        }

        private fun skipSpaces() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? {
            skipSpaces()
            return if (pos < src.length) src[pos] else null
        }

        private fun parseExpr(): Node {
            val first = parseTerm()
            val steps = mutableListOf<Pair<Char, Node>>()
            while (true) {
                val c = peek()
                if (c != '+' && c != '-') break
                pos++
                steps.add(c to parseTerm())
            }
            return if (steps.isEmpty()) first else BinaryChain(first, steps)
        }

        private fun parseTerm(): Node {
            val first = parseFactor()
            val steps = mutableListOf<Pair<Char, Node>>()
            while (true) {
                val step = parseTermStep() ?: break
                steps.add(step)
            }
            return if (steps.isEmpty()) first else BinaryChain(first, steps)
        }

        /** One multiplicative step, or null when the term ends. */
        private fun parseTermStep(): Pair<Char, Node>? {
            val c = peek() ?: return null
            // '|' is ambiguous: it both opens and closes. Inside a pair of bars the
            // next '|' is the closing one, so stop and let parsePrimary consume it.
            // Treating it as the start of another factor made every |x| expression
            // recurse into an unterminated bar and throw.
            if (c == '|' && barDepth > 0) return null
            val op =
                when (c) {
                    '*', '/', '%' -> {
                        pos++
                        c
                    }
                    // Implicit multiplication: value directly followed by a group/name.
                    '(', '|' -> '*'
                    else -> if (isImplicitFactorStart(c)) '*' else return null
                }
            return op to if (op == '/' || op == '%') parseDivisor() else parseFactor()
        }

        /**
         * The right operand of `/` or `%`: a factor plus any unit directly following it.
         * A number and its unit are one quantity (`2h` is two hours), so that unit belongs
         * to the divisor — letting the term loop take it instead implicit-multiplies the
         * whole quotient, which made `10m/2h` metres-times-hours rather than metres-per-hour
         * and `10m%3m` an area rather than a length. Only units bind this way: a following
         * variable, group or function stays a term-level implicit factor, so `1/2x` and
         * `6/2(1+2)` keep their left-to-right meaning.
         */
        private fun parseDivisor(): Node {
            val first = parseFactor()
            val steps = mutableListOf<Pair<Char, Node>>()
            while (isUnitAhead()) steps.add('*' to parseFactor())
            return if (steps.isEmpty()) first else BinaryChain(first, steps)
        }

        /** Whether the next token is a unit spelling (not a call to a like-named function). */
        private fun isUnitAhead(): Boolean {
            var i = pos
            while (i < src.length && src[i].isWhitespace()) i++
            if (i >= src.length || !src[i].isLetter()) return false
            val start = i
            while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_')) i++
            if (src.substring(start, i) !in UnitRegistry.parseTokens) return false
            while (i < src.length && src[i].isWhitespace()) i++
            return i >= src.length || src[i] != '('
        }

        /** Whether [c] can start an implicit-multiplication factor (`2x`, `2√x`, `2θ`). */
        private fun parseFactor(): Node =
            withDepth {
                val c = peek()
                if (c == '+') {
                    pos++
                    return@withDepth parseFactor()
                }
                if (c == '-') {
                    pos++
                    return@withDepth Neg(parseFactor())
                }
                parsePower()
            }

        private fun parsePower(): Node {
            val base = parsePostfix()
            if (peek() == '^') {
                pos++
                return Binary('^', base, parseFactor()) // right associative; -x^2 = -(x^2)
            }
            return base
        }

        private fun parsePostfix(): Node {
            val node = parsePrimary()
            var factCount = 0
            while (peek() == '!') {
                pos++
                factCount++
            }
            return if (factCount == 0) node else Fact(node, factCount)
        }

        private fun parsePrimary(): Node {
            val c = peek() ?: throw ExpressionError("Unexpected end of expression")
            when {
                c == '(' -> return parseParenGroup()
                c == '|' -> return parseBarGroup()
                c.isDigit() || c == '.' -> return parseNumber()
                c == '#' -> return parseInstant()
                c.isLetter() || c in IMPLICIT_FACTOR_CHARS -> return parseIdentifier()
                else -> throw ExpressionError("Unexpected '$c'")
            }
        }

        /** Parse `(…)`, the opening paren already peeked but not consumed. */
        private fun parseParenGroup(): Node =
            withDepth {
                pos++
                val inner = parseExpr()
                if (peek() != ')') throw ExpressionError("Missing ')'")
                pos++
                inner
            }

        /** Parse `|…|`, the opening bar already peeked but not consumed. */
        private fun parseBarGroup(): Node =
            withDepth {
                pos++
                barDepth++
                val inner = parseExpr()
                if (peek() != '|') throw ExpressionError("Missing '|'")
                pos++
                barDepth--
                Call("abs", listOf(inner))
            }

        /** Parse a `#<epochSeconds>` date literal (the `#` has been peeked, not consumed). */
        private fun parseInstant(): Node {
            pos++ // consume '#'
            val start = pos
            if (pos < src.length && src[pos] == '-') pos++
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
            val text = src.substring(start, pos)
            val value = text.toDoubleOrNull() ?: throw ExpressionError("Invalid date literal '$text'")
            return InstantLit(value)
        }

        private fun parseNumber(): Node {
            skipSpaces()
            val start = pos
            consumeMantissa()
            consumeExponent()
            val text = src.substring(start, pos)
            val value = text.toDoubleOrNull() ?: throw ExpressionError("Invalid number '$text'")
            return Num(value)
        }

        /** Integer digits plus at most one fraction part. */
        private fun consumeMantissa() {
            consumeDigits()
            if (pos < src.length && src[pos] == '.') {
                pos++
                consumeDigits()
            }
        }

        private fun consumeDigits() {
            while (pos < src.length && src[pos].isDigit()) pos++
        }

        /** Uppercase-'E' scientific exponent; lowercase 'e' is Euler's constant. */
        private fun consumeExponent() {
            if (pos >= src.length || src[pos] != 'E') return
            val save = pos
            pos++
            if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
            if (pos < src.length && src[pos].isDigit()) {
                consumeDigits()
            } else {
                pos = save // not an exponent after all
            }
        }

        private fun parseIdentifier(): Node {
            skipSpaces()
            parseLeadingSymbol()?.let { return it }
            val start = pos
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_')) pos++
            val raw = src.substring(start, pos)
            val name = raw.lowercase()
            // A known (assignable) variable wins over other single-word
            // meanings in variable position, matched case-sensitively:
            // variable names are lowercase-only, so only an exactly
            // lowercase spelling can be a variable reference and an
            // uppercase letter always keeps its unit/constant meaning
            // (`a` the variable vs `A` ampere, even when `a` is assigned).
            // Only the calculator tab ever passes known variables, and
            // only names it has actually assigned; [parse] filters
            // prohibited single letters out of the known set, so `e`/`x`/`t`
            // and lowercase unit spellings such as `g`/`m` always keep their
            // original meaning, and graph/widget/intent parses (no known
            // variables) are unchanged.
            if (raw in knownVariables && peek() != '(') return NamedVar(raw)
            return resolveBuiltinSymbol(name) ?: parseFunctionOrUnit(raw, name)
        }

        private fun parseLeadingSymbol(): Node? =
            when (src[pos]) {
                '√' -> {
                    pos++
                    Call("sqrt", listOf(parseFactor()))
                }
                'π' -> {
                    pos++
                    Num(PI)
                }
                'θ' -> {
                    pos++
                    Var
                }
                else -> null
            }

        private fun parseFunctionOrUnit(
            raw: String,
            name: String,
        ): Node {
            if (peek() != '(') {
                // Not a function call: try the unit registry (case-sensitively, so `mm`
                // and `Mm` differ) before giving up.
                val unit = UnitRegistry.parseTokens[raw]
                if (unit != null) return UnitNode(unit)
                throw ExpressionError("Unknown symbol '$raw'")
            }
            pos++
            val args = parseArgs()
            if (peek() != ')') throw ExpressionError("Missing ')' after $name")
            pos++
            return Call(name, args)
        }

        private fun parseArgs(): List<Node> {
            val args = mutableListOf<Node>()
            if (peek() == ')') return args
            args.add(parseExpr())
            while (peek() == ',') {
                pos++
                args.add(parseExpr())
            }
            return args
        }
    }
}

// ---- Special functions shared by the AST ----

/** Whether [c] can start an implicit-multiplication factor (`2x`, `2√x`, `2θ`). */
private fun isImplicitFactorStart(c: Char): Boolean = c.isLetter() || c in IMPLICIT_FACTOR_CHARS

/** Apply one binary operator to two evaluated quantities. */
private fun applyBinary(
    op: Char,
    a: Quantity,
    b: Quantity,
): Quantity =
    when (op) {
        '+' -> a + b
        '-' -> a - b
        '*' -> a * b
        '/' -> a / b
        '%' -> a % b
        '^' -> a.pow(b)
        else -> throw ExpressionError("Unknown operator '$op'")
    }

/** Unwrap a [Quantity] that must be dimensionless, or fail with a clear message. */
private fun Quantity.requireScalar(context: String): Double {
    if (!isDimensionless) throw ExpressionError("$context requires a dimensionless value")
    return value
}
