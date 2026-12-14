package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.AcceptedFile
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Delivery
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.romm.RommFile
import io.github.kalasyan.recompa.core.romm.RommLookup
import io.github.kalasyan.recompa.core.romm.RommPlatform
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.core.romm.RommRom
import io.github.kalasyan.recompa.core.romm.RommSuggest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RommSuggestTest {
    private val sha = "c".repeat(40)
    private val rom = Asset("rom", "ROM", listOf(AcceptedFile(sha, label = "USA")), delivery = Delivery(DeliveryMode.IN_APP_PICKER))
    private val bios = Asset("bios", "BIOS", listOf(AcceptedFile("d".repeat(40))), delivery = Delivery(DeliveryMode.IN_APP_PICKER))
    private val update = Asset("tu", "Title Update", listOf(AcceptedFile("e".repeat(40))), delivery = Delivery(DeliveryMode.IN_APP_PICKER), romm = false)
    private val folder = Asset("data", "Data", emptyList(), delivery = Delivery(DeliveryMode.IN_APP_PICKER))
    private val port = Port(id = "zelda", name = "Zelda", game = "Zelda", originalPlatform = "n64", type = "recomp", forks = emptyList(),
        requirements = Requirements(listOf("arm64-v8a"), 24), assets = listOf(rom, bios, update, folder))

    @Test
    fun whenToLook() {
        val eligible = RommSuggest.eligible(port, chosen = emptySet())
        assertEquals(listOf("rom", "bios"), eligible.map { it.id })
        assertEquals(listOf("bios"), RommSuggest.eligible(port, chosen = setOf("rom")).map { it.id })
        val day = RommSuggest.MIN_INTERVAL_MS
        assertTrue(RommSuggest.shouldCheck(true, false, null, 1000, eligible))
        assertTrue(RommSuggest.shouldCheck(true, false, 0, day, eligible))
        assertFalse(RommSuggest.shouldCheck(true, false, 1, day, eligible))          // within 24 h
        assertFalse(RommSuggest.shouldCheck(false, false, null, 1000, eligible))     // not connected
        assertFalse(RommSuggest.shouldCheck(true, true, null, 1000, eligible))       // "Not now", kept
        assertFalse(RommSuggest.shouldCheck(true, false, null, 1000, emptyList()))
    }

    private class Lookup(val answer: (String) -> RommResult<RommRom?>) : RommLookup {
        val calls = mutableListOf<String>()
        override fun platforms() = RommResult.Ok(listOf(RommPlatform(1, "n64")))
        override fun romByHash(sha1: String): RommResult<RommRom?> { calls += sha1; return answer(sha1) }
        override fun searchRoms(platformIds: List<Long>, term: String): RommResult<List<RommRom>> = error("never searches")
    }

    @Test
    fun findsByHashOnlyAndStaysQuietOnErrors() {
        val game = RommRom(id = 1, name = "Zelda", fsName = "zelda.z64", platformSlug = "n64", files = listOf(RommFile(10, "zelda.z64", 8, sha1Hash = sha)))
        val found = RommSuggest.find(port, RommSuggest.eligible(port, emptySet()), listOf("n64"), "Nintendo 64",
            Lookup { if (it == sha) RommResult.Ok(game) else RommResult.Ok(null) })
        assertEquals(listOf("rom"), found.map { it.asset.id })
        assertEquals("USA", found.single().acceptedLabel)
        // No network: nothing, no error, and it stops at once.
        val offline = Lookup { RommResult.Unreachable }
        assertEquals(emptyList(), RommSuggest.find(port, RommSuggest.eligible(port, emptySet()), listOf("n64"), "Nintendo 64", offline))
        assertEquals(1, offline.calls.size)
    }
}
