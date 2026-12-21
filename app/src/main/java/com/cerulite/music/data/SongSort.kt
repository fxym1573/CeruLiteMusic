package com.cerulite.music.data

/**
 * 歌曲排序模式。供歌单详情、本地歌曲列表等界面复用。
 */
enum class SongSortMode(val label: String) {
    DEFAULT("按平台默认顺序"),
    DATE_DESC("按添加时间降序（最新在前）"),
    DATE_ASC("按添加时间升序（最早在前）"),
    TITLE_ASC("按歌名首字母升序（A-Z）"),
    TITLE_DESC("按歌名首字母降序（Z-A）"),
    ARTIST_ASC("按歌手首字母升序（A-Z）"),
    ARTIST_DESC("按歌手首字母降序（Z-A）"),
}

data class SongSort(val mode: SongSortMode = SongSortMode.DEFAULT) {

    fun apply(songs: List<Song>): List<Song> {
        if (songs.size < 2 || mode == SongSortMode.DEFAULT) return songs
        val ascending = mode.name.endsWith("_ASC")
        return songs.sortedWith { a, b ->
            val result = when (mode) {
                SongSortMode.DATE_ASC, SongSortMode.DATE_DESC ->
                    a.dateAdded.compareTo(b.dateAdded)
                SongSortMode.TITLE_ASC, SongSortMode.TITLE_DESC ->
                    a.title.trim().lowercase().compareTo(b.title.trim().lowercase())
                SongSortMode.ARTIST_ASC, SongSortMode.ARTIST_DESC ->
                    a.artist.trim().lowercase().compareTo(b.artist.trim().lowercase())
                SongSortMode.DEFAULT -> 0
            }
            val directed = if (ascending) result else -result
            if (directed == 0) a.id.compareTo(b.id) else directed
        }
    }

    companion object {
        val DEFAULT_SORT = SongSort()
        val LOCAL_MODES = listOf(
            SongSortMode.DATE_DESC,
            SongSortMode.DATE_ASC,
            SongSortMode.TITLE_ASC,
            SongSortMode.TITLE_DESC,
            SongSortMode.ARTIST_ASC,
            SongSortMode.ARTIST_DESC,
        )
        val ALL_MODES = listOf(
            SongSortMode.DEFAULT,
            SongSortMode.TITLE_ASC,
            SongSortMode.TITLE_DESC,
            SongSortMode.ARTIST_ASC,
            SongSortMode.ARTIST_DESC,
        )
    }
}
