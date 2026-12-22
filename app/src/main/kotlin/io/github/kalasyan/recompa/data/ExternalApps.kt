package io.github.kalasyan.recompa.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.Settings
import android.util.Log
import io.github.kalasyan.recompa.core.catalog.ExternalApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The apps already on the device that the player added to the Apps section, to open them from
 * Recompa when it is their games frontend. Kept in `files/apps/apps.json` with their icons and
 * the covers and backgrounds the player picked; nothing leaves the device.
 */
class ExternalApps(private val context: Context) {
    private val dir = File(context.filesDir, "apps")
    private val file = File(dir, "apps.json")

    private val _apps = MutableStateFlow(read())
    val apps: StateFlow<List<ExternalApp>> = _apps.asStateFlow()

    private fun read(): List<ExternalApp> = try {
        if (file.exists()) ExternalApp.decodeList(file.readText()) else emptyList()
    } catch (e: IOException) {
        Log.w(TAG, "Could not read the apps list", e)
        emptyList()
    }

    @Synchronized
    private fun save(apps: List<ExternalApp>) {
        _apps.value = apps
        try {
            dir.mkdirs()
            val tmp = File(dir, "apps.json.tmp")
            tmp.writeText(ExternalApp.encodeList(apps))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: IOException) {
            Log.w(TAG, "Could not save the apps list", e)
        }
    }

    private fun update(packageName: String, change: (ExternalApp) -> ExternalApp) {
        save(_apps.value.map { if (it.packageName == packageName) change(it) else it })
    }

    /** Adds the apps [packages] with their label as name and their icon as cover. */
    suspend fun add(packages: List<Pair<String, String>>) = withContext(Dispatchers.IO) {
        val known = _apps.value.map { it.packageName }.toSet()
        val now = System.currentTimeMillis()
        val added = packages.filter { it.first !in known }.map { (pkg, label) ->
            ExternalApp(packageName = pkg, name = label, icon = saveIcon(pkg), addedAt = now)
        }
        if (added.isNotEmpty()) save(_apps.value + added)
    }

    fun rename(packageName: String, name: String) {
        val clean = name.trim().take(MAX_NAME)
        if (clean.isEmpty()) return
        update(packageName) { it.copy(name = clean) }
    }

    /** Copies the image the player picked as [packageName]'s cover (or background when [hero]). */
    suspend fun setImage(packageName: String, source: Uri, hero: Boolean) = withContext(Dispatchers.IO) {
        val app = _apps.value.firstOrNull { it.packageName == packageName } ?: return@withContext
        // A new name each time, so the image cache doesn't show the old one.
        val target = File(dir, "$packageName-${if (hero) "hero" else "cover"}-${System.currentTimeMillis()}")
        try {
            dir.mkdirs()
            val input = context.contentResolver.openInputStream(source) ?: return@withContext
            input.use { from -> target.outputStream().use { from.copyTo(it) } }
        } catch (e: Exception) {
            Log.w(TAG, "Could not copy the picked image", e)
            target.delete()
            return@withContext
        }
        val old = if (hero) app.hero else app.cover
        update(packageName) { if (hero) it.copy(hero = target.path) else it.copy(cover = target.path) }
        old?.let { File(it).delete() }
    }

    /** Goes back to the app's icon as cover and no background of its own. */
    fun resetArt(packageName: String) {
        val app = _apps.value.firstOrNull { it.packageName == packageName } ?: return
        listOfNotNull(app.cover, app.hero).forEach { File(it).delete() }
        update(packageName) { it.copy(cover = null, hero = null) }
    }

    fun remove(packageName: String) {
        val app = _apps.value.firstOrNull { it.packageName == packageName } ?: return
        listOfNotNull(app.cover, app.hero, app.icon).forEach { File(it).delete() }
        save(_apps.value - app)
    }

    fun isInstalled(packageName: String): Boolean = try {
        context.packageManager.getApplicationInfo(packageName, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun launchIntent(packageName: String): Intent? =
        context.packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun appInfoIntent(packageName: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Saves [packageName]'s launcher icon as a PNG, for its cover; null when it can't be read. */
    private fun saveIcon(packageName: String): String? = try {
        val drawable = context.packageManager.getApplicationIcon(packageName)
        val bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
        drawable.draw(canvas)
        dir.mkdirs()
        val target = File(dir, "$packageName-icon.png")
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        target.path
    } catch (e: Exception) {
        Log.w(TAG, "Could not save the icon of $packageName", e)
        null
    }

    private companion object {
        const val TAG = "RecompaApps"
        const val ICON_SIZE = 256
        const val MAX_NAME = 80
    }
}
