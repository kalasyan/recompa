package io.github.kalasyan.recompa.sources

import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.PlannedFile
import io.github.kalasyan.recompa.core.download.SourceException
import io.github.kalasyan.recompa.core.romm.ResumableDownload
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.data.RommAccount
import io.github.kalasyan.recompa.data.RommHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * Files from the player's RomM, as the file's card sees them: one per port's file, written to the
 * port's storage as `<asset>.romm` and prepared from there. The queue itself is [GameDownloads],
 * shared with the other sources; this only turns a RomM file into a plan and back.
 */
class RommDownloads(private val account: RommAccount, private val games: GameDownloads) {
    sealed interface Status {
        data object Queued : Status
        data class Running(val bytes: Long, val total: Long?, val bytesPerSecond: Long) : Status
        data class Paused(val bytes: Long, val total: Long?) : Status
        data class NoSpace(val neededBytes: Long) : Status
        data class Failed(val why: RommResult<Nothing>) : Status
        data class Done(val file: File) : Status
    }

    data class Item(val key: String, val label: String, val fileName: String, val status: Status)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val items: StateFlow<Map<String, Item>> = games.items.map { all ->
        all.values.filter { it.plan.source == RommSource.ID }
            .associate { it.key to Item(it.key, it.label, it.plan.sourceName ?: it.fileName, status(it)) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Queues [url] (a file of the player's RomM) for [key], into [dir] as `<assetId>.romm`. */
    fun start(key: String, label: String, url: String, dir: File, assetId: String, fileName: String) {
        scope.launch {
            val token = account.connection.value?.token
            // RomM says the size (HEAD), so the space can be checked before downloading.
            val size = token?.let { ResumableDownload(RommHttp.downloadClient).size(url, it) }
            val plan = DownloadPlan(key, RommSource.ID, label, listOf(PlannedFile("$assetId.romm", size, null, url)), sourceName = fileName)
            games.start(plan, GameDownloads.Target.Dir(dir.path), spaceFactor = 2)
        }
    }

    fun resume(key: String) = games.resume(key)
    fun pause(key: String) = games.pause(key)
    fun cancel(key: String) = games.cancel(key)
    fun clear(key: String) = games.clear(key)

    private fun status(item: GameDownloads.Item): Status = when (val s = item.status) {
        GameDownloads.Status.Queued -> Status.Queued
        is GameDownloads.Status.Running -> Status.Running(s.bytes, s.total, s.bytesPerSecond)
        is GameDownloads.Status.Paused -> Status.Paused(s.bytes, s.total)
        is GameDownloads.Status.Checking -> Status.Running(s.bytes, s.total, 0)
        is GameDownloads.Status.Zipping -> Status.Running(s.bytes, s.total, 0)
        is GameDownloads.Status.NoSpace -> Status.NoSpace(s.neededBytes)
        is GameDownloads.Status.Failed -> Status.Failed(
            when (s.reason) {
                SourceException.Reason.UNAUTHORIZED -> RommResult.Unauthorized
                SourceException.Reason.UNREACHABLE -> RommResult.Unreachable
                SourceException.Reason.NOT_FOUND -> RommResult.NotRomm
                else -> RommResult.ServerError(0)
            },
        )
        GameDownloads.Status.Done -> Status.Done(item.firstFile ?: File(""))
    }
}
