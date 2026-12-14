package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.catalog.SteamApp
import io.github.kalasyan.recompa.core.sources.GameNativeLayout
import io.github.kalasyan.recompa.core.sources.PcStore
import io.github.kalasyan.recompa.core.sources.SourceMatches
import kotlin.test.Test
import kotlin.test.assertEquals

class SourceMatchesTest {
    private fun port(id: String, game: String, steam: SteamApp? = null, gogId: String? = null, forks: List<Fork> = emptyList()) =
        Port(id = id, name = game, game = game, originalPlatform = "pc", type = "source-port", steam = steam, gogId = gogId,
            forks = forks, requirements = Requirements(listOf("arm64-v8a"), 24))

    private val games = GameNativeLayout.installed(PcStore.STEAM, listOf("Fallout 2" to "a", "Half-Life" to "b")) +
        GameNativeLayout.installed(PcStore.GOG, listOf("Quake 4" to "c")) +
        listOfNotNull(GameNativeLayout.parseSyncFile("Morrowind.gog", "1435828767"))

    private val ports = listOf(
        port("fallout2-ce", "Fallout 2", steam = SteamApp(38410, "Fallout 2")),
        // Same name, but no store id: not exact, so not "ready to play".
        port("quake4", "Quake 4"),
        port("openmw", "The Elder Scrolls III: Morrowind", gogId = "1435828767"),
        port("doom", "DOOM", steam = SteamApp(2280, "Ultimate Doom")),
        // Only a version says which Steam game it takes.
        port("xash", "Xash3D", forks = listOf(Fork(repo = "a/b", assetPattern = "apk", steam = SteamApp(70, "Half-Life")))),
    )

    @Test
    fun onlyExactMatchesCount() {
        assertEquals(setOf("fallout2-ce", "openmw", "xash"), SourceMatches.exactPortIds(ports, games))
        assertEquals(emptySet(), SourceMatches.exactPortIds(ports, emptyList()))
    }

    @Test
    fun anySourceAndRoundTrip() {
        val all = SourceMatches.any(mapOf("gamenative" to setOf("b", "a"), "romm" to setOf("c", "a")))
        assertEquals(setOf("a", "b", "c"), all)
        assertEquals("a\nb\nc", SourceMatches.encode(all))
        assertEquals(all, SourceMatches.decode("a\n\nb\nc\n"))
        assertEquals(emptySet(), SourceMatches.decode(null))
    }
}
