package io.github.kalasyan.recompa.steam

import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.DepotManifest
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.ChunkSpan
import io.github.kalasyan.recompa.core.download.ChunkedFiles
import io.github.kalasyan.recompa.core.download.ParallelChunkSource
import io.github.kalasyan.recompa.core.download.PlannedFile
import io.github.kalasyan.recompa.core.download.SourceException
import io.github.kalasyan.recompa.core.sources.GameUpdates
import io.github.kalasyan.recompa.core.steam.DepotChoice
import io.github.kalasyan.recompa.core.steam.SteamDepots
import io.github.kalasyan.recompa.core.steam.SteamManifestFile
import io.github.kalasyan.recompa.core.steam.SteamPlanner
import kotlinx.coroutines.runBlocking
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads from the player's Steam: [plan] turns a port's file into a [DownloadPlan] (the depots
 * for its build and language, their manifests, the files pc_files takes), and [byteSource] gives
 * each file's bytes chunk by chunk from Steam's CDN (decrypted, decompressed and checked).
 */
class SteamDownloads(private val account: SteamAccount) {
    private val manifests = ConcurrentHashMap<String, DepotManifest>()

    /** What [plan] found: the plan, and where it goes (Steam's own folder name). */
    data class Planned(val plan: DownloadPlan, val installdir: String, val buildId: Long?, val manifests: Map<Int, Long>)

    suspend fun plan(port: Port, fork: Fork?, asset: Asset, language: String): Planned = account.withSession { s ->
        val steam = port.steamFor(fork) ?: throw SteamException(SteamException.Reason.NOT_OWNED)
        val appId = steam.appid.toInt()
        if (appId !in account.library.value) throw SteamException(SteamException.Reason.NOT_OWNED)
        val info = s.appInfo(appId)
        val branch = steam.branch ?: "public"
        val chosen = when (val c = SteamDepots.choose(info.depots, info.branches, asset.pcFiles?.build,
            SteamDepots.steamLanguage(language), branch, steam.depots?.map { it.toInt() }, account.library.value)) {
            is DepotChoice.Ok -> c.depots
            is DepotChoice.PasswordBranch -> throw SteamException(SteamException.Reason.PASSWORD_BRANCH)
            is DepotChoice.NoBranch, is DepotChoice.NoDepots -> throw SteamException(SteamException.Reason.NO_DEPOTS)
            is DepotChoice.MissingDlc -> throw SteamException(SteamException.Reason.MISSING_DLC)
        }
        val files = chosen.flatMap { (depot, manifestId) ->
            val m = s.manifest(appId, depot.id, manifestId, branch)
            manifests[key(depot.id, manifestId)] = m
            m.files.filter { EDepotFileFlag.Directory !in it.flags }.map {
                SteamManifestFile(depot.id, manifestId, it.fileName.replace('\\', '/'), it.totalSize, hex(it.fileHash).takeIf { h -> h.length == 40 && h.any { c -> c != '0' } })
            }
        }
        val installdir = steam.installdir ?: info.installdir ?: port.game
        val plan = SteamPlanner.plan("${port.id}/${asset.id}", port.name, appId, files, asset.pcFiles)
        Planned(plan, installdir, info.buildId, chosen.associate { it.first.id to it.second })
    }

    /** Steam's files chunk by chunk, fetched several at a time ([ParallelChunkSource]). */
    private val chunked = object : ChunkedFiles {
        private val chunksOf = ConcurrentHashMap<String, List<`in`.dragonbra.javasteam.types.ChunkData>>()

        private fun chunks(file: PlannedFile): Pair<SteamPlanner.Ref, List<`in`.dragonbra.javasteam.types.ChunkData>> {
            val ref = SteamPlanner.parseRef(file.ref) ?: throw SourceException(SourceException.Reason.NOT_FOUND)
            val list = chunksOf.getOrPut(file.ref) {
                val manifest = manifests[key(ref.depotId, ref.manifestId)] ?: try {
                    runBlocking { account.withSession { it.manifest(ref.appId, ref.depotId, ref.manifestId, "public") } }
                        .also { manifests[key(ref.depotId, ref.manifestId)] = it }
                } catch (e: SteamException) {
                    throw SourceException(reason(e))
                }
                val wanted = ref.path.replace('\\', '/').lowercase(Locale.ROOT)
                val data = manifest.files.firstOrNull { it.fileName.replace('\\', '/').lowercase(Locale.ROOT) == wanted }
                    ?: throw SourceException(SourceException.Reason.NOT_FOUND)
                data.chunks.sortedBy { it.offset }
            }
            return ref to list
        }

        override fun spans(file: PlannedFile): List<ChunkSpan> = chunks(file).second.map { ChunkSpan(it.offset, it.uncompressedLength.toLong()) }

        override fun fetch(file: PlannedFile, index: Int): ByteArray {
            val (ref, list) = chunks(file)
            return try {
                runBlocking { account.withSession { it.chunk(ref.appId, ref.depotId, list[index]) } }
            } catch (e: SteamException) {
                throw java.io.IOException(e.reason.name)
            }
        }
    }

    /** The bytes of a planned Steam file, from the first chunk not fully written. */
    val byteSource = ParallelChunkSource(chunked)

    /** Steam's current build of [appId] on [branch], for the depots in [depots] (to tell an update). */
    suspend fun currentRecord(appId: Int, branch: String, depots: Set<Int>): GameUpdates.SteamRecord = account.withSession { s ->
        val info = s.appInfo(appId)
        GameUpdates.SteamRecord(info.buildId?.toString(), depots.mapNotNull { id ->
            info.depots.firstOrNull { it.id == id }?.manifests?.get(branch)?.let { id to it }
        }.toMap())
    }

    private fun key(depot: Int, manifest: Long) = "$depot/$manifest"

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    companion object {
        fun reason(e: SteamException): SourceException.Reason = when (e.reason) {
            SteamException.Reason.SIGNED_OUT, SteamException.Reason.NOT_OWNED -> SourceException.Reason.UNAUTHORIZED
            SteamException.Reason.UNREACHABLE, SteamException.Reason.RATE_LIMITED -> SourceException.Reason.UNREACHABLE
            else -> SourceException.Reason.SERVER
        }
    }
}
