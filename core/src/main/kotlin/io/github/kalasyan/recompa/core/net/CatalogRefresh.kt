package io.github.kalasyan.recompa.core.net

/**
 * When to check the catalog again after coming back to the foreground. The random extra
 * [JITTER_MS] spreads the checks after a catalog is published, so they don't all arrive at once.
 */
object CatalogRefresh {
    const val MIN_INTERVAL_MS = 30 * 60_000L
    const val JITTER_MS = 5 * 60_000L

    /** The wait before the next check: [MIN_INTERVAL_MS] plus [JITTER_MS] times [roll] (in [0, 1)). */
    fun interval(roll: Double): Long = MIN_INTERVAL_MS + (JITTER_MS * roll.coerceIn(0.0, 1.0)).toLong()

    /**
     * Whether a check is due at [now]. [lastCheck] is the last attempt (successful or not), so a
     * failed one waits for the next interval instead of retrying on every return to the foreground.
     */
    fun isDue(lastCheck: Long, now: Long, roll: Double): Boolean =
        lastCheck <= 0L || now - lastCheck >= interval(roll)
}
