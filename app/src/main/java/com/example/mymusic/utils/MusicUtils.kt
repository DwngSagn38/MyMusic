package com.example.mymusic.utils

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.example.mymusic.model.MusicItem
import java.io.File

object MusicUtils {

    private const val TAG = "MusicUtils"

    fun getAllMusicFromDevice(context: Context): List<MusicItem> {
        val musicList = mutableListOf<MusicItem>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.SIZE
        )

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        val cursor: Cursor? = context.contentResolver.query(
            collection,
            projection,
            selection,
            null,
            sortOrder
        )

        cursor?.use {
            val idColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val durationColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dataColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val albumIdColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val dateAddedColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val sizeColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

            while (it.moveToNext()) {
                val id = it.getLong(idColumn)
                val title = it.getString(titleColumn) ?: "Unknown"
                val artist = it.getString(artistColumn) ?: "Unknown Artist"
                val duration = it.getLong(durationColumn)
                val path = it.getString(dataColumn) ?: continue
                val albumId = it.getLong(albumIdColumn)
                val dateAdded = it.getLong(dateAddedColumn)
                val size = it.getLong(sizeColumn)

                val contentUri: Uri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    id
                )

                musicList.add(
                    MusicItem(
                        id = id,
                        title = title,
                        artist = artist,
                        duration = duration,
                        path = path,
                        uri = contentUri,
                        isDownloaded = false,
                        albumId = albumId,
                        dateAdded = dateAdded,
                        size = size
                    )
                )
            }
        }

        return musicList
    }

    enum class MusicSort {
        NAME, DATE, SIZE
    }

    data class MusicFolder(
        val name: String,
        val relativePath: String,
        val songCount: Int,
        val coverAlbumId: Long = 0L
    )

    private val myMusicFolderRegex =
        Regex("""(?i)(?:^|[/\\])Music[/\\]MyMusic[/\\]([^/\\]+)[/\\]""")

    fun getMusicFolders(context: Context, allMusic: List<MusicItem>): List<MusicFolder> {
        MusicOptionUtils.ensureFavoriteFolder()
        val counts = linkedMapOf<String, Int>()
        val covers = mutableMapOf<String, Long>()

        allMusic.forEach { music ->
            val folder = extractMyMusicSubfolder(music.path) ?: return@forEach
            counts[folder] = (counts[folder] ?: 0) + 1
            if ((covers[folder] ?: 0L) <= 0L && music.albumId > 0L) {
                covers[folder] = music.albumId
            }
        }

        // Include empty folders created on disk under Music/MyMusic
        listMyMusicDirsOnDisk().forEach { name ->
            if (!counts.containsKey(name)) {
                counts[name] = 0
            }
        }
        counts.putIfAbsent(MusicOptionUtils.FAVORITE_FOLDER, 0)

        return counts.map { (name, count) ->
            MusicFolder(
                name = name,
                relativePath = "${Environment.DIRECTORY_MUSIC}/MyMusic/$name",
                songCount = count,
                coverAlbumId = covers[name] ?: 0L
            )
        }.sortedWith(
            compareByDescending<MusicFolder> {
                it.name.equals(MusicOptionUtils.FAVORITE_FOLDER, ignoreCase = true)
            }.thenBy { it.name.lowercase() }
        )
    }

    fun songsInFolder(allMusic: List<MusicItem>, folderName: String): List<MusicItem> {
        return allMusic.filter { extractMyMusicSubfolder(it.path) == folderName }
    }

    fun songsOutsideFolders(allMusic: List<MusicItem>): List<MusicItem> {
        return allMusic.filter { extractMyMusicSubfolder(it.path) == null }
    }

    fun extractMyMusicSubfolder(path: String): String? {
        if (path.isBlank()) return null
        return myMusicFolderRegex.find(path.replace('\\', '/'))?.groupValues?.getOrNull(1)
    }

    private fun listMyMusicDirsOnDisk(): List<String> {
        return try {
            val root = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                "MyMusic"
            )
            root.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.map { it.name }
                ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun sortMusic(list: List<MusicItem>, sort: MusicSort, ascending: Boolean = true): List<MusicItem> {
        val sorted = when (sort) {
            MusicSort.NAME -> list.sortedBy { it.title.lowercase() }
            MusicSort.DATE -> list.sortedBy { it.dateAdded }
            MusicSort.SIZE -> list.sortedBy { it.size }
        }
        return if (ascending) sorted else sorted.reversed()
    }

    fun loadThumbnail(context: Context, music: MusicItem, sizePx: Int = 128): android.graphics.Bitmap? {
        loadAlbumArtFromMediaStore(context, music.albumId, sizePx)?.let { return it }
        AudiusUtils.loadArtworkBitmap(music, sizePx)?.let { return it }
        return loadEmbeddedArt(context, music, sizePx)
    }

    private fun loadAlbumArtFromMediaStore(
        context: Context,
        albumId: Long,
        sizePx: Int
    ): android.graphics.Bitmap? {
        if (albumId <= 0) return null
        return try {
            val albumArtUri = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"),
                albumId
            )
            context.contentResolver.openInputStream(albumArtUri)?.use { input ->
                decodeSampledBitmap(input.readBytes(), sizePx)
            }
        } catch (e: Exception) {
            Log.d(TAG, "No album art for albumId=$albumId")
            null
        }
    }

    private fun loadEmbeddedArt(
        context: Context,
        music: MusicItem,
        sizePx: Int
    ): android.graphics.Bitmap? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            when {
                music.uri != null -> retriever.setDataSource(context, music.uri)
                music.path.isNotBlank() && File(music.path).exists() ->
                    retriever.setDataSource(music.path)
                else -> return null
            }
            val art = retriever.embeddedPicture ?: return null
            decodeSampledBitmap(art, sizePx)
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun decodeSampledBitmap(bytes: ByteArray, sizePx: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)

        val options = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, sizePx, sizePx)
        }
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: return null
        return if (bitmap.width > sizePx || bitmap.height > sizePx) {
            android.graphics.Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true).also {
                if (it != bitmap) bitmap.recycle()
            }
        } else {
            bitmap
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            var halfHeight = height / 2
            var halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    fun formatDuration(duration: Long): String {
        val minutes = duration / 60000
        val seconds = (duration % 60000) / 1000
        return String.format("%02d:%02d", minutes, seconds)
    }

    /**
     * @return true if deleted, false if failed, null if need user confirmation (Android 11+)
     */
    fun deleteMusic(context: Context, music: MusicItem): Boolean? {
        try {
            val uri = music.uri ?: findUriByPath(context, music.path)
            uri?.let {
                val deleted = context.contentResolver.delete(it, null, null)
                if (deleted > 0) {
                    deleteLocalFile(music.path)
                    return true
                }
            }

            if (deleteLocalFile(music.path)) {
                return true
            }

            return false
        } catch (e: SecurityException) {
            Log.w(TAG, "Need user permission to delete: ${music.title}", e)
            return null
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting music: ${music.title}", e)
            return false
        }
    }

    fun createDeleteRequest(context: Context, music: MusicItem): PendingIntent? {
        return createDeleteRequest(context, listOf(music))
    }

    fun createDeleteRequest(context: Context, items: List<MusicItem>): PendingIntent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val uris = items.mapNotNull { it.uri ?: findUriByPath(context, it.path) }
        if (uris.isEmpty()) return null
        return try {
            MediaStore.createDeleteRequest(context.contentResolver, uris)
        } catch (e: Exception) {
            Log.e(TAG, "Error creating delete request", e)
            null
        }
    }

    data class BatchDeleteResult(
        val deleted: List<MusicItem>,
        val needPermission: List<MusicItem>,
        val failed: List<MusicItem>
    )

    fun deleteMusicBatch(context: Context, items: List<MusicItem>): BatchDeleteResult {
        val deleted = mutableListOf<MusicItem>()
        val needPermission = mutableListOf<MusicItem>()
        val failed = mutableListOf<MusicItem>()
        items.forEach { music ->
            when (deleteMusic(context, music)) {
                true -> deleted += music
                null -> needPermission += music
                false -> failed += music
            }
        }
        return BatchDeleteResult(deleted, needPermission, failed)
    }

    data class MoveToFolderResult(
        val moved: Int,
        val failed: Int,
        val folderPath: String
    )

    data class CopyToFolderResult(
        val copied: Int,
        val failed: Int,
        val folderPath: String
    )

    /**
     * Move selected tracks into Music/MyMusic/{folderName}/.
     */
    fun moveMusicToFolder(
        context: Context,
        items: List<MusicItem>,
        folderName: String
    ): MoveToFolderResult {
        val safeName = folderName.trim()
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .ifBlank { "Playlist" }
        val relativePath = "${Environment.DIRECTORY_MUSIC}/MyMusic/$safeName"
        // Tạo thư mục trên đĩa để luôn hiện ở Main
        runCatching {
            File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                "MyMusic/$safeName"
            ).mkdirs()
        }
        var moved = 0
        var failed = 0

        items.forEach { music ->
            val ok = try {
                moveSingleTrack(context, music, relativePath, safeName)
            } catch (e: Exception) {
                Log.e(TAG, "Move failed: ${music.title}", e)
                false
            }
            if (ok) moved++ else failed++
        }
        return MoveToFolderResult(moved, failed, relativePath)
    }

    /** Copy tracks into Music/MyMusic/{folderName}/ without removing originals. */
    fun copyMusicToFolder(
        context: Context,
        items: List<MusicItem>,
        folderName: String
    ): CopyToFolderResult {
        val safeName = folderName.trim()
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .ifBlank { "Playlist" }
        val relativePath = "${Environment.DIRECTORY_MUSIC}/MyMusic/$safeName"
        runCatching {
            File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                "MyMusic/$safeName"
            ).mkdirs()
        }
        var copied = 0
        var failed = 0
        items.forEach { music ->
            val ok = try {
                copySingleTrack(context, music, relativePath, safeName)
            } catch (e: Exception) {
                Log.e(TAG, "Copy failed: ${music.title}", e)
                false
            }
            if (ok) copied++ else failed++
        }
        return CopyToFolderResult(copied, failed, relativePath)
    }

    private fun moveSingleTrack(
        context: Context,
        music: MusicItem,
        relativePath: String,
        folderName: String
    ): Boolean {
        return transferSingleTrack(
            context = context,
            music = music,
            relativePath = relativePath,
            folderName = folderName,
            deleteOriginal = true
        )
    }

    private fun copySingleTrack(
        context: Context,
        music: MusicItem,
        relativePath: String,
        folderName: String
    ): Boolean {
        return transferSingleTrack(
            context = context,
            music = music,
            relativePath = relativePath,
            folderName = folderName,
            deleteOriginal = false
        )
    }

    private fun transferSingleTrack(
        context: Context,
        music: MusicItem,
        relativePath: String,
        folderName: String,
        deleteOriginal: Boolean
    ): Boolean {
        val sourceFile = File(music.path)
        val displayName = if (sourceFile.name.isNotBlank() && !music.path.startsWith("http")) {
            sourceFile.name
        } else {
            val ext = sourceFile.extension.takeIf { it.isNotBlank() && it.length <= 5 } ?: "mp3"
            "${music.title}.$ext".replace(Regex("""[\\/:*?"<>|]"""), "_")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return transferViaMediaStore(
                context, music, relativePath, displayName, deleteOriginal
            )
        }

        val destDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "MyMusic/$folderName"
        )
        if (!destDir.exists() && !destDir.mkdirs()) return false
        val destFile = File(destDir, displayName)
        if (destFile.absolutePath == sourceFile.absolutePath) return true

        val copied = if (sourceFile.exists()) {
            sourceFile.copyTo(destFile, overwrite = true)
            true
        } else {
            copyFromUri(context, music.uri ?: findUriByPath(context, music.path), destFile)
        }
        if (!copied) return false

        if (deleteOriginal) {
            runCatching { deleteMusic(context, music) }
        }
        android.media.MediaScannerConnection.scanFile(
            context,
            arrayOf(destFile.absolutePath),
            null,
            null
        )
        return true
    }

    private fun transferViaMediaStore(
        context: Context,
        music: MusicItem,
        relativePath: String,
        displayName: String,
        deleteOriginal: Boolean
    ): Boolean {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val mime = guessMime(displayName)
        val values = android.content.ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
            put(MediaStore.Audio.Media.TITLE, music.title)
            put(MediaStore.Audio.Media.ARTIST, music.artist)
            if (music.duration > 0) {
                put(MediaStore.Audio.Media.DURATION, music.duration)
            }
        }
        val newUri = resolver.insert(collection, values) ?: return false
        return try {
            resolver.openOutputStream(newUri)?.use { output ->
                val input = when {
                    music.uri != null -> resolver.openInputStream(music.uri)
                    File(music.path).exists() -> File(music.path).inputStream()
                    else -> {
                        val found = findUriByPath(context, music.path)
                        found?.let { resolver.openInputStream(it) }
                    }
                } ?: run {
                    resolver.delete(newUri, null, null)
                    return false
                }
                input.use { it.copyTo(output) }
            } ?: run {
                resolver.delete(newUri, null, null)
                return false
            }

            val done = android.content.ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(newUri, done, null, null)
            if (deleteOriginal) {
                runCatching { deleteMusic(context, music) }
            }
            true
        } catch (e: Exception) {
            runCatching { resolver.delete(newUri, null, null) }
            Log.e(TAG, "MediaStore transfer failed", e)
            false
        }
    }

    private fun copyFromUri(context: Context, uri: Uri?, destFile: File): Boolean {
        if (uri == null) return false
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            } != null
        } catch (e: Exception) {
            false
        }
    }

    private fun guessMime(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".m4a") -> "audio/mp4"
            lower.endsWith(".aac") -> "audio/aac"
            lower.endsWith(".flac") -> "audio/flac"
            lower.endsWith(".wav") -> "audio/wav"
            lower.endsWith(".ogg") -> "audio/ogg"
            else -> "audio/mpeg"
        }
    }

    private fun findUriByPath(context: Context, path: String): Uri? {
        if (path.isBlank()) return null
        return try {
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.DATA}=?",
                arrayOf(path),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID))
                    ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                } else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error finding uri by path: $path", e)
            null
        }
    }

    private fun deleteLocalFile(path: String): Boolean {
        if (path.isBlank()) return false
        return try {
            val file = File(path)
            file.exists() && file.delete()
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting file: $path", e)
            false
        }
    }
}


