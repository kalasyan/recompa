package io.github.kalasyan.recompa.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiltersTest {
    @Test
    fun readyToPlayOnlyWithAGameSource() {
        assertFalse(Filter.READY in availableFilters(hasNew = true, hasDual = true))
        assertFalse(Filter.READY in availableFilters(hasNew = true, hasDual = true, hasSources = false))
        assertTrue(Filter.READY in availableFilters(hasNew = false, hasDual = false, hasSources = true))
    }

    @Test
    fun theOtherFiltersKeepTheirRules() {
        assertEquals(
            listOf(Filter.ALL, Filter.COMPATIBLE, Filter.INSTALLED, Filter.FAVORITES, Filter.READY),
            availableFilters(hasNew = false, hasDual = false, hasSources = true),
        )
        val all = availableFilters(hasNew = true, hasDual = true, hasSources = true)
        assertEquals(Filter.entries.toList(), all)
        // Cycling with the gamepad reaches Ready to play and wraps around.
        assertEquals(Filter.READY, Filter.DUAL_SCREEN.cycle(1, all))
        assertEquals(Filter.ALL, Filter.READY.cycle(1, all))
    }
}
