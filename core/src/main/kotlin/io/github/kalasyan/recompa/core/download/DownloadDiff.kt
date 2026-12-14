package io.github.kalasyan.recompa.core.download

import java.util.Locale

/**
 * A new build of a game the player downloaded: only the files that changed are fetched again. A
 * file changed when it is new, or its size, SHA-1 or [PlannedFile.version] differ; files with
 * neither (an unknown source) are compared by their ref.
 */
object DownloadDiff {
    fun changed(old: DownloadPlan, new: DownloadPlan): DownloadPlan {
        val before = old.files.associateBy { it.path.lowercase(Locale.ROOT) }
        return new.copy(files = new.files.filter { f ->
            val o = before[f.path.lowercase(Locale.ROOT)] ?: return@filter true
            when {
                o.size != f.size -> true
                f.sha1 != null || o.sha1 != null -> !f.sha1.equals(o.sha1, ignoreCase = true)
                f.version != null || o.version != null -> f.version != o.version
                else -> f.ref != o.ref
            }
        })
    }
}
