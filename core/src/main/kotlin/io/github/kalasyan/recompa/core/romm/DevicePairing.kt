package io.github.kalasyan.recompa.core.romm

/**
 * The polling side of RomM's device flow: what to do after each answer to "is it approved yet?".
 * Starts at the [interval] RomM gave (seconds); `slow_down` adds 5 s, as OAuth's device flow says.
 */
class DevicePairing(interval: Int, private val expiresInSeconds: Int, private val startedAtMs: Long) {
    var intervalSeconds: Int = interval.coerceAtLeast(1)
        private set

    sealed interface Next {
        /** Ask again in [seconds]. */
        data class Wait(val seconds: Int) : Next
        data class Done(val token: RommToken) : Next
        /** Stop: denied, expired, or something that won't get better by asking again. */
        data class Stop(val why: RommResult<Nothing>) : Next
    }

    fun next(result: RommResult<RommToken>, nowMs: Long): Next {
        if (result is RommResult.Ok) return if (result.value.token.isNullOrEmpty()) Next.Stop(RommResult.NotRomm) else Next.Done(result.value)
        if (nowMs - startedAtMs >= expiresInSeconds * 1000L) return Next.Stop(RommResult.Expired)
        return when (result) {
            RommResult.Pending -> Next.Wait(intervalSeconds)
            RommResult.SlowDown, RommResult.RateLimited -> { intervalSeconds += 5; Next.Wait(intervalSeconds) }
            // The network can drop for a moment while the player approves on another device.
            RommResult.Unreachable -> Next.Wait(intervalSeconds)
            is RommResult.Ok -> error("handled")
            else -> Next.Stop(@Suppress("UNCHECKED_CAST") (result as RommResult<Nothing>))
        }
    }

    /** Seconds left before the code runs out. */
    fun secondsLeft(nowMs: Long): Int = ((startedAtMs + expiresInSeconds * 1000L - nowMs) / 1000).toInt().coerceAtLeast(0)
}
