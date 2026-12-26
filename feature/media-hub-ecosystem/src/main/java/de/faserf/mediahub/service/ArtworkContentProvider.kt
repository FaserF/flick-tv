package de.faserf.mediahub.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * Serves locally cached album artwork via `content://${applicationId}.artwork/<cache_key>`
 * for Android Auto head units and Media3 system notifications.
 */
class ArtworkContentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val key = uri.lastPathSegment?.replace(Regex("[^a-zA-Z0-9._-]"), "").orEmpty()
        if (key.isBlank() || key == "." || key == ".." || key.contains("..")) {
            throw FileNotFoundException("Missing or invalid artwork key")
        }
        val cacheDir = File(ctx.cacheDir, "faserf_artwork").canonicalFile
        val target = File(cacheDir, key).canonicalFile
        if (!target.path.startsWith(cacheDir.path + File.separator) || !target.isFile) {
            throw FileNotFoundException("Artwork not cached: $key")
        }
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String = "image/jpeg"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
