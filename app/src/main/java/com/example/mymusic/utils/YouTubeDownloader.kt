package com.example.mymusic.utils

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object YouTubeDownloader {

    private const val TAG = "YouTubeDownloader"
    private const val PREF_NAME = "youtube_downloader_prefs"
    private const val KEY_SERVER_IP = "server_ip"
    private const val DEFAULT_PORT = "8080"

    data class DownloadResult(
        val title: String,
        val artist: String,
        val path: String,
        val uri: Uri? = null,
        val file: File? = null
    )

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(5, TimeUnit.MINUTES)
        .build()

    fun getServerIp(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SERVER_IP, "") ?: ""
    }

    fun setServerIp(context: Context, ip: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVER_IP, ip.trim())
            .apply()
    }

    private fun getBaseApi(context: Context): String? {
        val ip = getServerIp(context).trim()
        if (ip.isEmpty()) return null
        return "http://$ip:$DEFAULT_PORT"
    }

    suspend fun getVideoTitle(youtubeUrl: String): String? = withContext(Dispatchers.IO) {
        try {
            StreamInfo.getInfo(youtubeUrl).name?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            Log.w(TAG, "NewPipe title failed, fallback oEmbed", e)
            getTitleFromOEmbed(youtubeUrl)
        }
    }

    private fun getTitleFromOEmbed(youtubeUrl: String): String? {
        return try {
            val oembedUrl =
                "https://www.youtube.com/oembed?url=${URLEncoder.encode(youtubeUrl, "UTF-8")}&format=json"
            val request = Request.Builder()
                .url(oembedUrl)
                .header("User-Agent", "MyMusic-Android")
                .build()
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                JSONObject(body).optString("title", "")
                    .takeIf { it.isNotBlank() && !it.equals("null", true) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting oEmbed title", e)
            null
        }
    }

    private fun sanitizeFileName(fileName: String): String {
        return fileName
            .replace(Regex("[<>:\"/\\\\|?*]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(200)
    }

    /**
     * Download YouTube audio.
     * Primary: NewPipe Extractor on-device (no server).
     * Fallback: optional local server http://IP:8080/mp3?url=
     */
    suspend fun downloadMp3(
        context: Context,
        youtubeUrl: String,
        videoTitle: String? = null,
        onProgress: (Int) -> Unit
    ): DownloadResult? = withContext(Dispatchers.IO) {
        downloadViaNewPipe(context, youtubeUrl, videoTitle, onProgress)
            ?: run {
                Log.w(TAG, "NewPipe failed, trying local server fallback")
                downloadViaLocalServer(context, youtubeUrl, videoTitle, onProgress)
            }
    }

    private fun downloadViaNewPipe(
        context: Context,
        youtubeUrl: String,
        videoTitle: String?,
        onProgress: (Int) -> Unit
    ): DownloadResult? {
        return try {
            onProgress(0)
            val info = StreamInfo.getInfo(youtubeUrl)
            val title = videoTitle?.takeIf { it.isNotBlank() }
                ?: info.name?.takeIf { it.isNotBlank() }
                ?: "YouTube_${System.currentTimeMillis()}"
            val artist = info.uploaderName?.takeIf { it.isNotBlank() } ?: "YouTube"
            val stream = pickBestAudioStream(info.audioStreams) ?: run {
                Log.e(TAG, "No audio stream found")
                return null
            }
            val extension = stream.format?.suffix ?: "m4a"
            val fileName = "${sanitizeFileName(title)}.$extension"
            Log.d(TAG, "NewPipe audio: ${stream.averageBitrate}kbps .$extension")
            downloadUrlToMusic(
                context = context,
                sourceUrl = stream.content,
                fileName = fileName,
                title = title,
                artist = artist,
                mimeType = mimeForExtension(extension),
                onProgress = onProgress
            )
        } catch (e: Exception) {
            Log.e(TAG, "NewPipe download error", e)
            null
        }
    }

    private fun pickBestAudioStream(streams: List<AudioStream>): AudioStream? {
        if (streams.isEmpty()) return null
        val preferred = streams
            .filter {
                val name = it.format?.name?.lowercase().orEmpty()
                val suffix = it.format?.suffix?.lowercase().orEmpty()
                name.contains("m4a") || name.contains("mp4") || suffix == "m4a" || suffix == "mp4"
            }
            .maxByOrNull { it.averageBitrate }
        return preferred ?: streams.maxByOrNull { it.averageBitrate }
    }

    private fun mimeForExtension(extension: String): String = when (extension.lowercase()) {
        "m4a", "mp4" -> "audio/mp4"
        "webm" -> "audio/webm"
        "opus" -> "audio/opus"
        "mp3" -> "audio/mpeg"
        else -> "audio/*"
    }

    private fun downloadViaLocalServer(
        context: Context,
        youtubeUrl: String,
        videoTitle: String?,
        onProgress: (Int) -> Unit
    ): DownloadResult? {
        val baseApi = getBaseApi(context) ?: return null
        val title = videoTitle ?: getTitleFromOEmbed(youtubeUrl)
        val fileName = if (!title.isNullOrBlank()) {
            "${sanitizeFileName(title)}.mp3"
        } else {
            "yt_${System.currentTimeMillis()}.mp3"
        }
        val apiUrl = "$baseApi/mp3?url=${URLEncoder.encode(youtubeUrl, "UTF-8")}"
        Log.d(TAG, "Local server: $apiUrl")
        return try {
            downloadUrlToMusic(
                context = context,
                sourceUrl = apiUrl,
                fileName = fileName,
                title = title ?: fileName.removeSuffix(".mp3"),
                artist = "YouTube",
                mimeType = "audio/mpeg",
                onProgress = onProgress
            )
        } catch (e: Exception) {
            Log.e(TAG, "Local server download failed", e)
            null
        }
    }

    private fun downloadUrlToMusic(
        context: Context,
        sourceUrl: String,
        fileName: String,
        title: String,
        artist: String,
        mimeType: String,
        onProgress: (Int) -> Unit
    ): DownloadResult? {
        var outputFile: File? = null
        var outputUri: Uri? = null
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.TITLE, title)
                    put(MediaStore.Audio.Media.ARTIST, artist)
                    put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/MyMusic")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                outputUri = context.contentResolver.insert(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    values
                ) ?: return null
            } else {
                val musicDir = File(Environment.getExternalStorageDirectory(), "Music/MyMusic")
                if (!musicDir.exists()) musicDir.mkdirs()
                outputFile = File(musicDir, fileName)
            }

            val request = Request.Builder()
                .url(sourceUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                )
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "HTTP ${response.code}")
                    cleanupFailed(context, outputUri, outputFile)
                    return null
                }
                val body = response.body ?: run {
                    cleanupFailed(context, outputUri, outputFile)
                    return null
                }
                val total = body.contentLength()
                var downloaded = 0L
                val write: (java.io.OutputStream) -> Unit = { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(8192)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            out.write(buffer, 0, read)
                            downloaded += read
                            if (total > 0) {
                                onProgress(((downloaded * 100) / total).toInt().coerceIn(0, 100))
                            } else {
                                onProgress(-1)
                            }
                        }
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && outputUri != null) {
                    context.contentResolver.openOutputStream(outputUri, "w")?.use(write)
                        ?: run {
                            cleanupFailed(context, outputUri, null)
                            return null
                        }
                    context.contentResolver.update(
                        outputUri,
                        ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
                        null,
                        null
                    )
                    val file = queryFileFromUri(context, outputUri)
                        ?: File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                            "MyMusic/$fileName"
                        )
                    return DownloadResult(
                        title = title,
                        artist = artist,
                        path = file.absolutePath,
                        uri = outputUri,
                        file = file.takeIf { it.exists() }
                    )
                }

                FileOutputStream(outputFile).use(write)
                val file = outputFile ?: run {
                    cleanupFailed(context, null, null)
                    return null
                }
                if (!file.exists() || file.length() <= 0) {
                    file.delete()
                    return null
                }
                val intent = android.content.Intent(android.content.Intent.ACTION_MEDIA_SCANNER_SCAN_FILE)
                intent.data = Uri.fromFile(file)
                context.sendBroadcast(intent)
                return DownloadResult(
                    title = title,
                    artist = artist,
                    path = file.absolutePath,
                    file = file
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "downloadUrlToMusic failed", e)
            cleanupFailed(context, outputUri, outputFile)
            return null
        }
    }

    private fun queryFileFromUri(context: Context, uri: Uri): File? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Audio.Media.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val idx = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                if (idx < 0) return null
                cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { File(it) }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanupFailed(context: Context, uri: Uri?, file: File?) {
        try {
            if (uri != null) context.contentResolver.delete(uri, null, null)
            file?.delete()
        } catch (_: Exception) {
        }
    }
}
