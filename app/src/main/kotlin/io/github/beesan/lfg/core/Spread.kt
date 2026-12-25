// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import java.util.Locale

/** A set of times in short: how many, the middle one, the one 95 in 100 are no longer than, and the longest. */
data class Spread(val count: Int, val median: Double, val p95: Double, val worst: Double) {
    /** "612 / 690 / 701": middle, 95 in 100, worst. */
    fun text(decimals: Int = 0): String = listOf(median, p95, worst).joinToString(" / ") { "%.${decimals}f".format(Locale.ROOT, it) }

    companion object {
        /**
         * Null for no times. The 95th percentile is one of the times measured (the nearest rank), not one
         * worked out between two: of fewer than twenty it is the longest.
         */
        fun of(times: List<Double>): Spread? {
            if (times.isEmpty()) return null
            val sorted = times.sorted()
            val n = sorted.size
            val median = if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2
            // In whole numbers, so that no rounding moves the rank by one.
            return Spread(n, median, sorted[(95 * n + 99) / 100 - 1], sorted.last())
        }
    }
}
