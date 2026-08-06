package com.example.mymusic.utils

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.example.mymusic.lyric.LrcParser
import com.example.mymusic.lyric.LyricContent
import com.example.mymusic.model.MusicItem
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object LyricUtils {

    private const val TAG = "LyricUtils"
    const val NOT_FOUND_MESSAGE =
        "Không tìm thấy lời bài hát.\n\nBạn có thể thêm file .lrc hoặc .txt cùng tên với bài hát (cùng thư mục local hoặc cùng folder Drive) để hiển thị lyric."

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    enum class LyricFormat(val extension: String, val mimeType: String) {
        TXT("txt", "text/plain"),
        LRC("lrc", "application/octet-stream")
    }

    data class SaveResult(
        val success: Boolean,
        val filePath: String? = null,
        val message: String = ""
    )

    data class LoadedLyrics(
        val content: LyricContent,
        val rawText: String,
        val isSynced: Boolean,
        val source: String = ""
    )

    /**
     * Load lyrics with this priority:
     * 1. Local synced .lrc
     * 2. Google Drive companion .lrc/.txt (same folder, same base name)
     * 3. Online LRCLIB (synced → plain)
     * 4. Local plain .txt
     * 5. Online plain (lyrics.ovh)
     * 6. Empty
     */
    fun loadLyricContent(
        music: MusicItem,
        context: Context,
        forceOnline: Boolean = false
    ): LoadedLyrics {
        var localPlain: LoadedLyrics? = null

        // Xóa file lyric lỗi ("null") trước khi đọc / tải lại
        purgeInvalidLocalLyrics(music, context)

        if (!forceOnline) {
            loadFromLocalFile(music, context)?.let { (_, raw) ->
                val cleaned = sanitizeLyricText(raw) ?: return@let
                val parsed = LrcParser.parse(cleaned)
                if (parsed is LyricContent.Synced) {
                    return LoadedLyrics(parsed, cleaned, true, "local")
                }
                localPlain = LoadedLyrics(
                    content = if (parsed is LyricContent.Plain) parsed else LyricContent.Plain(cleaned),
                    rawText = cleaned,
                    isSynced = false,
                    source = "local"
                )
            }

            loadFromDriveCompanion(music, context)?.let { raw ->
                val cleaned = sanitizeLyricText(raw) ?: return@let
                val parsed = LrcParser.parse(cleaned)
                if (parsed is LyricContent.Synced) {
                    saveLyrics(context, music, cleaned, LyricFormat.LRC)
                    return LoadedLyrics(parsed, cleaned, true, "drive")
                }
                saveLyrics(context, music, cleaned, LyricFormat.TXT)
                return LoadedLyrics(
                    content = if (parsed is LyricContent.Plain) parsed else LyricContent.Plain(cleaned),
                    rawText = cleaned,
                    isSynced = false,
                    source = "drive"
                )
            }
        }

        val online = fetchFromLrcLib(music)

        sanitizeLyricText(online?.syncedLyrics)?.let { synced ->
            val parsed = LrcParser.parse(synced)
            if (parsed is LyricContent.Synced) {
                saveLyrics(context, music, synced, LyricFormat.LRC)
                return LoadedLyrics(parsed, synced, true, "lrclib")
            }
            // API trả "synced" nhưng không có timestamp → coi như plain
            saveLyrics(context, music, synced, LyricFormat.TXT)
            return LoadedLyrics(LyricContent.Plain(synced), synced, false, "lrclib-plain")
        }

        sanitizeLyricText(online?.plainLyrics)?.let { plain ->
            saveLyrics(context, music, plain, LyricFormat.TXT)
            return LoadedLyrics(
                content = LyricContent.Plain(plain),
                rawText = plain,
                isSynced = false,
                source = "lrclib-plain"
            )
        }

        if (localPlain != null) return localPlain!!

        sanitizeLyricText(fetchFromLyricsOvh(music))?.let { plain ->
            saveLyrics(context, music, plain, LyricFormat.TXT)
            return LoadedLyrics(
                content = LyricContent.Plain(plain),
                rawText = plain,
                isSynced = false,
                source = "lyrics.ovh"
            )
        }

        return LoadedLyrics(LyricContent.Empty, "", false)
    }

    /** Force download synced LRC from LRCLIB and save locally. */
    fun downloadSyncedLrc(context: Context, music: MusicItem): LoadedLyrics {
        return loadLyricContent(music, context, forceOnline = true)
    }

    /** @deprecated Prefer [loadLyricContent] for synced lyric UI. */
    fun loadLyrics(music: MusicItem, context: Context? = null): String {
        if (context == null) return NOT_FOUND_MESSAGE
        val loaded = loadLyricContent(music, context)
        return when (val content = loaded.content) {
            is LyricContent.Synced -> content.lines.joinToString("\n") { it.text }
            is LyricContent.Plain -> content.text
            LyricContent.Empty -> NOT_FOUND_MESSAGE
        }
    }

    fun loadRawLocalLyrics(music: MusicItem, context: Context): String? {
        return loadFromLocalFile(music, context)?.second
    }

    fun hasLocalLyrics(music: MusicItem, context: Context): Boolean {
        return loadFromLocalFile(music, context) != null
    }

    fun saveLyrics(
        context: Context,
        music: MusicItem,
        content: String,
        format: LyricFormat
    ): SaveResult {
        val trimmed = sanitizeLyricText(content)
        if (trimmed == null) {
            return SaveResult(false, message = "Lyric trống hoặc không hợp lệ")
        }
        if (music.path.isBlank()) {
            return SaveResult(false, message = "Không xác định được thư mục bài hát")
        }

        val audioFile = File(music.path)
        val baseName = audioFile.nameWithoutExtension
        val fileName = "$baseName.${format.extension}"

        try {
            val parent = audioFile.parentFile
            if (parent != null) {
                if (!parent.exists()) parent.mkdirs()
                val target = File(parent, fileName)
                target.writeText(trimmed, Charsets.UTF_8)
                if (target.exists() && target.length() > 0) {
                    return SaveResult(true, target.absolutePath, "Đã lưu: ${target.name}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct lyric write failed, trying MediaStore/fallback", e)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val relativePath = resolveRelativePath(audioFile)
                val values = ContentValues().apply {
                    put(MediaStore.Files.FileColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.Files.FileColumns.MIME_TYPE, format.mimeType)
                    put(MediaStore.Files.FileColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.Files.FileColumns.IS_PENDING, 1)
                }
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = context.contentResolver.insert(collection, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(trimmed.toByteArray(Charsets.UTF_8))
                    }
                    values.clear()
                    values.put(MediaStore.Files.FileColumns.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)

                    val savedPath = queryDataPath(context, uri) ?: "$relativePath/$fileName"
                    saveToAppDir(context, music, fileName, trimmed)
                    return SaveResult(true, savedPath, "Đã lưu: $fileName")
                }
            } catch (e: Exception) {
                Log.w(TAG, "MediaStore lyric write failed", e)
            }
        }

        return try {
            val fallback = saveToAppDir(context, music, fileName, trimmed)
            SaveResult(
                true,
                fallback.absolutePath,
                "Đã lưu lyric trong bộ nhớ app: ${fallback.name}"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Fallback lyric write failed", e)
            SaveResult(false, message = "Lưu thất bại: ${e.message}")
        }
    }

    private fun saveToAppDir(
        context: Context,
        music: MusicItem,
        fileName: String,
        content: String
    ): File {
        val dir = File(context.getExternalFilesDir("lyrics"), lyricKey(music))
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fileName)
        file.writeText(content, Charsets.UTF_8)
        return file
    }

    private fun lyricKey(music: MusicItem): String {
        val raw = if (music.path.isNotBlank()) music.path else music.id.toString()
        return raw.hashCode().toUInt().toString()
    }

    private fun appLyricCandidates(context: Context, music: MusicItem, baseName: String): List<File> {
        val dir = File(context.getExternalFilesDir("lyrics"), lyricKey(music))
        return listOf(
            File(dir, "$baseName.lrc"),
            File(dir, "$baseName.txt"),
            File(dir, "$baseName.LRC"),
            File(dir, "$baseName.TXT")
        )
    }

    private fun lyricCandidateFiles(
        music: MusicItem,
        context: Context?
    ): List<File> {
        if (music.path.isBlank()) return emptyList()
        val audioFile = File(music.path)
        val baseName = audioFile.nameWithoutExtension
        val parent = audioFile.parentFile
        val candidates = mutableListOf<File>()
        if (parent != null) {
            candidates += listOf(
                File(parent, "$baseName.lrc"),
                File(parent, "$baseName.txt"),
                File(parent, "$baseName.LRC"),
                File(parent, "$baseName.TXT")
            )
        }
        if (context != null) {
            candidates += appLyricCandidates(context, music, baseName)
        }
        return candidates
    }

    private fun purgeInvalidLocalLyrics(music: MusicItem, context: Context?) {
        for (file in lyricCandidateFiles(music, context)) {
            if (!file.exists() || !file.canRead()) continue
            val raw = runCatching { file.readText(Charsets.UTF_8).trim() }.getOrNull() ?: continue
            if (sanitizeLyricText(raw) == null) {
                runCatching { file.delete() }
                Log.d(TAG, "Removed invalid lyric file: ${file.path}")
            }
        }
    }

    private fun loadFromLocalFile(
        music: MusicItem,
        context: Context?
    ): Pair<File, String>? {
        for (file in lyricCandidateFiles(music, context)) {
            if (!file.exists() || !file.canRead()) continue
            try {
                val content = file.readText(Charsets.UTF_8).trim()
                val cleaned = sanitizeLyricText(content)
                if (cleaned != null) return file to cleaned
            } catch (e: Exception) {
                Log.e(TAG, "Error reading lyric file: ${file.path}", e)
            }
        }
        return null
    }

    private fun loadFromDriveCompanion(music: MusicItem, context: Context): String? {
        val apiKey = GoogleDriveUtils.getApiKey(context)
        if (apiKey.isBlank()) return null

        var lyricId = music.lyricDriveId
        if (lyricId.isNullOrBlank()) {
            val audioId = GoogleDriveUtils.extractDriveFileId(music.uri?.toString() ?: music.path)
                ?: return null
            lyricId = GoogleDriveUtils.findCompanionLyricId(
                context = context,
                audioFileId = audioId,
                audioBaseName = music.title,
                apiKey = apiKey
            )
        }
        if (lyricId.isNullOrBlank()) return null

        return GoogleDriveUtils.downloadFileText(context, lyricId, apiKey)
            .onFailure { Log.w(TAG, "Drive lyric download failed", it) }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun resolveRelativePath(audioFile: File): String {
        val absolute = audioFile.parentFile?.absolutePath
            ?: return Environment.DIRECTORY_MUSIC + "/MyMusic"
        val marker = "/storage/emulated/0/"
        val idx = absolute.indexOf(marker)
        if (idx >= 0) {
            return absolute.substring(idx + marker.length).trim('/')
                .ifBlank { Environment.DIRECTORY_MUSIC + "/MyMusic" }
        }
        val sdcard = "/sdcard/"
        val sdIdx = absolute.indexOf(sdcard)
        if (sdIdx >= 0) {
            return absolute.substring(sdIdx + sdcard.length).trim('/')
                .ifBlank { Environment.DIRECTORY_MUSIC + "/MyMusic" }
        }
        return Environment.DIRECTORY_MUSIC + "/MyMusic"
    }

    private fun queryDataPath(context: Context, uri: android.net.Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Files.FileColumns.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                    if (index >= 0) cursor.getString(index) else null
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private data class LrcLibResult(
        val syncedLyrics: String?,
        val plainLyrics: String?
    )

    private fun fetchFromLrcLib(music: MusicItem): LrcLibResult? {
        val track = cleanTrackName(music.title)
        val artist = cleanArtistName(music.artist)
        if (track.isBlank()) return null

        // 1) Exact get with duration (best match)
        val durationSec = (music.duration / 1000).toInt().takeIf { it in 1..3600 }
        getLrcLibBySignature(track, artist, durationSec)?.let { return it }

        // 2) Search fallback
        return searchLrcLib(track, artist)
    }

    private fun getLrcLibBySignature(
        track: String,
        artist: String,
        durationSec: Int?
    ): LrcLibResult? {
        return try {
            val url = buildString {
                append("https://lrclib.net/api/get?")
                append("track_name=${URLEncoder.encode(track, "UTF-8")}")
                append("&artist_name=${URLEncoder.encode(artist.ifBlank { "Unknown" }, "UTF-8")}")
                if (durationSec != null) append("&duration=$durationSec")
            }
            val json = httpGetJson(url) ?: return null
            LrcLibResult(
                syncedLyrics = json.optNullableLyric("syncedLyrics"),
                plainLyrics = json.optNullableLyric("plainLyrics")
            )
        } catch (e: Exception) {
            Log.w(TAG, "LRCLIB get failed", e)
            null
        }
    }

    private fun searchLrcLib(track: String, artist: String): LrcLibResult? {
        return try {
            val q = listOf(track, artist).filter { it.isNotBlank() }.joinToString(" ")
            val url = "https://lrclib.net/api/search?q=${URLEncoder.encode(q, "UTF-8")}"
            val body = httpGet(url) ?: return null
            val array = org.json.JSONArray(body)
            if (array.length() == 0) return null

            var best: LrcLibResult? = null
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val synced = item.optNullableLyric("syncedLyrics")
                val plain = item.optNullableLyric("plainLyrics")
                if (synced != null) {
                    return LrcLibResult(synced, plain)
                }
                if (best == null && plain != null) {
                    best = LrcLibResult(null, plain)
                }
            }
            best
        } catch (e: Exception) {
            Log.w(TAG, "LRCLIB search failed", e)
            null
        }
    }

    /**
     * org.json.JSONObject.optString() returns the literal "null" when value is JSON null.
     */
    private fun JSONObject.optNullableLyric(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return sanitizeLyricText(optString(key, ""))
    }

    private fun sanitizeLyricText(text: String?): String? {
        val cleaned = text?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        if (cleaned.equals("null", ignoreCase = true)) return null
        if (cleaned.equals("undefined", ignoreCase = true)) return null
        return cleaned
    }

    private fun httpGetJson(url: String): JSONObject? {
        val body = httpGet(url) ?: return null
        return JSONObject(body)
    }

    private fun httpGet(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "MyMusic/1.0 (https://github.com/example/mymusic)")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.d(TAG, "HTTP ${response.code} for $url")
                return null
            }
            return response.body?.string()
        }
    }

    private fun cleanTrackName(title: String): String {
        return title
            .replace(Regex("""\s*[\(\[\{].*?(official|lyric|audio|video|mv|hd|4k).*?[\)\]\}]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*[-–|].*?(official|lyric|audio|video).*""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun cleanArtistName(artist: String): String {
        if (artist.isBlank() || artist.equals("Unknown Artist", true) ||
            artist.equals("Unknown", true) || artist.equals("YouTube", true) ||
            artist.equals("Converted", true)
        ) {
            return ""
        }
        return artist.trim()
    }

    private fun fetchFromLyricsOvh(music: MusicItem): String? {
        return try {
            val artist = URLEncoder.encode(
                cleanArtistName(music.artist).ifBlank { "Unknown" },
                "UTF-8"
            )
            val title = URLEncoder.encode(cleanTrackName(music.title), "UTF-8")
            val url = "https://api.lyrics.ovh/v1/$artist/$title"
            val body = httpGet(url) ?: return null
            JSONObject(body).optNullableLyric("lyrics")
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching lyrics.ovh", e)
            null
        }
    }
}
