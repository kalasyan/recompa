package io.github.kalasyan.recompa.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiltersTest {
    @Test
    fun sourceFiltersOnlyWithAGameSource() {
        assertFalse(Filter.HAVE in availableFilters(hasNew = true, hasDual = true))
        assertTrue(Filter.HAVE in availableFilters(hasNew = false, hasDual = false, hasSources = true))
        assertFalse(Filter.READY in availableFilters(hasNew = true, hasDual = true))
        assertFalse(Filter.READY in availableFilters(hasNew = true, hasDual = true, hasSources = false))
        assertTrue(Filter.READY in availableFilters(hasNew = false, hasDual = false, hasSources = true))
    }

    @Test
    fun maliOnlyWhenSomePortRunsWellThere() {
        assertFalse(Filter.MALI in availableFilters(hasNew = true, hasDual = true, hasSources = true))
        assertTrue(Filter.MALI in availableFilters(hasNew = false, hasDual = false, hasMali = true))
    }

    @Test
    fun theOtherFiltersKeepTheirRules() {
        assertEquals(
            listOf(Filter.ALL, Filter.COMPATIBLE, Filter.INSTALLED, Filter.FAVORITES, Filter.HAVE, Filter.READY),
            availableFilters(hasNew = false, hasDual = false, hasSources = true),
        )
        val all = availableFilters(hasNew = true, hasDual = true, hasSources = true, hasMali = true)
        assertEquals(Filter.entries.toList(), all)
        // Cycling with the gamepad reaches Ready to play and wraps around.
        assertEquals(Filter.MALI, Filter.DUAL_SCREEN.cycle(1, all))
        assertEquals(Filter.HAVE, Filter.MALI.cycle(1, all))
        assertEquals(Filter.READY, Filter.HAVE.cycle(1, all))
        assertEquals(Filter.ALL, Filter.READY.cycle(1, all))
    }
}
