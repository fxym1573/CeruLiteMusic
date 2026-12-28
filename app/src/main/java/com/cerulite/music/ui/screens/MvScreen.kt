package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cerulite.music.data.MvRepository
import com.cerulite.music.data.MvStore
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.AppToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAB_HOT = 0
private const val TAB_SEARCH = 1
private const val TAB_FAVORITES = 2
private const val TAB_HISTORY = 3

private val mvTabs = listOf("热门", "搜索", "收藏", "历史")

private fun formatPlayCount(count: Long?): String {
    val value = count ?: return ""
    return when {
        value >= 100_000_000L -> "%.1f亿".format(value / 100_000_000.0)
        value >= 10_000L -> "%.1f万".format(value / 10_000.0)
        else -> value.toString()
    }
}

private fun formatMvDuration(ms: Long?): String {
    val totalSeconds = (ms ?: 0L) / 1000L
    if (totalSeconds <= 0L) return ""
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d".format(minutes, seconds)
}

/** 在线 MV 发现页：热门 / 搜索（分平台）/ 收藏 / 观看历史。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MvScreen(
    onBack: () -> Unit,
    onPlayMv: (MvRepository.MvItem) -> Unit,
    initialQuery: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val palette = AppTheme.palette
    val accent = if (AppTheme.style == com.cerulite.music.data.AppStyle.VIBRANT) palette.accentDark else palette.accent

    var selectedTab by remember { mutableIntStateOf(if (initialQuery.isNullOrBlank()) TAB_HOT else TAB_SEARCH) }
    var query by remember { mutableStateOf(initialQuery.orEmpty()) }
    var submittedQuery by remember { mutableStateOf(initialQuery.orEmpty()) }
    var selectedSources by remember { mutableStateOf(MvStore.getSearchSources(context)) }

    var hotItems by remember { mutableStateOf<List<MvRepository.MvItem>>(emptyList()) }
    var hotPage by remember { mutableIntStateOf(1) }
    var hotHasMore by remember { mutableStateOf(true) }
    var hotLoading by remember { mutableStateOf(false) }

    var searchItems by remember { mutableStateOf<List<MvRepository.MvItem>>(emptyList()) }
    var searchPage by remember { mutableIntStateOf(1) }
    var searchHasMore by remember { mutableStateOf(false) }
    var searchLoading by remember { mutableStateOf(false) }

    var favoriteTick by remember { mutableIntStateOf(0) }
    var favoriteItems by remember(favoriteTick) { mutableStateOf(MvStore.favorites(context)) }
    var historyItems by remember(favoriteTick) { mutableStateOf(MvStore.history(context)) }

    val gridState = rememberLazyGridState()
    val currentItems = when (selectedTab) {
        TAB_HOT -> hotItems
        TAB_SEARCH -> searchItems
        TAB_FAVORITES -> favoriteItems
        else -> historyItems
    }
    val currentLoading = when (selectedTab) {
        TAB_HOT -> hotLoading
        TAB_SEARCH -> searchLoading
        else -> false
    }
    val currentHasMore = when (selectedTab) {
        TAB_HOT -> hotHasMore
        TAB_SEARCH -> searchHasMore
        else -> false
    }

    fun loadHot(page: Int) {
        if (hotLoading || (page > 1 && !hotHasMore)) return
        hotLoading = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { MvRepository.fetchHot(page) }
                hotItems = if (page == 1) result.items else hotItems + result.items.filter { item ->
                    hotItems.none { existing -> existing.key == item.key }
                }
                hotPage = page
                hotHasMore = result.hasMore && result.items.isNotEmpty()
            } catch (e: Exception) {
                AppLogger.error("MvScreen", "加载热门 MV 失败 page=$page", e)
                if (page == 1) AppToast.show(context, "热门 MV 加载失败", AppToast.SHORT)
            } finally {
                hotLoading = false
            }
        }
    }

    fun loadSearch(page: Int, keyword: String) {
        if (searchLoading || keyword.isBlank() || (page > 1 && !searchHasMore)) return
        searchLoading = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    MvRepository.search(selectedSources, keyword, page)
                }
                searchItems = if (page == 1) result.items else searchItems + result.items.filter { item ->
                    searchItems.none { existing -> existing.key == item.key }
                }
                searchPage = page
                searchHasMore = result.hasMore && result.items.isNotEmpty()
            } catch (e: Exception) {
                AppLogger.error("MvScreen", "搜索 MV 失败 keyword=$keyword page=$page", e)
                if (page == 1) AppToast.show(context, "MV 搜索失败", AppToast.SHORT)
            } finally {
                searchLoading = false
            }
        }
    }

    LaunchedEffect(Unit) { loadHot(1) }

    LaunchedEffect(submittedQuery, selectedSources) {
        searchItems = emptyList()
        searchPage = 1
        searchHasMore = false
        if (submittedQuery.isNotBlank()) loadSearch(1, submittedQuery)
    }

    // 上拉到底部自动加载下一页
    val lastVisibleIndex = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
    LaunchedEffect(lastVisibleIndex, currentItems.size, selectedTab) {
        if (currentItems.isEmpty() || currentLoading || !currentHasMore) return@LaunchedEffect
        if (lastVisibleIndex >= currentItems.size - 4) {
            when (selectedTab) {
                TAB_HOT -> loadHot(hotPage + 1)
                TAB_SEARCH -> loadSearch(searchPage + 1, submittedQuery)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = colors.onSurface)
            }
            Text(
                text = "在线 MV",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (selectedTab == TAB_HISTORY && historyItems.isNotEmpty()) {
                IconButton(onClick = {
                    MvStore.clearHistory(context)
                    favoriteTick++
                }) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "清空历史", tint = colors.onSurfaceVariant)
                }
            }
        }

        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = Color.Transparent,
            contentColor = accent,
            divider = {},
        ) {
            mvTabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = {
                        Text(
                            text = title,
                            fontSize = 14.sp,
                            fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                )
            }
        }

        if (selectedTab == TAB_SEARCH) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.surfaceVariant.copy(alpha = 0.6f))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                androidx.compose.foundation.text.BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = colors.onSurface),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (query.isEmpty()) {
                            Text("搜索 MV / 歌手", fontSize = 14.sp, color = colors.onSurfaceVariant)
                        }
                        inner()
                    },
                )
                if (query.isNotEmpty()) {
                    TextButton(onClick = { query = "" }) { Text("清空", fontSize = 12.sp) }
                }
                TextButton(onClick = { submittedQuery = query.trim() }) { Text("搜索", fontSize = 13.sp) }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MvRepository.MvSource.entries.forEach { source ->
                    val selected = source in selectedSources
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val next = if (selected) selectedSources - source else selectedSources + source
                            if (next.isEmpty()) {
                                AppToast.show(context, "至少保留一个搜索来源", AppToast.SHORT)
                            } else {
                                selectedSources = next
                                MvStore.setSearchSources(context, next)
                            }
                        },
                        label = { Text(source.label, fontSize = 12.sp) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        if (selectedTab == TAB_HOT || selectedTab == TAB_SEARCH || selectedTab == TAB_FAVORITES || selectedTab == TAB_HISTORY) {
            if (currentItems.isEmpty() && !currentLoading) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when (selectedTab) {
                            TAB_SEARCH -> if (submittedQuery.isBlank()) "输入关键词搜索 MV" else "没有找到相关 MV"
                            TAB_FAVORITES -> "还没有收藏的 MV"
                            TAB_HISTORY -> "还没有观看记录"
                            else -> "暂无热门 MV"
                        },
                        color = colors.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = gridState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(currentItems, key = { it.key }) { mv ->
                        MvCard(
                            item = mv,
                            isFavorite = favoriteItems.any { it.key == mv.key },
                            onPlay = { onPlayMv(it) },
                            onFavoriteToggle = {
                                MvStore.toggleFavorite(context, it)
                                favoriteTick++
                            },
                        )
                    }
                    if (currentLoading || currentHasMore) {
                        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(2) }) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (currentLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp,
                                        color = accent,
                                    )
                                } else {
                                    Text("上拉加载更多", fontSize = 12.sp, color = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MvCard(
    item: MvRepository.MvItem,
    isFavorite: Boolean,
    onPlay: (MvRepository.MvItem) -> Unit,
    onFavoriteToggle: (MvRepository.MvItem) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceVariant.copy(alpha = 0.35f))
            .clickable { onPlay(item) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                .background(Color.Black.copy(alpha = 0.12f)),
        ) {
            if (!item.cover.isNullOrBlank()) {
                AsyncImage(
                    model = item.cover,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = 0.42f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            val duration = formatMvDuration(item.durationMs)
            if (duration.isNotBlank()) {
                Text(
                    text = duration,
                    color = Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            IconButton(
                onClick = { onFavoriteToggle(item) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(32.dp)
                    .padding(4.dp),
            ) {
                Icon(
                    if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = "收藏",
                    tint = if (isFavorite) Color(0xFFFF6B81) else Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)) {
            Text(
                text = item.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            val meta = listOfNotNull(item.artist, formatPlayCount(item.playCount).ifBlank { null }, item.source.label)
                .joinToString(" · ")
            Text(
                text = meta,
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
