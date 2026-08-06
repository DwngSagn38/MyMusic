package com.example.mymusic.utils

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import com.example.mymusic.model.MusicItem
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object GoogleDriveUtils {

    private const val TAG = "GoogleDriveUtils"
    private const val PREF = "google_drive_prefs"
    private const val KEY_API = "api_key"
    private const val KEY_LAST_LINK = "last_folder_link"
    private const val KEY_RECENT_LINKS = "recent_links"
    private const val MAX_RECENT = 12

    data class RecentLink(
        val link: String,
        val title: String,
        val openedAt: Long = System.currentTimeMillis()
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    data class DriveEntry(
        val id: String,
        val name: String,
        val mimeType: String,
        val size: Long = 0L
    ) {
        val isFolder: Boolean
            get() = mimeType == "application/vnd.google-apps.folder"

        val isAudio: Boolean
            get() = mimeType.startsWith("audio/") ||
                name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS

        val isLyric: Boolean
            get() {
                if (isFolder) return false
                val ext = name.substringAfterLast('.', "").lowercase()
                return ext in LYRIC_EXTENSIONS
            }
    }

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "aiff", "alac"
    )

    private val LYRIC_EXTENSIONS = setOf("lrc", "txt")

    /** audio Drive file id → companion lyric Drive file id */
    private val companionLyricIds = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun getApiKey(context: Context): String {
        val saved = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_API, "")
            .orEmpty()
            .trim()
        return saved.ifBlank { Common.APIKey.trim() }
    }

    fun setApiKey(context: Context, key: String) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_API, key.trim())
            .apply()
    }

    fun getLastLink(context: Context): String {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_LAST_LINK, "")
            .orEmpty()
    }

    fun setLastLink(context: Context, link: String) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_LINK, link.trim())
            .apply()
    }

    fun getRecentLinks(context: Context): List<RecentLink> {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_RECENT_LINKS, "[]")
            .orEmpty()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val link = obj.optString("link").trim()
                    if (link.isEmpty()) continue
                    add(
                        RecentLink(
                            link = link,
                            title = obj.optString("title").ifBlank { displayTitleForLink(link) },
                            openedAt = obj.optLong("openedAt", 0L)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Cannot parse recent links", e)
            emptyList()
        }
    }

    fun addRecentLink(context: Context, link: String, title: String = "") {
        val cleaned = link.trim()
        if (cleaned.isEmpty() || parseDriveLink(cleaned) == null) return

        val display = title.trim().ifBlank { displayTitleForLink(cleaned) }
        val next = getRecentLinks(context)
            .filterNot { isSameDriveTarget(it.link, cleaned) }
            .toMutableList()
        next.add(0, RecentLink(cleaned, display))
        saveRecentLinks(context, next.take(MAX_RECENT))
        setLastLink(context, cleaned)
    }

    fun removeRecentLink(context: Context, link: String) {
        val next = getRecentLinks(context).filterNot { isSameDriveTarget(it.link, link) }
        saveRecentLinks(context, next)
    }

    fun updateRecentTitle(context: Context, link: String, title: String) {
        val cleanedTitle = title.trim()
        if (cleanedTitle.isEmpty()) return
        val next = getRecentLinks(context).map { item ->
            if (isSameDriveTarget(item.link, link)) item.copy(title = cleanedTitle) else item
        }
        saveRecentLinks(context, next)
    }

    private fun saveRecentLinks(context: Context, links: List<RecentLink>) {
        val arr = JSONArray()
        links.forEach { item ->
            arr.put(
                JSONObject()
                    .put("link", item.link)
                    .put("title", item.title)
                    .put("openedAt", item.openedAt)
            )
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_LINKS, arr.toString())
            .apply()
    }

    private fun isSameDriveTarget(a: String, b: String): Boolean {
        if (a.trim() == b.trim()) return true
        val pa = parseDriveLink(a) ?: return false
        val pb = parseDriveLink(b) ?: return false
        return when {
            pa is ParsedDriveLink.Folder && pb is ParsedDriveLink.Folder -> pa.id == pb.id
            pa is ParsedDriveLink.File && pb is ParsedDriveLink.File -> pa.id == pb.id
            else -> false
        }
    }

    fun displayTitleForLink(link: String): String {
        return when (val parsed = parseDriveLink(link)) {
            is ParsedDriveLink.Folder -> "Folder ${parsed.id.take(8)}…"
            is ParsedDriveLink.File -> "File ${parsed.id.take(8)}…"
            null -> link.take(48)
        }
    }

    /** Headers bắt buộc khi API key bị restrict theo Android app. */
    fun androidApiKeyHeaders(context: Context): Map<String, String> {
        val sha1 = getSigningCertSha1(context) ?: return mapOf(
            "X-Android-Package" to context.packageName
        )
        return mapOf(
            "X-Android-Package" to context.packageName,
            "X-Android-Cert" to sha1
        )
    }

    fun getSigningCertSha1(context: Context): String? {
        return try {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
                info.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                val info = context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNATURES
                )
                @Suppress("DEPRECATION")
                info.signatures
            }
            val signature = signatures?.firstOrNull() ?: return null
            val digest = MessageDigest.getInstance("SHA-1").digest(signature.toByteArray())
            digest.joinToString("") { "%02X".format(it) }
        } catch (e: Exception) {
            Log.e(TAG, "Cannot read signing SHA-1", e)
            null
        }
    }

    sealed class ParsedDriveLink {
        data class Folder(val id: String) : ParsedDriveLink()
        data class File(val id: String) : ParsedDriveLink()
    }

    fun parseDriveLink(raw: String): ParsedDriveLink? {
        val link = raw.trim()
        if (link.isEmpty()) return null

        Regex("""drive\.google\.com/drive/(?:u/\d+/)?folders/([a-zA-Z0-9_-]+)""")
            .find(link)?.groupValues?.getOrNull(1)?.let {
                return ParsedDriveLink.Folder(it)
            }

        Regex("""drive\.google\.com/file/d/([a-zA-Z0-9_-]+)""")
            .find(link)?.groupValues?.getOrNull(1)?.let {
                return ParsedDriveLink.File(it)
            }

        Regex("""[?&]id=([a-zA-Z0-9_-]+)""")
            .find(link)?.groupValues?.getOrNull(1)?.let { id ->
                return if (link.contains("/folders/")) {
                    ParsedDriveLink.Folder(id)
                } else {
                    ParsedDriveLink.File(id)
                }
            }

        if (link.matches(Regex("""^[a-zA-Z0-9_-]{10,}$"""))) {
            return ParsedDriveLink.Folder(link)
        }
        return null
    }

    fun streamUri(fileId: String, apiKey: String): Uri {
        val url =
            "https://www.googleapis.com/drive/v3/files/$fileId?alt=media&key=${URLEncoder.encode(apiKey, "UTF-8")}"
        return Uri.parse(url)
    }

    fun toMusicItem(entry: DriveEntry, apiKey: String): MusicItem {
        val uri = streamUri(entry.id, apiKey)
        val title = entry.name
            .substringBeforeLast('.')
            .ifBlank { entry.name }
        return MusicItem(
            id = stableId(entry.id),
            title = title,
            artist = "Google Drive",
            duration = 0L,
            path = uri.toString(),
            uri = uri,
            isDownloaded = false,
            size = entry.size,
            lyricDriveId = companionLyricIds[entry.id]
        )
    }

    fun downloadFileText(
        context: Context,
        fileId: String,
        apiKey: String
    ): Result<String> {
        val url =
            "https://www.googleapis.com/drive/v3/files/$fileId?alt=media" +
                "&key=${URLEncoder.encode(apiKey, "UTF-8")}"
        return executeDriveGet(context, url)
    }

    /**
     * Find .lrc/.txt with same base name in the same parent folder as [audioFileId].
     */
    fun findCompanionLyricId(
        context: Context,
        audioFileId: String,
        audioBaseName: String,
        apiKey: String
    ): String? {
        companionLyricIds[audioFileId]?.let { return it }
        return try {
            val fields = URLEncoder.encode("id,name,parents", "UTF-8")
            val metaUrl =
                "https://www.googleapis.com/drive/v3/files/$audioFileId?fields=$fields" +
                    "&supportsAllDrives=true" +
                    "&key=${URLEncoder.encode(apiKey, "UTF-8")}"
            val metaBody = executeDriveGet(context, metaUrl).getOrNull() ?: return null
            val parents = JSONObject(metaBody).optJSONArray("parents") ?: return null
            if (parents.length() == 0) return null
            val folderId = parents.getString(0)
            val listed = listFolderEntries(context, folderId, apiKey).getOrNull() ?: return null
            indexCompanionLyrics(listed)
            companionLyricIds[audioFileId]
                ?: run {
                    val base = audioBaseName.substringBeforeLast('.').lowercase()
                        .ifBlank { audioBaseName.lowercase() }
                    listed.firstOrNull { entry ->
                        entry.isLyric &&
                            entry.name.substringBeforeLast('.').lowercase() == base
                    }?.id?.also { companionLyricIds[audioFileId] = it }
                }
        } catch (e: Exception) {
            Log.e(TAG, "findCompanionLyricId failed", e)
            null
        }
    }

    private fun indexCompanionLyrics(entries: List<DriveEntry>) {
        val lyricsByBase = mutableMapOf<String, DriveEntry>()
        entries.filter { it.isLyric }.forEach { lyric ->
            val base = lyric.name.substringBeforeLast('.').lowercase()
            val existing = lyricsByBase[base]
            val preferLrc = lyric.name.substringAfterLast('.', "").equals("lrc", true)
            val existingIsLrc = existing?.name?.substringAfterLast('.', "")
                ?.equals("lrc", true) == true
            if (existing == null || (preferLrc && !existingIsLrc)) {
                lyricsByBase[base] = lyric
            }
        }
        entries.filter { it.isAudio }.forEach { audio ->
            val base = audio.name.substringBeforeLast('.').lowercase()
            lyricsByBase[base]?.let { companionLyricIds[audio.id] = it.id }
        }
    }

    private fun stableId(driveId: String): Long {
        var h = 1125899906842597L
        for (c in driveId) {
            h = 31 * h + c.code
        }
        return h
    }

    fun listFolder(
        context: Context,
        folderId: String,
        apiKey: String
    ): Result<List<DriveEntry>> {
        return try {
            val entries = listFolderEntries(context, folderId, apiKey)
                .getOrElse { return Result.failure(it) }
            indexCompanionLyrics(entries)
            val folders = entries.filter { it.isFolder }.sortedBy { it.name.lowercase() }
            val audios = entries.filter { it.isAudio }.sortedBy { it.name.lowercase() }
            Result.success(folders + audios)
        } catch (e: Exception) {
            Log.e(TAG, "listFolder failed", e)
            Result.failure(e)
        }
    }

    private fun listFolderEntries(
        context: Context,
        folderId: String,
        apiKey: String
    ): Result<List<DriveEntry>> {
        return try {
            val q = URLEncoder.encode("'$folderId' in parents and trashed = false", "UTF-8")
            val fields = URLEncoder.encode("files(id,name,mimeType,size)", "UTF-8")
            val url =
                "https://www.googleapis.com/drive/v3/files?q=$q&fields=$fields" +
                    "&orderBy=folder,name&pageSize=200" +
                    "&includeItemsFromAllDrives=true&supportsAllDrives=true" +
                    "&key=${URLEncoder.encode(apiKey, "UTF-8")}"
            val body = executeDriveGet(context, url)
                .getOrElse { return Result.failure(it) }
            val files = JSONObject(body).optJSONArray("files")
                ?: return Result.success(emptyList())
            val entries = mutableListOf<DriveEntry>()
            for (i in 0 until files.length()) {
                val obj = files.getJSONObject(i)
                entries += DriveEntry(
                    id = obj.getString("id"),
                    name = obj.optString("name", "Untitled"),
                    mimeType = obj.optString("mimeType", ""),
                    size = obj.optString("size", "0").toLongOrNull() ?: 0L
                )
            }
            Result.success(entries)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun extractDriveFileId(uriOrPath: String?): String? {
        if (uriOrPath.isNullOrBlank()) return null
        return Regex("""googleapis\.com/drive/v3/files/([a-zA-Z0-9_-]+)""")
            .find(uriOrPath)?.groupValues?.getOrNull(1)
    }

    fun getFileMeta(
        context: Context,
        fileId: String,
        apiKey: String
    ): Result<DriveEntry> {
        return try {
            val fields = URLEncoder.encode("id,name,mimeType,size", "UTF-8")
            val url =
                "https://www.googleapis.com/drive/v3/files/$fileId?fields=$fields" +
                    "&supportsAllDrives=true" +
                    "&key=${URLEncoder.encode(apiKey, "UTF-8")}"
            val body = executeDriveGet(context, url)
                .getOrElse { return Result.failure(it) }
            val obj = JSONObject(body)
            Result.success(
                DriveEntry(
                    id = obj.getString("id"),
                    name = obj.optString("name", "Untitled"),
                    mimeType = obj.optString("mimeType", ""),
                    size = obj.optString("size", "0").toLongOrNull() ?: 0L
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun executeDriveGet(context: Context, url: String): Result<String> {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "MyMusic-Android")
        androidApiKeyHeaders(context).forEach { (k, v) ->
            builder.header(k, v)
        }
        client.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Log.e(TAG, "Drive HTTP ${response.code}: $body")
                return Result.failure(Exception(friendlyApiError(response.code, body)))
            }
            return Result.success(body)
        }
    }

    private fun friendlyApiError(code: Int, body: String): String {
        val reason = runCatching {
            JSONObject(body)
                .optJSONObject("error")
                ?.optJSONArray("details")
                ?.optJSONObject(0)
                ?.optString("reason")
        }.getOrNull().orEmpty()

        return when {
            reason.contains("API_KEY_ANDROID_APP_BLOCKED", ignoreCase = true) ->
                "API key bị chặn app Android. Thêm SHA-1 debug/release vào Google Cloud (Credentials), hoặc bỏ giới hạn Application restriction."
            reason.contains("API_KEY_SERVICE_BLOCKED", ignoreCase = true) ||
                body.contains("has not been used", ignoreCase = true) ||
                body.contains("disabled", ignoreCase = true) ->
                "Chưa bật Google Drive API cho project của API key này."
            code == 403 ->
                "Không có quyền truy cập (403). Kiểm tra: Drive API đã bật, thư mục Anyone with the link, API key đúng package/SHA-1."
            code == 404 -> "Không tìm thấy file/thư mục trên Drive."
            code == 400 -> "Link hoặc API key không hợp lệ."
            else -> "Lỗi Drive API ($code)"
        }.also { Log.e(TAG, "$it | $body") }
    }
}
