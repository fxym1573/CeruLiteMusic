package com.cerulite.music.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import com.cerulite.music.ui.theme.AppIcons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.JsPlugin
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.PluginLyrics
import com.cerulite.music.data.PluginPlaylist
import com.cerulite.music.data.Song
import com.cerulite.music.ui.components.CoverImage
import com.cerulite.music.ui.components.PlatformChip
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.SurfaceMuted
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.PlatformNames
import com.cerulite.music.util.TimeUtils

private data class SearchPlatform(
    val id: String,
    val label: String,
    val providerIds: List<String>,
)

private data class BrowseItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val sourceLabel: String = "",
    val onClick: () -> Unit,
)

private val resultTabs = listOf("单曲", "专辑", "歌手", "歌单", "歌词")

private fun shortSourceLabel(label: String): String = PlatformNames.map(label)

private fun splitArtistSource(value: String): Pair<String, String> {
    val marker = " · "
    val index = value.lastIndexOf(marker)
    return if (index > 0 && index + marker.length < value.length) {
        value.substring(0, index) to value.substring(index + marker.length)
    } else {
        value to ""
    }
}

private const val AGGREGATE_PLATFORM_ID = "all"

private fun buildSearchPlatforms(plugins: List<JsPlugin>): List<SearchPlatform> {
    val providers = linkedMapOf<String, String>()
    plugins.forEach { plugin ->
        plugin.sources.forEachIndexed { index, source ->
            if (source == "mix" || source == AGGREGATE_PLATFORM_ID) return@forEachIndexed
            val declared = plugin.sourceLabels.getOrNull(index)
            val label = if (declared.isNullOrBlank()) source else declared
            providers.putIfAbsent(source, label)
        }
    }
    val all = SearchPlatform(AGGREGATE_PLATFORM_ID, "聚合", providers.keys.toList())
    // bilibili 置底，其余平台保持订阅清单顺序（sortedBy 稳定排序）。
    val ordered = providers.toList().sortedBy { (source, label) ->
        if (source.contains("bili", ignoreCase = true) || label.contains("bili", ignoreCase = true)) 1 else 0
    }
    return listOf(all) + ordered.map { (source, label) -> SearchPlatform(source, label, listOf(source)) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    initialPlatformId: String? = null,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val prefs = remember { context.getSharedPreferences("search_history", Context.MODE_PRIVATE) }
    val pluginVersion by JsPluginRepository.updated.observeAsState(0)
    val plugins = remember(pluginVersion) { JsPluginRepository.all(context).filter { it.enabled } }
    // 平台列表只取从上到下第一个启用的音源，不再把所有音源的平台聚合在一起。
    // 关掉第一个后自动使用下一个启用音源的平台。
    val primaryPlugin = remember(plugins) { plugins.firstOrNull() }
    val platforms = remember(primaryPlugin) { buildSearchPlatforms(listOfNotNull(primaryPlugin)) }
    val providerLabels = remember(platforms) { platforms.associate { it.id to it.label } }

    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    // UI 端到端耗时定位：记录用户点搜索的时刻，覆盖 点击→Effect调度→search→回填 全链路。
    var submitAt by remember { mutableStateOf(0L) }
    var selectedPlatformId by remember { mutableStateOf(initialPlatformId) }
    var platformExpanded by remember { mutableStateOf(false) }
    val selectedPlatform = remember(platforms, selectedPlatformId) {
        platforms.firstOrNull { it.id == selectedPlatformId } ?: platforms.firstOrNull()
    }

    var selectedResultPlatformId by remember { mutableStateOf<String?>(null) }
    val selectedResultPlatform = remember(platforms, selectedResultPlatformId) {
        platforms.firstOrNull { it.id == selectedResultPlatformId } ?: platforms.firstOrNull()
    }

    var selectedResultTab by remember { mutableIntStateOf(0) }
    var lyricSong by remember { mutableStateOf<Song?>(null) }
    var pluginResults by remember { mutableStateOf<List<Song>>(emptyList()) }
    var hotKeywords by remember { mutableStateOf<List<String>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var extraLoading by remember { mutableStateOf(false) }
    var songExtraLoading by remember { mutableStateOf(false) }
    var aggregateCursors by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var aggregateHasMore by remember { mutableStateOf(false) }
    var aggregatePage by remember { mutableIntStateOf(1) }
    val searchMaxPages by PlayerSettings.searchMaxPages.observeAsState(PlayerSettings.getSearchMaxPages(context))
    var playlistResults by remember { mutableStateOf<List<PluginPlaylist>>(emptyList()) }
    var playlistHasMore by remember { mutableStateOf(false) }
    var playlistPage by remember { mutableIntStateOf(1) }
    var lyricsResult by remember { mutableStateOf<PluginLyrics?>(null) }
    var history by remember {
        mutableStateOf(prefs.getStringSet("items", emptySet()).orEmpty().toList())
    }

    val visibleResults = pluginResults
    val albumItems = remember(visibleResults) {
        visibleResults.groupBy { it.album.ifBlank { "未知专辑" } }.map { (album, songs) ->
            val first = songs.first()
            BrowseItem(
                key = "album:$album",
                title = album,
                subtitle = "${splitArtistSource(first.artist).first} · ${songs.size}首",
                coverUrl = first.coverUrl,
            ) { onPlayAll(songs, 0) }
        }
    }
    val artistItems = remember(visibleResults) {
        visibleResults.groupBy { splitArtistSource(it.artist).first }.map { (artist, songs) ->
            val first = songs.first()
            BrowseItem(
                key = "artist:$artist",
                title = artist,
                subtitle = "${songs.size}首歌曲",
                coverUrl = first.coverUrl,
            ) { onPlayAll(songs, 0) }
        }
    }
    val playlistItems = remember(playlistResults, providerLabels) {
        playlistResults.map { playlist ->
            BrowseItem(
                key = "playlist:${playlist.pluginId}:${playlist.providerId}:${playlist.id}",
                title = playlist.title,
                subtitle = listOf(playlist.author, playlist.trackCount)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                coverUrl = playlist.coverUrl,
                sourceLabel = shortSourceLabel(providerLabels[playlist.providerId].orEmpty()),
            ) {}
        }
    }

    fun submit(text: String) {
        val keyword = text.trim()
        if (keyword.isEmpty()) return
        submitAt = System.currentTimeMillis()
        AppLogger.debug(context, "UITiming", "用户提交搜索 keyword=$keyword t=$submitAt")
        query = keyword
        submitted = keyword
        history = (listOf(keyword) + history.filterNot { it.equals(keyword, true) }).take(10)
        prefs.edit().putStringSet("items", history.toSet()).apply()
    }

    fun clearSearch() {
        query = ""
        submitted = ""
        pluginResults = emptyList()
        searching = false
        extraLoading = false
        songExtraLoading = false
        aggregateCursors = emptyMap()
        aggregateHasMore = false
        aggregatePage = 1
        playlistResults = emptyList()
        lyricsResult = null
    }

    LaunchedEffect(selectedPlatform?.id.orEmpty(), pluginVersion) {
        hotKeywords = try {
            JsPluginRepository.searchHotKeywords(
                context,
                selectedPlatform?.providerIds?.firstOrNull(),
            )
        } catch (e: Exception) {
            AppLogger.error(context, "SearchScreen", "获取热搜词失败", e)
            emptyList()
        }
    }

    val effectiveResultPlatform = if (selectedPlatform?.id == AGGREGATE_PLATFORM_ID) {
        selectedResultPlatform
    } else {
        selectedPlatform
    }
    // 首屏只拉各线路第 1 页，上拉到底再逐页拉第 2、3…页，
    // 最多不超过「各线路最多加载页数」设置值；单平台与聚合统一走这套分页。
    suspend fun loadMoreSongs() {
        if (songExtraLoading || !aggregateHasMore || aggregatePage >= searchMaxPages) return
        val keyword = submitted.trim()
        if (keyword.isEmpty()) return
        songExtraLoading = true
        val nextPage = aggregatePage + 1
        val cursorsNow = aggregateCursors
        AppLogger.debug(
            context, "SearchScreen",
            "搜索加载更多 keyword=$keyword page=$nextPage/$searchMaxPages cursors=${cursorsNow.filterValues { !it.isNullOrBlank() }.size}",
        )
        val page = try {
            JsPluginRepository.searchPage(
                context,
                keyword,
                effectiveResultPlatform?.providerIds ?: emptyList(),
                cursorsNow,
            )
        } catch (e: Exception) {
            AppLogger.error(context, "SearchScreen", "搜索加载更多失败 keyword=$keyword page=$nextPage", e)
            JsPluginRepository.SearchPageResult(emptyList(), cursorsNow, false)
        }
        val existing = pluginResults.map { it.uri }.toSet()
        pluginResults = pluginResults + page.songs.filterNot { it.uri in existing }
        aggregateCursors = page.cursors
        aggregateHasMore = page.hasMore && nextPage < searchMaxPages
        aggregatePage = nextPage
        songExtraLoading = false
        AppLogger.debug(
            context, "SearchScreen",
            "搜索加载更多完成 page=$nextPage/$searchMaxPages songs=${pluginResults.size} hasMore=$aggregateHasMore",
        )
    }

    suspend fun loadMorePlaylists() {
        if (extraLoading || !playlistHasMore) return
        extraLoading = true
        val nextPage = playlistPage + 1
        val (items, more) = try {
            JsPluginRepository.searchPlaylists(
                context,
                submitted.trim(),
                effectiveResultPlatform?.providerIds?.firstOrNull(),
                page = nextPage,
            )
        } catch (e: Exception) {
            AppLogger.error(context, "SearchScreen", "加载更多歌单失败 keyword=${submitted.trim()} page=$nextPage", e)
            emptyList<PluginPlaylist>() to false
        }
        val existing = playlistResults.map { "${it.pluginId}:${it.providerId}:${it.id}" }.toSet()
        playlistResults = playlistResults + items.filterNot { "${it.pluginId}:${it.providerId}:${it.id}" in existing }
        playlistHasMore = more && items.isNotEmpty()
        playlistPage = nextPage
        extraLoading = false
    }

    LaunchedEffect(submitted, effectiveResultPlatform?.id.orEmpty(), pluginVersion) {
        val keyword = submitted.trim()
        if (keyword.isEmpty()) {
            pluginResults = emptyList()
            searching = false
            return@LaunchedEffect
        }
        val effectAt = System.currentTimeMillis()
        AppLogger.debug(
            context, "UITiming",
            "Effect调度 keyword=$keyword clickToEffect=${if (submitAt > 0) effectAt - submitAt else -1}ms",
        )
        searching = true
        songExtraLoading = false
        aggregateCursors = emptyMap()
        aggregateHasMore = false
        aggregatePage = 1
        val firstPage = try {
            JsPluginRepository.searchPage(
                context,
                keyword,
                effectiveResultPlatform?.providerIds ?: emptyList(),
            )
        } catch (e: Exception) {
            AppLogger.error(context, "SearchScreen", "搜索首屏失败 keyword=$keyword", e)
            JsPluginRepository.SearchPageResult(emptyList(), emptyMap(), false)
        }
        pluginResults = firstPage.songs
        aggregateCursors = firstPage.cursors
        aggregateHasMore = firstPage.hasMore && searchMaxPages > 1
        AppLogger.debug(
            context, "SearchScreen",
            "搜索首屏完成 keyword=$keyword platforms=${effectiveResultPlatform?.providerIds?.size ?: 0} " +
                "page=1/$searchMaxPages songs=${pluginResults.size} hasMore=$aggregateHasMore",
        )
        searching = false
        AppLogger.debug(
            context, "UITiming",
            "结果回填 keyword=$keyword effectToDone=${System.currentTimeMillis() - effectAt}ms " +
                "clickToDone=${System.currentTimeMillis() - submitAt}ms songs=${pluginResults.size}",
        )
    }

    LaunchedEffect(
        submitted,
        effectiveResultPlatform?.id.orEmpty(),
        pluginVersion,
        selectedResultTab,
        if (selectedResultTab == 4) pluginResults.firstOrNull()?.id else null,
    ) {
        if (submitted.isBlank()) {
            playlistResults = emptyList()
            lyricsResult = null
            extraLoading = false
            return@LaunchedEffect
        }
        when (selectedResultTab) {
            3 -> {
                extraLoading = true
                val (items, more) = try {
                    JsPluginRepository.searchPlaylists(
                        context,
                        submitted.trim(),
                        effectiveResultPlatform?.providerIds?.firstOrNull(),
                        page = 1,
                    )
                } catch (e: Exception) {
                    AppLogger.error(context, "SearchScreen", "搜索歌单失败 keyword=${submitted.trim()}", e)
                    emptyList<PluginPlaylist>() to false
                }
                playlistResults = items
                playlistHasMore = more
                playlistPage = 1
                extraLoading = false
            }
            4 -> {
                extraLoading = true
                val song = pluginResults.firstOrNull()
                lyricsResult = if (song == null) {
                    null
                } else {
                    try {
                        JsPluginRepository.lyrics(context, song)
                    } catch (e: Exception) {
                        AppLogger.error(context, "SearchScreen", "加载歌词失败 song=${song.title}", e)
                        null
                    }
                }
                extraLoading = false
            }
            else -> {
                playlistResults = emptyList()
                lyricsResult = null
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = colors.surfaceVariant,
                modifier = Modifier.weight(1f).height(46.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                            PlatformChip(
                                label = selectedPlatform?.let { PlatformNames.map(it.label, it.id) } ?: "平台",
                                selected = false,
                                onClick = { platformExpanded = true },
                                textColor = Brand,
                            )
                        DropdownMenu(expanded = platformExpanded, onDismissRequest = { platformExpanded = false }) {
                            platforms.forEach { platform ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            PlatformNames.map(platform.label, platform.id),
                                            color = if (platform.id == selectedPlatform?.id) Brand else colors.onSurface,
                                        )
                                    },
                                    onClick = {
                                        selectedPlatformId = platform.id
                                        platformExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f).wrapContentHeight(Alignment.CenterVertically),
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            color = colors.onSurface,
                        ),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { submit(query) }),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = "搜索",
                                        style = androidx.compose.ui.text.TextStyle(
                                            fontSize = 14.sp,
                                            lineHeight = 18.sp,
                                            color = colors.onSurfaceVariant,
                                        ),
                                        maxLines = 1,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { clearSearch() }) {
                            Icon(Icons.Filled.Close, contentDescription = "清空", tint = colors.onSurfaceVariant)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(20.dp)
                            .background(colors.outlineVariant),
                    )
                    Text(
                        text = "搜索",
                        color = Brand,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable { submit(query) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        if (submitted.isBlank()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 8.dp + com.cerulite.music.ui.MiniPlayerHeight,
                ),
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.search_history),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onBackground,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            AppIcons.Delete,
                            contentDescription = "清空搜索历史",
                            tint = Brand,
                            modifier = Modifier
                                .size(20.dp)
                                .clickable {
                                    history = emptyList()
                                    prefs.edit().remove("items").apply()
                                },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    if (history.isEmpty()) {
                        Text(
                            text = stringResource(R.string.search_no_history),
                            fontSize = 13.sp,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            history.forEach { item ->
                                SearchChip(text = item) { submit(item) }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.hot_search),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground,
                    )
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        hotKeywords.forEachIndexed { index, keyword ->
                            SearchChip(text = keyword, highlight = index < 3) { submit(keyword) }
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                resultTabs.forEachIndexed { index, title ->
                    val selected = selectedResultTab == index
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable { selectedResultTab = index },
                    ) {
                        Text(
                            text = title,
                            fontSize = 15.sp,
                            color = if (selected) Color(0xFF3D7EFF) else Color.Black,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .width(24.dp)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (selected) Color(0xFF3D7EFF) else Color.Transparent),
                        )
                    }
                }
            }
            if (selectedPlatform?.id == AGGREGATE_PLATFORM_ID) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    platforms.filter { it.id != AGGREGATE_PLATFORM_ID }.forEach { platform ->
                        SourceFilterChip(
                            label = PlatformNames.map(platform.label, platform.id),
                            selected = selectedResultPlatform?.id == platform.id,
                            onClick = { selectedResultPlatformId = platform.id },
                        )
                    }
                }
            }
            if (selectedResultTab == 0) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { onPlayAll(visibleResults, 0) },
                        enabled = visibleResults.isNotEmpty(),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Brand),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("播放全部", fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "已加载 ${visibleResults.size} 首",
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (searching || extraLoading || songExtraLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            when (selectedResultTab) {
                0 -> if (visibleResults.isEmpty() && !searching) {
                    EmptyResults()
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
                    ) {
                        itemsIndexed(visibleResults, key = { _, song -> song.id }) { index, song ->
                            SearchResultRow(
                                index = index + 1,
                                song = song,
                                sourceLabel = shortSourceLabel(providerLabels[song.providerId].orEmpty()),
                                onClick = { onPlayOne(song) },
                                onMoreClick = { onSongMoreClick(song) },
                            )
                        }
                        SongLoadMoreFooter(
                            hasMore = aggregateHasMore,
                            loading = songExtraLoading,
                            page = aggregatePage,
                            maxPages = searchMaxPages,
                            showEnd = pluginResults.isNotEmpty(),
                            onLoadMore = { loadMoreSongs() },
                        )
                    }
                }
                1 -> BrowseResults(albumItems, searching, aggregateHasMore, songExtraLoading, aggregatePage, searchMaxPages, pluginResults.isNotEmpty()) { loadMoreSongs() }
                2 -> BrowseResults(artistItems, searching, aggregateHasMore, songExtraLoading, aggregatePage, searchMaxPages, pluginResults.isNotEmpty()) { loadMoreSongs() }
                3 -> if (playlistResults.isEmpty() && !extraLoading) {
                    EmptyResults()
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
                    ) {
                        itemsIndexed(playlistResults, key = { _, p -> "${p.pluginId}:${p.providerId}:${p.id}" }) { index, playlist ->
                            if (index >= playlistResults.size - 3 && playlistHasMore) {
                                LaunchedEffect(Unit) { loadMorePlaylists() }
                            }
                            PlaylistResultRow(
                                playlist = playlist,
                                sourceLabel = shortSourceLabel(providerLabels[playlist.providerId].orEmpty()),
                                onClick = {},
                            )
                        }
                        if (extraLoading) {
                            item {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), color = Color(0xFF3D7EFF))
                                }
                            }
                        }
                    }
                }
                4 -> if (visibleResults.isEmpty() && !searching) {
                    EmptyResults()
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
                    ) {
                        itemsIndexed(visibleResults, key = { _, song -> song.id }) { index, song ->
                            LyricResultRow(
                                index = index + 1,
                                song = song,
                                sourceLabel = shortSourceLabel(providerLabels[song.providerId].orEmpty()),
                                onClick = { lyricSong = song },
                            )
                        }
                        SongLoadMoreFooter(
                            hasMore = aggregateHasMore,
                            loading = songExtraLoading,
                            page = aggregatePage,
                            maxPages = searchMaxPages,
                            showEnd = pluginResults.isNotEmpty(),
                            onLoadMore = { loadMoreSongs() },
                        )
                    }
                }
            }
        }
    }

    val previewSong = lyricSong
    if (previewSong != null) {
        var previewLyrics by remember(previewSong.id) { mutableStateOf<PluginLyrics?>(null) }
        var previewLoading by remember(previewSong.id) { mutableStateOf(true) }
        var previewTab by remember(previewSong.id) { mutableIntStateOf(0) }
        LaunchedEffect(previewSong.id) {
            previewLoading = true
            previewLyrics = try {
                JsPluginRepository.lyrics(context, previewSong)
            } catch (e: Exception) {
                AppLogger.error(context, "SearchScreen", "预览歌词失败 song=${previewSong.title}", e)
                null
            }
            previewLoading = false
        }
        LyricPreviewDialog(
            song = previewSong,
            lyrics = previewLyrics,
            loading = previewLoading,
            selectedTab = previewTab,
            onTabChange = { previewTab = it },
            onDismiss = { lyricSong = null },
        )
    }
}

