package com.cerulite.music

import com.cerulite.music.data.LyricLine
import com.cerulite.music.data.LyricsParser
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsParserTest {
    @Test
    fun parsesAndSortsMultipleTimestamps() {
        val lrc = "[00:01.50]第一行\n[01:02.30]第二行\n[00:03]第三行"
        assertEquals(
            listOf(
                LyricLine(1_500, "第一行"),
                LyricLine(3_000, "第三行"),
                LyricLine(62_300, "第二行"),
            ),
            LyricsParser.parse(lrc),
        )
    }

    @Test
    fun skipsMetadataAndBlankLines() {
        val lrc = "[ar:歌手]\n[ti:标题]\n[00:00.00]开始\n[00:02]   \nnot a lyric"
        assertEquals(listOf(LyricLine(0, "开始")), LyricsParser.parse(lrc))
    }

    @Test
    fun indexAtHandlesBoundaries() {
        val lines = listOf(LyricLine(0, "A"), LyricLine(1_000, "B"), LyricLine(2_000, "C"))
        assertEquals(-1, LyricsParser.indexAt(lines, -1))
        assertEquals(0, LyricsParser.indexAt(lines, 0))
        assertEquals(0, LyricsParser.indexAt(lines, 999))
        assertEquals(1, LyricsParser.indexAt(lines, 1_000))
        assertEquals(2, LyricsParser.indexAt(lines, 5_000))
        assertEquals(-1, LyricsParser.indexAt(emptyList(), 1_000))
    }
}
