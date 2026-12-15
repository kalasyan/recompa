package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.sdk.SdkRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class SdkRulesTest {
    private val signer = "ab".repeat(32)
    private val index = CatalogParser.parse(
        """
        {
          "schema_version": 1, "generated_at": "2026-12-08T00:00:00Z",
          "ports": [{
            "id": "demo", "name": "Demo", "game": "Demo", "original_platform": "n64", "type": "recomp",
            "forks": [
              {"repo": "a/demo", "asset_pattern": "apk", "package": "com.demo", "signer_sha256": "$signer",
               "former_lines": [{"signer_sha256": "${"cd".repeat(32)}", "package": "com.demo.old", "since": "2026-01-01"}],
               "release": {"tag": "v1", "name": "v1", "sdk": 1,
                 "asset": {"name": "d.apk", "url": "https://e/d.apk"}}},
              {"repo": "b/demo", "asset_pattern": "apk", "package": "com.demo.b",
               "assets": [{"id": "iso", "label": "ISO", "accepted": [{"sha1": "${"1".repeat(40)}"}], "delivery": {"mode": "intent"}}]}
            ],
            "requirements": {"abi": ["arm64-v8a"], "min_sdk": 24},
            "assets": [
              {"id": "rom", "label": "ROM", "accepted": [{"sha1": "${"a".repeat(40)}"}], "delivery": {"mode": "in_app_picker"}},
              {"id": "data", "label": "Data", "manual": true, "delivery": {"mode": "shared_folder"}}
            ]
          }]
        }
        """.trimIndent(),
    )
    private val port = index.ports.single()

    @Test
    fun releaseSdkIsParsedAndOptional() {
        assertEquals(1, port.forks[0].release?.sdk)
        assertNull(port.forks[1].release?.sdk)
    }

    @Test
    fun assetsComeFromTheVersionOrThePortWithoutManualOnes() {
        assertEquals(listOf("rom"), SdkRules.assetsFor(port, port.forks[0]).map { it.id })
        assertEquals(listOf("iso"), SdkRules.assetsFor(port, port.forks[1]).map { it.id })
    }

    @Test
    fun findsThePortByPackageIncludingFormerOnes() {
        assertEquals("a/demo", SdkRules.findByPackage(index, "com.demo")?.second?.repo)
        assertEquals("a/demo", SdkRules.findByPackage(index, "com.demo.old")?.second?.repo)
        assertNull(SdkRules.findByPackage(index, "com.evil"))
    }

    @Test
    fun signerMustBeThePinnedOne() {
        val fork = port.forks[0]
        assertTrue(SdkRules.signerMatches(fork, listOf(signer.uppercase())))
        assertTrue(SdkRules.signerMatches(fork, listOf("00".repeat(32), signer.chunked(2).joinToString(":"))))
        assertFalse(SdkRules.signerMatches(fork, listOf("00".repeat(32))))
        assertFalse(SdkRules.signerMatches(port.forks[1], listOf(signer)))   // nothing pinned: never
    }

    @Test
    fun refusalsInOrder() {
        assertEquals(SdkRules.Error.UNKNOWN_PORT, (SdkRules.refusal(index, null, listOf(signer), "rom") as SdkRules.Refusal.No).error)
        assertEquals(SdkRules.Error.UNKNOWN_PORT, (SdkRules.refusal(index, "com.evil", listOf(signer), "rom") as SdkRules.Refusal.No).error)
        assertEquals(SdkRules.Error.SIGNER_MISMATCH, (SdkRules.refusal(index, "com.demo", listOf("00".repeat(32)), "rom") as SdkRules.Refusal.No).error)
        assertEquals(SdkRules.Error.UNKNOWN_ASSET, (SdkRules.refusal(index, "com.demo", listOf(signer), "data") as SdkRules.Refusal.No).error)
        assertEquals(SdkRules.Error.UNKNOWN_ASSET, (SdkRules.refusal(index, "com.demo", listOf(signer), "iso") as SdkRules.Refusal.No).error)
        val ok = assertIs<SdkRules.Refusal.Allowed>(SdkRules.refusal(index, "com.demo", listOf(signer), "rom"))
        assertEquals("rom", ok.asset.id)
    }

    @Test
    fun launchSendsOnlyFilesTheCatalogStillAccepts() {
        val fork = port.forks[0]
        assertEquals(listOf("rom"), SdkRules.launchAssets(port, fork, mapOf("rom" to "A".repeat(40))).map { it.id })
        assertEquals(emptyList(), SdkRules.launchAssets(port, fork, mapOf("rom" to "b".repeat(40))))
        assertEquals(emptyList(), SdkRules.launchAssets(port, fork, emptyMap()))
    }

    @Test
    fun declaredVersion() {
        assertEquals(1, SdkRules.declaredVersion(1))
        assertEquals(2, SdkRules.declaredVersion("2"))
        assertNull(SdkRules.declaredVersion(0))
        assertNull(SdkRules.declaredVersion("x"))
        assertNull(SdkRules.declaredVersion(null))
    }

    @Test
    fun aCollectionHandsOverEachGamesFilesWithTheirCollectionIds() {
        val collection = CatalogParser.parse(
            """
            {
              "schema_version": 1, "generated_at": "2026-12-15T00:00:00Z",
              "ports": [{
                "id": "pack", "name": "Pack", "game": "Pack", "original_platform": "n64", "type": "recomp",
                "kind": "collection",
                "forks": [{"repo": "a/pack", "asset_pattern": "apk", "package": "com.pack", "signer_sha256": "$signer",
                  "release": {"tag": "v1", "name": "v1", "sdk": 1, "asset": {"name": "p.apk", "url": "https://e/p.apk"}}}],
                "requirements": {"abi": ["arm64-v8a"], "min_sdk": 24},
                "assets": [{"id": "bios", "label": "BIOS", "accepted": [{"sha1": "${"b".repeat(40)}"}], "delivery": {"mode": "in_app_picker"}}],
                "games": [
                  {"id": "one", "name": "One", "assets": [{"id": "rom", "label": "ROM 1", "accepted": [{"sha1": "${"c".repeat(40)}"}], "delivery": {"mode": "in_app_picker"}}]},
                  {"id": "two", "name": "Two", "assets": [{"id": "rom", "label": "ROM 2", "accepted": [{"sha1": "${"d".repeat(40)}"}], "delivery": {"mode": "in_app_picker"}}]}
                ]
              }]
            }
            """.trimIndent(),
        )
        val pack = collection.ports.single()
        assertEquals(listOf("bios", "one-rom", "two-rom"), SdkRules.assetsFor(pack, pack.forks[0]).map { it.id })
        val allowed = assertIs<SdkRules.Refusal.Allowed>(SdkRules.refusal(collection, "com.pack", listOf(signer), "two-rom"))
        assertEquals("ROM 2", allowed.asset.label)
        assertEquals(listOf("one-rom"), SdkRules.launchAssets(pack, pack.forks[0], mapOf("one-rom" to "c".repeat(40), "two-rom" to "0".repeat(40))).map { it.id })
    }
}