@Composable
private fun EmptyResults() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.search_no_results),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun BrowseResults(
    items: List<BrowseItem>,
    loading: Boolean,
    hasMore: Boolean,
    loadingMore: Boolean,
    page: Int,
    maxPages: Int,
    showEnd: Boolean,
    onLoadMore: suspend () -> Unit,
) {
    if (items.isEmpty() && !loading) {
        EmptyResults()
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
    ) {
        itemsIndexed(items, key = { _, item -> item.key }) { _, item ->
            BrowseRow(item)
        }
        SongLoadMoreFooter(hasMore, loadingMore, page, maxPages, showEnd, onLoadMore)
    }
}

/** 上拉到底时触发下一页加载；到底后显示页数限制或全部加载完成的提示。 */
private fun LazyListScope.SongLoadMoreFooter(
    hasMore: Boolean,
    loading: Boolean,
    page: Int,
    maxPages: Int,
    showEnd: Boolean,
    onLoadMore: suspend () -> Unit,
) {
    if (!hasMore && !showEnd) return
    item {
        if (hasMore) {
            LaunchedEffect(page) { onLoadMore() }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
            when {
                hasMore && loading -> {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), color = Color(0xFF3D7EFF))
                }
                hasMore -> {
                    Text(
                        text = "上拉加载更多（第 ${page + 1}/$maxPages 页）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                page >= maxPages -> {
                    Text(
                        text = "已到达页数限制（$maxPages 页）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    Text(
                        text = "已加载全部结果（页数上限 $maxPages 页）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun BrowseRow(item: BrowseItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { item.onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(uri = item.coverUrl, size = 52, radius = 7)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                text = item.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.sourceLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFFE3F0FF),
                    ) {
                        Text(
                            text = item.sourceLabel,
                            modifier = Modifier.padding(horizontal = 3.dp),
                            fontSize = 5.5.sp,
                            color = Color(0xFF3D7EFF),
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = item.subtitle,
                    modifier = Modifier.weight(1f),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PlaylistResultRow(
    playlist: PluginPlaylist,
    sourceLabel: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var favorite by remember(playlist.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(uri = playlist.coverUrl, size = 56, radius = 7)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                text = playlist.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (sourceLabel.isNotBlank()) {
                    Surface(shape = RoundedCornerShape(4.dp), color = Color(0xFFE3F0FF)) {
                        Text(
                            text = sourceLabel,
                            modifier = Modifier.padding(horizontal = 3.dp),
                            fontSize = 5.5.sp,
                            color = Color(0xFF3D7EFF),
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = "${playlist.trackCount} · ${playlist.description.ifBlank { playlist.author }}",
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = { favorite = !favorite }, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = "收藏",
                tint = if (favorite) Color(0xFFE53935) else colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Surface(shape = RoundedCornerShape(4.dp), color = SurfaceMuted) {
            Text(
                text = "歌单",
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun LyricResultRow(
    index: Int,
    song: Song,
    sourceLabel: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val (displayArtist, _) = splitArtistSource(song.artist)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = index.toString(),
            modifier = Modifier.width(22.dp),
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (sourceLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFFE3F0FF),
                    ) {
                        Text(
                            text = sourceLabel,
                            modifier = Modifier.padding(horizontal = 3.dp),
                            fontSize = 5.5.sp,
                            color = Color(0xFF3D7EFF),
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = song.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = "$displayArtist · ${song.album.ifBlank { "未知专辑" }}",
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = SurfaceMuted,
        ) {
            Text(
                text = "歌词",
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun LyricPreviewDialog(
    song: Song,
    lyrics: PluginLyrics?,
    loading: Boolean,
    selectedTab: Int,
    onTabChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("歌词预览", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = colors.onSurfaceVariant)
                }
            }
        },
        text = {
            Column {
                Text(
                    text = "${song.title} · ${splitArtistSource(song.artist).first}",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    listOf("LRC 歌词", "逐字歌词").forEachIndexed { index, label ->
                        val active = selectedTab == index
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                color = if (active) Color(0xFF2E9E5B) else colors.onSurfaceVariant,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                modifier = Modifier.clickable { onTabChange(index) },
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .width(28.dp)
                                    .height(2.dp)
                                    .background(if (active) Color(0xFF2E9E5B) else Color.Transparent),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                val text = if (selectedTab == 0) lyrics?.lrcText.orEmpty() else lyrics?.wordText.orEmpty()
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 380.dp).padding(12.dp)) {
                        if (loading) {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color(0xFF2E9E5B))
                        } else if (text.isBlank()) {
                            Text("暂无歌词", fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.align(Alignment.Center))
                        } else {
                            androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.fillMaxSize()) {
                                item { Text(text, fontSize = 13.sp, color = colors.onSurface) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF2E9E5B),
                modifier = Modifier.clickable { },
            ) {
                Text(
                    "下载歌词",
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        },
        dismissButton = {
            CapsuleTextButton(onClick = onDismiss) { Text("关闭", color = colors.onSurfaceVariant) }
        },
    )
}

@Composable
private fun LyricResults(lyrics: PluginLyrics?, loading: Boolean) {
    if (lyrics == null) {
        if (!loading) EmptyResults()
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 12.dp,
            bottom = 12.dp + com.cerulite.music.ui.MiniPlayerHeight,
        ),
    ) {
        item {
            Text(
                text = lyrics.title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = splitArtistSource(lyrics.artist).first,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
        }
        itemsIndexed(lyrics.lines, key = { index, line -> "$index:${line.text}" }) { _, line ->
            Column(modifier = Modifier.padding(vertical = 5.dp)) {
                Text(
                    text = line.text,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (line.translation.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = line.translation,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    PlatformChip(
        label = label,
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(end = 8.dp),
    )
}

@Composable
private fun SearchResultRow(
    index: Int,
    song: Song,
    sourceLabel: String,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    lyricLabel: String? = null,
    onLyricClick: (() -> Unit)? = null,
) {
    val (displayArtist, _) = splitArtistSource(song.artist)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = index.toString(),
            modifier = Modifier.width(22.dp),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CoverImage(uri = song.coverUrl, size = 46, radius = 7)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                text = song.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (sourceLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFFE3F0FF),
                    ) {
                        Text(
                            text = sourceLabel,
                            modifier = Modifier.padding(horizontal = 3.dp),
                            fontSize = 5.5.sp,
                            color = Color(0xFF3D7EFF),
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = displayArtist,
                    modifier = Modifier.weight(1f),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (lyricLabel != null && onLyricClick != null) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = SurfaceMuted,
                modifier = Modifier.clickable(onClick = onLyricClick),
            ) {
                Text(
                    text = lyricLabel,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        } else {
            Text(
                text = TimeUtils.format(song.durationMs),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onMoreClick, modifier = Modifier.size(34.dp)) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SearchChip(text: String, highlight: Boolean = false, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (highlight) Brand.copy(alpha = 0.20f) else Brand.copy(alpha = 0.12f),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            fontSize = 12.sp,
            color = if (highlight) Brand else androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
