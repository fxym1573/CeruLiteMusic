package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.cerulite.music.R
import com.cerulite.music.data.DiscoverPrefs
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.Playlist
import com.cerulite.music.data.PluginPlaylist
import com.cerulite.music.data.PluginRankBoard
import com.cerulite.music.data.Song
import com.cerulite.music.ui.components.PlatformChip
import com.cerulite.music.ui.MiniPlayerHeight
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.PlatformNames

private data class Feature(val icon: ImageVector, val labelRes: Int, val color: Color)

private fun shortPlatformName(label: String): String = PlatformNames.map(label)

@Composable
fun DiscoverScreen(
    onSearchClick: (String?) -> Unit,
    onDownloadClick: () -> Unit = {},
    onRankingClick: () -> Unit = {},
    onViewAllPlaylists: () -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onPluginPlaylistClick: (String, String, String, String, String?) -> Unit = { _, _, _, _, _ -> },
    onRankBoardClick: (PluginRankBoard) -> Unit = {},
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    onCommunityClick: () -> Unit = {},
    onHistoryClick: () -> Unit = {},
    onMvClick: () -> Unit = {},
    onOpenSourceConfig: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val palette = AppTheme.palette
    val pluginVersion by JsPluginRepository.updated.observeAsState(0)
    // 发现页数据源：按已安装音源从上到下的顺序，只取第一个启用的音源。
    // 平台列表和榜单/歌单数据都来自同一个音源，关掉它后自动使用下一个启用的音源，
    // 不再把多个音源的平台或数据混在一起。
    val primaryPlugin = remember(pluginVersion) {
        JsPluginRepository.all(context).firstOrNull { it.enabled }
    }
    val platforms = remember(primaryPlugin) {
        primaryPlugin?.let { plugin ->
            plugin.sources.mapIndexed { index, source ->
                val declared = plugin.sourceLabels.getOrNull(index)
                source to if (declared.isNullOrBlank()) source else declared
            }.distinctBy { it.first }
                // bilibili 置底，其余平台保持订阅清单顺序（sortedBy 稳定排序）。
                .sortedBy { (source, label) ->
                    if (source.contains("bili", ignoreCase = true) || label.contains("bili", ignoreCase = true)) 1 else 0
                }
        }.orEmpty()
    }
    var selectedPlatformId by remember { mutableStateOf(DiscoverPrefs.selectedPlatform(context)) }
    var platformExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(platforms) {
        if (platforms.isNotEmpty() && platforms.none { it.first == selectedPlatformId }) {
            selectedPlatformId = platforms.first().first
            DiscoverPrefs.setSelectedPlatform(context, selectedPlatformId)
        }
    }
    val selectedPlatform = remember(platforms, selectedPlatformId) {
        platforms.firstOrNull { it.first == selectedPlatformId } ?: platforms.firstOrNull()
    }
    val dataPluginId = primaryPlugin?.id
    var rankBoards by remember { mutableStateOf<List<PluginRankBoard>>(emptyList()) }
    var hotPlaylists by remember { mutableStateOf<List<PluginPlaylist>>(emptyList()) }

    LaunchedEffect(selectedPlatform?.first, pluginVersion, dataPluginId) {
        rankBoards = try {
            JsPluginRepository.rankBoards(context, selectedPlatform?.first, dataPluginId)
        } catch (e: Exception) {
            AppLogger.error(context, "DiscoverScreen", "加载榜单失败 platform=${selectedPlatform?.first}", e)
            emptyList()
        }
        hotPlaylists = try {
            JsPluginRepository.hotPlaylists(context, selectedPlatform?.first, dataPluginId)
        } catch (e: Exception) {
            AppLogger.error(context, "DiscoverScreen", "加载热门歌单失败 platform=${selectedPlatform?.first}", e)
            emptyList()
        }
    }

    var showNoSourceDialog by remember { mutableStateOf(false) }
    fun requireSource(action: () -> Unit) {
        if (primaryPlugin != null) action() else showNoSourceDialog = true
    }

    val topSection: @Composable () -> Unit = {
        DiscoverTopSection(
            platforms = platforms,
            selectedPlatform = selectedPlatform,
            platformExpanded = platformExpanded,
            onPlatformExpandedChange = { platformExpanded = it },
            onPlatformSelected = { selectedPlatformId = it },
            onSearchClick = onSearchClick,
            onHistoryClick = onHistoryClick,
            onMvClick = onMvClick,
            onDownloadClick = onDownloadClick,
            onRankingClick = { requireSource(onRankingClick) },
            onViewAllPlaylists = { requireSource(onViewAllPlaylists) },
            onCommunityClick = onCommunityClick,
        )
    }

    // 无已启用音源时，仅保留顶部功能区并展示本地音乐空状态；
    // 点击在线歌单/排行榜时提示导入音源配置。
    if (primaryPlugin == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            topSection()
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "未导入配置，仅启用本地音乐功能",
                        fontSize = 15.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp + MiniPlayerHeight),
        ) {
            item { topSection() }

        item {
            Spacer(Modifier.height(22.dp))
            SectionHeader(title = stringResource(R.string.home_hot_rank), action = stringResource(R.string.home_daily_update), onActionClick = onRankingClick)
        }
        item {
            if (rankBoards.isEmpty()) {
                Text(
                    text = "暂无排行榜",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                )
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(
                        rankBoards,
                        key = { _, board -> "${board.pluginId}:${board.providerId}:${board.id}" },
                    ) { index, board ->
                        RankCard(
                            title = board.name,
                            desc = board.description,
                            // mf_N 是聚合插件内部 providerId，展示时用真实平台名。
                            badge = platforms.firstOrNull { it.first == board.providerId }?.second
                                ?.let(::shortPlatformName) ?: board.providerId,
                            artworkUrl = board.artworkUrl,
                            color = palette.rankCardColors[index % palette.rankCardColors.size],
                            onClick = { onRankBoardClick(board) },
                        )
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(22.dp))
            SectionHeader(
                title = stringResource(R.string.home_hot_playlist),
                action = stringResource(R.string.home_playlist_square),
                onActionClick = onViewAllPlaylists,
            )
        }
        item {
            if (hotPlaylists.isEmpty()) {
                Text(
                    text = "暂无热门歌单",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                )
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(hotPlaylists, key = { "${it.pluginId}:${it.providerId}:${it.id}" }) { playlist ->
                        HotPlaylistCard(
                            playlist = playlist,
                            onClick = {
                                onPluginPlaylistClick(
                                    playlist.pluginId,
                                    playlist.originId.ifBlank { playlist.providerId },
                                    playlist.id,
                                    playlist.title,
                                    playlist.coverUrl,
                                )
                            },
                        )
                    }
                }
            }
        }
        }
    }

    if (showNoSourceDialog) {
        NoSourceConfigDialog(
            onDismiss = { showNoSourceDialog = false },
            onImport = {
                showNoSourceDialog = false
                onOpenSourceConfig()
            },
        )
    }
}

