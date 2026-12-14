package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.download.ChunkSpan
import io.github.kalasyan.recompa.core.download.ChunkedFiles
import io.github.kalasyan.recompa.core.download.DownloadDiff
import io.github.kalasyan.recompa.core.download.DownloadJob
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.DownloadState
import io.github.kalasyan.recompa.core.download.LocalFileWriter
import io.github.kalasyan.recompa.core.download.ParallelChunkSource
import io.github.kalasyan.recompa.core.download.PlannedFile
import io.github.kalasyan.recompa.core.download.ZipPack
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParallelDownloadTest {
    private val chunk = 1000L
    private val content = (1..6).associate { i -> "dir/file$i.bin" to Random(i).nextBytes(5500 + i * 100) }

    /** A fake Steam/GOG: 1000-byte chunks, each fetch a little slow; counts how many run at once. */
    private inner class Fake(val failAfter: Int = Int.MAX_VALUE) : ChunkedFiles {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val fetched = AtomicInteger()
        override fun spans(file: PlannedFile): List<ChunkSpan> {
            val size = content.getValue(file.path).size.toLong()
            return (0 until size step chunk).map { ChunkSpan(it, minOf(chunk, size - it)) }
        }
        override fun fetch(file: PlannedFile, index: Int): ByteArray {
            if (fetched.incrementAndGet() > failAfter) throw java.io.IOException("network gone")
            val now = running.incrementAndGet()
            most.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            Thread.sleep(5)
            running.decrementAndGet()
            val bytes = content.getValue(file.path)
            val start = (index * chunk).toInt()
            return bytes.copyOfRange(start, minOf(bytes.size, start + chunk.toInt()))
        }
    }

    private val plan = DownloadPlan("p/a", "steam", "Game", content.map { (path, bytes) -> PlannedFile(path, bytes.size.toLong(), ref = path) })

    private fun job(dir: File, source: ParallelChunkSource, state: DownloadState, saved: (DownloadState) -> Unit) =
        DownloadJob(plan, LocalFileWriter(dir), source, state, saved, {}, { false }, parallelFiles = 4)

    @Test
    fun chunksAndFilesInParallelThenResume() {
        val dir = Files.createTempDirectory("par").toFile()
        // First run: the network drops part way.
        val failing = Fake(failAfter = 20)
        var state = DownloadState()
        val first = ParallelChunkSource(failing, parallel = 4).use { job(dir, it, state) { s -> state = s }.run() }
        assertTrue(first is DownloadJob.Outcome.Failed)
        assertTrue(failing.most.get() in 2..4, "chunks fetched in parallel, at most 4: ${failing.most.get()}")
        // Second run: carries on from what was kept, and every file comes out whole.
        val fake = Fake()
        val second = ParallelChunkSource(fake, parallel = 4).use { job(dir, it, state) { s -> state = s }.run() }
        assertEquals(DownloadJob.Outcome.Done, second)
        content.forEach { (path, bytes) -> assertTrue(File(dir, path).readBytes().contentEquals(bytes), path) }
        assertTrue(fake.fetched.get() < content.values.sumOf { (it.size + 999) / 1000 }, "resumed, not started over")
        assertEquals(content.keys, state.done)
        assertFalse(File(dir, "dir/file1.bin.part").exists())
    }

    @Test
    fun zipFromTheDownloadedFiles() {
        val dir = Files.createTempDirectory("zip").toFile()
        content.forEach { (path, bytes) -> File(dir, path).apply { parentFile.mkdirs() }.writeBytes(bytes) }
        val out = File(dir, "out/game.zip")
        assertTrue(ZipPack.pack(dir, content.keys.toList(), out))
        assertFalse(File(out.path + ".part").exists())
        ZipFile(out).use { zip ->
            content.forEach { (path, bytes) -> assertTrue(zip.getInputStream(zip.getEntry(path)).readBytes().contentEquals(bytes)) }
        }
        // Stopped half way: no zip and no .part left.
        val stopped = File(dir, "out/stopped.zip")
        var n = 0
        assertFalse(ZipPack.pack(dir, content.keys.toList(), stopped, shouldStop = { ++n > 3 }))
        assertFalse(stopped.exists())
        assertFalse(File(stopped.path + ".part").exists())
    }

    @Test
    fun updateFetchesOnlyChangedFiles() {
        val old = DownloadPlan("p/a", "steam", "G", listOf(
            PlannedFile("a.bin", 10, sha1 = "1".repeat(40), ref = "1:2:100:a.bin"),
            PlannedFile("b.bin", 10, sha1 = "2".repeat(40), ref = "1:2:100:b.bin"),
            PlannedFile("c.bin", 10, sha1 = "3".repeat(40), ref = "1:2:100:c.bin"),
        ))
        val new = DownloadPlan("p/a", "steam", "G", listOf(
            PlannedFile("A.bin", 10, sha1 = "1".repeat(40), ref = "1:2:200:A.bin"),     // same content, new manifest
            PlannedFile("b.bin", 12, sha1 = "4".repeat(40), ref = "1:2:200:b.bin"),     // changed
            PlannedFile("d.bin", 5, sha1 = "5".repeat(40), ref = "1:2:200:d.bin"),      // new
        ))
        assertEquals(listOf("b.bin", "d.bin"), DownloadDiff.changed(old, new).files.map { it.path })
        // GOG: no SHA-1, its chunks' MD5s tell.
        val gogOld = DownloadPlan("p/a", "gog", "G", listOf(PlannedFile("x", 1, ref = "r1", version = "v1"), PlannedFile("y", 1, ref = "r1", version = "v2")))
        val gogNew = DownloadPlan("p/a", "gog", "G", listOf(PlannedFile("x", 1, ref = "r2", version = "v1"), PlannedFile("y", 1, ref = "r2", version = "v3")))
        assertEquals(listOf("y"), DownloadDiff.changed(gogOld, gogNew).files.map { it.path })
    }

    @Test
    fun emptyFileWithSteamsZeroHashIsFine() {
        val dir = Files.createTempDirectory("empty").toFile()
        val plan = DownloadPlan("p/a", "steam", "G", listOf(PlannedFile("mods/mods_go_here", 0, sha1 = "0".repeat(40), ref = "x")))
        val empty = object : ChunkedFiles {
            override fun spans(file: PlannedFile) = emptyList<ChunkSpan>()
            override fun fetch(file: PlannedFile, index: Int) = ByteArray(0)
        }
        val outcome = ParallelChunkSource(empty).use { DownloadJob(plan, LocalFileWriter(dir), it, DownloadState(), {}, {}, { false }).run() }
        assertEquals(DownloadJob.Outcome.Done, outcome)
        assertTrue(File(dir, "mods/mods_go_here").exists())
    }
}
