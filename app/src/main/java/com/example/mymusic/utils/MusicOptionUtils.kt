package com.example.mymusic.utils

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import com.example.mymusic.model.MusicItem
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

object MusicOptionUtils {

    private const val TAG = "MusicOptionUtils"
    const val FAVORITE_FOLDER = "Favorite"

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    data class OpResult(
        val success: Boolean,
        val message: String,
        val music: MusicItem? = null
    )

    fun isRemoteStream(music: MusicItem): Boolean {
        val src = music.uri?.toString() ?: music.path
        return src.startsWith("http://", ignoreCase = true) ||
            src.startsWith("https://", ignoreCase = true)
    }

    fun isLocalFile(music: MusicItem): Boolean {
        if (music.uri?.scheme == "content") return true
        val path = music.path
        return path.isNotBlank() &&
            !isRemoteStream(music) &&
            (File(path).exists() || music.uri != null)
    }

    fun ensureFavoriteFolder(): File {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "MyMusic/$FAVORITE_FOLDER"
        )
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun isInFavorite(music: MusicItem): Boolean {
        return MusicUtils.extractMyMusicSubfolder(music.path)
            .equals(FAVORITE_FOLDER, ignoreCase = true)
    }

    private fun favoriteKey(music: MusicItem): String {
        return "${music.title.trim()}|${music.artist.trim()}".lowercase()
    }

    private fun favPrefs(context: Context) =
        context.getSharedPreferences("favorite_tracks", Context.MODE_PRIVATE)

    fun isFavorite(context: Context, music: MusicItem): Boolean {
        if (isInFavorite(music)) return true
        if (favPrefs(context).getBoolean(favoriteKey(music), false)) return true
        return findFavoriteCopy(context, music) != null
    }

    fun findFavoriteCopy(context: Context, music: MusicItem): MusicItem? {
        if (isInFavorite(music)) return music
        val keyTitle = music.title.trim()
        return MusicUtils.getAllMusicFromDevice(context).firstOrNull { item ->
            MusicUtils.extractMyMusicSubfolder(item.path)
                .equals(FAVORITE_FOLDER, ignoreCase = true) &&
                item.title.trim().equals(keyTitle, ignoreCase = true)
        }
    }

    /** Copy local track into Music/MyMusic/Favorite (keeps original). */
    fun addToFavorite(context: Context, music: MusicItem): OpResult {
        ensureFavoriteFolder()
        if (isFavorite(context, music)) {
            favPrefs(context).edit().putBoolean(favoriteKey(music), true).apply()
            return OpResult(true, "Bài hát đã nằm trong Favorite")
        }
        val result = when {
            isRemoteStream(music) ->
                downloadToFolder(context, music, FAVORITE_FOLDER, "Đã thêm vào Favorite")
            isLocalFile(music) -> {
                val copied = MusicUtils.copyMusicToFolder(context, listOf(music), FAVORITE_FOLDER)
                if (copied.copied > 0) OpResult(true, "Đã thêm vào Favorite")
                else OpResult(false, "Thêm Favorite thất bại")
            }
            else -> OpResult(false, "Không thể thêm bài này vào Favorite")
        }
        if (result.success) {
            favPrefs(context).edit().putBoolean(favoriteKey(music), true).apply()
        }
        return result
    }

    fun removeFromFavorite(context: Context, music: MusicItem): OpResult {
        val target = when {
            isInFavorite(music) -> music
            else -> findFavoriteCopy(context, music)
        }
        favPrefs(context).edit().remove(favoriteKey(music)).apply()
        if (target == null) {
            return OpResult(true, "Đã xóa khỏi Favorite")
        }
        val deleted = MusicUtils.deleteMusic(context, target)
        return when (deleted) {
            true -> OpResult(true, "Đã xóa khỏi Favorite", target)
            null -> OpResult(false, "NEED_DELETE_PERMISSION", target)
            false -> OpResult(false, "Xóa khỏi Favorite thất bại")
        }
    }