@Composable
private fun DiscoverTopSection(
    platforms: List<Pair<String, String>>,
    selectedPlatform: Pair<String, String>?,
    platformExpanded: Boolean,
    onPlatformExpandedChange: (Boolean) -> Unit,
    onPlatformSelected: (String) -> Unit,
    onSearchClick: (String?) -> Unit,
    onHistoryClick: () -> Unit,
    onMvClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onRankingClick: () -> Unit,
    onViewAllPlaylists: () -> Unit,
    onCommunityClick: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val palette = AppTheme.palette
    val featureColors = palette.featureColors
    val features = listOf(
        Feature(Icons.Filled.Download, R.string.home_download, featureColors[0]),
        Feature(Icons.Filled.EmojiEvents, R.string.home_rank, featureColors[1]),
        Feature(Icons.Filled.LibraryMusic, R.string.home_playlist_square, featureColors[2]),
        Feature(Icons.Filled.Groups, R.string.home_lab, featureColors[3]),
    )
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.home_title),
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onMvClick) {
                Icon(Icons.Filled.Movie, contentDescription = "在线 MV", tint = colors.onSurfaceVariant)
            }
            IconButton(onClick = onHistoryClick) {
                Icon(Icons.Filled.History, contentDescription = null, tint = colors.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(12.dp))
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.searchBarColor,
            shadowElevation = if (palette.glassBorder == null) 6.dp else 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .then(
                    if (palette.searchBarBorder != null) {
                        Modifier.border(1.dp, palette.searchBarBorder, RoundedCornerShape(24.dp))
                    } else Modifier,
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    PlatformChip(
                        label = selectedPlatform?.second?.let(::shortPlatformName) ?: "平台",
                        selected = false,
                        onClick = { onPlatformExpandedChange(true) },
                        textColor = if (AppTheme.style == com.cerulite.music.data.AppStyle.VIBRANT) palette.accentDark else palette.accent,
                    )
                    DropdownMenu(
                        expanded = platformExpanded,
                        onDismissRequest = { onPlatformExpandedChange(false) },
                    ) {
                        platforms.forEach { (id, label) ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        shortPlatformName(label),
                                        color = if (id == selectedPlatform?.first) {
                                            if (AppTheme.style == com.cerulite.music.data.AppStyle.VIBRANT) palette.accentDark else palette.accent
                                        } else colors.onSurface,
                                    )
                                },
                                onClick = {
                                    onPlatformSelected(id)
                                    DiscoverPrefs.setSelectedPlatform(context, id)
                                    onPlatformExpandedChange(false)
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clickable { onSearchClick(selectedPlatform?.first) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.home_search_hint),
                        color = colors.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            features.forEach { feature ->
                FeatureEntry(feature = feature, onClick = {
                    when (feature.labelRes) {
                        R.string.home_download -> onDownloadClick()
                        R.string.home_rank -> onRankingClick()
                        R.string.home_playlist_square -> onViewAllPlaylists()
                        R.string.home_lab -> onCommunityClick()
                    }
                })
            }
        }
    }
}

