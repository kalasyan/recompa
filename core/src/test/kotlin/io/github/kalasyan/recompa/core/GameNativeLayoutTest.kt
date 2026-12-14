package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.catalog.SteamApp
import io.github.kalasyan.recompa.core.sources.GameNativeLayout
import io.github.kalasyan.recompa.core.sources.InstalledPcGame
import io.github.kalasyan.recompa.core.sources.MatchKind
import io.github.kalasyan.recompa.core.sources.PcStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameNativeLayoutTest {
    private val fork = Fork(repo = "someone/fallout2-android", assetPattern = "\\.apk$")
    private val port = Port(
        id = "fallout2-ce",
        name = "Fallout 2 Community Edition",
        game = "Fallout 2",
        originalPlatform = "pc",
        type = "source-port",
        steam = SteamApp(appid = 38410, installdir = "Fallout 2"),
        gogId = "1207658904",
        forks = listOf(fork),
        requirements = Requirements(abi = listOf("arm64-v8a"), minSdk = 24),
    )

    // A fake GameNative folder: what a scan of each store's folder finds.
    private val steam = GameNativeLayout.installed(
        PcStore.STEAM,
        listOf("FALLOUT 2" to "s1", "Half-Life" to "s2", ".tmp" to "s3", "Fallout2 Mod" to "s4"),
    )
    private val gog = GameNativeLayout.installed(PcStore.GOG, listOf("Fallout 2" to "g1"))
    private val epic = GameNativeLayout.installed(PcStore.EPIC, listOf("Celeste" to "e1"))

    @Test
    fun storePathsFromTheRootOrFromInsideAStore() {
        assertEquals(
            GameNativeLayout.STORE_PATHS.filterKeys { it != PcStore.EPIC },
            GameNativeLayout.storePaths(listOf("GameNative"), listOf("steam", "GOG", "imagefs")),
        )
        assertEquals(mapOf(PcStore.STEAM to emptyList<String>()),
            GameNativeLayout.storePaths(listOf("GameNative", "Steam", "steamapps", "common"), listOf("Fallout 2")))
        assertEquals(mapOf(PcStore.STEAM to listOf("common")),
            GameNativeLayout.storePaths(listOf("GameNative", "Steam", "steamapps"), emptyList()))
        assertEquals(mapOf(PcStore.STEAM to listOf("steamapps", "common")),
            GameNativeLayout.storePaths(listOf("Steam"), emptyList()))
        assertEquals(mapOf(PcStore.EPIC to emptyList<String>()),
            GameNativeLayout.storePaths(listOf("GameNative", "Epic", "games"), emptyList()))
        assertEquals(mapOf(PcStore.GOG to emptyList<String>()),
            GameNativeLayout.storePaths(listOf("GOG", "games", "common"), emptyList()))
        // "common" alone could be anything: only its children decide, and there are none.
        assertEquals(emptyMap(), GameNativeLayout.storePaths(listOf("Download", "common"), listOf("Fallout 2")))
        assertEquals(emptyMap(), GameNativeLayout.storePaths(listOf("Download"), listOf("roms")))
    }

    @Test
    fun foldersAreGamesButHiddenOnesAreNot() {
        assertEquals(listOf("FALLOUT 2", "Half-Life", "Fallout2 Mod"), steam.map { it.folderName })
        assertEquals("s1", steam[0].ref)
    }

    @Test
    fun syncFilesGiveTheStoreAndId() {
        assertEquals(InstalledPcGame(PcStore.STEAM, title = "Fallout 2", appId = "38410"),
            GameNativeLayout.parseSyncFile("Fallout 2.steam", "38410\n"))
        assertEquals(PcStore.GOG, GameNativeLayout.parseSyncFile("Fallout.GOG", " 1207661367 ")?.store)
        assertNull(GameNativeLayout.parseSyncFile("Fallout 2.txt", "38410")?.appId)
        assertNull(GameNativeLayout.parseSyncFile(".steam", "1"))
        assertNull(GameNativeLayout.parseSyncFile("Empty.steam", "  ")?.appId)
    }

    @Test
    fun matchPrefersSteamsFolderThenIdsThenNames() {
        val synced = listOfNotNull(
            GameNativeLayout.parseSyncFile("Fallout 2.steam", "38410"),
            GameNativeLayout.parseSyncFile("Something.gog", "1207658904"),
        )
        val found = GameNativeLayout.match(port, steam + gog + epic + synced)
        assertEquals(
            listOf(
                "FALLOUT 2" to MatchKind.STEAM_FOLDER,
                "Fallout 2" to MatchKind.STORE_ID,
                "Something" to MatchKind.STORE_ID,
                "Fallout 2" to MatchKind.NAME,
            ),
            found.map { it.game.name to it.kind },
        )
        assertEquals(listOf(PcStore.STEAM, PcStore.STEAM, PcStore.GOG, PcStore.GOG), found.map { it.game.store })
        assertTrue(found.take(3).all { it.kind.exact } && !found.last().kind.exact)
    }

    @Test
    fun theVersionsOwnStoreIdsWin() {
        val classic = fork.copy(steam = SteamApp(appid = 70, installdir = "Half-Life"))
        val found = GameNativeLayout.match(port.copy(forks = listOf(classic)), steam, classic)
        assertEquals("Half-Life", found.first().game.folderName)
        assertEquals(MatchKind.STEAM_FOLDER, found.first().kind)
    }

    @Test
    fun withoutStoreIdsOnlyTheNameMatchesAndNotExactly() {
        val bare = port.copy(steam = null, gogId = null)
        val found = GameNativeLayout.match(bare, steam + gog)
        assertEquals(listOf("FALLOUT 2", "Fallout 2"), found.map { it.game.folderName })
        assertTrue(found.none { it.kind.exact })
        assertEquals(emptyList(), GameNativeLayout.match(bare.copy(game = "Quake 4", name = "openQ4"), steam))
    }

    @Test
    fun normalizeIgnoresSymbolsAccentsAndTheArticle() {
        assertEquals("witcher 3 wild hunt", GameNativeLayout.normalize("The Witcher® 3: Wild Hunt"))
        assertEquals("pokemon and co", GameNativeLayout.normalize("Pokémon & Co."))
    }

    @Test
    fun theIndexReadsStoreFieldsAndPcFiles() {
        val index = CatalogParser.parse(
            """
            {"schema_version": 1, "generated_at": "2026-12-13T00:00:00Z", "ports": [{
              "id": "fallout2-ce", "name": "Fallout 2 CE", "game": "Fallout 2", "original_platform": "pc",
              "type": "source-port", "steam": {"appid": 38410, "installdir": "Fallout 2", "future": 1},
              "gog_id": "1207658904", "epic": "Fallout 2",
              "forks": [{"repo": "a/b", "asset_pattern": "apk", "steam": {"appid": 70}}],
              "requirements": {"abi": ["arm64-v8a"], "min_sdk": 24},
              "assets": [{"id": "data", "label": "Data", "accepted": [], "delivery": {"mode": "in_app_picker"},
                          "pc_files": {"include": ["master.dat", "data/**"], "required": ["master.dat"],
                                       "root_marker": "master.dat", "as": "zip", "new_field": true}}]
            }]}
            """.trimIndent(),
        )
        val parsed = index.ports.single()
        assertEquals(SteamApp(38410, "Fallout 2"), parsed.steam)
        assertEquals("1207658904", parsed.gogId)
        assertEquals("Fallout 2", parsed.epic)
        assertEquals(70L, parsed.steamFor(parsed.forks.single())?.appid)
        assertEquals(38410L, parsed.steamFor()?.appid)
        val pc = parsed.assets.single().pcFiles!!
        assertEquals("windows", pc.build)
        assertEquals(listOf("master.dat", "data/**"), pc.include)
        assertEquals("zip", pc.delivery)
        assertEquals("master.dat", pc.rootMarker)
    }

    @Test
    fun aPlainLocalFolderMatchesSteamsFolderNameToo() {
        val local = GameNativeLayout.installed(PcStore.OTHER, listOf("Fallout 2" to "l1", "Some Mod" to "l2"))
        val found = GameNativeLayout.match(port, local)
        assertEquals(listOf("Fallout 2" to MatchKind.STEAM_FOLDER), found.map { it.game.name to it.kind })
        assertTrue(found.single().kind.exact)
    }
}
