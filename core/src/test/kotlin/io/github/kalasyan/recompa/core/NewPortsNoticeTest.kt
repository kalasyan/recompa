package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.NewPortsNotice
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Requirements
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NewPortsNoticeTest {
    private fun port(id: String, addedAt: String?) = Port(
        id = id, name = id, game = id, originalPlatform = "n64", type = "decomp",
        forks = emptyList(), requirements = Requirements(abi = listOf("arm64-v8a"), minSdk = 24),
        addedAt = addedAt,
    )

    private val ports = listOf(
        port("old", "2026-10-27T00:00:00Z"),
        port("a", "2026-12-20T14:24:42Z"),
        port("b", "2026-12-21T10:25:38Z"),
        port("undated", null),
    )

    @Test
    fun firstCheckTellsNothingAndSetsTheMark() {
        assertEquals(emptyList(), NewPortsNotice.pending(ports, null))
        assertEquals("2026-12-21T10:25:38Z", NewPortsNotice.advance(null, ports))
    }

    @Test
    fun portsAfterTheMarkAreToldNewestFirst() {
        val pending = NewPortsNotice.pending(ports, "2026-12-01T00:00:00Z")
        assertEquals(listOf("b", "a"), pending.map { it.id })
        assertEquals(emptyList(), NewPortsNotice.pending(ports, "2026-12-21T10:25:38Z"))
    }

    @Test
    fun theMarkNeverMovesBack() {
        assertEquals("2027-01-01T00:00:00Z", NewPortsNotice.advance("2027-01-01T00:00:00Z", ports))
        assertEquals("x", NewPortsNotice.advance("x", listOf(port("undated", null))))
    }

    @Test
    fun atMostOneNotificationADay() {
        val hour = 60L * 60 * 1000
        assertTrue(NewPortsNotice.due(0, 1_000))
        assertFalse(NewPortsNotice.due(100 * hour, 112 * hour))
        assertTrue(NewPortsNotice.due(100 * hour, 124 * hour))
    }
}
