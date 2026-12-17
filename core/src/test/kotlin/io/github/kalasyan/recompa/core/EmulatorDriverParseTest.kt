package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.catalog.DriverFit
import io.github.kalasyan.recompa.core.catalog.Gpu
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmulatorDriverParseTest {
    private val old = """{"schema_version": 1, "generated_at": "2026-11-01T00:00:00Z", "ports": []}"""

    private val withExtras = """
        {
          "schema_version": 1, "generated_at": "2026-11-23T00:00:00Z", "ports": [],
          "emulators": [{
            "id": "lemuroid", "name": "Lemuroid", "game": "Lemuroid", "original_platform": "nes",
            "type": "emulator-app", "developer": "Swordfish90", "systems": ["nes", "gba"],
            "notes_md": "Bring your own BIOS.",
            "forks": [{"repo": "Swordfish90/Lemuroid", "asset_pattern": "\\.apk$",
              "release": {"tag": "1.17.0", "name": "1.17.0",
                "asset": {"name": "l.apk", "url": "https://x/l.apk", "size": 1, "sha256": "ab"}}}],
            "requirements": {"abi": ["arm64-v8a"], "min_sdk": 23},
            "art": {"icon": "https://github.com/Swordfish90.png"}
          }],
          "drivers": [{
            "id": "turnip", "name": "Turnip", "vendor": "K11MCH1", "gpus": ["adreno6xx", "adreno7xx"],
            "forks": [{"repo": "K/A",
              "release": {"tag": "r8", "published_at": "2026-01-08T00:00:00Z",
                "asset": {"name": "T_R8.zip", "url": "https://x/8.zip", "size": 3, "sha256": "cd"}},
              "history": [{"tag": "r7", "published_at": "2025-12-26T00:00:00Z",
                "asset": {"name": "T_R7.zip", "url": "https://x/7.zip"}}]}]
          }],
          "gpus": [
            {"id": "adreno7xx", "name": "Adreno 7xx", "renderer_regex": "Adreno \\(TM\\) 7\\d\\d"},
            {"id": "mali", "name": "Mali", "renderer_regex": "Mali-"}
          ]
        }
    """.trimIndent()

    @Test
    fun oldCatalogsHaveNoExtras() {
        val index = CatalogParser.parse(old)
        assertTrue(index.emulators.isEmpty() && index.drivers.isEmpty() && index.gpus.isEmpty())
    }

    @Test
    fun parsesEmulatorsAsPorts() {
        val emu = CatalogParser.parse(withExtras).emulators.single()
        assertTrue(emu.isEmulator)
        assertEquals(listOf("nes", "gba"), emu.systems)
        assertEquals("Swordfish90", emu.developer)
        assertEquals("Bring your own BIOS.", emu.notesMd)
        assertEquals("https://github.com/Swordfish90.png", emu.art?.icon)
        assertEquals("1.17.0", emu.recommendedFork?.release?.tag)
    }

    @Test
    fun tellsPortBuildersFromEmulators() {
        val builder = withExtras.replace("\"developer\": \"Swordfish90\",", "\"developer\": \"Swordfish90\", \"kind\": \"port-builder\",")
        assertTrue(CatalogParser.parse(builder).emulators.single().isPortBuilder)
        // Catalogs older than the field: every tool is an emulator.
        assertTrue(!CatalogParser.parse(withExtras).emulators.single().isPortBuilder)
    }

    @Test
    fun readsUtilitiesWithoutSystems() {
        val utility = withExtras.replace("\"developer\": \"Swordfish90\", \"systems\": [\"nes\", \"gba\"],",
            "\"developer\": \"Swordfish90\", \"kind\": \"utility\",")
        val tool = CatalogParser.parse(utility).emulators.single()
        assertTrue(tool.isUtility && !tool.isPortBuilder)
        assertEquals(emptyList<String>(), tool.systems)
        assertTrue(!CatalogParser.parse(withExtras).emulators.single().isUtility)
    }

    @Test
    fun parsesDriverVersionsNewestFirst() {
        val driver = CatalogParser.parse(withExtras).drivers.single()
        assertEquals(listOf("r8", "r7"), driver.versions.map { it.tag })
        assertEquals("cd", driver.latest?.release?.asset?.sha256)
    }

    @Test
    fun recognisesTheGpuFamily() {
        val gpus = CatalogParser.parse(withExtras).gpus
        assertEquals("adreno7xx", Gpu.familyOf("Adreno (TM) 740", gpus)?.id)
        assertEquals("mali", Gpu.familyOf("Mali-G610 MC6", gpus)?.id)
        assertEquals(null, Gpu.familyOf("PowerVR", gpus))
        val driver = CatalogParser.parse(withExtras).drivers.single()
        assertEquals(DriverFit.YES, driver.compatibility("adreno7xx", 33))
        assertEquals(DriverFit.NO, driver.compatibility("mali", 33))
        assertEquals(DriverFit.UNKNOWN, driver.compatibility(null, 33))
    }

    @Test
    fun parsesTheSeparateFiles() {
        val emulators = CatalogParser.parseEmulators(
            withExtras.replace("\"ports\": [],", "").replace(Regex(",\\s*\"drivers\"[\\s\\S]*\\]\\s*}\\s*$"), "}"),
        )
        assertEquals("lemuroid", emulators.emulators.single().id)
        val drivers = CatalogParser.parseDrivers(withExtras)
        assertEquals(listOf("r8", "r7"), drivers.drivers.single().versions.map { it.tag })
        assertEquals(2, drivers.gpus.size)
    }
}
