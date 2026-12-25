// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * Where the time goes. Each named step keeps how often it ran, its mean and
 * its worst; [report] gives them as one line and starts again. It costs two
 * clock reads a step, so it stays in.
 */
object Perf {
    class Step {
        var count = 0L
        var totalNs = 0L
        var maxNs = 0L
    }

    val steps = LinkedHashMap<String, Step>()

    /** Every time a step took, not only its mean and worst: kept while the reading speed test runs. */
    class Samples {
        private val times = HashMap<String, ArrayList<Long>>()

        @Synchronized
        fun add(name: String, ns: Long) {
            val of = times.getOrPut(name) { ArrayList() }
            if (of.size < MOST) of += ns
        }

        /** The step's times in milliseconds, or null when it did not run. */
        @Synchronized
        fun spread(name: String): Spread? = Spread.of(times[name].orEmpty().map { it / 1e6 })

        private companion object {
            const val MOST = 5_000
        }
    }

    /** Where every time goes as well, or null, as it is but for the reading speed test. */
    @Volatile
    var samples: Samples? = null

    inline fun <T> measure(name: String, block: () -> T): T {
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            add(name, System.nanoTime() - start)
        }
    }

    fun add(name: String, ns: Long) {
        synchronized(steps) {
            val step = steps.getOrPut(name) { Step() }
            step.count++
            step.totalNs += ns
            if (ns > step.maxNs) step.maxNs = ns
        }
        samples?.add(name, ns)
    }

    /** "probe 120x 24.1ms (max 40.2) | read 6x 118.0ms (max 131.5) | …", and the counts start again. */
    fun report(): String = synchronized(steps) {
        val line = steps.entries.joinToString(" | ") { (name, s) ->
            "%s %dx %.1fms (max %.1f)".format(name, s.count, s.totalNs / 1e6 / s.count.coerceAtLeast(1), s.maxNs / 1e6)
        }
        steps.clear()
        line
    }
}
