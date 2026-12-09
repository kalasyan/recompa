package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.catalog.DeviceReport
import io.github.kalasyan.recompa.core.catalog.LiveReports
import io.github.kalasyan.recompa.core.catalog.PortSearch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CollectionTest {
    private val text = """
        {
          "schema_version": 1,
          "generated_at": "2026-12-09T00:00:00Z",
          "ports": [{
            "id": "trilogy", "name": "Trilogy", "game": "Trilogy Collection", "kind": "collection",
            "original_platform": "xbox360", "type": "recomp", "aliases": ["two-old"],
            "forks": [{"repo": "team/trilogy", "asset_pattern": "\\.apk$", "dual_screen": false,
              "release": {"tag": "v1", "name": "v1", "asset": {"name": "t.apk", "url": "https://example.com/t.apk", "sha256": "ab"}}}],
            "requirements": {"abi": ["arm64-v8a"], "min_sdk": 30},
            "assets": [{"id": "keys", "label": "Keys", "delivery": {"mode": "in_app_picker"}}],
            "games": [
              {"id": "one", "name": "Gears One", "original_platform": "xbox360", "port": "one-page", "cover": "https://c/1.png",
               "assets": [{"id": "disc", "label": "Disc", "manual": true, "delivery": {"mode": "in_app_picker"}},
                          {"id": "dlc", "label": "DLC", "manual": true, "optional": true, "delivery": {"mode": "in_app_picker"}}],
               "reports": [{"device": "AYN Thor", "great": 2}]},
              {"id": "two", "name": "Racing Two", "original_platform": "pc", "formerly": "two-old", "dual_screen": true,
               "known_issues": [{"id": "k1", "text": "Crashes in act 3"}]}
            ],
            "i18n": {"es": {"description": "Una colección",
              "assets": {"keys": {"label": "Claves"}, "one/disc": {"label": "Disco"}},
              "known_issues": {"games/two": {"k1": "Se cierra en el acto 3"}}}}
          }, {
            "id": "one-page", "name": "Gears One", "game": "Gears One", "original_platform": "xbox360", "type": "recomp",
            "collections": [{"id": "trilogy", "game": "one"}],
            "forks": [{"repo": "other/one", "asset_pattern": "\\.apk$", "release": null}],
            "requirements": {"abi": ["arm64-v8a"], "min_sdk": 24}
          }],
          "linked_pages": [{
            "id": "three-page", "name": "Three", "game": "Three", "original_platform": "pc", "type": "recomp",
            "collections": [{"id": "trilogy", "game": "two"}], "forks": [],
            "requirements": {"abi": ["arm64-v8a"], "min_sdk": 24}
          }]
        }
    """.trimIndent()

    private val index = CatalogParser.parse(text)
    private val trilogy = index.ports.first { it.id == "trilogy" }

    @Test
    fun parsesTheGamesOfACollectionAndTheLinkedPages() {
        assertTrue(trilogy.isCollection)
        assertEquals(listOf("one", "two"), trilogy.games.map { it.id })
        val one = trilogy.game("one")!!
        assertEquals("one-page", one.port)
        assertEquals(listOf("disc"), one.requiredAssets.map { it.id })
        assertTrue(one.assets[1].optional)
        assertEquals(2, one.reports.single().great)
        assertEquals("two-old", trilogy.game("two")!!.formerly)
        // Pages only in a collection come in as pages too, with no version.
        val three = index.ports.first { it.id == "three-page" }
        assertTrue(three.forks.isEmpty())
        assertEquals("trilogy", three.collections.single().id)
        assertTrue(index.linkedPages.isEmpty())
        assertFalse(index.ports.first { it.id == "one-page" }.isCollection)
    }

    @Test
    fun aCollectionIsUnderEachGamesPlatformAndUsesTheSecondScreenIfAGameDoes() {
        assertEquals(listOf("xbox360", "pc"), trilogy.platforms)
        assertTrue(trilogy.dualScreen)
    }

    @Test
    fun searchFindsACollectionByItsGames() {
        assertTrue(PortSearch.matches(trilogy, "racing two"))
        assertTrue(PortSearch.matches(trilogy, "trilogy"))
        // Words from two different games are not one game.
        assertFalse(PortSearch.matches(trilogy, "gears racing"))
    }

    @Test
    fun absorbedIdsAndGamePagesLeadToTheCollection() {
        assertEquals("trilogy", index.portFor("two-old")?.id)
        assertEquals("two", index.absorbedBy("two-old")?.second?.id)
        assertNull(index.absorbedBy("one-page"))
        assertEquals(listOf("trilogy", "two-old", "one-page"), trilogy.recordIds)
    }

    @Test
    fun gamesAreLocalized() {
        val es = trilogy.localized("es")
        assertEquals("Claves", es.assets.single().label)
        assertEquals("Disco", es.game("one")!!.assets[0].label)
        assertEquals("DLC", es.game("one")!!.assets[1].label)
        assertEquals("Se cierra en el acto 3", es.game("two")!!.knownIssues.single().text)
    }

    @Test
    fun liveReportsCarryTheGames() {
        val catalogRows = trilogy.game("one")!!.reports
        val old = LiveReports(reports = mapOf("trilogy" to emptyList()))
        assertEquals(catalogRows, old.gameReports("trilogy", "one", catalogRows))
        val live = LiveReports(
            reports = mapOf("trilogy" to listOf(DeviceReport("Odin 2", great = 1))),
            games = mapOf("trilogy" to mapOf("two" to listOf(DeviceReport("Odin 2", great = 1)))),
        )
        assertEquals(emptyList(), live.gameReports("trilogy", "one", catalogRows))
        assertEquals(1, live.gameReports("trilogy", "two", emptyList()).single().great)
        val sent = live.withReport("trilogy", "team/trilogy", "Pixel", "broken", "v1", emptyList(), game = "one")
        assertEquals(1, sent.gameReports("trilogy", "one", catalogRows).single().broken)
    }
}
