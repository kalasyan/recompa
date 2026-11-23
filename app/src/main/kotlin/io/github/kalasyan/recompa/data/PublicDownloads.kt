package io.github.kalasyan.recompa.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException

/**
 * Files Recompa leaves in the public Download/Recompa/<folder>/ through MediaStore (Android 10
 * and later), so other apps' file pickers and the player's file manager see them.
 */
object PublicDownloads {
    /**
     * Copies [source] to Download/Recompa/[folder]/[name] and returns its content:// address. A
     * file of the same name is replaced; with [onlyThis], every other file Recompa saved in the
     * folder is removed too (an emulator keeps only the APK of its installed version).
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun save(context: Context, folder: String, name: String, source: File, mime: String, onlyThis: Boolean = false): Uri {
        val resolver = context.contentResolver
        val path = "${Environment.DIRECTORY_DOWNLOADS}/Recompa/$folder/"
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val selection = if (onlyThis) "${MediaStore.MediaColumns.RELATIVE_PATH}=?"
        else "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        val args = if (onlyThis) arrayOf(path) else arrayOf(path, name)
        resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), selection, args, null)?.use { cursor ->
            while (cursor.moveToNext()) resolver.delete(Uri.withAppendedPath(collection, cursor.getLong(0).toString()), null, null)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore refused $name")
        try {
            resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("cannot write $name")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
