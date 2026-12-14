package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Delivery
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.PcFiles
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.catalog.SteamApp
import io.github.kalasyan.recompa.core.sources.CopyProgress
import io.github.kalasyan.recompa.core.sources.GameNativeLayout
import io.github.kalasyan.recompa.core.sources.PcEntry
import io.github.kalasyan.recompa.core.sources.PcFilesPlan
import io.github.kalasyan.recompa.core.sources.PcGlob
import io.github.kalasyan.recompa.core.sources.PcSourceRules
import io.github.kalasyan.recompa.core.sources.PcStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcFilesPlanTest {
    // A fake Fallout 2 install, as GameNative leaves it.
    private val fallout2 = listOf(
        PcEntry("MASTER.DAT", 300), PcEntry("critter.dat", 200), PcEntry("patch000.dat", 10),
        PcEntry("DATA/SOUND/music/01.acm", 5), PcEntry("data/text/english/game/misc.msg", 1),
        PcEntry("fallout2.exe", 2), PcEntry("Manual/manual.pdf", 50),
    )

    // A fake Morrowind install, with the game one folder down.
    private val morrowind = listOf(
        PcEntry("Morrowind/Data Files/Morrowind.esm", 80), PcEntry("Morrowind/Data Files/Tribunal.esm", 10),
        PcEntry("Morrowind/Data Files/Meshes/a.nif", 3), PcEntry("Morrowind/Morrowind.exe", 1),
        PcEntry("Extras/Data Files/Morrowind.esm", 1),
    )

    @Test
    fun globsIgnoreCaseAndKnowSegments() {
        assertTrue(PcGlob.matches("master.dat", "MASTER.DAT"))
        assertTrue(PcGlob.matches("data/**", "DATA/SOUND/music/01.acm"))
        assertTrue(PcGlob.matches("**/*.esm", "Data Files/Morrowind.esm"))
        assertTrue(PcGlob.matches("**/*.esm", "Morrowind.esm"))
        assertTrue(PcGlob.matches("*.dat", "critter.dat"))
        assertFalse(PcGlob.matches("*.dat", "data/critter.dat"))
        assertFalse(PcGlob.matches("data/*", "data/text/a.msg"))
        assertTrue(PcGlob.matches("data/*/a.msg", "data/text/a.msg"))
        assertFalse(PcGlob.matches("master.dat", "master.data"))
        assertTrue(PcGlob.matches("Data Files/**", "data files/x (1).nif"))
    }

    @Test
    fun includeTakesOnlyThePortsFiles() {
        val plan = PcFilesPlan.plan(fallout2, PcFiles(include = listOf("master.dat", "critter.dat", "patch000.dat", "data/**"),
            required = listOf("master.dat", "critter.dat", "patch000.dat")))
        assertEquals(listOf("MASTER.DAT", "critter.dat", "patch000.dat", "DATA/SOUND/music/01.acm",
            "data/text/english/game/misc.msg"), plan.items.map { it.target })
        assertEquals(516, plan.totalBytes)
        assertEquals(emptyList(), plan.missingRequired)
        assertEquals("", plan.root)
    }

    @Test
    fun withoutIncludeEverythingIsTaken() {
        assertEquals(fallout2.size, PcFilesPlan.plan(fallout2, PcFiles()).items.size)
        assertEquals(fallout2.size, PcFilesPlan.plan(fallout2, null).items.size)
    }

    @Test
    fun requiredFilesAndFoldersThatAreMissing() {
        val plan = PcFilesPlan.plan(fallout2.filter { it.path != "patch000.dat" },
            PcFiles(required = listOf("master.dat", "patch000.dat", "data", "maps")))
        assertEquals(listOf("patch000.dat", "maps"), plan.missingRequired)
    }

    @Test
    fun rootMarkerMovesTheRootAndPicksTheShortest() {
        assertEquals("Morrowind", PcFilesPlan.root(morrowind, "Data Files/Morrowind.esm"))
        assertEquals("", PcFilesPlan.root(fallout2, null))
        assertEquals("", PcFilesPlan.root(fallout2, "master.dat"))
        assertNull(PcFilesPlan.root(fallout2, "Morrowind.esm"))
        // A folder as the marker (OpenXcom's GEODATA).
        assertEquals("XCOM", PcFilesPlan.root(listOf(PcEntry("XCOM/GEODATA/WORLD.DAT", 1)), "GEODATA"))

        val plan = PcFilesPlan.plan(morrowind, PcFiles(include = listOf("Data Files/**"),
            required = listOf("Data Files/Morrowind.esm", "Data Files/Bloodmoon.esm"), rootMarker = "Data Files/Morrowind.esm"))
        assertEquals("Morrowind", plan.root)
        assertEquals(listOf("Data Files/Morrowind.esm", "Data Files/Tribunal.esm", "Data Files/Meshes/a.nif"),
            plan.items.map { it.target })
        assertEquals("Morrowind/Data Files/Meshes/a.nif", plan.items.last().source)
        assertEquals(listOf("Data Files/Bloodmoon.esm"), plan.missingRequired)
    }

    @Test
    fun spaceKeepsAMargin() {
        val gb = 1L shl 30
        assertEquals(0, PcFilesPlan.shortfall(gb, 2 * gb))
        assertEquals(PcFilesPlan.SPACE_MARGIN, PcFilesPlan.shortfall(gb, gb))
        assertEquals(gb + PcFilesPlan.SPACE_MARGIN, PcFilesPlan.shortfall(2 * gb, gb))
    }

    @Test
    fun progressSpeedAndTimeLeft() {
        val start = CopyProgress(0, 10, 0, 1000, startedAtMs = 0, nowMs = 100)
        assertNull(start.secondsLeft)
        val half = CopyProgress(5, 10, 500, 1000, startedAtMs = 0, nowMs = 5000)
        assertEquals(100, half.bytesPerSecond)
        assertEquals(5, half.secondsLeft)
        assertEquals(0.5f, half.fraction)
    }

    @Test
    fun whichAssetsCanComeFromAnInstall() {
        val picked = Asset(id = "rom", label = "ROM", delivery = Delivery(DeliveryMode.IN_APP_PICKER))
        val manual = picked.copy(manual = true)
        val pc = Port(id = "x", name = "X", game = "X", originalPlatform = "pc", type = "recomp", forks = emptyList(),
            requirements = Requirements(listOf("arm64-v8a"), 24))
        val n64 = pc.copy(originalPlatform = "n64")
        assertTrue(PcSourceRules.canTakeFromInstall(pc, picked))
        assertFalse(PcSourceRules.canTakeFromInstall(pc, manual))
        assertTrue(PcSourceRules.canTakeFromInstall(pc, manual.copy(pcFiles = PcFiles())))
        assertTrue(PcSourceRules.canTakeFromInstall(pc.copy(steam = SteamApp(1)), manual))
        assertFalse(PcSourceRules.canTakeFromInstall(n64, picked))
        // An N64 game with a PC release on Steam (a PC port listed under its first platform).
        assertTrue(PcSourceRules.canTakeFromInstall(n64.copy(steam = SteamApp(1)), picked))
        assertTrue(PcSourceRules.needsLinuxBuild(picked.copy(pcFiles = PcFiles(build = "linux"))))
        assertFalse(PcSourceRules.needsLinuxBuild(picked.copy(pcFiles = PcFiles())))
    }

    @Test
    fun pickerPathOfAGame() {
        assertEquals(listOf("GameNative", "Steam", "steamapps", "common", "Fallout 2"),
            GameNativeLayout.pickerPath(PcStore.STEAM, "Fallout 2"))
        assertEquals(listOf("GameNative", "Epic", "games", "Celeste"), GameNativeLayout.pickerPath(PcStore.EPIC, "Celeste"))
    }
}
