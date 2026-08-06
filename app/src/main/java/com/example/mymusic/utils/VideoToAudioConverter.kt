package com.example.mymusic.utils

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

object VideoToAudioConverter {

    private const val TAG = "VideoToAudioConverter"

    data class ConvertResult(
        val success: Boolean,
        val filePath: String? = null,
        val uri: Uri? = null,
        val title: String? = null,
        val message: String = ""
    )

    fun getDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        val name = cursor.getString(index)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        return "video_${System.currentTimeMillis()}"
    }

    fun convert(
        context: Context,
        videoUri: Uri,
        onProgress: (Int) -> Unit = {}
    ): ConvertResult {
        val displayName = getDisplayName(context, videoUri)
        val baseTitle = displayName
            .substringBeforeLast('.')
            .ifBlank { "Converted_${System.currentTimeMillis()}" }
        val safeTitle = sanitizeFileName(baseTitle)
        val outputFileName = "$safeTitle.m4a"

        val cacheFile = File(context.cacheDir, "convert_${System.currentTimeMillis()}.m4a")
        return try {
            extractAudioTrack(context, videoUri, cacheFile, onProgress)

            if (!cacheFile.exists() || cacheFile.length() == 0L) {
                return ConvertResult(false, message = "Không trích xuất được audio từ video")
            }

            val saved = saveToMusicLibrary(context, cacheFile, outputFileName, safeTitle)
            cacheFile.delete()

            if (saved != null) {
                ConvertResult(
                    success = true,
                    filePath = saved.first,
                    uri = saved.second,
                    title = safeTitle,
                    message = "Đã chuyển thành công: $outputFileName"
                )
            } else {
                ConvertResult(false, message = "Lưu file audio thất bại")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Convert failed", e)
            if (cacheFile.exists()) cacheFile.delete()
            ConvertResult(
                false,
                message = e.message?.takeIf { it.isNotBlank() }
                    ?: "Convert thất bại. Video có thể không có audio tương thích."
            )
        }
    }

    private fun extractAudioTrack(
        context: Context,
        videoUri: Uri,
        outputFile: File,
        onProgress: (Int) -> Unit
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(context, videoUri, null)

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }

            if (audioTrackIndex < 0 || audioFormat == null) {
                throw IllegalStateException("Video không có track audio")
            }

            extractor.selectTrack(audioTrackIndex)

            val durationUs = try {
                if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                    audioFormat.getLong(MediaFormat.KEY_DURATION)
                } else {
                    getDurationUs(context, videoUri)
                }
            } catch (_: Exception) {
                getDurationUs(context, videoUri)
            }

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxerTrackIndex = muxer.addTrack(audioFormat)
            muxer.start()

            val maxInputSize = try {
                if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
                } else {
                    1024 * 1024
                }
            } catch (_: Exception) {
                1024 * 1024
            }

            val buffer = ByteBuffer.allocate(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()
            var lastProgress = -1

            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0)
                bufferInfo.flags = extractor.sampleFlags

                muxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo)

                if (durationUs > 0) {
                    val progress = ((bufferInfo.presentationTimeUs * 100) / durationUs)
                        .toInt()
                        .coerceIn(0, 99)
                    if (progress != lastProgress) {
                        lastProgress = progress
                        onProgress(progress)
                    }
                }

                if (!extractor.advance()) break
            }

            onProgress(100)
            muxer.stop()
        } finally {
            try {
                muxer?.release()
            } catch (_: Exception) {
            }
            extractor.release()
        }
    }

    private fun getDurationUs(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            durationMs * 1000
        } catch (e: Exception) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun saveToMusicLibrary(
        context: Context,
        cacheFile: File,
        fileName: String,
        title: String
    ): Pair<String, Uri>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.ARTIST, "Converted")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/MyMusic")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: return null

            context.contentResolver.openOutputStream(uri)?.use { out ->
                FileInputStream(cacheFile).use { input -> input.copyTo(out) }
            } ?: run {
                context.contentResolver.delete(uri, null, null)
                return null
            }

            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)

            val path = queryPath(context, uri) ?: cacheFile.absolutePath
            path to uri
        } else {
            val musicDir = File(Environment.getExternalStorageDirectory(), "Music/MyMusic")
            if (!musicDir.exists()) musicDir.mkdirs()
            val outFile = File(musicDir, fileName)
            cacheFile.copyTo(outFile, overwrite = true)
            outFile.absolutePath to Uri.fromFile(outFile)
        }
    }

    private fun queryPath(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Audio.Media.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                    if (index >= 0) cursor.getString(index) else null
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun sanitizeFileName(fileName: String): String {
        return fileName
            .replace(Regex("[<>:\"/\\\\|?*]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(180)
            .ifBlank { "converted_${System.currentTimeMillis()}" }
    }
}
