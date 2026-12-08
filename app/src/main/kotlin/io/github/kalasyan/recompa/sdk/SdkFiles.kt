package io.github.kalasyan.recompa.sdk

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import io.github.kalasyan.recompa.core.rom.RomMatch
import io.github.kalasyan.recompa.core.sdk.SdkRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * The checked files Recompa keeps for ports that use recompa-sdk, so it can hand them over
 * every time it opens the port, or when the port asks (see [PickAssetActivity]).
 *
 * They live in `filesDir/sdk/<port>/<asset>/`, which the system never clears (the share
 * intent's copy is in the cache). A large file that needed no change (no unzip, no
 * conversion) is not copied: Recompa keeps a persistable permission to the player's own
 * file and hands that over instead. Each folder has `meta.json` with what was kept.
 */
class SdkFiles(private val context: Context) {

    /** A file kept for one asset of a port. */
    data class Kept(val assetId: String, val name: String, val sha1: String, val size: Long, val file: File?, val uri: Uri?)

    class NoSpaceException(val needed: Long) : IOException("not enough space for $needed bytes")

    private fun dir(portId: String, assetId: String) = File(context.filesDir, "sdk/$portId/$assetId")

    /** What was kept for every asset of [portId], by asset id. */
    fun keptFor(portId: String): Map<String, Kept> {
        val root = File(context.filesDir, "sdk/$portId")
        return root.listFiles().orEmpty().mapNotNull { kept(portId, it.name) }.associateBy { it.assetId }
    }

    fun kept(portId: String, assetId: String): Kept? {
        val meta = File(dir(portId, assetId), META)
        if (!meta.exists()) return null
        return runCatching {
            val json = JSONObject(meta.readText())
            val file = json.optString("file").takeIf { it.isNotEmpty() }?.let { File(dir(portId, assetId), it) }
            val uri = json.optString("uri").takeIf { it.isNotEmpty() }?.let(Uri::parse)
            if (file != null && !file.exists()) return null
            Kept(assetId, json.getString("name"), json.getString("sha1"), json.optLong("size", -1), file, uri)
        }.getOrNull()
    }

    /**
     * Keeps the file the player picked for an asset, once Recompa checked it ([match]).
     * [source] is the file the player picked: for a large file used as it is, Recompa keeps
     * a permission to it instead of a copy. Throws [NoSpaceException] when a copy does not fit.
     */
    suspend fun keep(portId: String, assetId: String, match: RomMatch.Accepted, source: Uri?): Kept =
        withContext(Dispatchers.IO) {
            val dir = dir(portId, assetId)
            val size = match.file.length()
            val sha1 = match.accepted.sha1.lowercase()
            if (size > SdkRules.LARGE_FILE_BYTES && source != null && match.convertedFrom == null &&
                sourceSize(source) == size && persist(source)
            ) {
                dir.deleteRecursively()
                dir.mkdirs()
                write(dir, JSONObject().put("name", match.fileName).put("sha1", sha1).put("size", size).put("uri", source.toString()))
                return@withContext Kept(assetId, match.fileName, sha1, size, null, source)
            }
            dir.mkdirs()
            if (dir.usableSpace < size + (16L shl 20)) throw NoSpaceException(size)
            val target = File(dir, match.fileName)
            val partial = File(dir, match.fileName + ".part")
            match.file.copyTo(partial, overwrite = true)
            dir.listFiles().orEmpty().filter { it != partial && it.name != META }.forEach { it.delete() }
            if (!partial.renameTo(target)) throw IOException("cannot write $target")
            write(dir, JSONObject().put("name", match.fileName).put("sha1", sha1).put("size", size).put("file", target.name))
            Kept(assetId, match.fileName, sha1, size, target, null)
        }

    fun forget(portId: String, assetId: String) {
        kept(portId, assetId)?.uri?.let { uri ->
            runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        dir(portId, assetId).deleteRecursively()
    }

    /** The content URI the port reads. */
    fun uriFor(kept: Kept): Uri =
        kept.uri ?: FileProvider.getUriForFile(context, "${context.packageName}.files", kept.file!!)

    /** The protocol's Bundle (asset id -> uri, name, sha1, size) and the URIs to grant. */
    fun bundle(files: List<Kept>): Pair<Bundle, List<Uri>> {
        val out = Bundle()
        val uris = files.map { kept ->
            val uri = uriFor(kept)
            out.putBundle(kept.assetId, Bundle().apply {
                putParcelable(SdkRules.KEY_URI, uri)
                putString(SdkRules.KEY_NAME, kept.name)
                putString(SdkRules.KEY_SHA1, kept.sha1)
                putLong(SdkRules.KEY_SIZE, kept.size)
            })
            uri
        }
        return out to uris
    }

    /** Adds [uris] to [intent] with read permission (a ClipData, so every one is granted). */
    fun grant(intent: Intent, uris: List<Uri>): Intent {
        if (uris.isEmpty()) return intent
        val clip = ClipData.newRawUri("recompa-sdk", uris.first())
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        intent.clipData = clip
        return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun persist(uri: Uri): Boolean = runCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.isSuccess

    private fun sourceSize(uri: Uri): Long? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        }.getOrNull()

    private fun write(dir: File, json: JSONObject) {
        val tmp = File(dir, "$META.tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(File(dir, META))) throw IOException("cannot write $META")
    }

    private companion object {
        const val META = "meta.json"
    }
}
