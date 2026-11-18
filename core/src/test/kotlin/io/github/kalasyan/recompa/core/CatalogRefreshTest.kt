package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.net.CatalogRefresh
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CatalogRefreshTest {
    private val minute = 60_000L
    private val last = 1_000_000L

    @Test
    fun notDueBeforeTheMinimumEvenWithoutJitter() {
        assertFalse(CatalogRefresh.isDue(last, last + 29 * minute, roll = 0.0))
        assertFalse(CatalogRefresh.isDue(last, last + 30 * minute - 1, roll = 0.0))
    }

    @Test
    fun dueAfterTheMinimumPlusItsJitter() {
        assertTrue(CatalogRefresh.isDue(last, last + 30 * minute, roll = 0.0))
        assertFalse(CatalogRefresh.isDue(last, last + 30 * minute, roll = 1.0))
        assertTrue(CatalogRefresh.isDue(last, last + 35 * minute, roll = 1.0))
    }

    @Test
    fun jitterStaysWithinRange() {
        for (roll in listOf(0.0, 0.25, 0.5, 0.75, 0.999)) {
            val interval = CatalogRefresh.interval(roll)
            assertTrue(interval >= CatalogRefresh.MIN_INTERVAL_MS, "$roll")
            assertTrue(interval <= CatalogRefresh.MIN_INTERVAL_MS + CatalogRefresh.JITTER_MS, "$roll")
        }
        assertEquals(CatalogRefresh.MIN_INTERVAL_MS, CatalogRefresh.interval(0.0))
    }

    @Test
    fun aFailedCheckWaitsLikeAnyOther() {
        // The last attempt is recorded even when it fails.
        fun after(minutes: Long) =
            CatalogRefresh.isDue(last, last + minutes * minute, roll = 0.0)

        assertFalse(after(0))
        assertFalse(after(29))
        assertTrue(after(30))
    }

    @Test
    fun neverCheckedIsDue() {
        assertTrue(CatalogRefresh.isDue(0L, last, roll = 1.0))
    }
}