@Composable
private fun NoSourceConfigDialog(
    onDismiss: () -> Unit,
    onImport: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = AppTheme.palette.accent
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.surface,
            modifier = Modifier.fillMaxWidth(0.86f),
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp)) {
                Text(
                    text = "未找到音源配置",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "请先在我的->导入音源配置中导入音源配置文件",
                    fontSize = 15.sp,
                    color = colors.onSurfaceVariant,
                    lineHeight = 22.sp,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    CapsuleTextButton(onClick = onImport) {
                        Text("前去导入", color = accent, fontSize = 15.sp)
                    }
                    Spacer(Modifier.width(4.dp))
                    CapsuleTextButton(onClick = onDismiss) {
                        Text("取消", color = accent, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureEntry(feature: Feature, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable { onClick() }.padding(vertical = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(feature.color.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(feature.icon, contentDescription = null, tint = feature.color, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(feature.labelRes),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionHeader(title: String, action: String, onActionClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = action,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clickable { onActionClick() },
        )
    }
}

@Composable
private fun RankCard(
    title: String,
    desc: String,
    badge: String,
    artworkUrl: String?,
    color: Color,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .width(170.dp)
            .height(190.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Black),
    ) {
        Box(modifier = Modifier.fillMaxSize().background(color)) {
            if (!artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = artworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f)),
                        ),
                    ),
            )
            if (badge.isNotBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(bottomEnd = 8.dp),
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    Text(
                        text = badge,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp),
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (desc.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = desc,
                        color = Color(0xFFC7C7C7),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun HotPlaylistCard(
    playlist: PluginPlaylist,
    onClick: () -> Unit,
) {
    val palette = AppTheme.palette
    val stableId = "${playlist.pluginId}:${playlist.providerId}:${playlist.id}"
    val color = palette.rankCardColors[(stableId.hashCode() and Int.MAX_VALUE) % palette.rankCardColors.size]
    Card(
        modifier = Modifier
            .width(190.dp)
            .height(320.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Black),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (playlist.coverUrl.isNullOrBlank()) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Brush.linearGradient(listOf(color, palette.accent))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.LibraryMusic,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(56.dp),
                    )
                }
            } else {
                AsyncImage(
                    model = playlist.coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.42f to Color.Black.copy(alpha = 0.35f),
                            0.62f to Color.Black.copy(alpha = 0.88f),
                            1f to Color(0xFF1B1B1B),
                        ),
                    ),
            )

            if (playlist.originLabel.isNotBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(bottomEnd = 10.dp),
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    Text(
                        text = shortPlatformName(playlist.originLabel),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            if (playlist.trackCount.isNotBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(bottomStart = 10.dp),
                    modifier = Modifier.align(Alignment.TopEnd),
                ) {
                    Text(
                        text = "${playlist.trackCount}首",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                Text(
                    text = playlist.title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 20.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val desc = playlist.description.ifBlank { playlist.author }
                if (desc.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = desc,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
