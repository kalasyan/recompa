package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.download.ByteSource
import io.github.kalasyan.recompa.core.download.DownloadJob
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.DownloadSpace
import io.github.kalasyan.recompa.core.download.DownloadState
import io.github.kalasyan.recompa.core.download.HttpByteSource
import io.github.kalasyan.recompa.core.download.LocalFileWriter
import io.github.kalasyan.recompa.core.download.Opened
import io.github.kalasyan.recompa.core.download.PlannedFile
import io.github.kalasyan.recompa.core.download.SourceException
import io.github.kalasyan.recompa.core.rom.RomIdentifier
import io.github.kalasyan.recompa.core.store.SecretFile
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoresBaseTest {
    private val tmp = Files.createTempDirectory("stores").toFile()

    @AfterTest
    fun cleanup() {
        tmp.deleteRecursively()
    }

    @Test
    fun secretFilesAreSealedAndOnlyTheirKeyOpensThem() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val file = File(tmp, "secure/romm.json")
        val store = SecretFile(file) { key }
        assertNull(store.read())
        store.write(mapOf("url" to "http://192.168.1.5:8080", "token" to "rmm_secret"))
        assertFalse("rmm_secret" in file.readText())
        assertEquals("rmm_secret", store.read()?.get("token"))
        assertNull(SecretFile(file) { other }.read())   // a new device: start again
        store.delete()
        assertFalse(store.exists)
    }

    @Test
    fun writerFindsExistingFoldersInAnyCase() {
        val writer = LocalFileWriter(tmp)
        File(tmp, "Fallout 2/DATA").mkdirs()
        writer.ensureDir("fallout 2/data/sound")
        assertTrue(File(tmp, "Fallout 2/DATA/sound").isDirectory)
        writer.open("fallout 2/MASTER.DAT").use { w ->
            w.write(10, byteArrayOf(2, 3))
            w.write(0, byteArrayOf(1))
            assertEquals(12, w.size())
            w.truncate(11)
        }
        assertEquals(11, writer.size("Fallout 2/master.dat"))
        writer.rename("fallout 2/master.dat", "Fallout 2/master.dat.ok")
        assertTrue(writer.exists("FALLOUT 2/MASTER.DAT.OK"))
        writer.delete("Fallout 2")
        assertFalse(File(tmp, "Fallout 2").exists())
    }

    private fun bytes(seed: Int, size: Int) = Random(seed).nextBytes(size)

    /** A source over byte arrays, by ref, that can fail after some bytes (a dropped network). */
    private class Arrays(val data: Map<String, ByteArray>, var failAfter: Int? = null) : ByteSource {
        val offsets = mutableListOf<Long>()
        override fun open(file: PlannedFile, offset: Long): Opened {
            offsets += offset
            val all = data[file.ref] ?: throw SourceException(SourceException.Reason.NOT_FOUND)
            val from = all.copyOfRange(offset.toInt(), all.size)
            val limit = failAfter
            val stream = if (limit == null) ByteArrayInputStream(from) else object : java.io.InputStream() {
                var read = 0
                val inner = ByteArrayInputStream(from)
                override fun read(): Int {
                    if (read >= limit) throw java.io.IOException("dropped")
                    read++
                    return inner.read()
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (read >= limit) throw java.io.IOException("dropped")
                    val n = inner.read(b, off, minOf(len, limit - read))
                    if (n > 0) read += n
                    return n
                }
            }
            return Opened(offset, stream, all.size.toLong())
        }
    }

    @Test
    fun aPlanIsDownloadedCheckedAndResumedAfterAStop() {
        val a = bytes(1, 300_000)
        val b = bytes(2, 50_000)
        val plan = DownloadPlan("hk/game", "steam", "Hollow Knight", listOf(
            PlannedFile("Hollow Knight/a.bin", a.size.toLong(), RomIdentifier.sha1Hex(a), "a"),
            PlannedFile("Hollow Knight/data/b.bin", b.size.toLong(), RomIdentifier.sha1Hex(b), "b"),
        ))
        // The plan and its state survive on disk as text.
        assertEquals(plan, Json.decodeFromString(DownloadPlan.serializer(), Json.encodeToString(DownloadPlan.serializer(), plan)))
        val writer = LocalFileWriter(tmp)
        val source = Arrays(mapOf("a" to a, "b" to b), failAfter = 120_000)
        var saved = DownloadState()
        val first = DownloadJob(plan, writer, source, saved, { saved = it }, {}, { false }).run()
        assertEquals(DownloadJob.Outcome.Failed(SourceException.Reason.UNREACHABLE), first)
        assertEquals(120_000L, saved.partial["Hollow Knight/a.bin"])
        // Recompa restarts: the job carries on from the saved bytes.
        source.failAfter = null
        val again = DownloadJob(plan, writer, source, Json.decodeFromString(DownloadState.serializer(),
            Json.encodeToString(DownloadState.serializer(), saved)), { saved = it }, {}, { false })
        assertEquals(DownloadJob.Outcome.Done, again.run())
        assertEquals(listOf(0L, 120_000L, 0L), source.offsets)
        assertTrue(File(tmp, "Hollow Knight/a.bin").readBytes().contentEquals(a))
        assertTrue(File(tmp, "Hollow Knight/data/b.bin").readBytes().contentEquals(b))
        assertEquals(setOf("Hollow Knight/a.bin", "Hollow Knight/data/b.bin"), saved.done)
        assertFalse(File(tmp, "Hollow Knight/a.bin.part").exists())
    }

    @Test
    fun pauseKeepsThePartAndABadHashIsDropped() {
        val a = bytes(3, 200_000)
        val plan = DownloadPlan("x/y", "romm", "X", listOf(PlannedFile("a.bin", a.size.toLong(), "1".repeat(40), "a")))
        var saved = DownloadState()
        var calls = 0
        val stopped = DownloadJob(plan, LocalFileWriter(tmp), Arrays(mapOf("a" to a)), saved, { saved = it }, {}, { calls++ > 1 }).run()
        assertEquals(DownloadJob.Outcome.Stopped, stopped)
        assertTrue(File(tmp, "a.bin.part").exists())
        val bad = DownloadJob(plan, LocalFileWriter(tmp), Arrays(mapOf("a" to a)), saved, { saved = it }, {}, { false }).run()
        assertEquals(DownloadJob.Outcome.BadHash("a.bin"), bad)
        assertFalse(File(tmp, "a.bin.part").exists() || File(tmp, "a.bin").exists())
        val missing = DownloadJob(plan.copy(files = listOf(plan.files[0].copy(ref = "gone"))), LocalFileWriter(tmp),
            Arrays(emptyMap()), DownloadState(), {}, {}, { false }).run()
        assertEquals(DownloadJob.Outcome.Failed(SourceException.Reason.NOT_FOUND), missing)
    }

    @Test
    fun spaceLeftToDownload() {
        val plan = DownloadPlan("k", "steam", "K", listOf(PlannedFile("a", 1000, null, "a"), PlannedFile("b", 500, null, "b")))
        assertEquals(0, DownloadSpace.missing(plan, DownloadState(), null))
        assertEquals(1500 + DownloadSpace.MARGIN - 100, DownloadSpace.missing(plan, DownloadState(), 100))
        assertEquals(500 + DownloadSpace.MARGIN - 600, DownloadSpace.missing(plan, DownloadState(done = setOf("a")), 600))
        assertEquals(0, DownloadSpace.missing(plan, DownloadState(done = setOf("a"), partial = mapOf("b" to 500)), DownloadSpace.MARGIN))
    }

    @Test
    fun httpBytesResumeWithARange() {
        val server = MockWebServer().apply { start() }
        try {
            val data = bytes(4, 100_000)
            val url = server.url("/api/roms/1/content/x.bin").toString()
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 40000-99999/100000")
                .setBody(Buffer().write(data.copyOfRange(40_000, 100_000))))
            val source = HttpByteSource(OkHttpClient(), mapOf("Authorization" to "Bearer rmm_t"))
            val plan = DownloadPlan("p/a", "romm", "P", listOf(PlannedFile("x.bin", 100_000, RomIdentifier.sha1Hex(data), url)))
            File(tmp, "x.bin.part").writeBytes(data.copyOfRange(0, 40_000))
            val outcome = DownloadJob(plan, LocalFileWriter(tmp), source, DownloadState(partial = mapOf("x.bin" to 40_000)), {}, {}, { false }).run()
            assertEquals(DownloadJob.Outcome.Done, outcome)
            val request = server.takeRequest()
            assertEquals("bytes=40000-", request.getHeader("Range"))
            assertEquals("Bearer rmm_t", request.getHeader("Authorization"))
            assertTrue(File(tmp, "x.bin").readBytes().contentEquals(data))
            server.enqueue(MockResponse().setResponseCode(401))
            val refused = DownloadJob(plan.copy(files = listOf(plan.files[0].copy(path = "y.bin"))), LocalFileWriter(tmp), source,
                DownloadState(), {}, {}, { false }).run()
            assertIs<DownloadJob.Outcome.Failed>(refused)
            assertEquals(SourceException.Reason.UNAUTHORIZED, refused.reason)
        } finally {
            server.shutdown()
        }
    }
}
