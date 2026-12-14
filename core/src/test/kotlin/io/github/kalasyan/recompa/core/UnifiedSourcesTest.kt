package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.AcceptedFile
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Delivery
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.catalog.SteamApp
import io.github.kalasyan.recompa.core.romm.RommFile
import io.github.kalasyan.recompa.core.romm.RommLookup
import io.github.kalasyan.recompa.core.romm.RommPlatform
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.core.romm.RommRom
import io.github.kalasyan.recompa.core.romm.RommSweep
import io.github.kalasyan.recompa.core.sources.FileSource
import io.github.kalasyan.recompa.core.sources.FileSources
import io.github.kalasyan.recompa.core.sources.GameUpdates
import io.github.kalasyan.recompa.core.sources.LibraryFilters
import io.github.kalasyan.recompa.core.sources.StoreOffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnifiedSourcesTest {
    private val all = FileSource.entries.toSet()

    @Test
    fun cardShowsSourcesThatHaveTheGameInOrder() {
        val card = FileSources.card(have = setOf(FileSource.LOCAL, FileSource.ROMM, FileSource.STEAM, FileSource.GOG), connected = all)
        assertEquals(listOf(FileSource.STEAM, FileSource.GOG, FileSource.ROMM, FileSource.LOCAL), card.shown)
        assertFalse(card.connectHint)
        // Only GOG has it: Steam, RomM and the folder don't show.
        assertEquals(listOf(FileSource.GOG), FileSources.card(setOf(FileSource.GOG), all).shown)
        // A match from a source no longer connected doesn't show.
        assertEquals(emptyList(), FileSources.card(setOf(FileSource.STEAM), setOf(FileSource.GOG)).shown)
        // Nothing connected: just the quiet "connect" line.
        val none = FileSources.card(emptySet(), emptySet())
        assertEquals(emptyList(), none.shown)
        assertTrue(none.connectHint)
        assertEquals(setOf(FileSource.STEAM, FileSource.ROMM),
            FileSources.have("doom", mapOf("steam" to setOf("doom"), "romm" to setOf("doom", "x"), "gog" to setOf("x"))))
    }

    private fun pcPort(id: String) = Port(id = id, name = id, game = id, originalPlatform = "pc", type = "source-port", forks = emptyList(),
        requirements = Requirements(listOf("arm64-v8a"), 24), assets = emptyList(), steam = SteamApp(1, id))

    @Test
    fun offerOnInstallSteamFirstAndOnlyWithoutFiles() {
        val port = pcPort("doom")
        assertEquals(FileSource.STEAM, StoreOffer.choose(port, setOf(FileSource.GOG, FileSource.STEAM), hasFiles = false, dismissed = false))
        assertEquals(FileSource.GOG, StoreOffer.choose(port, setOf(FileSource.GOG), hasFiles = false, dismissed = false))
        assertNull(StoreOffer.choose(port, setOf(FileSource.STEAM), hasFiles = true, dismissed = false))
        assertNull(StoreOffer.choose(port, setOf(FileSource.STEAM), hasFiles = false, dismissed = true))
        assertNull(StoreOffer.choose(port, setOf(FileSource.ROMM), hasFiles = false, dismissed = false))
        val console = port.copy(originalPlatform = "n64", steam = null)
        assertNull(StoreOffer.choose(console, setOf(FileSource.STEAM), hasFiles = false, dismissed = false))
    }

    @Test
    fun libraryFilters() {
        val by = mapOf("steam" to setOf("a"), "romm" to setOf("b"))
        assertTrue(LibraryFilters.have("a", by))
        assertTrue(LibraryFilters.have("b", by))
        assertFalse(LibraryFilters.have("c", by))
        assertTrue(LibraryFilters.readyToPlay("a", installed = setOf("a"), filesReady = setOf("a")))
        assertFalse(LibraryFilters.readyToPlay("a", installed = setOf("a"), filesReady = emptySet()))   // files not there
        assertFalse(LibraryFilters.readyToPlay("a", installed = emptySet(), filesReady = setOf("a")))   // port not installed
    }

    @Test
    fun gameUpdates() {
        val saved = GameUpdates.SteamRecord("100", mapOf(1 to 11L, 2 to 22L))
        assertEquals(saved, GameUpdates.SteamRecord.decode(saved.encode()))
        assertFalse(GameUpdates.steamChanged(saved, GameUpdates.SteamRecord("101", mapOf(1 to 11L, 2 to 22L, 3 to 33L))))
        assertTrue(GameUpdates.steamChanged(saved, GameUpdates.SteamRecord("101", mapOf(1 to 12L, 2 to 22L))))
        assertTrue(GameUpdates.steamChanged(GameUpdates.SteamRecord("100", emptyMap()), GameUpdates.SteamRecord("101", emptyMap())))
        assertTrue(GameUpdates.gogChanged("1", "2", fixedInCatalog = false))
        assertFalse(GameUpdates.gogChanged("1", "1", fixedInCatalog = false))
        assertFalse(GameUpdates.gogChanged("1", "2", fixedInCatalog = true))
        assertFalse(GameUpdates.gogChanged(null, "2", fixedInCatalog = false))
    }

    private fun romPort(i: Int) = Port(id = "p%03d".format(i), name = "P$i", game = "P$i", originalPlatform = "n64", type = "recomp",
        forks = emptyList(), requirements = Requirements(listOf("arm64-v8a"), 24),
        assets = listOf(Asset("rom", "ROM", listOf(AcceptedFile("%040d".format(i))), delivery = Delivery(DeliveryMode.IN_APP_PICKER))))

    private class Lookup(val has: Set<String>, val fail: Boolean = false) : RommLookup {
        var calls = 0
        override fun platforms() = RommResult.Ok(listOf(RommPlatform(1, "n64")))
        override fun romByHash(sha1: String): RommResult<RommRom?> {
            calls++
            if (fail) return RommResult.Unreachable
            return RommResult.Ok(if (sha1 in has) RommRom(id = 1, name = "G", fsName = "g.z64", platformSlug = "n64", files = listOf(RommFile(1, "g.z64", 1, sha1Hash = sha1))) else null)
        }
        override fun searchRoms(platformIds: List<Long>, term: String): RommResult<List<RommRom>> = error("hash only")
    }

    @Test
    fun rommSweepStopsAtTheCapAndGoesOnNextTime() {
        val ports = (1..500).map(::romPort)
        val lookup = Lookup(setOf("%040d".format(7)))
        var pauses = 0
        val first = RommSweep.run(ports, null, lookup, pause = { pauses++ })
        assertEquals(RommSweep.MAX_CALLS, lookup.calls)
        assertEquals(RommSweep.MAX_CALLS - 1, pauses)           // a pause between calls
        assertEquals(setOf("p007"), first.found.keys)
        assertEquals("p300", first.cursor)
        // The next sweep starts after where the last one stopped, and goes round.
        val second = RommSweep.run(ports, first.cursor, Lookup(emptySet()))
        assertEquals("p301", second.missing.first())
        assertEquals("p100", second.cursor)
        // RomM unreachable: it stops at once, and that port is looked at again next time.
        val offline = Lookup(emptySet(), fail = true)
        val third = RommSweep.run(ports, "p010", offline)
        assertEquals(1, offline.calls)
        assertEquals("p010", third.cursor)
    }

    @Test
    fun portFolderMustBeTheCatalogsOne() {
        assertTrue(io.github.kalasyan.recompa.core.sources.PortFolder.matches("primary:IsaacRecomp", "IsaacRecomp"))
        assertTrue(io.github.kalasyan.recompa.core.sources.PortFolder.matches("primary:isaacrecomp/", "/IsaacRecomp/"))
        assertTrue(io.github.kalasyan.recompa.core.sources.PortFolder.matches("1234-ABCD:Download/DOOM Mobile", "Download/DOOM Mobile"))
        assertFalse(io.github.kalasyan.recompa.core.sources.PortFolder.matches("primary:Juegos", "IsaacRecomp"))
        assertFalse(io.github.kalasyan.recompa.core.sources.PortFolder.matches("primary:Juegos/IsaacRecomp", "IsaacRecomp"))
        assertTrue(io.github.kalasyan.recompa.core.sources.PortFolder.matches("primary:Anything", null))
    }
}
