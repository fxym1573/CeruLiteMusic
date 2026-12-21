package com.cerulite.music.data

data class LyricWord(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
)

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val translation: String = "",
)

object LyricsParser {
    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\]""", RegexOption.IGNORE_CASE)
    private val krcLineTag = Regex("""^\[(\d+),(\d+)\](.*)$""")
    private val krcWordTag = Regex("""(.*?)\((\d+),(\d+)\)""")

    fun parse(lrc: String?): List<LyricLine> {
        if (lrc.isNullOrBlank()) return emptyList()
        val offsetMs = offsetTag.find(lrc)?.groupValues?.get(1)?.toLongOrNull()?.let { it * 10L } ?: 0L
        val lines = mutableListOf<LyricLine>()
        lrc.lineSequence().forEach { line ->
            val tags = timeTag.findAll(line).toList()
            if (tags.isEmpty()) return@forEach
            val text = line.substring(tags.last().range.endInclusive + 1).trim().trim('\uFEFF')
            if (text.isEmpty()) return@forEach
            tags.forEach { tag ->
                val minutes = tag.groupValues[1].toLong()
                val seconds = tag.groupValues[2].toLong()
                val fraction = tag.groupValues[3]
                val millis = when {
                    fraction.isEmpty() -> 0L
                    fraction.length == 1 -> fraction.toLong() * 100
                    fraction.length == 2 -> fraction.toLong() * 10
                    else -> fraction.take(3).toLong()
                }
                val timeMs = minutes * 60_000 + seconds * 1_000 + millis - offsetMs
                lines += LyricLine(timeMs.coerceAtLeast(0L), text)
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    fun parseKrc(krc: String?): List<LyricLine> {
        if (krc.isNullOrBlank()) return emptyList()
        val offsetMs = offsetTag.find(krc)?.groupValues?.get(1)?.toLongOrNull()?.let { it * 10L } ?: 0L
        val lines = mutableListOf<LyricLine>()
        krc.lineSequence().forEach { line ->
            val match = krcLineTag.find(line) ?: return@forEach
            val startMs = match.groupValues[1].toLong()
            val text = match.groupValues[3].trim()
            if (text.isEmpty()) return@forEach
            val words = mutableListOf<LyricWord>()
            var cursor = 0
            krcWordTag.findAll(text).forEach { wordMatch ->
                val wordText = wordMatch.groupValues[1]
                val wordStart = wordMatch.groupValues[2].toLong()
                val wordDuration = wordMatch.groupValues[3].toLong()
                if (wordMatch.range.first > cursor) {
                    words += LyricWord(text.substring(cursor, wordMatch.range.first), wordStart, wordStart + wordDuration)
                }
                if (wordText.isNotEmpty()) {
                    words += LyricWord(wordText, wordStart, wordStart + wordDuration)
                }
                cursor = wordMatch.range.endInclusive + 1
            }
            if (cursor < text.length) {
                words += LyricWord(text.substring(cursor), startMs, startMs)
            }
            val cleanText = words.joinToString("") { it.text }.trim()
            if (cleanText.isEmpty()) return@forEach
            val adjusted = words.map { it.copy(startTimeMs = (it.startTimeMs - offsetMs).coerceAtLeast(0L), endTimeMs = (it.endTimeMs - offsetMs).coerceAtLeast(0L)) }
            lines += LyricLine((startMs - offsetMs).coerceAtLeast(0L), cleanText, adjusted)
        }
        return lines.sortedBy { it.timeMs }
    }

    fun indexAt(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.lastIndex
        var answer = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                answer = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return answer
    }
}
