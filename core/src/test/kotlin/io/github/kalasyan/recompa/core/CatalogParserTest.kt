package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.UnsupportedCatalogException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogParserTest {
    private val sample = """
        {
          "schema_version": 1,
          "generated_at": "2026-10-27T00:00:00Z",
          "future_field": true,
          "ports": [{
            "id": "starship", "name": "Starship", "game": "Star Fox 64",
            "original_platform": "n64", "type": "decomp",
            "forks": [
              {"repo": "a/old", "asset_pattern": "\\.apk$", "release": null},
              {"repo": "izzy2lost/Starship", "asset_pattern": "\\.apk$",
               "release": {"tag": "v1.2", "name": "v1.2", "prerelease": false,
                 "asset": {"name": "starship.apk", "url": "https://example.com/s.apk", "size": 42, "sha256": "ab"}}}
            ],
            "requirements": {"abi": ["arm64-v8a"], "min_sdk": 24},
            "assets": [{"id": "rom", "label": "ROM", "accepted": [], "delivery": {"mode": "in_app_picker"}}],
            "art": {"steamgriddb_id": 7, "cover": "https://cdn.example/c.png", "logo": "https://cdn.example/l.png"}
          }]
        }
    """.trimIndent()


    @Test
    fun parsesSignatureFormerLinesAndSaves() {
        val text = """
            {
              "schema_version": 1,
              "generated_at": "2026-11-23T00:00:00Z",
              "ports": [{
                "id": "luigis-mansion", "name": "Luigi's Mansion", "game": "Luigi's Mansion",
                "original_platform": "gamecube", "type": "recomp",
                "forks": [{
                  "repo": "JayElDragon/luigis-mansion-android", "asset_pattern": "\\.apk$",
                  "package": "com.personal.luigismansion", "signer_sha256": "new",
                  "release": {"tag": "V3.2", "name": "V3.2", "prerelease": false,
                    "notes_url": "https://github.com/JayElDragon/luigis-mansion-android/releases/tag/V3.0",
                    "asset": {"name": "l.apk", "url": "https://example.com/l.apk", "sha256": "n"}},
                  "history": [{"tag": "V3.1", "name": "V3.1", "asset": {"name": "l.apk", "url": "u", "sha256": "n"}}],
                  "signature": {"since_tag": "V3.0", "since_at": "2026-11-17T19:00:00Z",
                    "kind": "signer+package", "notes_url": "https://example.com/notes",
                    "changes": 2, "unstable": true},
                  "former_lines": [{
                    "signer_sha256": "old", "package": "com.personal.luigismansion",
                    "until_tag": "LuigiV2.0", "until_at": "2026-10-25T00:14:28Z",
                    "release": {"tag": "LuigiV2.0", "name": "LuigiV2.0",
                      "asset": {"name": "l.apk", "url": "u", "sha256": "o"}},
                    "history": [{"tag": "LuigiV1.0", "name": "LuigiV1.0", "asset": {"name": "l.apk", "url": "u", "sha256": "o"}}]
                  }],
                  "saves": {"location": "app", "path": "/data/saves", "export_md": "Options → Export"}
                }],
                "requirements": {"abi": ["arm64-v8a"], "min_sdk": 24}
              }]
            }
        """.trimIndent()
        val fork = CatalogParser.parse(text).ports.single().forks.single()
        assertEquals("https://github.com/JayElDragon/luigis-mansion-android/releases/tag/V3.0", fork.release?.notesUrl)
        assertEquals("V3.0", fork.signature?.sinceTag)
        assertTrue(fork.signature?.packageChanged == true)
        assertEquals(2, fork.signature?.changes)
        assertTrue(fork.signature?.unstable == true)
        assertEquals("old", fork.formerLines.single().signerSha256)
        assertEquals("LuigiV2.0", fork.formerLines.single().untilTag)
        assertEquals("LuigiV1.0", fork.formerLines.single().history.single().tag)
        assertEquals("app", fork.saves?.location)
        assertEquals("/data/saves", fork.saves?.path)
        assertEquals("Options → Export", fork.saves?.exportMd)
    }

    @Test
    fun aVersionCanComeFromAnotherPlatform() {
        val port = CatalogParser.parse(sample.replace(
            "{\"repo\": \"a/old\", \"asset_pattern\"",
            "{\"repo\": \"a/old\", \"original_platform\": \"pc\", \"asset_pattern\"",
        )).ports.single()
        assertEquals("pc", port.platformOf(port.fork("a/old")!!))
        assertEquals("n64", port.platformOf(port.fork("izzy2lost/Starship")!!))
        assertEquals(listOf("n64", "pc"), port.platforms)
        assertEquals(listOf("n64"), CatalogParser.parse(sample).ports.single().platforms)
    }

    @Test
    fun hidesRecompaItself() {
        val withSelf = sample.replace(
            "\"ports\": [{",
            "\"ports\": [{\"id\": \"recompa-app\", \"name\": \"Recompa\", \"game\": \"Recompa\", " +
                "\"original_platform\": \"other\", \"type\": \"source-port\", \"forks\": [], " +
                "\"requirements\": {\"abi\": [], \"min_sdk\": 26}}, {",
        )
        assertEquals(listOf("starship"), CatalogParser.parse(withSelf).ports.map { it.id })
    }

    @Test
    fun parsesIndexAndIgnoresUnknownFields() {
        val port = CatalogParser.parse(sample).ports.single()
        assertEquals("Star Fox 64", port.game)
        assertEquals(DeliveryMode.IN_APP_PICKER, port.assets.single().delivery.mode)
        assertNull(port.forks.first().release)
        assertEquals("https://cdn.example/c.png", port.art?.cover)
        assertNull(port.art?.hero)
        assertNull(CatalogParser.parse(sample).feedbackUrl)
    }

    @Test
    fun readsFeedbackUrl() {
        val index = CatalogParser.parse(sample.replace("\"future_field\"", "\"feedback_url\": \"https://f.example\", \"x\""))
        assertEquals("https://f.example", index.feedbackUrl)
    }

    @Test
    fun readsServerLists() {
        assertEquals(emptyMap(), CatalogParser.parse(sample).servers)
        val index = CatalogParser.parse(sample.replace("\"future_field\"",
            "\"servers\": {\"files\": [\"https://files.example\"]}, \"x\""))
        assertEquals(listOf("https://files.example"), index.servers["files"])
    }

    @Test
    fun readsPlatformNames() {
        assertEquals(emptyList(), CatalogParser.parse(sample).platforms)
        val index = CatalogParser.parse(sample.replace("\"future_field\"",
            "\"platforms\": [{\"id\": \"dreamcast\", \"name\": \"Dreamcast\"}], \"x\""))
        assertEquals("Dreamcast", index.platforms.single { it.id == "dreamcast" }.name)
    }

    @Test
    fun maliGoodCountsOnlyVersionsWithARelease() {
        assertEquals(false, CatalogParser.parse(sample).ports.single().maliGood)
        val onOld = CatalogParser.parse(sample.replace("{\"repo\": \"a/old\",", "{\"repo\": \"a/old\", \"mali\": \"good\","))
        assertEquals("good", onOld.ports.single().forks.first().mali)
        assertEquals(false, onOld.ports.single().maliGood)
        val onNew = CatalogParser.parse(sample.replace("{\"repo\": \"izzy2lost/Starship\",", "{\"repo\": \"izzy2lost/Starship\", \"mali\": \"good\","))
        assertEquals(true, onNew.ports.single().maliGood)
        val partial = CatalogParser.parse(sample.replace("{\"repo\": \"izzy2lost/Starship\",", "{\"repo\": \"izzy2lost/Starship\", \"mali\": \"partial\","))
        assertEquals(false, partial.ports.single().maliGood)
    }

    @Test
    fun dualScreenCountsOnlyVersionsWithARelease() {
        assertEquals(false, CatalogParser.parse(sample).ports.single().dualScreen)
        val onOld = CatalogParser.parse(sample.replace("{\"repo\": \"a/old\",", "{\"repo\": \"a/old\", \"dual_screen\": true,"))
        assertEquals(true, onOld.ports.single().forks.first().dualScreen)
        assertEquals(false, onOld.ports.single().dualScreen)
        val onNew = CatalogParser.parse(sample.replace("{\"repo\": \"izzy2lost/Starship\",", "{\"repo\": \"izzy2lost/Starship\", \"dual_screen\": true,"))
        assertEquals(true, onNew.ports.single().dualScreen)
    }

    @Test
    fun recommendedForkSkipsForksWithoutRelease() {
        val port = CatalogParser.parse(sample).ports.single()
        assertEquals("izzy2lost/Starship", port.recommendedFork?.repo)
    }

    @Test
    fun rejectsNewerSchema() {
        val newer = sample.replace("\"schema_version\": 1", "\"schema_version\": 2")
        assertFailsWith<UnsupportedCatalogException> { CatalogParser.parse(newer) }
    }

    @Test
    fun rejectsMalformedJson() {
        assertFailsWith<IllegalArgumentException> { CatalogParser.parse("{\"ports\": 3}") }
    }
}
