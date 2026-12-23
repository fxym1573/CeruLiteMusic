package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import kotlinx.coroutines.isActive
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
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PluginRankBoard
import com.cerulite.music.data.Song
import com.cerulite.music.util.AppLogger
import com.cerulite.music.ui.components.PlatformChip
import com.cerulite.music.util.PlatformNames

private data class RankPlatform(val id: String?, val label: String)

// 统一排行榜展示规则：任何插件返回的榜单数据都归一化成
// 「封面 + 单行标题 + 最多 3 行《序号. 歌名 - 歌手》」，与参考样式一致。
private val rankWhitespace = Regex("\\s+")
private val rankPlatformPrefixes = listOf(
    "酷我音乐", "酷我", "网易云音乐", "网易", "QQ音乐", "QQ",
    "酷狗音乐", "酷狗", "咪咕音乐", "咪咕", "哔哩哔哩", "B站"
)

private fun normalizeRankTitle(raw: String): String {
    var text = raw.replace(rankWhitespace, " ").trim()
    for (prefix in rankPlatformPrefixes) {
        if (text.startsWith(prefix) && text.length > prefix.length) {
            val rest = text.removePrefix(prefix).trimStart(' ', '-', '—', '·', ':')
            if (rest.isNotBlank()) text = rest
            break
        }
    }
    return text
}

private fun rankSongLine(index: Int, rawTitle: String, rawArtist: String): String {
    val title = rawTitle.replace(rankWhitespace, " ").trim().ifBlank { "未知歌曲" }
    val artist = rawArtist.replace(rankWhitespace, " ").trim()
    return if (artist.isEmpty()) "${index}. $title" else "${index}. $title - $artist"
}

private object RankingCache {
    val boards = mutableMapOf<String, List<PluginRankBoard>>()
    val songs = mutableMapOf<String, List<Song>>()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RankingScreen(
    onBack: () -> Unit,
    onBoardClick: (PluginRankBoard) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pluginVersion by JsPluginRepository.updated.observeAsState(0)

    val platforms = remember(pluginVersion) {
        val labels = linkedMapOf<String, String>()
        JsPluginRepository.all(context).filter { it.enabled }.forEach { plugin ->
            plugin.sources.forEachIndexed { index, source ->
                if (source == "mix") return@forEachIndexed
                val declared = plugin.sourceLabels.getOrNull(index)
                labels.putIfAbsent(source, if (declared.isNullOrBlank()) source else declared)
            }
        }
        labels.map { (id, label) -> RankPlatform(id, label) }
    }
    var selectedPlatform by remember { mutableStateOf<RankPlatform?>(null) }
    val effective = selectedPlatform ?: platforms.firstOrNull()

    val cacheKey = effective?.id ?: "all"
    var boards by remember { mutableStateOf(RankingCache.boards[cacheKey].orEmpty()) }
    val boardSongs = remember { mutableStateMapOf<String, List<Song>>() }

    LaunchedEffect(cacheKey) {
        boards = RankingCache.boards[cacheKey].orEmpty()
        RankingCache.songs.filter { (key, _) -> key.startsWith("$cacheKey|") }
            .forEach { (key, songs) -> boardSongs[key.removePrefix("$cacheKey|")] = songs }

        val loadedBoards = try {
            JsPluginRepository.rankBoards(context, effective?.id)
        } catch (e: Exception) {
            AppLogger.error(context, "RankingScreen", "加载榜单列表失败 platform=${effective?.id}", e)
            emptyList()
        }
        if (!isActive) return@LaunchedEffect
        RankingCache.boards[cacheKey] = loadedBoards
        boards = loadedBoards
        loadedBoards.forEach { board ->
            if (!isActive) return@LaunchedEffect
            val songKey = "$cacheKey|${board.id}"
            val cached = RankingCache.songs[songKey]
            if (cached != null) {
                boardSongs[board.id] = cached
                return@forEach
            }
            val songs = try {
                JsPluginRepository.rankList(context, board.pluginId, board.providerId, board.id).take(3)
            } catch (e: Exception) {
                AppLogger.error(context, "RankingScreen", "加载榜单歌曲失败 board=${board.id}", e)
                emptyList()
            }
            if (!isActive) return@LaunchedEffect
            RankingCache.songs[songKey] = songs
            boardSongs[board.id] = songs
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(colors.background)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = colors.onBackground)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                platforms.forEach { platform ->
                    PlatformChip(
                        label = PlatformNames.map(platform.label, platform.id),
                        selected = platform.id == effective?.id,
                        onClick = { selectedPlatform = platform },
                        minWidth = 76.dp,
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 8.dp,
                bottom = 8.dp + com.cerulite.music.ui.MiniPlayerHeight,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (boards.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                        Text("暂无排行榜", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                }
            } else {
                items(boards, key = { "${it.pluginId}:${it.providerId}:${it.id}" }) { board ->
                    RankBoardCard(
                        board = board,
                        songs = boardSongs[board.id].orEmpty(),
                        onBoardClick = onBoardClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun RankBoardCard(
    board: PluginRankBoard,
    songs: List<Song>,
    onBoardClick: (PluginRankBoard) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onBoardClick(board) }
                .padding(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (!board.artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = board.artworkUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(normalizeRankTitle(board.name).take(2), fontSize = 20.sp, color = colors.onPrimaryContainer)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                // 标题独占一行并强制单行省略：不再与长描述同处一个 Row，避免竖排。
                Text(
                    text = normalizeRankTitle(board.name),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                songs.take(3).forEachIndexed { index, song ->
                    Text(
                        text = rankSongLine(index + 1, song.title, song.artist),
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 3.dp),
                    )
                }
            }
        }
    }
}
