package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.net.VersionPing
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VersionPingTest {
    private val today = LocalDate.parse("2026-11-16")

    @Test
    fun sendsOnceEveryThreeOrFourDays() {
        val two = today.minusDays(2)
        val three = today.minusDays(3)
        val four = today.minusDays(4)
        assertFalse(VersionPing.due(two, two, today, 0.0))
        assertTrue(VersionPing.due(three, three, today, 0.1))
        assertFalse(VersionPing.due(three, three, today, 0.9))
        assertTrue(VersionPing.due(four, four, today, 0.9))
    }

    @Test
    fun oneAttemptPerDayAndTheFirstTimeEver() {
        assertTrue(VersionPing.due(null, null, today, 0.5))
        assertFalse(VersionPing.due(null, today, today, 0.0))
        // A failed attempt does not clear the old success, so tomorrow it is due again.
        val old = today.minusDays(5)
        assertFalse(VersionPing.due(old, today, today, 0.0))
        assertTrue(VersionPing.due(old, today.minusDays(1), today, 0.0))
    }

    @Test
    fun everyFailureIsInvisible() = runBlocking {
        assertEquals(false, VersionPing.silently { throw IOException("no network") })
        assertEquals(false, VersionPing.silently { error("boom") })
        assertEquals(true, VersionPing.silently { })
    }
}
