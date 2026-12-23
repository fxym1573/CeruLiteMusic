package com.cerulite.music.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.data.AudioQualityInfo
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongSort
import com.cerulite.music.data.SongSortMode
import com.cerulite.music.data.ScanFoldersRepository
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.components.rememberAudioQualities
import com.cerulite.music.ui.components.rememberSongs
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    onScanSettingsClick: () -> Unit = {},
    onSearchClick: () -> Unit = {},
    onSelectionClick: () -> Unit = {},
) {
    val songs = rememberSongs()
    val qualityInfo = rememberAudioQualities(songs)
    val context = LocalContext.current
    val snapshot by PlayerRepository.state.observeAsState(PlayerRepository.Snapshot())
    val currentId = snapshot.mediaId?.toLongOrNull()

    LaunchedEffect(Unit) {
        if (MusicRepository.all().isEmpty()) MusicRepository.scanAsync(context)
    }

    var selectedCategory by remember { mutableIntStateOf(0) }
    var showStoragePermissionDialog by remember { mutableStateOf(false) }
    val categories = listOf("歌曲", "歌手", "专辑", "文件夹")
    var localSort by remember { mutableStateOf(SongSort(SongSortMode.DATE_ASC)) }
    var showSortSheet by remember { mutableStateOf(false) }
    val displayedSongs = remember(songs, localSort) { localSort.apply(songs) }
    var expandedGroup by remember { mutableStateOf<String?>(null) }
    val groups = remember(displayedSongs, selectedCategory) {
        when (selectedCategory) {
            1 -> groupSongs(displayedSongs) { it.artist.ifBlank { "未知歌手" } }
            2 -> groupSongs(displayedSongs) { it.album.ifBlank { "未知专辑" } }
            3 -> groupSongs(displayedSongs) { song ->
                song.filePath.takeIf { it.isNotBlank() }?.let { File(it).parent }?.ifBlank { null } ?: "未知文件夹"
            }
            else -> emptyList()
        }
    }
    val categorySongs = remember(selectedCategory, displayedSongs, groups) {
        if (selectedCategory == 0) displayedSongs else groups.flatMap { it.songs }
    }
    LaunchedEffect(selectedCategory) { expandedGroup = null }

    fun hasFullStorageAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .clickable { onSearchClick() }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                Text("搜本地音乐", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable {
                        // 未添加扫描目录时不执行扫描，仅在已有目录时刷新扫描
                        if (ScanFoldersRepository.loadPaths(context).isNotEmpty()) {
                            MusicRepository.scanAsync(context)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = null,
                    tint = Brand,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable {
                        if (hasFullStorageAccess()) {
                            onScanSettingsClick()
                        } else {
                            showStoragePermissionDialog = true
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.QrCodeScanner,
                    contentDescription = null,
                    tint = Brand,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            categories.forEachIndexed { index, label ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable { selectedCategory = index },
                ) {
                    Text(
                        label,
                        fontSize = 15.sp,
                        fontWeight = if (selectedCategory == index) FontWeight.Bold else FontWeight.Normal,
                        color = if (selectedCategory == index) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (selectedCategory == index) Brand else Color.Transparent),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onPlayAll(categorySongs, 0) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Brand),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "播放全部",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "${categorySongs.size} 首歌曲",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = { showSortSheet = true }) {
                Icon(Icons.Filled.SwapVert, contentDescription = "排序方式")
            }
            IconButton(onClick = onSelectionClick) {
                Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = "选择项目")
            }
        }

        if (categorySongs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "点击上方按钮扫描音乐",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 15.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
            ) {
                if (selectedCategory == 0) {
                    items(categorySongs, key = { it.id }) { song ->
                        LocalSongRow(
                            song = song,
                            isCurrent = song.id == currentId,
                            qualityBadge = qualityInfo[song.id]?.qualityLabel?.let(::qualityBadgeLabel),
                            onClick = { onPlayOne(song) },
                            onMoreClick = { onSongMoreClick(song) },
                        )
                    }
                } else {
                    items(groups, key = { it.key }) { group ->
                        LocalGroupRow(
                            group = group,
                            category = selectedCategory,
                            expanded = expandedGroup == group.key,
                            onToggle = {
                                expandedGroup = if (expandedGroup == group.key) null else group.key
                            },
                            onPlayGroup = { onPlayAll(group.songs, 0) },
                            currentId = currentId,
                            qualityInfo = qualityInfo,
                            onPlayOne = onPlayOne,
                            onSongMoreClick = onSongMoreClick,
                        )
                    }
                }
            }
        }
    }

    if (showSortSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
            ) {
                Text(
                    text = "排序方式",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(10.dp))
                SongSort.LOCAL_MODES.forEach { mode ->
                    val selected = localSort.mode == mode
                    val accent = Brand
                    Surface(
                        color = if (selected) {
                            if (AppTheme.style == com.cerulite.music.data.AppStyle.ORIGINAL) {
                                Color(0xFFE6F7F4)
                            } else {
                                Brand.copy(alpha = 0.16f)
                            }
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                localSort = SongSort(mode)
                                showSortSheet = false
                            },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                                when (mode) {
                                    SongSortMode.DATE_DESC -> Icon(
                                        Icons.Filled.ArrowDownward,
                                        contentDescription = null,
                                        tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    SongSortMode.DATE_ASC -> Icon(
                                        Icons.Filled.ArrowUpward,
                                        contentDescription = null,
                                        tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    SongSortMode.TITLE_ASC, SongSortMode.TITLE_DESC -> Text(
                                        text = "Aa",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    SongSortMode.ARTIST_ASC, SongSortMode.ARTIST_DESC -> Icon(
                                        Icons.Filled.Person,
                                        contentDescription = null,
                                        tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    else -> Unit
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = mode.label,
                                fontSize = 15.sp,
                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = accent)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showStoragePermissionDialog) {
        AlertDialog(
            onDismissRequest = { showStoragePermissionDialog = false },
            title = { Text("需要完整存储权限") },
            text = { Text("请在设置中授予应用\"所有文件访问\"权限。") },
            confirmButton = {
                TextButton(onClick = {
                    showStoragePermissionDialog = false
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    context.startActivity(intent)
                }) {
                    Text("去设置", color = Brand)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStoragePermissionDialog = false }) {
                    Text("取消", color = Brand)
                }
            },
        )
    }
}

private data class SongGroup(val key: String, val songs: List<Song>)

// 文件夹分组仅展示内部相对路径，隐藏 /storage/emulated/0 这段公共前缀（含 0）
private fun displayFolderPath(path: String): String {
    val match = Regex("^/storage/emulated/\\d+").find(path)
    return if (match != null) path.substring(match.range.last + 1) else path.removePrefix("/sdcard")
}

private fun groupSongs(songs: List<Song>, keyOf: (Song) -> String): List<SongGroup> {
    val grouped = LinkedHashMap<String, MutableList<Song>>()
    songs.forEach { song ->
        val key = keyOf(song)
        grouped.getOrPut(key) { mutableListOf() }.add(song)
    }
    return grouped.map { (key, items) -> SongGroup(key, items) }
}

@Composable
private fun LocalGroupRow(
    group: SongGroup,
    category: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onPlayGroup: () -> Unit,
    currentId: Long?,
    qualityInfo: Map<Long, AudioQualityInfo>,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
) {
    val icon = when (category) {
        1 -> Icons.Filled.Person
        2 -> Icons.Filled.Album
        else -> Icons.Filled.Folder
    }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onToggle() }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = Brand, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (category == 3) displayFolderPath(group.key) else group.key,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${group.songs.size} 首歌曲",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onPlayGroup) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "播放分组", tint = Brand)
            }
        }
        if (expanded) {
            group.songs.forEach { song ->
                LocalSongRow(
                    song = song,
                    isCurrent = song.id == currentId,
                    qualityBadge = qualityInfo[song.id]?.qualityLabel?.let(::qualityBadgeLabel),
                    onClick = { onPlayOne(song) },
                    onMoreClick = { onSongMoreClick(song) },
                )
            }
        }
    }
}

@Composable
private fun LocalSongRow(
    song: Song,
    isCurrent: Boolean,
    qualityBadge: String? = null,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = song.title,
                    fontSize = 16.sp,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    color = if (isCurrent) Brand else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!qualityBadge.isNullOrBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Brand),
                    ) {
                        Text(
                            qualityBadge,
                            fontSize = 8.sp,
                            lineHeight = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${song.artist} - ${song.album}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        IconButton(onClick = {}, modifier = Modifier.size(36.dp)) {
            Icon(
                Icons.Filled.FavoriteBorder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        IconButton(onClick = onMoreClick, modifier = Modifier.size(32.dp)) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun qualityBadgeLabel(label: String): String? = when (label) {
    "Hi-Res" -> "HR"
    "24bit 无损" -> "24bit"
    "高采样无损" -> "HI"
    "无损" -> "SQ"
    "DSD", "DSD64", "DSD128" -> "DSD"
    "320kbps+", "高音质" -> "HQ"
    else -> null
}
