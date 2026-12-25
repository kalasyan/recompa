package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.download.ByteSource
import io.github.kalasyan.recompa.core.download.DownloadJob
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.DownloadState
import io.github.kalasyan.recompa.core.download.FileCheck
import io.github.kalasyan.recompa.core.download.LocalFileWriter
import io.github.kalasyan.recompa.core.download.Opened
import io.github.kalasyan.recompa.core.download.PlannedFile
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileCheckTest {
    private val content = (1..5).associate { "dir/f$it.bin" to Random(it).nextBytes(100_000) }
    private fun hash(name: String, b: ByteArray) = MessageDigest.getInstance(name).digest(b).joinToString("") { "%02x".format(it) }
    private val plan = DownloadPlan("p/a", "epic", "G", content.map { (p, b) -> PlannedFile(p, b.size.toLong(), hash("SHA-1", b), ref = p) })

    private fun written(): File = Files.createTempDirectory("check").toFile().also { dir ->
        content.forEach { (p, b) -> File(dir, p).apply { parentFile.mkdirs() }.writeBytes(b) }
    }

    @Test
    fun repairsOnlyWhatIsNotWhole() {
        val dir = written()
        val writer = LocalFileWriter(dir)
        assertEquals(content.keys, FileCheck(plan, writer).run())
        File(dir, "dir/f1.bin").delete()
        File(dir, "dir/f2.bin").writeBytes(content.getValue("dir/f2.bin").copyOf(50))
        File(dir, "dir/f3.bin").writeBytes(content.getValue("dir/f3.bin").copyOf().also { it[70_000]++ })
        val good = FileCheck(plan, writer).run()!!
        assertEquals(setOf("dir/f4.bin", "dir/f5.bin"), good)
        // The download then fetches the other three alone.
        val asked = mutableListOf<String>()
        val source = ByteSource { f, _ -> asked += f.path; Opened(0, content.getValue(f.path).inputStream()) }
        assertEquals(DownloadJob.Outcome.Done, DownloadJob(plan, writer, source, DownloadState(done = good), {}, {}, { false }).run())
        assertEquals(listOf("dir/f1.bin", "dir/f2.bin", "dir/f3.bin"), asked)
        assertEquals(content.keys, FileCheck(plan, writer).run())
    }

    @Test
    fun stopsAndTellsProgress() {
        val writer = LocalFileWriter(written())
        var last = 0L
        FileCheck(plan, writer, progress = { assertTrue(it >= last); last = it }).run()
        assertEquals(plan.totalBytes, last)
        // Also in the middle of a file: that one isn't called damaged.
        assertNull(FileCheck(plan, writer, progress = { last = it }, shouldStop = { last > 150_000 }.also { last = 0 }).run())
    }

    @Test
    fun checksGogsChunks() {
        val bytes = content.values.first()
        val chunks = listOf(bytes.copyOf(60_000), bytes.copyOfRange(60_000, 100_000)).map { it.size.toLong() to hash("MD5", it) }
        assertTrue(FileCheck.matchesChunks(bytes.inputStream(), chunks))
        assertFalse(FileCheck.matchesChunks(bytes.copyOf().also { it[99_999]++ }.inputStream(), chunks))
        assertFalse(FileCheck.matchesChunks((bytes + 1).inputStream(), chunks))
        assertFalse(FileCheck.matchesChunks(bytes.copyOf(99_000).inputStream(), chunks))
        assertTrue(FileCheck.matchesChunks(ByteArray(0).inputStream(), emptyList()))
        // Without SHA-1 in the plan the store's own check decides.
        val bare = plan.copy(source = "gog", files = plan.files.map { it.copy(sha1 = null) })
        assertEquals(setOf("dir/f1.bin"), FileCheck(bare, LocalFileWriter(written()), check = { f, _ -> f.path == "dir/f1.bin" }).run())
    }
}