    fun toggleFavorite(context: Context, music: MusicItem): OpResult {
        return if (isFavorite(context, music)) {
            removeFromFavorite(context, music)
        } else {
            addToFavorite(context, music)
        }
    }

    /** Download remote (or re-save local) into Music/MyMusic/. */
    fun downloadTrack(context: Context, music: MusicItem): OpResult {
        if (!isRemoteStream(music) && isLocalFile(music)) {
            return OpResult(true, "Bài hát đã có trên máy")
        }
        if (!isRemoteStream(music)) {
            return OpResult(false, "Không có nguồn để tải")
        }
        return downloadToFolder(context, music, null, "Đã tải về máy")
    }

    private fun downloadToFolder(
        context: Context,
        music: MusicItem,
        folderName: String?,
        successMsg: String
    ): OpResult {
        return try {
            val relative = if (folderName.isNullOrBlank()) {
                "${Environment.DIRECTORY_MUSIC}/MyMusic"
            } else {
                ensureFavoriteFolder()
                "${Environment.DIRECTORY_MUSIC}/MyMusic/$folderName"
            }
            val fileName = sanitizeFileName(music.title) + ".mp3"
            val streamUrl = music.uri?.toString() ?: music.path
            val requestBuilder = Request.Builder()
                .url(streamUrl)
                .header("User-Agent", "MyMusic-Android")
            // Drive Android-restricted keys
            if (streamUrl.contains("googleapis.com/drive")) {
                GoogleDriveUtils.androidApiKeyHeaders(context).forEach { (k, v) ->
                    requestBuilder.header(k, v)
                }
            }
            val bytes = http.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}")
                }
                response.body?.bytes() ?: throw IllegalStateException("Empty body")
            }

            val saved = saveBytesToMusic(
                context = context,
                bytes = bytes,
                displayName = fileName,
                relativePath = relative,
                title = music.title,
                artist = music.artist,
                duration = music.duration
            ) ?: return OpResult(false, "Lưu file thất bại")

            OpResult(true, successMsg, saved)
        } catch (e: Exception) {
            Log.e(TAG, "downloadToFolder failed", e)
            OpResult(false, e.message ?: "Tải thất bại")
        }
    }

    private fun saveBytesToMusic(
        context: Context,
        bytes: ByteArray,
        displayName: String,
        relativePath: String,
        title: String,
        artist: String,
        duration: Long
    ): MusicItem? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.ARTIST, artist)
                if (duration > 0) put(MediaStore.Audio.Media.DURATION, duration)
            }
            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val uri = resolver.insert(collection, values) ?: return null
            return try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: return null
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                MusicItem(
                    id = ContentUris.parseId(uri),
                    title = title,
                    artist = artist,
                    duration = duration,
                    path = uri.toString(),
                    uri = uri,
                    isDownloaded = true,
                    size = bytes.size.toLong()
                )
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        }

        val folder = relativePath.removePrefix(Environment.DIRECTORY_MUSIC + "/")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            folder
        )
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, displayName)
        file.writeBytes(bytes)
        android.media.MediaScannerConnection.scanFile(
            context,
            arrayOf(file.absolutePath),
            arrayOf("audio/mpeg"),
            null
        )
        return MusicItem(
            id = file.absolutePath.hashCode().toLong(),
            title = title,
            artist = artist,
            duration = duration,
            path = file.absolutePath,
            uri = Uri.fromFile(file),
            isDownloaded = true,
            size = bytes.size.toLong()
        )
    }

    fun canWriteSettings(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.System.canWrite(context)
        } else {
            true
        }
    }

    fun writeSettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
    }

    fun setAsRingtone(context: Context, music: MusicItem): OpResult {
        return setAsSystemSound(context, music, RingtoneManager.TYPE_RINGTONE, "nhạc chuông")
    }

    fun setAsAlarm(context: Context, music: MusicItem): OpResult {
        return setAsSystemSound(context, music, RingtoneManager.TYPE_ALARM, "nhạc báo thức")
    }

    private fun setAsSystemSound(
        context: Context,
        music: MusicItem,
        type: Int,
        label: String
    ): OpResult {
        if (!canWriteSettings(context)) {
            return OpResult(false, "NEED_WRITE_SETTINGS")
        }
        return try {
            val local = ensureLocalForSystemSound(context, music)
                ?: return OpResult(false, "Cần file trên máy để đặt $label")
            val uri = resolvePlayableUri(context, local)
                ?: return OpResult(false, "Không tìm thấy file audio")

            markAsRingtoneType(context, uri, type, local.title)
            RingtoneManager.setActualDefaultRingtoneUri(context, type, uri)
            OpResult(true, "Đã đặt làm $label")
        } catch (e: Exception) {
            Log.e(TAG, "setAsSystemSound failed", e)
            OpResult(false, e.message ?: "Đặt $label thất bại")
        }
    }

    private fun ensureLocalForSystemSound(context: Context, music: MusicItem): MusicItem? {
        if (!isRemoteStream(music) && isLocalFile(music)) return music
        if (!isRemoteStream(music)) return null
        val result = downloadToFolder(context, music, null, "")
        return result.music
    }

    private fun resolvePlayableUri(context: Context, music: MusicItem): Uri? {
        music.uri?.let { return it }
        if (music.path.startsWith("content://")) return Uri.parse(music.path)
        val file = File(music.path)
        if (file.exists()) {
            // Prefer MediaStore uri when possible
            return findMediaStoreUri(context, file.absolutePath) ?: Uri.fromFile(file)
        }
        return null
    }

    private fun findMediaStoreUri(context: Context, path: String): Uri? {
        val projection = arrayOf(MediaStore.Audio.Media._ID)
        val selection = "${MediaStore.Audio.Media.DATA}=?"
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arrayOf(path),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(0)
                return ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    id
                )
            }
        }
        return null
    }

    private fun markAsRingtoneType(context: Context, uri: Uri, type: Int, title: String) {
        val values = ContentValues().apply {
            when (type) {
                RingtoneManager.TYPE_RINGTONE -> {
                    put(MediaStore.Audio.Media.IS_RINGTONE, true)
                    put(MediaStore.Audio.Media.IS_NOTIFICATION, false)
                    put(MediaStore.Audio.Media.IS_ALARM, false)
                }
                RingtoneManager.TYPE_ALARM -> {
                    put(MediaStore.Audio.Media.IS_ALARM, true)
                    put(MediaStore.Audio.Media.IS_RINGTONE, false)
                    put(MediaStore.Audio.Media.IS_NOTIFICATION, false)
                }
            }
            put(MediaStore.Audio.Media.TITLE, title)
        }
        runCatching {
            context.contentResolver.update(uri, values, null, null)
        }
    }

    fun buildDetailText(music: MusicItem): String {
        val sizeText = when {
            music.size <= 0L -> "—"
            music.size >= 1024 * 1024 -> String.format("%.1f MB", music.size / (1024.0 * 1024.0))
            else -> String.format("%.0f KB", music.size / 1024.0)
        }
        val source = when {
            music.path.contains("audius.co", true) -> "Audius (online)"
            music.path.contains("googleapis.com/drive", true) -> "Google Drive"
            music.path.startsWith("http", true) -> "Online stream"
            else -> "Local"
        }
        return buildString {
            appendLine("Tiêu đề: ${music.title}")
            appendLine("Ca sĩ: ${music.artist}")
            appendLine("Thời lượng: ${MusicUtils.formatDuration(music.duration.coerceAtLeast(0))}")
            appendLine("Dung lượng: $sizeText")
            appendLine("Nguồn: $source")
            appendLine("Đường dẫn:")
            append(music.path.ifBlank { music.uri?.toString().orEmpty() })
        }
    }

    private fun sanitizeFileName(name: String): String {
        return name.trim()
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .take(80)
            .ifBlank { "track_${System.currentTimeMillis()}" }
    }
}
