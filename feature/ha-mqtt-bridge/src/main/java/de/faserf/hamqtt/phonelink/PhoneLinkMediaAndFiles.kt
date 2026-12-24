// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Size
import de.faserf.common.FaserfLogger
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLConnection

/**
 * Safe MediaStore Camera Roll, scoped file manager (blocks traversal), and app cache cleanup.
 */
object PhoneLinkMediaAndFiles {
    private const val TAG = "PhoneLinkMedia"
    private const val MAX_FILE_BYTES = 16L * 1024L * 1024L

    private fun resolveSafeFolder(context: Context, folder: String): File? {
        val root = when (folder.lowercase().trim()) {
            "download", "downloads" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            "dcim" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
            "pictures", "photos" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            "documents", "docs" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            "app" -> context.getExternalFilesDir(null)
            else -> null
        } ?: return null
        if (!root.exists()) root.mkdirs()
        return root.canonicalFile
    }

    internal fun resolveSafeChild(root: File, rawFilename: String): File? {
        val clean = rawFilename.trim()
        if (clean.isEmpty() || clean.contains("..") || clean.contains('/') || clean.contains('\\')) return null
        val target = File(root, clean).canonicalFile
        return if (target.path.startsWith(root.path + File.separator)) target else null
    }

    fun listPhotos(context: Context, limit: Int = 30, offset: Int = 0): JSONObject {
        val items = JSONArray()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE,
        )
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cur ->
                if (offset > 0 && !cur.moveToPosition(offset - 1)) return@use
                var count = 0
                val max = limit.coerceIn(1, 60)
                while (cur.moveToNext() && count < max) {
                    val id = cur.getLong(0)
                    val name = cur.getString(1).orEmpty()
                    val dateAdded = cur.getLong(2)
                    val width = cur.getInt(3)
                    val height = cur.getInt(4)
                    val mime = cur.getString(5).orEmpty().ifBlank { "image/jpeg" }
                    val size = cur.getLong(6)
                    val thumbB64 = loadThumbnailB64(context, id)
                    items.put(
                        JSONObject()
                            .put("id", id.toString())
                            .put("name", name)
                            .put("filename", name)
                            .put("date_added", dateAdded)
                            .put("width", width)
                            .put("height", height)
                            .put("mime", mime)
                            .put("size", size)
                            .put("thumb_b64", thumbB64),
                    )
                    count++
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed listing photos", err)
        }
        return JSONObject().put("ok", true).put("photos", items)
    }

    private fun loadThumbnailB64(context: Context, photoId: Long): String {
        return runCatching {
            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, photoId)
            val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(uri, Size(220, 220), null)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Thumbnails.getThumbnail(
                    context.contentResolver,
                    photoId,
                    MediaStore.Images.Thumbnails.MINI_KIND,
                    null,
                )
            } ?: return@runCatching ""
            compressBitmapToB64(bmp, maxWidth = 220, quality = 62)
        }.getOrDefault("")
    }

    fun getPhoto(context: Context, photoId: String, fullRes: Boolean): JSONObject {
        val id = photoId.toLongOrNull() ?: return JSONObject().put("ok", false).put("error", "invalid photo_id")
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching JSONObject().put("ok", false).put("error", "photo not found")
            if (fullRes && bytes.size <= MAX_FILE_BYTES) {
                val mime = context.contentResolver.getType(uri).orEmpty().ifBlank { "image/jpeg" }
                JSONObject()
                    .put("ok", true)
                    .put("id", photoId)
                    .put("mime", mime)
                    .put("data_b64", Base64.encodeToString(bytes, Base64.NO_WRAP))
            } else {
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: return@runCatching JSONObject().put("ok", false).put("error", "decode failed")
                JSONObject()
                    .put("ok", true)
                    .put("id", photoId)
                    .put("mime", "image/webp")
                    .put("data_b64", compressBitmapToB64(bmp, maxWidth = 1080, quality = 78))
            }
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "Failed reading photo $photoId", err)
            JSONObject().put("ok", false).put("error", err.message ?: "photo error")
        }
    }

    private fun compressBitmapToB64(bmp: Bitmap, maxWidth: Int, quality: Int): String {
        val scaled = if (bmp.width > maxWidth) {
            val h = (bmp.height.toLong() * maxWidth / bmp.width).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bmp, maxWidth, h, true).also {
                if (it !== bmp) bmp.recycle()
            }
        } else {
            bmp
        }
        val out = ByteArrayOutputStream()
        val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        scaled.compress(fmt, quality, out)
        scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun listFiles(context: Context, folder: String): JSONObject {
        val root = resolveSafeFolder(context, folder)
            ?: return JSONObject().put("ok", false).put("error", "invalid folder")
        val items = JSONArray()
        root.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.take(120)
            ?.forEach { file ->
                if (!file.isFile) return@forEach
                items.put(
                    JSONObject()
                        .put("name", file.name)
                        .put("size", file.length())
                        .put("modified", file.lastModified())
                        .put("folder", folder),
                )
            }
        return JSONObject().put("ok", true).put("folder", folder).put("files", items)
    }

    fun readFileB64(context: Context, folder: String, filename: String): JSONObject {
        val root = resolveSafeFolder(context, folder)
            ?: return JSONObject().put("ok", false).put("error", "invalid folder")
        val file = resolveSafeChild(root, filename)
            ?: return JSONObject().put("ok", false).put("error", "invalid filename")
        if (!file.isFile) return JSONObject().put("ok", false).put("error", "file not found")
        if (file.length() > MAX_FILE_BYTES) return JSONObject().put("ok", false).put("error", "file exceeds 16MB limit")
        val mime = URLConnection.guessContentTypeFromName(file.name) ?: "application/octet-stream"
        val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        return JSONObject().put("ok", true).put("filename", file.name).put("mime", mime).put("content_b64", b64)
    }

    fun writeFileB64(context: Context, folder: String, filename: String, contentB64: String): JSONObject {
        val root = resolveSafeFolder(context, folder)
            ?: return JSONObject().put("ok", false).put("error", "invalid folder")
        val file = resolveSafeChild(root, filename)
            ?: return JSONObject().put("ok", false).put("error", "invalid filename")
        return runCatching {
            val bytes = Base64.decode(contentB64, Base64.DEFAULT)
            if (bytes.size.toLong() > MAX_FILE_BYTES) {
                return@runCatching JSONObject().put("ok", false).put("error", "payload exceeds 16MB limit")
            }
            file.writeBytes(bytes)
            JSONObject().put("ok", true).put("folder", folder).put("filename", file.name).put("size", bytes.size)
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "write failed")
        }
    }

    fun deleteFile(context: Context, folder: String, filename: String): JSONObject {
        val root = resolveSafeFolder(context, folder)
            ?: return JSONObject().put("ok", false).put("error", "invalid folder")
        val file = resolveSafeChild(root, filename)
            ?: return JSONObject().put("ok", false).put("error", "invalid filename")
        val deleted = file.isFile && file.delete()
        return JSONObject().put("ok", deleted).put("filename", filename)
    }

    fun analyzeCache(context: Context): JSONObject {
        val dirs = listOfNotNull(context.cacheDir, context.externalCacheDir)
        var total = 0L
        for (d in dirs) total += dirSize(d)
        return JSONObject().put("ok", true).put("cache_bytes", total).put("cache_mb", total / (1024.0 * 1024.0))
    }

    fun executeCacheCleanup(context: Context): JSONObject {
        val before = analyzeCache(context).optLong("cache_bytes", 0L)
        listOfNotNull(context.cacheDir, context.externalCacheDir).forEach { dir ->
            dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        }
        val after = analyzeCache(context).optLong("cache_bytes", 0L)
        return JSONObject().put("ok", true).put("freed_bytes", (before - after).coerceAtLeast(0L))
    }

    private fun dirSize(file: File): Long =
        if (!file.exists()) 0L
        else if (file.isFile) file.length()
        else file.listFiles()?.sumOf { dirSize(it) } ?: 0L
}
