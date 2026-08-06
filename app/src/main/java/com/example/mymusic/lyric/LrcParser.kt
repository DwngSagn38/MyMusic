package com.example.mymusic.lyric

/**
 * Parses standard LRC and enhanced (word-timed) LRC into [LyricLine] list.
 *
 * Standard:  [mm:ss.xx]lyric text
 * Enhanced:  [mm:ss.xx]<mm:ss.xx>word <mm:ss.xx>word
 */
object LrcParser {

    private val lineTimeRegex = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTimeRegex = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val metaRegex = Regex("""^\[(ti|ar|al|by|offset|re|ve):.*]$""", RegexOption.IGNORE_CASE)

    fun parse(content: String): LyricContent {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return LyricContent.Empty

        val hasTimestamp = lineTimeRegex.containsMatchIn(trimmed)
        if (!hasTimestamp) {
            return LyricContent.Plain(trimmed)
        }

        val rawLines = mutableListOf<LyricLine>()
        trimmed.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || metaRegex.matches(line)) return@forEach

            val times = lineTimeRegex.findAll(line).mapNotNull { match ->
                parseTimeMs(match.groupValues[1], match.groupValues[2], match.groupValues[3])
            }.toList()

            if (times.isEmpty()) return@forEach

            val textPart = lineTimeRegex.replace(line, "").trim()
            if (textPart.isEmpty()) return@forEach

            val (plainText, words) = parseWords(textPart)
            if (plainText.isBlank()) return@forEach

            times.forEach { startMs ->
                rawLines += LyricLine(
                    startMs = startMs,
                    text = plainText,
                    words = words
                )
            }
        }

        if (rawLines.isEmpty()) {
            return LyricContent.Plain(stripTimestamps(trimmed))
        }

        val sorted = rawLines.sortedBy { it.startMs }
        val withEnds = sorted.mapIndexed { index, line ->
            val endMs = sorted.getOrNull(index + 1)?.startMs ?: Long.MAX_VALUE
            val wordsWithEnds = line.words.mapIndexed { wIndex, word ->
                word.copy(
                    endMs = line.words.getOrNull(wIndex + 1)?.startMs ?: endMs
                )
            }
            line.copy(endMs = endMs, words = wordsWithEnds)
        }

        return LyricContent.Synced(withEnds)
    }

    fun findLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        if (positionMs < lines.first().startMs) return -1

        var low = 0
        var high = lines.lastIndex
        var result = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].startMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    private fun parseWords(textPart: String): Pair<String, List<LyricWord>> {
        if (!wordTimeRegex.containsMatchIn(textPart)) {
            return textPart to emptyList()
        }

        val words = mutableListOf<LyricWord>()
        val matches = wordTimeRegex.findAll(textPart).toList()
        if (matches.isEmpty()) return textPart to emptyList()

        matches.forEachIndexed { index, match ->
            val startMs = parseTimeMs(
                match.groupValues[1],
                match.groupValues[2],
                match.groupValues[3]
            ) ?: return@forEachIndexed

            val wordStart = match.range.last + 1
            val wordEnd = matches.getOrNull(index + 1)?.range?.first ?: textPart.length
            val wordText = textPart.substring(wordStart, wordEnd).trim()
            if (wordText.isNotEmpty()) {
                words += LyricWord(startMs = startMs, text = wordText)
            }
        }

        val plain = words.joinToString(" ") { it.text }.ifBlank {
            wordTimeRegex.replace(textPart, "").trim()
        }
        return plain to words
    }

    private fun parseTimeMs(min: String, sec: String, frac: String): Long? {
        val minutes = min.toLongOrNull() ?: return null
        val seconds = sec.toLongOrNull() ?: return null
        val millis = when {
            frac.isBlank() -> 0L
            frac.length == 1 -> frac.toLong() * 100
            frac.length == 2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        return minutes * 60_000 + seconds * 1_000 + millis
    }

    private fun stripTimestamps(content: String): String {
        return content.lineSequence()
            .map { lineTimeRegex.replace(it, "").trim() }
            .filter { it.isNotEmpty() && !metaRegex.matches(it) }
            .joinToString("\n")
            .ifBlank { content }
    }
}
