package io.github.kalasyan.recompa.core.download

import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A port that takes its game as one .zip (`pc_files.as: zip`): the downloaded files packed into it,
 * written as `<name>.part` and renamed at the end, so a half-made zip is never taken for a good one.
 */
object ZipPack {
    /** Packs [paths] (relative to [dir], with `/`) into [out]; false when [shouldStop] said stop (nothing is left). */
    fun pack(dir: File, paths: List<String>, out: File, progress: (Long) -> Unit = {}, shouldStop: () -> Boolean = { false }): Boolean {
        val part = File(out.path + DownloadJob.PART)
        out.parentFile?.mkdirs()
        var bytes = 0L
        var stopped = false
        try {
            ZipOutputStream(part.outputStream().buffered(1 shl 16)).use { zip ->
                // Game data is mostly packed already: fast compression is enough.
                zip.setLevel(Deflater.BEST_SPEED)
                val buffer = ByteArray(1 shl 16)
                for (path in paths) {
                    zip.putNextEntry(ZipEntry(path))
                    File(dir, path).inputStream().use { input ->
                        while (true) {
                            if (shouldStop()) {
                                stopped = true
                                return false
                            }
                            val n = input.read(buffer)
                            if (n < 0) break
                            zip.write(buffer, 0, n)
                            bytes += n
                            progress(bytes)
                        }
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            if (stopped) part.delete()
        }
        if (out.exists()) out.delete()
        if (!part.renameTo(out)) {
            part.copyTo(out, overwrite = true)
            part.delete()
        }
        return true
    }
}
