package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.PcFiles
import io.github.kalasyan.recompa.core.gog.GogBuildChoice
import io.github.kalasyan.recompa.core.gog.GogChunk
import io.github.kalasyan.recompa.core.gog.GogContent
import io.github.kalasyan.recompa.core.steam.SteamChunkSpan
import io.github.kalasyan.recompa.core.steam.SteamChunks
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GogContentTest {
    private fun deflate(bytes: ByteArray): ByteArray {
        val d = Deflater().apply { setInput(bytes); finish() }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        return out.toByteArray()
    }

    @Test
    fun ownedGames() {
        assertEquals(setOf("1207658904", "1308320804"), GogContent.ownedGames("""{"owned":[1207658904,1308320804]}"""))
        assertEquals(emptySet(), GogContent.ownedGames("""{}"""))
    }

    private val builds = """{"total_count":3,"items":[
        {"build_id":"5555","product_id":"1308320804","os":"windows","branch":"beta","generation":2,"link":"https://cdn.gog.com/content-system/v2/meta/aa/bb/beta"},
        {"build_id":"4444","product_id":"1308320804","os":"windows","branch":null,"generation":2,"link":"https://cdn.gog.com/content-system/v2/meta/cc/dd/new"},
        {"build_id":"3333","product_id":"1308320804","os":"windows","branch":null,"generation":2,"link":"https://cdn.gog.com/content-system/v2/meta/ee/ff/old"}]}"""

    @Test
    fun buildsNewestPublicFixedOrOnlyOld() {
        assertEquals("4444", (GogContent.chooseBuild(builds, null) as GogBuildChoice.Ok).build.id)
        assertEquals("3333", (GogContent.chooseBuild(builds, "3333") as GogBuildChoice.Ok).build.id)
        assertEquals(GogBuildChoice.None, GogContent.chooseBuild(builds, "999"))
        val old = """{"items":[{"build_id":"1","generation":1,"link":"x","branch":null}]}"""
        assertEquals(GogBuildChoice.OnlyOld, GogContent.chooseBuild(old, null))
        assertEquals(GogBuildChoice.None, GogContent.chooseBuild("""{"items":[]}""", null))
    }

    private val buildManifest = """{"baseProductId":"1308320804","installDirectory":"Hollow Knight","depots":[
        {"productId":"1308320804","manifest":"aaa111","languages":["*"],"size":100},
        {"productId":"1308320804","manifest":"es1","languages":["es-ES"],"size":10},
        {"productId":"1308320804","manifest":"en1","languages":["en-US"],"size":10},
        {"productId":"1308320804","manifest":"x32","languages":["*"],"osBitness":["32"],"size":10},
        {"productId":"1234","manifest":"dlc","languages":["*"],"size":10}]}"""

    @Test
    fun depotsByLanguageBitnessAndOwnedDlc() {
        val m = GogContent.parseBuildManifest(buildManifest)
        assertEquals("Hollow Knight", m.installDirectory)
        assertEquals(listOf("aaa111", "es1"), GogContent.chooseDepots(m, "es-ES", emptySet()).map { it.manifest })
        assertEquals(listOf("aaa111", "en1"), GogContent.chooseDepots(m, "de", emptySet()).map { it.manifest })
        assertEquals(listOf("aaa111", "en1", "dlc"), GogContent.chooseDepots(m, "en", setOf("1234")).map { it.manifest })
        assertEquals("es", GogContent.gogLanguage("es-ES"))
    }

    @Test
    fun planFiltersTheDepotFiles() {
        val depot = """{"depot":{"items":[
            {"type":"DepotFile","path":"Hollow Knight_Data\\level1","chunks":[{"md5":"a","size":100,"compressedMd5":"b","compressedSize":50},{"md5":"c","size":20,"compressedMd5":"d","compressedSize":10}]},
            {"type":"DepotFile","path":"hollow_knight.exe","chunks":[{"md5":"e","size":5,"compressedMd5":"f","compressedSize":5}]},
            {"type":"DepotDirectory","path":"Hollow Knight_Data"}]}}"""
        val files = GogContent.parseDepotManifest(depot)
        assertEquals(listOf("Hollow Knight_Data/level1", "hollow_knight.exe"), files.map { it.path })
        assertEquals(120L, files[0].size)
        val plan = GogContent.plan("hk/game", "Hollow Knight", "1308320804", mapOf("aaa111" to files), PcFiles(include = listOf("*_Data/**")))
        assertEquals(listOf("Hollow Knight_Data/level1"), plan.files.map { it.path })
        assertEquals(120L, plan.totalBytes)
        assertEquals(GogContent.Ref("1308320804", "aaa111", "Hollow Knight_Data/level1"), GogContent.parseRef(plan.files[0].ref))
        assertEquals("aa/a1/aaa111", GogContent.galaxyPath("aaa111"))
    }

    @Test
    fun chunksAreCheckedAndInflated() {
        val data = Random(5).nextBytes(10_000)
        val packed = deflate(data)
        val chunk = GogChunk(GogContent.md5(data), data.size.toLong(), GogContent.md5(packed), packed.size.toLong())
        assertTrue(GogContent.openChunk(packed, chunk).contentEquals(data))
        assertFailsWith<GogContent.ChunkException> { GogContent.openChunk(packed.copyOf().also { it[5] = (it[5] + 1).toByte() }, chunk) }
        assertFailsWith<GogContent.ChunkException> { GogContent.openChunk(packed, chunk.copy(md5 = "0".repeat(32))) }
        // Manifests come zlib-compressed or plain.
        assertEquals("""{"a":1}""", GogContent.manifestText(deflate("""{"a":1}""".toByteArray())))
        assertEquals("""{"a":1}""", GogContent.manifestText("""{"a":1}""".toByteArray()))
        // Resume: the same chunk spans as Steam's.
        val spans = listOf(SteamChunkSpan(0, 100), SteamChunkSpan(100, 20))
        assertEquals(1 to 100L, SteamChunks.resumeAt(spans, 110))
    }

    @Test
    fun secureLinkUrls() {
        val body = """{"urls":[{"endpoint_name":"fastly","url_format":"{base_url}/token=nva={expires_at}~{token}{path}",
            "parameters":{"base_url":"https://gog-cdn-fastly.gog.com","path":"/content-system/v2/store/1308320804","expires_at":"1","token":"tok"},"priority":10}]}"""
        val endpoint = GogContent.secureEndpoints(body).single()
        assertEquals("https://gog-cdn-fastly.gog.com/token=nva=1~tok/content-system/v2/store/1308320804/ab/cd/abcdef",
            GogContent.chunkUrl(endpoint, "abcdef"))
    }
}
