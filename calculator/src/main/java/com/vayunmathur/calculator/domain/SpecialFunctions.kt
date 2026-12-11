package com.vayunmathur.calculator.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/** Lanczos reflection cutoff and half-offset (gamma parameter g = 7, so g + 1/2). */
private const val LANCZOS_HALF = 0.5

/** Lanczos series parameter g, balancing convergence against coefficient growth. */
private const val LANCZOS_G = 7.0

/** Largest n computed with an exact iterative product; beyond it gamma takes over. */
private const val MAX_EXACT_FACTORIAL = 170.0

/** Smallest factor in the exact iterative factorial product. */
private const val FACTORIAL_FIRST_FACTOR = 2.0

/** Maximum exact integer representable in IEEE-754 Double (`2^53`). */
private const val MAX_EXACT_DOUBLE_INT = 9_007_199_254_740_992.0

/** Lanczos series coefficients for g = 7 (nine-term expansion). */
private val LANCZOS_COEFFICIENTS =
    doubleArrayOf(
        0.99999999999980993,
        676.5203681218851,
        -1259.1392167224028,
        771.32342877765313,
        -176.61502916214059,
        12.507343278686905,
        -0.13857109526572012,
        9.9843695780195716e-6,
        1.5056327351493116e-7,
    )

/** Lanczos approximation of the gamma function (valid across the reals except poles). */
internal fun gamma(x: Double): Double {
    if (!x.isFinite()) return if (x == Double.POSITIVE_INFINITY) Double.POSITIVE_INFINITY else Double.NaN
    if (x <= 0.0 && x == floor(x)) return Double.NaN
    if (x < LANCZOS_HALF) return PI / (sin(PI * x) * gamma(1 - x))
    val z = x - 1
    var a = LANCZOS_COEFFICIENTS[0]
    val t = z + LANCZOS_G + LANCZOS_HALF
    for (i in 1 until LANCZOS_COEFFICIENTS.size) a += LANCZOS_COEFFICIENTS[i] / (z + i)
    return sqrt(2 * PI) * t.pow(z + LANCZOS_HALF) * exp(-t) * a
}

/** Factorial via gamma so non-integers work too; exact for small non-negative integers. */
internal fun factorial(n: Double): Double {
    if (n < 0 && n == floor(n)) return Double.NaN
    if (n == floor(n) && n <= MAX_EXACT_FACTORIAL) return exactFactorial(n.toInt())
    return gamma(n + 1)
}

/** Exact integer product `1·2·…·n` for small n. */
private fun exactFactorial(n: Int): Double {
    var result = 1.0
    var i = FACTORIAL_FIRST_FACTOR.toInt()
    while (i <= n) {
        result *= i
        i++
    }
    return result
}

/**
 * The real [n]th root of [x]. `x.pow(1/n)` is NaN for every negative [x], but an
 * odd-integer root of a negative number is real (`root(3, -8) = -2`, matching `cbrt`);
 * even and non-integer roots of negatives stay NaN.
 */
internal fun realRoot(
    n: Double,
    x: Double,
): Double = if (x < 0 && n == floor(n) && n % 2 != 0.0) -((-x).pow(1.0 / n)) else x.pow(1.0 / n)

/** Whether [x] is a finite non-negative integer representable without fractional part. */
private fun isNonNegativeInteger(x: Double): Boolean = x.isFinite() && x >= 0.0 && x == floor(x)

/** Whether [x] is finite and within IEEE-754 Double's exact integer range (`2^53`). */
private fun isExactDoubleInt(x: Double): Boolean = x.isFinite() && abs(x) <= MAX_EXACT_DOUBLE_INT

internal fun combinations(
    n: Double,
    r: Double,
): Double {
    if (isNonNegativeInteger(n) && isNonNegativeInteger(r)) {
        if (r > n) return 0.0
        val k = minOf(r, n - r)
        if (k <= 10_000.0) {
            var res = 1.0
            var i = 1.0
            while (i <= k) {
                res = res * (n - k + i) / i
                if (!res.isFinite()) return res
                i += 1.0
            }
            return res
        }
    }
    return factorial(n) / (factorial(r) * factorial(n - r))
}

internal fun permutations(
    n: Double,
    r: Double,
): Double {
    if (isNonNegativeInteger(n) && isNonNegativeInteger(r)) {
        if (r > n) return 0.0
        if (r <= 10_000.0) {
            var res = 1.0
            var i = 0.0
            while (i < r) {
                res *= (n - i)
                if (!res.isFinite()) return res
                i += 1.0
            }
            return res
        }
    }
    return factorial(n) / factorial(n - r)
}

internal fun gcd(
    a: Double,
    b: Double,
): Double {
    if (!isExactDoubleInt(a) || !isExactDoubleInt(b)) {
        return Double.NaN
    }
    var x = abs(round(a)).toLong()
    var y = abs(round(b)).toLong()
    while (y != 0L) {
        val t = y
        y = x % y
        x = t
    }
    return x.toDouble()
}

internal fun lcm(
    a: Double,
    b: Double,
): Double {
    val g = gcd(a, b)
    return if (g == 0.0) 0.0 else abs(round(a) * round(b)) / g
}
