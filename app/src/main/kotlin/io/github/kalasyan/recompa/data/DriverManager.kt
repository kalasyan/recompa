package io.github.kalasyan.recompa.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import io.github.kalasyan.recompa.core.catalog.Driver
import io.github.kalasyan.recompa.core.catalog.DriverVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A driver version saved in Download/Recompa/drivers/<id>/. */
data class KeptDriver(
    val key: String,
    val tag: String,
    val fileName: String,
    val uri: String,
    val sha256: String,
    val downloadedAt: Long,
)

/** Why a driver download failed, for the page to say it plainly. */
enum class DriverError { NETWORK, HASH, STORAGE, PERMISSION }

/**
 * Downloads GPU drivers to the public Download/Recompa/drivers/<driver id>/ folder, where any
 * emulator's file picker finds them. Recompa never installs them. Every version is kept until
 * the player deletes it: an older driver sometimes runs a given game better. The SHA-256 the
 * catalog publishes is checked before the file is saved.
 */
class DriverManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("drivers", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()

    private val _kept = MutableStateFlow(read())
    /** Per driver id, the versions saved, newest download first. */
    val kept: StateFlow<Map<String, List<KeptDriver>>> = _kept.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** Downloads under way: "<driver id>|<version key>" -> 0..1. */
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    private val _errors = MutableStateFlow<Map<String, DriverError>>(emptyMap())
    /** The last failure of each version, until it is tried again. */
    val errors: StateFlow<Map<String, DriverError>> = _errors.asStateFlow()

    fun progressKey(driverId: String, version: DriverVersion) = "$driverId|${version.key}"

    fun keptFor(driverId: String): List<KeptDriver> = _kept.value[driverId].orEmpty()

    fun has(driverId: String, version: DriverVersion): Boolean = keptFor(driverId).any { it.key == version.key }

    /** Whether the newest version is missing while an older one is there. */
    fun updateAvailable(driver: Driver): Boolean {
        val kept = keptFor(driver.id)
        val latest = driver.latest ?: return false
        return kept.isNotEmpty() && kept.none { it.key == latest.key }
    }

    /** Forgets the versions the player deleted by hand from the folder. */
    fun refresh() = scope.launch {
        val now = _kept.value.mapValues { (_, list) -> list.filter { exists(Uri.parse(it.uri)) } }.filterValues { it.isNotEmpty() }
        if (now != _kept.value) save(now)
    }

    fun download(driver: Driver, version: DriverVersion) {
        val key = progressKey(driver.id, version)
        if (jobs[key]?.isActive == true) return
        _errors.update { it - key }
        _progress.update { it + (key to 0f) }
        jobs[key] = scope.launch {
            val temp = File(context.cacheDir, "drivers/${driver.id}-${version.tag.hashCode()}.part").apply { parentFile?.mkdirs() }
            try {
                val sha = fetch(version.release.asset.url, temp) { done ->
                    _progress.update { it + (key to done) }
                }
                val expected = version.release.asset.sha256
                if (expected != null && !expected.equals(sha, ignoreCase = true)) throw HashMismatch()
                val name = fileName(driver.id, version)
                val uri = store(driver.id, name, temp)
                val entry = KeptDriver(version.key, version.tag, name, uri.toString(), sha, System.currentTimeMillis())
                save(_kept.value + (driver.id to (listOf(entry) + keptFor(driver.id).filter { it.key != version.key })))
            } catch (e: HashMismatch) {
                _errors.update { it + (key to DriverError.HASH) }
            } catch (e: SecurityException) {
                _errors.update { it + (key to DriverError.PERMISSION) }
            } catch (e: IOException) {
                _errors.update { it + (key to if (e is StorageFailure) DriverError.STORAGE else DriverError.NETWORK) }
            } finally {
                temp.delete()
                _progress.update { it - key }
                jobs.remove(key)
            }
        }
    }

    fun cancel(driverId: String, version: DriverVersion) {
        jobs[progressKey(driverId, version)]?.cancel()
    }

    fun delete(driverId: String, key: String) = scope.launch {
        val entry = keptFor(driverId).firstOrNull { it.key == key } ?: return@launch
        runCatching { remove(Uri.parse(entry.uri)) }
        save((_kept.value + (driverId to keptFor(driverId).filter { it.key != key })).filterValues { it.isNotEmpty() })
    }

    /** Opens Download/Recompa/drivers/<id>/ in the files app, or the Downloads app when it can't. */
    fun folderIntents(driverId: String): List<Intent> {
        val folder = "Download/Recompa/drivers/$driverId"
        val doc = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$folder")
        return listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(doc, DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Sends the ZIP straight to an emulator (or anywhere) through the share sheet. */
    fun shareIntent(entry: KeptDriver): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, Uri.parse(entry.uri))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            entry.fileName,
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // ------------------------------------------------------------------ //

    private class HashMismatch : Exception()
    private class StorageFailure(message: String) : IOException(message)

    /** Downloads [url] to [into] and returns its SHA-256. */
    private fun fetch(url: String, into: File, onProgress: (Float) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Http.client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("empty body")
            val total = body.contentLength()
            var read = 0L
            var last = 0f
            body.byteStream().use { input ->
                into.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (!scope.isActive) throw IOException("cancelled")
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        read += n
                        if (total > 0) {
                            val done = read.toFloat() / total
                            if (done - last >= 0.02f) {
                                last = done
                                onProgress(done)
                            }
                        }
                    }
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The asset's name, or with the tag in front when another kept version has the same name. */
    private fun fileName(driverId: String, version: DriverVersion): String {
        val name = version.release.asset.name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
        val clash = keptFor(driverId).any { it.fileName == name && it.key != version.key }
        return if (clash) "${version.tag}_$name".replace(Regex("[/\\\\:*?\"<>|]"), "_") else name
    }

    private fun store(driverId: String, name: String, source: File): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) storeMediaStore(driverId, name, source) else storeLegacy(driverId, name, source)

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun storeMediaStore(driverId: String, name: String, source: File): Uri =
        try {
            PublicDownloads.save(context, "drivers/$driverId", name, source, "application/zip")
        } catch (e: IOException) {
            throw StorageFailure(e.message ?: "write failed")
        }

    /** Android 8 and 9: the public folder by path, which needs the storage permission. */
    @Suppress("DEPRECATION")
    private fun storeLegacy(driverId: String, name: String, source: File): Uri {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Recompa/drivers/$driverId")
        if (!dir.isDirectory && !dir.mkdirs()) throw SecurityException("cannot create $dir")
        val target = File(dir, name)
        source.copyTo(target, overwrite = true)
        return FileProvider.getUriForFile(context, "${context.packageName}.files", target)
    }

    private fun exists(uri: Uri): Boolean = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)

    private fun remove(uri: Uri) {
        if (uri.authority == "${context.packageName}.files") {
            @Suppress("DEPRECATION")
            val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            uri.lastPathSegment?.let { File(base, "Recompa/drivers/$it").delete() }
        } else {
            context.contentResolver.delete(uri, null, null)
        }
    }

    private fun read(): Map<String, List<KeptDriver>> = runCatching {
        val root = JSONObject(prefs.getString(KEY, "{}") ?: "{}")
        root.keys().asSequence().associateWith { id ->
            val array = root.getJSONArray(id)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                KeptDriver(o.getString("key"), o.getString("tag"), o.getString("file"), o.getString("uri"),
                    o.optString("sha256"), o.optLong("at"))
            }
        }
    }.getOrDefault(emptyMap())

    @Synchronized
    private fun save(value: Map<String, List<KeptDriver>>) {
        val root = JSONObject()
        value.forEach { (id, list) ->
            root.put(id, JSONArray(list.map {
                JSONObject().put("key", it.key).put("tag", it.tag).put("file", it.fileName).put("uri", it.uri)
                    .put("sha256", it.sha256).put("at", it.downloadedAt)
            }))
        }
        prefs.edit().putString(KEY, root.toString()).apply()
        _kept.value = value
    }

    private companion object {
        const val KEY = "kept"
    }
}
