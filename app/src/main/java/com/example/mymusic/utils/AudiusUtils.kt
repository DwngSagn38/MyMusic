package com.example.mymusic.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.mymusic.model.MusicItem
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Audius public API — search / trending + full-track stream.
 * Docs: https://docs.audius.co/api
 */
object AudiusUtils {

    private const val TAG = "AudiusUtils"
    private const val APP_NAME = "MyMusic"
    private const val BASE = "https://api.audius.co/v1"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val artworkByTrackId = ConcurrentHashMap<String, String>()

    data class AudiusTrack(
        val id: String,
        val title: String,
        val artist: String,
        val durationSec: Long,
        val artworkUrl: String?,
        val permalink: String?,
        val playCount: Long = 0L,
        val isAvailable: Boolean = true
    )

    fun searchTracks(query: String, limit: Int = 25): Result<List<AudiusTrack>> {
        val q = query.trim()
        if (q.isEmpty()) return Result.success(emptyList())
        val url =
            "$BASE/tracks/search?query=${URLEncoder.encode(q, "UTF-8")}" +
                "&limit=$limit&app_name=$APP_NAME"
        return fetchTrackList(url)
    }

    fun trendingTracks(limit: Int = 25): Result<List<AudiusTrack>> {
        val url = "$BASE/tracks/trending?limit=$limit&app_name=$APP_NAME"
        return fetchTrackList(url)
    }

    fun streamUri(trackId: String): Uri {
        val url = "$BASE/tracks/${URLEncoder.encode(trackId, "UTF-8")}/stream?app_name=$APP_NAME"
        return Uri.parse(url)
    }

    fun toMusicItem(track: AudiusTrack): MusicItem {
        track.artworkUrl?.takeIf { it.isNotBlank() }?.let {
            artworkByTrackId[track.id] = it
        }
        val uri = streamUri(track.id)
        return MusicItem(
            id = stableId(track.id),
            title = track.title,
            artist = track.artist.ifBlank { "Audius" },
            duration = (track.durationSec.coerceAtLeast(0L)) * 1000L,
            path = uri.toString(),
            uri = uri,
            isDownloaded = false,
            size = 0L
        )
    }

    fun artworkUrlFor(music: MusicItem): String? {
        val id = extractTrackId(music.uri?.toString() ?: music.path) ?: return null
        return artworkByTrackId[id]
    }

    fun loadArtworkBitmap(music: MusicItem, sizePx: Int = 128): Bitmap? {
        val url = artworkUrlFor(music) ?: return null
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "MyMusic-Android")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bytes = response.body?.bytes() ?: return null
                decodeSampled(bytes, sizePx)
            }
        } catch (e: Exception) {
            Log.d(TAG, "Artwork load failed: $url", e)
            null
        }
    }

    fun extractTrackId(uriOrPath: String?): String? {
        if (uriOrPath.isNullOrBlank()) return null
        return Regex("""api\.audius\.co/v1/tracks/([a-zA-Z0-9_-]+)/stream""")
            .find(uriOrPath)?.groupValues?.getOrNull(1)
    }

    private fun fetchTrackList(url: String): Result<List<AudiusTrack>> {
        return try {
            val body = executeGet(url).getOrElse { return Result.failure(it) }
            val arr = JSONObject(body).optJSONArray("data")
                ?: return Result.success(emptyList())
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    parseTrack(obj)?.let { add(it) }
                }
            }
            Result.success(list)
        } catch (e: Exception) {
            Log.e(TAG, "fetchTrackList failed", e)
            Result.failure(e)
        }
    }

    private fun parseTrack(obj: JSONObject): AudiusTrack? {
        val id = obj.optString("id").ifBlank { return null }
        val title = obj.optString("title").ifBlank { "Untitled" }
        val user = obj.optJSONObject("user")
        val artist = user?.optString("name")
            ?.takeIf { it.isNotBlank() }
            ?: user?.optString("handle")
            ?: "Audius"
        val artwork = obj.optJSONObject("artwork")
        val artUrl = artwork?.optString("150x150")
            ?.takeIf { it.isNotBlank() }
            ?: artwork?.optString("480x480")?.takeIf { it.isNotBlank() }
        val available = obj.optBoolean("is_available", true)
        // Still list gated/unavailable so user sees them; stream may fail.
        return AudiusTrack(
            id = id,
            title = title,
            artist = artist,
            durationSec = obj.optLong("duration", 0L),
            artworkUrl = artUrl,
            permalink = obj.optString("permalink").takeIf { it.isNotBlank() },
            playCount = obj.optLong("play_count", 0L),
            isAvailable = available
        )
    }

    private fun executeGet(url: String): Result<String> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "MyMusic-Android")
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Log.e(TAG, "HTTP ${response.code}: $body")
                return Result.failure(
                    Exception(
                        when (response.code) {
                            429 -> "Audius đang giới hạn request, thử lại sau."
                            404 -> "Không tìm thấy trên Audius."
                            else -> "Lỗi Audius API (${response.code})"
                        }
                    )
                )
            }
            return Result.success(body)
        }
    }

    private fun stableId(trackId: String): Long {
        var h = 0xA5D105L
        for (c in trackId) h = 31 * h + c.code
        return h
    }

    private fun decodeSampled(bytes: ByteArray, sizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        while (maxDim / sample > sizePx * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
