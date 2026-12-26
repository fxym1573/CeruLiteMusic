package com.cerulite.music.ui.screens

import com.cerulite.music.util.AppToast

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import coil.compose.AsyncImage
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.Playlist
import com.cerulite.music.data.PlaylistDetail
import com.cerulite.music.data.PlaylistImporter
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSort
import com.cerulite.music.data.SongSource
import com.cerulite.music.ui.components.SortMenu
import com.cerulite.music.ui.components.PlayAllButton
import com.cerulite.music.ui.theme.AppIcons
import com.cerulite.music.ui.theme.Brand

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    pluginId: String = "",
    providerId: String = "",
    playlistId: String = "",
    fallbackTitle: String = "",
    fallbackCover: String? = null,
    isRank: Boolean = false,
    localPlaylistId: Long? = null,
    onDeletePlaylist: (() -> Unit)? = null,
    onBack: () -> Unit,
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    onBatchOperate: (List<Song>) -> Unit = {},
    /** 外部歌单内容变更后递增，用于重新读取本地歌单歌曲列表。 */
    refreshKey: Int = 0,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val store = remember { PlaylistStore(context) }
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<PlaylistDetail?>(null) }
    var localCover by remember { mutableStateOf<Any?>(null) }
    var loading by remember { mutableStateOf(true) }
    var sort by remember { mutableStateOf(SongSort.DEFAULT_SORT) }
    var localPlaylists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var showPlaylistMenu by remember { mutableStateOf(false) }
    var showAddAllDialog by remember { mutableStateOf(false) }
    var showNoCoverDialog by remember { mutableStateOf(false) }
    var showDuplicateDialog by remember { mutableStateOf(false) }
    var hiddenDuplicateIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    suspend fun loadDetail(): PlaylistDetail? {
        if (localPlaylistId != null) {
            val playlist = store.playlists().firstOrNull { it.id == localPlaylistId } ?: return null
            val tracks = withContext(Dispatchers.IO) {
                val localSongs = MusicRepository.all()
                store.songs(localPlaylistId).mapNotNull { songId ->
                    SongRegistry.find(songId)
                        ?: localSongs.firstOrNull { it.id == songId }
                        ?: store.importedSong(songId)?.let { raw ->
                            runCatching { PlaylistImporter.restore(raw) }.getOrNull()
                        }
                }
            }
            localCover = tracks.firstOrNull()?.let { song ->
                withContext(Dispatchers.IO) { songCoverModel(context, song) }
            }
            return PlaylistDetail(
                name = playlist.name,
                coverUrl = null,
                tracks = tracks,
                total = tracks.size,
                pluginId = "",
                providerId = "",
                playlistId = localPlaylistId.toString(),
            )
        }
        if (!isRank) {
            val loaded = JsPluginRepository.playlistDetail(context, pluginId, providerId, playlistId)
            localCover = null
            return loaded
        }
        val songs = JsPluginRepository.rankList(context, pluginId, providerId, playlistId)
        return PlaylistDetail(
            name = fallbackTitle.ifBlank { "排行榜" },
            coverUrl = fallbackCover,
            tracks = songs,
            total = songs.size,
            pluginId = pluginId,
            providerId = providerId,
            playlistId = playlistId,
        )
    }

    LaunchedEffect(pluginId, providerId, playlistId, isRank, localPlaylistId, fallbackTitle, fallbackCover, refreshKey) {
        loading = true
        hiddenDuplicateIds = emptySet()
        showSearch = false
        searchQuery = ""
        localPlaylists = store.playlists()
        detail = loadDetail()
        loading = false
    }

    val title = detail?.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
    val cover: Any? = if (localPlaylistId != null) localCover else (detail?.coverUrl ?: fallbackCover)
    val allTracks = remember(detail?.tracks, sort) { sort.apply(detail?.tracks.orEmpty()) }
    val tracks = remember(allTracks, hiddenDuplicateIds) {
        allTracks.filterNot { it.id in hiddenDuplicateIds }
    }
    val displayTracks = remember(tracks, searchQuery) {
        val keyword = searchQuery.trim()
        if (keyword.isBlank()) {
            tracks
        } else {
            tracks.filter { song ->
                song.title.contains(keyword, ignoreCase = true) ||
                    song.artist.contains(keyword, ignoreCase = true) ||
                    song.album.contains(keyword, ignoreCase = true)
            }
        }
    }
    val noCoverSongs = remember(tracks) { tracks.filter { it.coverUrl.isNullOrBlank() } }
    val duplicateSongs = remember(tracks) { findDuplicateOnlineSongs(tracks) }
    val indexWidth = when {
        tracks.size >= 1000 -> 40.dp
        tracks.size >= 100 -> 32.dp
        else -> 24.dp
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().background(colors.background),
            contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
        ) {
            item {
            Box(modifier = Modifier.fillMaxWidth().height(300.dp)) {
                if (cover != null) {
                    AsyncImage(
                        model = cover,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize().background(colors.surfaceVariant))
                }
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.45f),
                            0.55f to Color.Transparent,
                            0.72f to colors.background.copy(alpha = 0.85f),
                            1f to colors.background,
                        ),
                    ),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.35f)) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (onDeletePlaylist != null) {
                        Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.35f)) {
                            IconButton(onClick = onDeletePlaylist) {
                                Icon(AppIcons.Delete, contentDescription = "删除歌单", tint = Brand)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                    }
                    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.35f)) {
                        IconButton(onClick = { showPlaylistMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Color.White)
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    val subtitle = listOf(detail?.total?.let { "共 $it 首" }, detail?.author)
                        .filter { !it.isNullOrBlank() }
                        .joinToString(" · ")
                    if (subtitle.isNotBlank()) {
                        Text(text = subtitle, color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(16.dp))
                    PlayAllButton(
                        count = if (searchQuery.isBlank()) {
                            detail?.total?.takeIf { it > 0 } ?: tracks.size.takeIf { it > 0 }
                        } else {
                            displayTracks.size.takeIf { it > 0 }
                        },
                        enabled = displayTracks.isNotEmpty(),
                        onPlayAll = {
                            com.cerulite.music.util.AppLogger.debug(
                                context,
                                "PlaylistDetailScreen",
                                "点击播放全部 tracks=${displayTracks.size} first=${displayTracks.firstOrNull()?.title} detailTracks=${detail?.tracks?.size}",
                            )
                            onPlayAll(displayTracks, 0)
                        },
                    )
                }
            }
        }

        item {
            if (showSearch) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .padding(horizontal = 20.dp)
                        .border(1.dp, colors.outline, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, color = colors.onSurface),
                            modifier = Modifier.weight(1f),
                            decorationBox = { innerTextField ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (searchQuery.isBlank()) {
                                        Text(
                                            text = "搜索当前歌单",
                                            style = TextStyle(
                                                fontSize = 13.sp,
                                                lineHeight = 16.sp,
                                                color = colors.onSurfaceVariant,
                                            ),
                                            maxLines = 1,
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                        )
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clickable {
                                    searchQuery = ""
                                    showSearch = false
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "关闭搜索",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "歌曲列表（${detail?.total ?: tracks.size}）",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground,
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { showSearch = true }) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = "搜索当前歌单",
                            tint = colors.onSurfaceVariant,
                        )
                    }
                    SortMenu(sort = sort, onSortChange = { sort = it })
                }
            }
        }

        if (loading && detail == null) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }

        itemsIndexed(displayTracks) { index, song ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlayOne(song) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${index + 1}",
                    color = colors.onSurfaceVariant,
                    fontSize = 13.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.width(indexWidth),
                )
                DetailSongCover(song = song)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        color = colors.onBackground,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = song.artist,
                        color = colors.onSurfaceVariant,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { onSongMoreClick(song) }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = colors.onSurfaceVariant)
                }
            }
        }
    }
    }

    if (showPlaylistMenu) {
        ModalBottomSheet(
            onDismissRequest = { showPlaylistMenu = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceVariant.copy(alpha = 0.55f))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(50.dp).clip(RoundedCornerShape(10.dp)).background(colors.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (cover != null) {
                            AsyncImage(
                                model = cover,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = title,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "共 ${detail?.total ?: tracks.size} 首 · 歌单设置",
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PlaylistMenuActionCard(
                        icon = Icons.Filled.Add,
                        label = "全部加入歌单",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPlaylistMenu = false
                            showAddAllDialog = true
                        },
                    )
                    PlaylistMenuActionCard(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        label = "批量操作",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPlaylistMenu = false
                            onBatchOperate(tracks)
                        },
                    )
                }

                Spacer(Modifier.height(12.dp))
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant.copy(alpha = 0.45f)),
                ) {
                    PlaylistMenuListRow(
                        icon = Icons.Filled.MusicNote,
                        label = "歌曲无封面修复",
                        trailing = "${noCoverSongs.size} 首",
                        onClick = {
                            showPlaylistMenu = false
                            showNoCoverDialog = true
                        },
                    )
                    HorizontalDivider(color = colors.outlineVariant)
                    PlaylistMenuListRow(
                        icon = AppIcons.Sort,
                        label = "歌曲检测去重",
                        trailing = "${duplicateSongs.size} 首",
                        iconTint = Brand,
                        onClick = {
                            showPlaylistMenu = false
                            showDuplicateDialog = true
                        },
                    )
                }
            }
        }
    }

    if (showAddAllDialog) {
        AlertDialog(
            onDismissRequest = { showAddAllDialog = false },
            title = { Text("全部加入歌单") },
            text = {
                if (localPlaylists.isEmpty()) {
                    Text("暂无本地歌单")
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(localPlaylists) { target ->
                            CapsuleTextButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            tracks.forEach { song ->
                                                if (song.sourceType == SongSource.PLUGIN) {
                                                    PlaylistImporter.fromSong(song)?.let { imported ->
                                                        store.saveImportedSong(song.id, imported.raw)
                                                    }
                                                    SongRegistry.register(song)
                                                }
                                                store.add(target.id, song.id)
                                            }
                                        }
                                        localPlaylists = store.playlists()
                                        AppToast.show(context, "已加入《${target.name}》 ${tracks.size} 首", AppToast.SHORT)
                                    }
                                    showAddAllDialog = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = target.name,
                                    modifier = Modifier.fillMaxWidth(),
                                    color = colors.onSurface,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                CapsuleTextButton(onClick = { showAddAllDialog = false }) { Text("取消") }
            },
        )
    }

    if (showNoCoverDialog) {
        AlertDialog(
            onDismissRequest = { showNoCoverDialog = false },
            title = { Text("歌曲无封面修复") },
            text = {
                Column {
                    Text(
                        text = if (noCoverSongs.isEmpty()) "没有检测到无封面歌曲" else "检测到 ${noCoverSongs.size} 首无封面歌曲",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                    )
                    if (noCoverSongs.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                            items(noCoverSongs) { song ->
                                Text(
                                    text = song.title,
                                    fontSize = 13.sp,
                                    color = colors.onSurface,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                CapsuleTextButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            detail = loadDetail()
                        }
                        AppToast.show(context, "已重新加载歌单", AppToast.SHORT)
                    }
                    showNoCoverDialog = false
                }) { Text("重新加载", color = Color(0xFF03DE6D)) }
            },
            dismissButton = {
                CapsuleTextButton(onClick = { showNoCoverDialog = false }) { Text("取消") }
            },
        )
    }

    if (showDuplicateDialog) {
        AlertDialog(
            onDismissRequest = { showDuplicateDialog = false },
            title = { Text("歌曲检测去重") },
            text = {
                Column {
                    Text(
                        text = if (duplicateSongs.isEmpty()) "没有检测到重复歌曲" else "检测到 ${duplicateSongs.size} 首重复歌曲，将保留每组的第一首",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                    )
                    if (duplicateSongs.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                            items(duplicateSongs) { song ->
                                Text(
                                    text = song.title,
                                    fontSize = 13.sp,
                                    color = colors.onSurface,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                CapsuleTextButton(onClick = {
                    if (duplicateSongs.isNotEmpty()) {
                        hiddenDuplicateIds = hiddenDuplicateIds + duplicateSongs.map { it.id }.toSet()
                        AppToast.show(context, "已隐藏 ${duplicateSongs.size} 首重复歌曲", AppToast.SHORT)
                    }
                    showDuplicateDialog = false
                }) { Text(if (duplicateSongs.isEmpty()) "知道了" else "移除重复项", color = Color(0xFF03DE6D)) }
            },
            dismissButton = {
                CapsuleTextButton(onClick = { showDuplicateDialog = false }) { Text("取消") }
            },
        )
    }
}

private suspend fun songCoverModel(context: android.content.Context, song: Song): Any? =
    if (song.sourceType == SongSource.LOCAL) {
        withContext(Dispatchers.IO) {
            MusicRepository.coverBytes(context, song) ?: song.coverUrl
        }
    } else {
        song.coverUrl
    }

@Composable
private fun DetailSongCover(song: Song) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var model by remember { mutableStateOf<Any?>(song.coverUrl) }
    LaunchedEffect(song.id, song.coverUrl, song.filePath, song.sourceType) {
        model = songCoverModel(context, song)
    }
    if (model != null) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)),
        )
    } else {
        Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(colors.surfaceVariant))
    }
}

private fun findDuplicateOnlineSongs(songs: List<Song>): List<Song> {
    val seen = mutableSetOf<String>()
    val duplicates = mutableListOf<Song>()
    songs.forEach { song ->
        val key = song.resourceRef.ifBlank {
            "${song.title.trim().lowercase(Locale.ROOT)}|${song.artist.trim().lowercase(Locale.ROOT)}"
        }.lowercase(Locale.ROOT)
        if (!seen.add(key)) duplicates += song
    }
    return duplicates
}
