package io.github.kalasyan.recompa.gog

import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.download.ByteSource
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.Opened
import io.github.kalasyan.recompa.core.download.PlannedFile
import io.github.kalasyan.recompa.core.download.SourceException
import io.github.kalasyan.recompa.core.gog.GogBuildChoice
import io.github.kalasyan.recompa.core.gog.GogContent
import io.github.kalasyan.recompa.core.gog.GogFile
import io.github.kalasyan.recompa.core.steam.SteamChunkSpan
import io.github.kalasyan.recompa.core.steam.SteamChunks
import kotlinx.coroutines.runBlocking
import io.github.kalasyan.recompa.core.gog.GogEndpoint
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads from the player's GOG (content system v2): [plan] turns a port's file into a
 * [DownloadPlan] (the build, its depots for the system's language, the files pc_files takes), and
 * [byteSource] gives each file's bytes chunk by chunk (checked by MD5, inflated) through GOG's
 * secure links.
 */
class GogDownloads(private val account: GogAccount) {
    private val depotFiles = ConcurrentHashMap<String, List<GogFile>>()
    private val links = ConcurrentHashMap<String, Pair<Long, List<GogEndpoint>>>()

    data class Planned(val plan: DownloadPlan, val installDirectory: String, val buildId: String)

    suspend fun plan(port: Port, fork: Fork?, asset: Asset, language: String): Planned {
        val productId = port.gogIdFor(fork) ?: throw GogException(GogException.Reason.NOT_OWNED)
        if (productId !in account.library.value) throw GogException(GogException.Reason.NOT_OWNED)
        val os = if (asset.pcFiles?.build == "linux") "linux" else "windows"
        val buildsBody = account.get("$CONTENT/products/$productId/os/$os/builds?generation=2")
        val build = when (val c = GogContent.chooseBuild(buildsBody, port.gogBuildFor(fork))) {
            is GogBuildChoice.Ok -> c.build
            GogBuildChoice.OnlyOld -> throw GogException(GogException.Reason.OLD_BUILD)
            GogBuildChoice.None -> throw GogException(GogException.Reason.NO_BUILD)
        }
        val manifest = GogContent.parseBuildManifest(GogContent.manifestText(account.getBytes(build.link, auth = false)))
        val depots = GogContent.chooseDepots(manifest, GogContent.gogLanguage(language), account.library.value)
        val files = depots.associate { d -> d.manifest to depotFilesOf(d.manifest) }
        val plan = GogContent.plan("${port.id}/${asset.id}", port.name, productId, files, asset.pcFiles)
        return Planned(plan, manifest.installDirectory.ifEmpty { port.game }, build.id)
    }

    private suspend fun depotFilesOf(depotManifest: String): List<GogFile> = depotFiles[depotManifest]
        ?: GogContent.parseDepotManifest(GogContent.manifestText(account.getBytes("$META/${GogContent.galaxyPath(depotManifest)}", auth = false)))
            .also { depotFiles[depotManifest] = it }

    private suspend fun endpoints(productId: String): List<GogEndpoint> {
        links[productId]?.takeIf { System.currentTimeMillis() - it.first < LINK_MS }?.let { return it.second }
        val body = account.get("$CONTENT/products/$productId/secure_link?generation=2&_version=2&path=/")
        return GogContent.secureEndpoints(body).also { links[productId] = System.currentTimeMillis() to it }
    }

    /** The bytes of a planned GOG file, from the first chunk not fully written. */
    val byteSource = ByteSource { file: PlannedFile, offset: Long ->
        val ref = GogContent.parseRef(file.ref) ?: throw SourceException(SourceException.Reason.NOT_FOUND)
        runBlocking {
            try {
                open(ref, offset)
            } catch (e: GogException) {
                throw SourceException(reason(e))
            }
        }
    }

    private suspend fun open(ref: GogContent.Ref, offset: Long): Opened {
        val data = depotFilesOf(ref.depotManifest).firstOrNull { it.path.equals(ref.path, ignoreCase = true) }
            ?: throw SourceException(SourceException.Reason.NOT_FOUND)
        var position = 0L
        val spans = data.chunks.map { c -> SteamChunkSpan(position, c.size.toInt()).also { position += c.size } }
        val (first, start) = SteamChunks.resumeAt(spans, offset)
        val stream = object : InputStream() {
            private var index = first
            private var buffer = ByteArray(0)
            private var pos = 0

            private fun fill(): Boolean {
                while (pos >= buffer.size) {
                    if (index >= data.chunks.size) return false
                    val chunk = data.chunks[index++]
                    buffer = runBlocking { fetch(ref.productId, chunk) }
                    pos = 0
                }
                return true
            }

            override fun read(): Int = if (!fill()) -1 else buffer[pos++].toInt() and 0xff

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!fill()) return -1
                val n = minOf(len, buffer.size - pos)
                System.arraycopy(buffer, pos, b, off, n)
                pos += n
                return n
            }
        }
        return Opened(start, stream, data.size)
    }

    private suspend fun fetch(productId: String, chunk: io.github.kalasyan.recompa.core.gog.GogChunk): ByteArray {
        var last: Exception? = null
        for (endpoint in endpoints(productId).take(3)) {
            try {
                val bytes = account.getBytes(GogContent.chunkUrl(endpoint, chunk.compressedMd5), auth = false)
                return GogContent.openChunk(bytes, chunk)
            } catch (e: Exception) {
                last = e
            }
        }
        links.remove(productId)
        throw java.io.IOException(last?.javaClass?.simpleName ?: "chunk")
    }

    companion object {
        private const val CONTENT = "https://content-system.gog.com"
        private const val META = "https://cdn.gog.com/content-system/v2/meta"
        private const val LINK_MS = 30 * 60 * 1000L

        fun reason(e: GogException): SourceException.Reason = when (e.reason) {
            GogException.Reason.SIGNED_OUT, GogException.Reason.NOT_OWNED -> SourceException.Reason.UNAUTHORIZED
            GogException.Reason.UNREACHABLE -> SourceException.Reason.UNREACHABLE
            else -> SourceException.Reason.SERVER
        }
    }
}
