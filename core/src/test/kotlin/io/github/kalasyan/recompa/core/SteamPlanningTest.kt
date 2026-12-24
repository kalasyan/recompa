package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.PcFiles
import io.github.kalasyan.recompa.core.steam.DepotChoice
import io.github.kalasyan.recompa.core.steam.SteamBranch
import io.github.kalasyan.recompa.core.steam.SteamChunkSpan
import io.github.kalasyan.recompa.core.steam.SteamChunks
import io.github.kalasyan.recompa.core.steam.SteamDepot
import io.github.kalasyan.recompa.core.steam.SteamDepots
import io.github.kalasyan.recompa.core.steam.SteamLibrary
import io.github.kalasyan.recompa.core.steam.SteamLicense
import io.github.kalasyan.recompa.core.steam.SteamManifestFile
import io.github.kalasyan.recompa.core.steam.SteamPlanner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SteamPlanningTest {
    @Test
    fun ownedAppsLeaveOutFamilySharing() {
        val licenses = listOf(SteamLicense(1, 0), SteamLicense(2, 42), SteamLicense(3, 99))
        val apps = mapOf(1 to listOf(70, 80), 2 to listOf(38410), 3 to listOf(367520))
        assertEquals(setOf(70, 80, 38410), SteamLibrary.ownedApps(licenses, accountId = 42, apps))
    }

    private val depots = listOf(
        SteamDepot(71, setOf("windows"), manifests = mapOf("public" to 1001L, "beta" to 2001L)),
        SteamDepot(72, setOf("linux"), manifests = mapOf("public" to 1002L)),
        SteamDepot(73, setOf("windows"), language = "spanish", manifests = mapOf("public" to 1003L)),
        SteamDepot(74, setOf("windows"), language = "english", manifests = mapOf("public" to 1004L)),
        SteamDepot(75, emptySet(), manifests = mapOf("public" to 1005L)),
        SteamDepot(228988, emptySet(), manifests = mapOf("public" to 9L), sharedInstall = true),
        SteamDepot(76, setOf("windows"), manifests = mapOf("public" to 1006L), dlcAppId = 999),
    )
    private val branches = listOf(SteamBranch("public"), SteamBranch("beta"), SteamBranch("secret", passwordRequired = true))

    private fun ids(c: DepotChoice) = (c as DepotChoice.Ok).depots.map { it.first.id to it.second }

    @Test
    fun depotsBySystemLanguageOverrideAndBranch() {
        assertEquals(listOf(71 to 1001L, 75 to 1005L, 73 to 1003L), ids(SteamDepots.choose(depots, branches, null, "spanish", null, null)))
        // A language without its depot: English.
        assertEquals(listOf(71 to 1001L, 75 to 1005L, 74 to 1004L), ids(SteamDepots.choose(depots, branches, "any", "german", null, null)))
        assertEquals(listOf(72 to 1002L, 75 to 1005L), ids(SteamDepots.choose(depots, branches, "linux", "spanish", null, null)))
        // The catalog fixes the depots.
        assertEquals(listOf(72 to 1002L), ids(SteamDepots.choose(depots, branches, null, "spanish", null, listOf(72))))
        // A beta: only depots on it.
        assertEquals(listOf(71 to 2001L), ids(SteamDepots.choose(depots, branches, null, "english", "beta", null)))
        assertEquals(DepotChoice.PasswordBranch("secret"), SteamDepots.choose(depots, branches, null, "english", "secret", null))
        assertEquals(DepotChoice.NoBranch("nope"), SteamDepots.choose(depots, branches, null, "english", "nope", null))
        assertIs<DepotChoice.NoDepots>(SteamDepots.choose(listOf(depots[1]), branches, null, "english", null, null))
        assertEquals("spanish", SteamDepots.steamLanguage("es-ES"))
        assertEquals("english", SteamDepots.steamLanguage("xx"))
    }

    @Test
    fun ownedDlcDepotsComeAfterTheGamesOwn() {
        // Like The Binding of Isaac: Rebirth, whose expansions are DLC depots of the same app.
        val isaac = listOf(
            SteamDepot(250902, setOf("windows"), manifests = mapOf("public" to 1L)),
            SteamDepot(250903, setOf("linux"), manifests = mapOf("public" to 2L)),
            SteamDepot(250911, setOf("windows"), manifests = mapOf("public" to 3L), dlcAppId = 1426300),
            SteamDepot(3353471, setOf("windows"), manifests = mapOf("public" to 4L), dlcAppId = 3353470),
            SteamDepot(74, setOf("windows"), language = "english", manifests = mapOf("public" to 5L)),
        )
        // Without the DLC: only the game's own.
        assertEquals(listOf(250902 to 1L, 74 to 5L), ids(SteamDepots.choose(isaac, branches, null, "english", null, null)))
        val owned = setOf(250900, 1426300, 3353470)
        assertEquals(listOf(250902 to 1L, 250911 to 3L, 3353471 to 4L, 74 to 5L),
            ids(SteamDepots.choose(isaac, branches, null, "english", null, null, owned)))
        // Only the DLC owned.
        assertEquals(listOf(250902 to 1L, 250911 to 3L, 74 to 5L),
            ids(SteamDepots.choose(isaac, branches, null, "english", null, null, setOf(250900, 1426300))))
        // The catalog's depots, with a DLC the account doesn't own.
        assertEquals(DepotChoice.MissingDlc(listOf(3353470)),
            SteamDepots.choose(isaac, branches, null, "english", null, listOf(250902, 250911, 3353471), setOf(250900, 1426300)))
        assertEquals(listOf(250902 to 1L, 250911 to 3L, 3353471 to 4L),
            ids(SteamDepots.choose(isaac, branches, null, "english", null, listOf(250902, 250911, 3353471), owned)))
    }

    @Test
    fun planFiltersAndRootsTheManifestFiles() {
        val files = listOf(
            SteamManifestFile(71, 1001, "Morrowind/Data Files\\Morrowind.esm", 80, "a".repeat(40)),
            SteamManifestFile(71, 1001, "Morrowind/Data Files/Meshes/a.nif", 20, "b".repeat(40)),
            SteamManifestFile(71, 1001, "Morrowind/Morrowind.exe", 5, "c".repeat(40)),
        )
        val pc = PcFiles(include = listOf("Data Files/**"), rootMarker = "Data Files/Morrowind.esm")
        val plan = SteamPlanner.plan("openmw/data", "OpenMW", 22320, files, pc)
        assertEquals(listOf("Data Files/Morrowind.esm", "Data Files/Meshes/a.nif"), plan.files.map { it.path })
        assertEquals(100L, plan.totalBytes)
        assertEquals("steam", plan.source)
        val ref = SteamPlanner.parseRef(plan.files[0].ref)!!
        assertEquals(SteamPlanner.Ref(22320, 71, 1001, "Morrowind/Data Files\\Morrowind.esm"), ref)
        // Without pc_files: everything.
        assertEquals(3, SteamPlanner.plan("k", "K", 1, files, null).files.size)
    }

    @Test
    fun resumeAtTheFirstChunkNotFullyWritten() {
        val chunks = listOf(SteamChunkSpan(0, 100), SteamChunkSpan(200, 100), SteamChunkSpan(100, 100))
        assertEquals(0 to 0L, SteamChunks.resumeAt(chunks, 0))
        assertEquals(1 to 100L, SteamChunks.resumeAt(chunks, 150))
        assertEquals(2 to 200L, SteamChunks.resumeAt(chunks, 200))
        assertEquals(3 to 300L, SteamChunks.resumeAt(chunks, 300))
    }
}
