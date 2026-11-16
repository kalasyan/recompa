package io.github.kalasyan.recompa.core.net

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * The anonymous "this version is still in use" ping: at most one every few days, and
 * never an identifier. [due] adds a random extra day for half of the devices that have
 * waited [MIN_DAYS], so the pings spread out instead of arriving together.
 */
object VersionPing {
    const val MIN_DAYS = 3L

    /**
     * Whether to send when the last success was [lastSuccess] (null if never) and the last
     * attempt was [lastAttempt]. [roll] is a random number in [0, 1).
     */
    fun due(lastSuccess: LocalDate?, lastAttempt: LocalDate?, today: LocalDate, roll: Double): Boolean {
        if (lastAttempt == today) return false
        if (lastSuccess == null) return true
        val days = ChronoUnit.DAYS.between(lastSuccess, today)
        return when {
            days > MIN_DAYS -> true
            days == MIN_DAYS -> roll < 0.5
            else -> false
        }
    }

    /**
     * Runs [send] and reports whether it worked. Every failure is swallowed: the ping is
     * invisible to the user. Cancellation still propagates, so it never traps a caller.
     */
    suspend fun silently(send: suspend () -> Unit): Boolean =
        try {
            send()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
}
