package io.github.kalasyan.recompa.data

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import androidx.core.content.ContextCompat
import java.io.File

/** Where downloads and prepared game files go: the device's own memory or a removable SD card. */
enum class StorageChoice(val id: String) {
    INTERNAL("internal"),
    SD("sd"),
    ;

    companion object {
        fun fromId(id: String?): StorageChoice? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Finds the SD card and hands out the folders downloads use on each storage. Recompa only uses
 * its own folder on the card (Android/data/<package>/cache), which needs no storage permission.
 *
 * Android always installs the app itself in internal memory (unless the card was formatted as
 * internal storage, in which case it is part of internal memory already): the SD card holds the
 * downloaded APK or ZIP while it downloads and is checked, and the game files the wizard prepares.
 */
class DownloadStorage(private val context: Context) {

    /** Recompa's cache folder on a mounted removable card, or null when there is none. */
    fun sdCacheDir(): File? = runCatching {
        ContextCompat.getExternalCacheDirs(context).filterNotNull().firstOrNull { dir ->
            Environment.isExternalStorageRemovable(dir) &&
                Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED
        }
    }.getOrNull()

    fun hasSdCard(): Boolean = sdCacheDir() != null

    /** The card's name as Android shows it, such as "SanDisk SD card". */
    fun sdLabel(): String? {
        val dir = sdCacheDir() ?: return null
        val manager = context.getSystemService(StorageManager::class.java) ?: return null
        return runCatching { manager.getStorageVolume(dir)?.getDescription(context) }.getOrNull()
    }

    /** The base folder for [choice]; internal memory when the SD card is missing. */
    fun baseDir(choice: StorageChoice): File =
        if (choice == StorageChoice.SD) sdCacheDir() ?: context.cacheDir else context.cacheDir

    /** Whether [dir] sits on the SD card rather than internal memory. */
    fun isOnSd(dir: File): Boolean = sdCacheDir()?.let { dir.path.startsWith(it.path) } == true

    /** Free bytes on the storage that holds [dir], which may not exist yet. */
    fun freeBytes(dir: File): Long? {
        val existing = generateSequence(dir) { it.parentFile }.firstOrNull { it.exists() } ?: return null
        return runCatching { StatFs(existing.path).availableBytes }.getOrNull()
    }

    fun freeInternalBytes(): Long? = freeBytes(context.cacheDir)
}
