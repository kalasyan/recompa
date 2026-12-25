package io.github.kalasyan.recompa.core.sources

import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.PcFiles
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.epic.EpicIds
import java.util.Locale

/** One file of a game's install: its path from the game's folder (with `/`) and its size. */
data class PcEntry(val path: String, val size: Long)

/** One file to copy: from [source] (a path in the game's folder) to [target] (from the port's folder). */
data class CopyItem(val source: String, val target: String, val size: Long)

/**
 * What taking an asset from a PC install means: the files to copy, their size, and the
 * [missingRequired] paths the catalog says must be there and are not.
 */
data class CopyPlan(
    val items: List<CopyItem>,
    val missingRequired: List<String>,
    /** The game's root folder inside the install, found with `root_marker` ("" when it is the install). */
    val root: String,
) {
    val totalBytes: Long get() = items.sumOf { it.size }
}

/** How a copy goes: what is done of it, and from when. */
data class CopyProgress(
    val files: Int,
    val totalFiles: Int,
    val bytes: Long,
    val totalBytes: Long,
    val startedAtMs: Long,
    val nowMs: Long,
) {
    val fraction: Float get() = if (totalBytes <= 0) 0f else (bytes.toFloat() / totalBytes).coerceIn(0f, 1f)

    /** Bytes per second so far; 0 in the first moment. */
    val bytesPerSecond: Long get() {
        val elapsed = nowMs - startedAtMs
        return if (elapsed < 500 || bytes <= 0) 0 else bytes * 1000 / elapsed
    }

    /** Seconds left at the speed so far, or null when it can't be told yet. */
    val secondsLeft: Long? get() {
        val speed = bytesPerSecond
        return if (speed <= 0) null else (totalBytes - bytes).coerceAtLeast(0) / speed
    }
}

/** Globs of `pc_files`: `**` any path (also none), `*` one path segment (or part of it); no case. */
object PcGlob {
    fun matches(glob: String, path: String): Boolean = regex(glob).matches(path.trim('/'))

    private val cache = HashMap<String, Regex>()

    private fun regex(glob: String): Regex = synchronized(cache) {
        cache.getOrPut(glob) {
            val g = glob.trim().trim('/')
            val out = StringBuilder()
            var i = 0
            while (i < g.length) {
                val c = g[i]
                when {
                    g.startsWith("**/", i) -> { out.append("(?:.*/)?"); i += 3; continue }
                    g.startsWith("**", i) -> { out.append(".*"); i += 2; continue }
                    c == '*' -> out.append("[^/]*")
                    c == '?' -> out.append("[^/]")
                    else -> out.append(Regex.escape(c.toString()))
                }
                i++
            }
            Regex(out.toString(), RegexOption.IGNORE_CASE)
        }
    }
}

object PcFilesPlan {
    /**
     * The root folder of the game in an install, from [marker] (a path that is always there, like
     * `Data Files/Morrowind.esm`): the shallowest folder under which it is (with most files, between equals). "" when the marker is at the
     * install's top or there is no marker; null when there is a marker and no file matches it.
     */
    fun root(entries: List<PcEntry>, marker: String?): String? {
        val m = marker?.trim()?.trim('/')?.takeIf { it.isNotEmpty() } ?: return ""
        val wanted = m.lowercase(Locale.ROOT)
        val paths = entries.map { it.path.trim('/') }
        // A marker can be a file or a folder (then a file under it says it is there).
        return paths.mapNotNull { path ->
            val p = path.lowercase(Locale.ROOT)
            when {
                p == wanted -> ""
                p.endsWith("/$wanted") -> path.substring(0, path.length - m.length - 1)
                p.startsWith("$wanted/") -> ""
                p.contains("/$wanted/") -> path.substring(0, p.indexOf("/$wanted/"))
                else -> null
            }
        }.distinct().let { roots ->
            // The shallowest; between equals, the one with most of the install (not an Extras copy).
            val depth = roots.minOfOrNull { r -> if (r.isEmpty()) 0 else r.count { it == '/' } + 1 } ?: return null
            roots.filter { r -> (if (r.isEmpty()) 0 else r.count { it == '/' } + 1) == depth }
                .maxByOrNull { r -> paths.count { r.isEmpty() || it.startsWith("$r/", ignoreCase = true) } }
        }
    }

    /** The plan for taking [pc]'s files from an install whose files are [entries]. */
    fun plan(entries: List<PcEntry>, pc: PcFiles?): CopyPlan {
        val root = root(entries, pc?.rootMarker) ?: ""
        val prefix = if (root.isEmpty()) "" else "$root/"
        val include = pc?.include.orEmpty()
        val items = entries.mapNotNull { entry ->
            val path = entry.path.trim('/')
            if (!path.startsWith(prefix, ignoreCase = true)) return@mapNotNull null
            val relative = path.substring(prefix.length)
            if (include.isNotEmpty() && include.none { PcGlob.matches(it, relative) }) return@mapNotNull null
            CopyItem(source = path, target = relative, size = entry.size)
        }
        val missing = missing(entries.map { it.path.trim('/') }, prefix, pc?.required.orEmpty())
        return CopyPlan(items, missing, root)
    }

    /** The [required] paths (from the game's root) that the install does not have, files or folders. */
    private fun missing(paths: List<String>, prefix: String, required: List<String>): List<String> {
        val lower = paths.map { it.lowercase(Locale.ROOT) }
        return required.filter { req ->
            val r = (prefix + req.trim().trim('/')).lowercase(Locale.ROOT)
            lower.none { it == r || it.startsWith("$r/") }
        }
    }

    /** How many bytes are missing to write [needed] where [free] are free, keeping [margin] spare; 0 if it fits. */
    fun shortfall(needed: Long, free: Long, margin: Long = SPACE_MARGIN): Long =
        (needed + margin - free).coerceAtLeast(0)

    /** Spare room left on the volume after a copy, so the device doesn't fill up to the last byte. */
    const val SPACE_MARGIN: Long = 64L * 1024 * 1024
}

/** Whether "Take from GameNative" makes sense for [asset] of [port]. */
object PcSourceRules {
    /** A PC game: on PC in the catalog, or with a store id. */
    fun isPcPort(port: Port): Boolean =
        port.originalPlatform == "pc" || port.steam != null || port.gogId != null || port.epic != null || EpicIds.knows(port) ||
            port.forks.any { it.steam != null || it.gogId != null || it.epic != null }

    /**
     * A PC port's asset that can come from a store install: one the player picks (any), or a manual
     * one when the catalog says which files it is (`pc_files`) or which store game.
     */
    fun canTakeFromInstall(port: Port, asset: Asset): Boolean {
        if (!isPcPort(port)) return false
        if (!asset.manual) return true
        return asset.pcFiles != null || port.steam != null || port.gogId != null || port.epic != null || EpicIds.knows(port)
    }

    /** True when the port takes a build GameNative doesn't download (it only has Windows builds). */
    fun needsLinuxBuild(asset: Asset): Boolean = asset.pcFiles?.build == "linux"
}
