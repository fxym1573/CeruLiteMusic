package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cerulite.music.data.AppStyle
import com.cerulite.music.data.mv.MvChannel
import com.cerulite.music.data.mv.MvItem
import com.cerulite.music.data.mv.MvManager
import com.cerulite.music.data.mv.MvPage
import com.cerulite.music.data.mv.MvStore
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.AppToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAB_HOT = 0
private const val TAB_SEARCH = 1
private const val TAB_FAVORITES = 2
private const val TAB_HISTORY = 3

private fun formatCount(value: Double, unit: String): String {
    val text = "%.1f".format(value)
    return (if (text.endsWith(".0")) text.dropLast(2) else text) + unit
}

private fun formatPlayCount(count: Long?): String {
    val value = count ?: return ""
    return when {
        value >= 100_000_000L -> formatCount(value / 100_000_000.0, "亿")
        value >= 10_000L -> formatCount(value / 10_000.0, "万")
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

/** 在线 MV 发现页：顶部搜索框 + 热门 MV / 分线路搜索 / 收藏 / 观看历史。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MvScreen(
    onBack: () -> Unit,
    onPlayMv: (MvItem) -> Unit,
    initialQuery: String? = null,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val palette = AppTheme.palette
    val accent = if (AppTheme.style == AppStyle.VIBRANT) palette.accentDark else palette.accent

    var selectedTab by remember { mutableIntStateOf(if (initialQuery.isNullOrBlank()) TAB_HOT else TAB_SEARCH) }
    var query by remember { mutableStateOf(initialQuery.orEmpty()) }
    var submittedQuery by remember { mutableStateOf(initialQuery.orEmpty()) }
    var channels by remember { mutableStateOf<List<MvChannel>>(emptyList()) }
    var selectedChannel by remember { mutableStateOf<MvChannel?>(null) }

    var hotItems by remember { mutableStateOf<List<MvItem>>(emptyList()) }
    var hotPage by remember { mutableIntStateOf(1) }
    var hotHasMore by remember { mutableStateOf(true) }
    var hotLoading by remember { mutableStateOf(false) }

    var searchItems by remember { mutableStateOf<List<MvItem>>(emptyList()) }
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
                val result = withContext(Dispatchers.IO) { MvManager.hot(context, page) }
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
        val channel = selectedChannel
        if (searchLoading || channel == null || keyword.isBlank() || (page > 1 && !searchHasMore)) return
        searchLoading = true
        scope.launch {
            try {
                val result: MvPage = withContext(Dispatchers.IO) {
                    MvManager.search(context, channel, keyword, page)
                }
                searchItems = if (page == 1) result.items else searchItems + result.items.filter { item ->
                    searchItems.none { existing -> existing.key == item.key }
                }
                searchPage = page
                searchHasMore = result.hasMore && result.items.isNotEmpty()
            } catch (e: Exception) {
                AppLogger.error("MvScreen", "搜索 MV 失败 keyword=$keyword channel=${channel.key} page=$page", e)
                if (page == 1) AppToast.show(context, "MV 搜索失败", AppToast.SHORT)
            } finally {
                searchLoading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        channels = MvManager.channels(context)
        selectedChannel = MvStore.getSearchChannel(context, channels)
        loadHot(1)
    }

    // 仅在点击「搜索」按钮或键盘搜索键时提交；输入过程不触发请求。
    fun submitSearch() {
        val keyword = query.trim()
        if (keyword.isBlank()) {
            AppToast.show(context, "请输入搜索关键词", AppToast.SHORT)
            return
        }
        focusManager.clearFocus()
        submittedQuery = keyword
        selectedTab = TAB_SEARCH
        searchItems = emptyList()
        searchPage = 1
        searchHasMore = false
        loadSearch(1, keyword)
    }

    // 切换搜索线路时使用最新已提交关键词重新搜索。
    LaunchedEffect(selectedChannel) {
        if (submittedQuery.isNotBlank()) {
            searchItems = emptyList()
            searchPage = 1
            searchHasMore = false
            loadSearch(1, submittedQuery)
        }
    }

    LaunchedEffect(selectedTab) {
        gridState.scrollToItem(0)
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
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = colors.onSurface)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.surfaceVariant.copy(alpha = 0.65f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                        textStyle = TextStyle(fontSize = 15.sp, color = colors.onSurface),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text("搜索 MV", fontSize = 15.sp, color = colors.onSurfaceVariant)
                            }
                            inner()
                        },
                    )
                    if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(colors.onSurfaceVariant.copy(alpha = 0.35f))
                                .clickable {
                                    query = ""
                                    submittedQuery = ""
                                    searchItems = emptyList()
                                    selectedTab = TAB_HOT
                                    focusManager.clearFocus()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "清空",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
                // 右侧搜索按钮：与搜索框同背景色，仅用竖线分隔 + 主题蓝色「搜索」文字
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clickable { submitSearch() }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(18.dp)
                                .background(accent.copy(alpha = 0.25f)),
                        )
                        Text(
                            text = "搜索",
                            color = accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        when (selectedTab) {
            TAB_HOT -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "热门 MV",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { selectedTab = TAB_FAVORITES }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.FavoriteBorder, contentDescription = "收藏的 MV", tint = colors.onSurfaceVariant)
                    }
                    IconButton(onClick = { selectedTab = TAB_HISTORY }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.History, contentDescription = "观看历史", tint = colors.onSurfaceVariant)
                    }
                }
            }
            TAB_SEARCH -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    channels.forEach { channel ->
                        val selected = selectedChannel?.key == channel.key &&
                            selectedChannel?.pluginId == channel.pluginId
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    selectedChannel = channel
                                    MvStore.setSearchChannel(context, channel)
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = channel.lineName,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) accent else colors.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 10.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .height(2.dp)
                                    .width(if (selected) 28.dp else 0.dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(accent),
                            )
                        }
                    }
                }
            }
            TAB_FAVORITES, TAB_HISTORY -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (selectedTab == TAB_FAVORITES) "收藏的 MV" else "观看历史",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { selectedTab = TAB_HOT }) { Text("返回热门", fontSize = 13.sp) }
                    if (selectedTab == TAB_HISTORY && historyItems.isNotEmpty()) {
                        IconButton(onClick = {
                            MvStore.clearHistory(context)
                            favoriteTick++
                        }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "清空历史", tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        if (currentItems.isEmpty() && !currentLoading) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when (selectedTab) {
                        TAB_SEARCH -> when {
                            submittedQuery.isBlank() -> "输入关键词搜索 MV"
                            channels.isEmpty() -> "暂无可用 MV 线路（请启用支持 MV 的音源插件）"
                            else -> "没有找到相关 MV"
                        }
                        TAB_FAVORITES -> "还没有收藏的 MV"
                        TAB_HISTORY -> "还没有观看记录"
                        else -> if (channels.isEmpty()) "暂无可用 MV 线路（请启用支持 MV 的音源插件）" else "暂无热门 MV"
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
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(currentItems, key = { it.key }) { mv ->
                    val channelLabel = channels.firstOrNull {
                        it.key == mv.sourceKey && (mv.pluginId.isBlank() || it.pluginId == mv.pluginId)
                    }?.lineName ?: mv.sourceKey
                    MvCard(
                        item = mv,
                        channelLabel = channelLabel,
                        showHotBadge = selectedTab == TAB_HOT,
                        isFavorite = favoriteItems.any { it.key == mv.key },
                        onPlay = { onPlayMv(it) },
                        onFavoriteToggle = {
                            MvStore.toggleFavorite(context, it)
                            favoriteTick++
                        },
                    )
                }
                if (currentLoading || currentHasMore) {
                    item(span = { GridItemSpan(2) }) {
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

@Composable
private fun MvCard(
    item: MvItem,
    channelLabel: String,
    showHotBadge: Boolean,
    isFavorite: Boolean,
    onPlay: (MvItem) -> Unit,
    onFavoriteToggle: (MvItem) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.clickable { onPlay(item) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black.copy(alpha = 0.10f)),
        ) {
            if (!item.cover.isNullOrBlank()) {
                AsyncImage(
                    model = item.cover,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // 左上角：热门页红色 HOT，搜索/收藏/历史页蓝色线路标签
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (showHotBadge) Color(0xFFE03E3E) else Color(0xFF2B7DE9))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (showHotBadge) "HOT" else channelLabel,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            // 右上角收藏
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { onFavoriteToggle(item) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = "收藏",
                    tint = if (isFavorite) Color(0xFFFF6B81) else Color.White,
                    modifier = Modifier.size(17.dp),
                )
            }
            // 中央播放按钮
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
            val playCount = formatPlayCount(item.playCount)
            if (playCount.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(text = playCount, color = Color.White, fontSize = 10.sp)
                }
            }
            val duration = formatMvDuration(item.durationMs)
            if (duration.isNotBlank()) {
                Text(
                    text = duration,
                    color = Color.White,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.artist.orEmpty(),
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
