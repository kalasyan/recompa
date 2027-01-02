package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.AcceptedFile
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Delivery
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.rom.RomIdentifier
import io.github.kalasyan.recompa.core.rom.RomMatch
import io.github.kalasyan.recompa.core.romm.ArchiveMember
import io.github.kalasyan.recompa.core.romm.OkHttpRommApi
import io.github.kalasyan.recompa.core.romm.ResumableDownload
import io.github.kalasyan.recompa.core.romm.RommFile
import io.github.kalasyan.recompa.core.romm.RommLookup
import io.github.kalasyan.recompa.core.romm.RommMatch
import io.github.kalasyan.recompa.core.romm.RommMatcher
import io.github.kalasyan.recompa.core.romm.RommPlatform
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.core.romm.RommRom
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RommFetchTest {
    private val sha = "a".repeat(40)
    private val otherSha = "b".repeat(40)
    private val asset = Asset(id = "rom", label = "ROM", accepted = listOf(AcceptedFile(sha), AcceptedFile(otherSha)),
        delivery = Delivery(DeliveryMode.IN_APP_PICKER), convertFrom = listOf("v64"))

    private fun rom(id: Long, slug: String, files: List<RommFile>, name: String = "Game $id", hash: String? = null) =
        RommRom(id = id, name = name, fsName = "Game $id.zip", fsSizeBytes = 100, platformSlug = slug, platformId = 1, sha1Hash = hash, files = files)

    private class Fake(
        val byHash: Map<String, RommRom> = emptyMap(),
        val search: (String) -> List<RommRom> = { emptyList() },
        val platforms: List<RommPlatform> = listOf(RommPlatform(1, "n64", "n64", "Nintendo 64"), RommPlatform(2, "snes", "snes")),
        val fail: RommResult<Nothing>? = null,
    ) : RommLookup {
        val hashCalls = mutableListOf<String>()
        val searches = mutableListOf<Pair<List<Long>, String>>()
        override fun platforms() = fail ?: RommResult.Ok(platforms)
        override fun romByHash(sha1: String): RommResult<RommRom?> { hashCalls += sha1; return fail ?: RommResult.Ok(byHash[sha1]) }
        override fun searchRoms(platformIds: List<Long>, term: String): RommResult<List<RommRom>> {
            searches += platformIds to term
            return fail ?: RommResult.Ok(search(term))
        }
    }

    private fun input(asset: Asset = this.asset, slugs: List<String> = listOf("n64"), hashOnly: Boolean = false) =
        RommMatcher.Input(asset, "Super Game™ - Deluxe", slugs, "Nintendo 64", hashOnly)

    @Test
    fun anAcceptedHashIsExact() {
        val game = rom(7, "n64", listOf(RommFile(70, "game.z64", 100, sha1Hash = otherSha)))
        val fake = Fake(byHash = mapOf(otherSha to game))
        val match = RommMatcher.match(input(), fake)
        assertIs<RommMatch.Exact>(match)
        assertEquals(70L, match.pick.file?.id)
        assertEquals(listOf(sha, otherSha), fake.hashCalls)
        assertTrue(fake.searches.isEmpty())
    }

    @Test
    fun theSameHashOnAnotherPlatformDoesNotCount() {
        val wrong = rom(8, "snes", listOf(RommFile(80, "game.sfc", 100, sha1Hash = sha)))
        val fake = Fake(byHash = mapOf(sha to wrong), search = { emptyList() })
        assertIs<RommMatch.NotFound>(RommMatcher.match(input(), fake))
    }

    @Test
    fun aZipWithTheFileInsideAndAGameOfManyFiles() {
        val zipped = rom(9, "n64", listOf(
            RommFile(90, "readme.txt", 1),
            RommFile(91, "game.zip", 50, archiveMembers = listOf(ArchiveMember("game.z64", sha))),
        ))
        assertEquals(91L, (RommMatcher.match(input(), Fake(byHash = mapOf(sha to zipped))) as RommMatch.Exact).pick.file?.id)
        // No hash in it: the biggest present file with a fitting extension, else the whole game.
        val many = rom(10, "n64", listOf(
            RommFile(100, "game.v64", 40), RommFile(101, "big.bin", 90), RommFile(102, "gone.v64", 99, missingFromFs = true),
        ))
        assertEquals(100L, RommMatcher.pickFile(many, asset, null)?.id)
        val noFit = rom(11, "n64", listOf(RommFile(110, "a.bin", 40), RommFile(111, "b.bin", 90)))
        assertNull(RommMatcher.pickFile(noFit, asset, null))   // zipOk: the whole game
        assertEquals(111L, RommMatcher.pickFile(noFit, asset.copy(zipOk = false), null)?.id)
        assertEquals(110L, RommMatcher.pickFile(rom(12, "n64", listOf(RommFile(110, "a.bin", 40))), asset, null)?.id)
        // A search result without its files: the game's own file, by its name (not a .zip).
        val bare = RommRom(id = 13, fsName = "Mandelbrot.z64", fsSizeBytes = 1052672, platformSlug = "n64")
        assertNull(RommMatcher.pickFile(bare, asset, null))
        assertEquals("Mandelbrot.z64", io.github.kalasyan.recompa.core.romm.RommPick(bare, null).fileName)
        assertEquals("Mandelbrot.zip", io.github.kalasyan.recompa.core.romm.RommPick(bare.copy(hasMultipleFiles = true), null).fileName)
    }

    @Test
    fun withoutAHashItSearchesByNameAndAsksToConfirm() {
        val fake = Fake(search = { term ->
            if (term == "Super Game") listOf(rom(20, "n64", listOf(RommFile(200, "sg.v64", 10)), name = "Super Game")) else emptyList()
        })
        val match = RommMatcher.match(input(), fake)
        assertIs<RommMatch.Candidates>(match)
        assertEquals("Super Game", match.term)
        // ™ removed, then the subtitle after " - " on the second try; only the port's platforms.
        assertEquals(listOf(listOf(1L) to "Super Game - Deluxe", listOf(1L) to "Super Game"), fake.searches)
        // A search result whose file has an accepted hash is exact after all.
        val exact = Fake(search = { listOf(rom(21, "n64", listOf(RommFile(210, "x.z64", 10, sha1Hash = sha)))) })
        assertIs<RommMatch.Exact>(RommMatcher.match(input(), exact))
        // romm_search wins over the game's name.
        val s3 = Fake()
        RommMatcher.match(input(asset.copy(rommSearch = "Sonic & Knuckles")), s3)
        assertEquals("Sonic & Knuckles", s3.searches.single().second)
    }

    @Test
    fun noPlatformNotFoundErrorsAndFilesRommDoesNotHave() {
        assertEquals(RommMatch.NoPlatform("Nintendo 64"), RommMatcher.match(input(slugs = listOf("ngc")), Fake()))
        assertEquals(RommMatch.NotFound("Super Game", "Nintendo 64"), RommMatcher.match(input(), Fake()))
        assertEquals(RommMatch.Error(RommResult.Unauthorized), RommMatcher.match(input(), Fake(fail = RommResult.Unauthorized)))
        assertEquals(RommMatch.NotApplicable, RommMatcher.match(input(asset.copy(romm = false)), Fake()))
        // After an install: only the hashes, never a search.
        val quiet = Fake()
        assertIs<RommMatch.NotFound>(RommMatcher.match(input(hashOnly = true), quiet))
        assertTrue(quiet.searches.isEmpty())
        // At most 20 hash calls.
        val many = asset.copy(accepted = (1..30).map { AcceptedFile(it.toString().padStart(40, '0')) })
        val counted = Fake()
        RommMatcher.match(input(many), counted)
        assertEquals(RommMatcher.MAX_HASH_CALLS, counted.hashCalls.size)
    }

    @Test
    fun aFileSetUpByHandIsSearchedTooAndOnEveryPlatformWhenAsked() {
        // Vexx: a GameCube port that also takes the PS2 disc, with no hashes in the catalog.
        val disc = Asset(id = "disc", label = "Disc", manual = true, delivery = Delivery(DeliveryMode.IN_APP_PICKER))
        val ngc = Fake(search = { listOf(rom(30, "ngc", emptyList(), name = "Vexx")) }, platforms = listOf(RommPlatform(3, "ngc")))
        assertIs<RommMatch.Candidates>(RommMatcher.match(input(disc, listOf("ngc")), ngc))
        val ps2 = Fake(search = { listOf(rom(31, "ps2", emptyList(), name = "Vexx")) }, platforms = listOf(RommPlatform(4, "ps2")))
        assertIs<RommMatch.NoPlatform>(RommMatcher.match(input(disc, listOf("ngc")), ps2))
        val found = RommMatcher.match(input(disc, emptyList()), ps2)
        assertIs<RommMatch.Candidates>(found)
        assertEquals("ps2", found.picks.single().rom.platformSlug)
    }

    private fun zip(name: String, vararg entries: String) = File(tmp, name).apply {
        java.util.zip.ZipOutputStream(outputStream()).use { z ->
            entries.forEach { z.putNextEntry(java.util.zip.ZipEntry(it)); z.write(it.toByteArray()); z.closeEntry() }
        }
    }

    @Test
    fun aFileSetUpByHandIsKeptAsItCame() {
        val disc = Asset(id = "disc", label = "Disc", accepted = listOf(AcceptedFile(sha)), manual = true, delivery = Delivery(DeliveryMode.IN_APP_PICKER))
        val work = File(tmp, "w")
        // Another hash than the catalog's is no wrong version here.
        val plain = RomIdentifier.keepFile(disc, File(tmp, "x").apply { writeText("rvz") }, "Vexx (Europe).rvz", work)
        assertIs<RomMatch.Unverifiable>(plain)
        assertEquals("Vexx (Europe).rvz", plain.fileName)
        val one = RomIdentifier.keepFile(disc, zip("one.zip", "Vexx.iso"), "Vexx.zip", work) as RomMatch.Unverifiable
        assertEquals("Vexx.iso", one.fileName)
        assertEquals("Vexx.iso", one.file.readText())
        val two = RomIdentifier.keepFile(disc, zip("two.zip", "Vexx.cue", "Vexx.bin"), "Vexx.zip", work) as RomMatch.Unverifiable
        assertEquals("Vexx.zip", two.fileName)
        assertEquals(listOf("disc.prepared"), work.list()!!.toList())
    }

    private val tmp = Files.createTempDirectory("romm").toFile()
    private val server = MockWebServer().apply { start() }

    @AfterTest
    fun cleanup() {
        server.shutdown()
        tmp.deleteRecursively()
    }

    @Test
    fun identifyFileMovesTheDownloadInsteadOfCopyingIt() {
        val bytes = Random(1).nextBytes(2 * 1024 * 1024)
        val sha1 = RomIdentifier.sha1Hex(bytes)
        val a = Asset(id = "data", label = "Data", accepted = listOf(AcceptedFile(sha1)), delivery = Delivery(DeliveryMode.IN_APP_PICKER))
        val viaStream = RomIdentifier.identify(a, ByteArrayInputStream(bytes), "game.bin", File(tmp, "a"))
        val work = File(tmp, "b").apply { mkdirs() }
        val downloaded = File(work, "data.romm").apply { writeBytes(bytes) }
        val viaFile = RomIdentifier.identifyFile(a, downloaded, "game.bin", work)
        assertIs<RomMatch.Accepted>(viaStream)
        assertIs<RomMatch.Accepted>(viaFile)
        assertEquals(viaStream.fileName, viaFile.fileName)
        assertTrue(viaFile.file.readBytes().contentEquals(bytes))
        assertFalse(downloaded.exists())
        // Only the prepared file is left: nothing was kept twice.
        assertEquals(listOf("data.prepared"), work.list()!!.toList())
    }

    @Test
    fun aDownloadResumesWithARangeOrStartsOverOnA200() {
        val bytes = Random(2).nextBytes(300_000)
        val client = OkHttpClient()
        val download = ResumableDownload(client)
        val url = server.url("/api/roms/1/content/game.z64").toString()
        val part = File(tmp, "rom.romm.part").apply { writeBytes(bytes.copyOfRange(0, 100_000)) }

        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 100000-299999/300000")
            .setBody(Buffer().write(bytes.copyOfRange(100_000, 300_000))))
        var last = 0L to (null as Long?)
        assertEquals(ResumableDownload.Outcome.Done, download.download(url, "rmm_t", part, { d, t -> last = d to t }, { false }))
        val request = server.takeRequest()
        assertEquals("bytes=100000-", request.getHeader("Range"))
        assertEquals("Bearer rmm_t", request.getHeader("Authorization"))
        assertTrue(part.readBytes().contentEquals(bytes))
        assertEquals(300_000L to 300_000L, last)

        // A zip made on the fly comes whole (200): the part starts again from 0.
        part.writeBytes(bytes.copyOfRange(0, 50_000))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(bytes)))
        assertEquals(ResumableDownload.Outcome.Done, download.download(url, "rmm_t", part, { _, _ -> }, { false }))
        assertTrue(part.readBytes().contentEquals(bytes))

        // Paused: the part stays for later. 401: the token was turned down.
        part.delete()
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(bytes)))
        assertEquals(ResumableDownload.Outcome.Stopped, download.download(url, "rmm_t", part, { _, _ -> }, { true }))
        server.takeRequest(); server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(ResumableDownload.Outcome.Failed(RommResult.Unauthorized), download.download(url, "bad", part, { _, _ -> }, { false }))
    }

    @Test
    fun hashAndSearchCalls() {
        val api = OkHttpRommApi(OkHttpClient())
        val base = server.url("/").toString().trimEnd('/')
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail": "Not found"}"""))
        assertEquals(RommResult.Ok(null), api.romByHash(base, "t", sha.uppercase()))
        assertEquals("/api/roms/by-hash?sha1_hash=$sha", server.takeRequest().path)
        server.enqueue(MockResponse().setBody("""{"items": [{"id": 5, "name": "Zelda", "fs_name": "Zelda.z64", "platform_slug": "n64",
            "files": [{"id": 50, "file_name": "Zelda.z64", "file_size_bytes": 8, "sha1_hash": "$sha"}]}], "total": 1}"""))
        val found = (api.searchRoms(base, "t", listOf(1, 2), "Zelda & Link") as RommResult.Ok).value
        assertEquals(50L, found.single().files.single().id)
        assertEquals("/api/roms?platform_ids=1&platform_ids=2&search_term=Zelda%20%26%20Link&order_by=relevance&limit=10",
            server.takeRequest().path)
        assertEquals("$base/api/roms/5/content/Zelda%20(USA).z64?file_ids=50",
            api.contentUrl(base, found.single(), 50, "Zelda (USA).z64"))
    }
}
