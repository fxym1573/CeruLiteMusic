package com.cerulite.music.ui.screens

import com.cerulite.music.util.AppToast

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import com.cerulite.music.ui.theme.AppIcons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.Playlist
import com.cerulite.music.data.PlaylistImporter
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSource
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.util.AppLogger
import java.io.File

@Composable
fun SelectionScreen(
    songs: List<Song>,
    initiallySelectedIds: Set<Long> = emptySet(),
    allowFileActions: Boolean = true,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember { PlaylistStore(context) }
    val scope = rememberCoroutineScope()
    var selectedIds by remember(initiallySelectedIds) { mutableStateOf(initiallySelectedIds) }
    var localPlaylists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        localPlaylists = withContext(Dispatchers.IO) { store.playlists() }
    }

    val allSelected = songs.isNotEmpty() && songs.all { it.id in selectedIds }
    val hasSelection = selectedIds.isNotEmpty()

    fun selectedSongs(): List<Song> = songs.filter { it.id in selectedIds }

    fun toggle(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun toast(message: String) {
        AppToast.show(context, message, AppToast.SHORT)
    }

    fun addSelectedToPlaylist(target: Playlist) {
        val selected = selectedSongs()
        if (selected.isEmpty()) {
            toast("请先选择歌曲")
            return
        }
        scope.launch {
            val refreshed = withContext(Dispatchers.IO) {
                selected.forEach { song ->
                    if (song.sourceType == SongSource.PLUGIN) {
                        PlaylistImporter.fromSong(song)?.let { imported ->
                            store.saveImportedSong(song.id, imported.raw)
                        }
                        SongRegistry.register(song)
                    }
                    store.add(target.id, song.id)
                }
                store.playlists()
            }
            localPlaylists = refreshed
            AppToast.show(context, "已加入《${target.name}》 ${selected.size} 首", AppToast.SHORT)
        }
        showAddToPlaylistDialog = false
        onClose()
    }

    fun addToQueue() {
        val selected = selectedSongs()
        if (selected.isEmpty()) {
            toast("请先选择歌曲")
            return
        }
        PlayerRepository.addToQueue(selected)
        toast("已添加 ${selected.size} 首到播放列表")
        onClose()
    }

    fun shareFiles() {
        val selected = selectedSongs()
        if (selected.isEmpty()) {
            toast("请先选择歌曲")
            return
        }
        val uris = ArrayList<Uri>()
        selected.forEach { song ->
            val file = song.filePath.takeIf { it.isNotBlank() }?.let { File(it) }
            if (file != null && file.isFile) {
                runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.onSuccess { uris.add(it) }
                    .onFailure { AppLogger.error(context, "SelectionScreen", "生成分享 Uri 失败 song=${song.title}", it) }
            } else {
                runCatching { Uri.parse(song.uri) }.getOrNull()
                    ?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
                    ?.let(uris::add)
            }
        }
        if (uris.isEmpty()) {
            toast("无法分享所选文件")
            return
        }
        val clipData = ClipData.newUri(context.contentResolver, "本地音乐", uris.first())
        uris.drop(1).forEach { clipData.addItem(ClipData.Item(it)) }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "audio/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            this.clipData = clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分享本地文件")
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(chooser) }.onFailure {
            AppLogger.error(context, "SelectionScreen", "分享本地文件失败", it)
            toast("无法分享所选文件")
        }
        onClose()
    }

    fun deleteFiles() {
        val selected = selectedSongs()
        if (selected.isEmpty()) {
            toast("请先选择歌曲")
            return
        }
        var deleted = 0
        selected.forEach { song ->
            try {
                val uri = Uri.parse(song.uri)
                val success = when {
                    DocumentsContract.isDocumentUri(context, uri) ->
                        DocumentsContract.deleteDocument(context.contentResolver, uri)
                    uri.scheme == ContentResolver.SCHEME_CONTENT ->
                        context.contentResolver.delete(uri, null, null) > 0
                    else -> song.filePath.isNotBlank() && File(song.filePath).delete()
                }
                if (success) deleted++
            } catch (e: Exception) {
                AppLogger.error(context, "SelectionScreen", "删除歌曲失败 song=${song.title}", e)
            }
        }
        MusicRepository.scanAsync(context)
        MusicRepository.scanSelectedFoldersAsync(context)
        toast(if (deleted > 0) "已删除 $deleted 首歌曲" else "删除失败，可能需要存储权限")
        showDeleteConfirm = false
        onClose()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "取消",
                fontSize = 15.sp,
                color = Brand,
                modifier = Modifier.clickable { onClose() }.padding(vertical = 6.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (allSelected) "取消全选" else "全选",
                fontSize = 15.sp,
                color = Brand,
                modifier = Modifier
                    .clickable {
                        selectedIds = if (allSelected) emptySet() else songs.map { it.id }.toSet()
                    }
                    .padding(vertical = 6.dp),
            )
        }

        Text(
            if (hasSelection) "已选择 ${selectedIds.size} 项" else "选择项目",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            items(songs, key = { it.id }) { song ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { toggle(song.id) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                song.title,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            QualityBadge()
                        }
                        Spacer(Modifier.height(5.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            QualityBadge(small = true)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "${song.artist} - ${song.album}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Checkbox(
                        checked = song.id in selectedIds,
                        onCheckedChange = { toggle(song.id) },
                        colors = CheckboxDefaults.colors(
                            checkedColor = Brand,
                            checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                            uncheckedColor = MaterialTheme.colorScheme.outline,
                        ),
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                // 独立界面下迷你播放器仍悬浮在底部，操作栏整体抬到其上方，避免挡住文字标签。
                .padding(bottom = com.cerulite.music.ui.MiniPlayerHeight)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                if (allowFileActions) {
                    SelectionAction(
                        icon = AppIcons.Delete,
                        label = "删除",
                        tint = Brand,
                        enabled = hasSelection,
                    ) { showDeleteConfirm = true }
                }
                SelectionAction(
                    icon = Icons.Filled.Add,
                    label = "添加到歌单",
                    enabled = hasSelection,
                ) { showAddToPlaylistDialog = true }
                SelectionAction(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    label = "添加至播放列表",
                    enabled = hasSelection,
                ) { addToQueue() }
                if (allowFileActions) {
                    SelectionAction(
                        icon = Icons.Filled.Share,
                        label = "分享本地文件",
                        enabled = hasSelection,
                    ) { shareFiles() }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除所选歌曲") },
            text = { Text("确定要删除选中的 ${selectedIds.size} 首歌曲吗？此操作不可恢复。") },
            confirmButton = {
                CapsuleTextButton(onClick = { deleteFiles() }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                CapsuleTextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消", color = Brand)
                }
            },
        )
    }

    if (showAddToPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showAddToPlaylistDialog = false },
            title = { Text("添加到歌单") },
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
                                onClick = { addSelectedToPlaylist(target) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = target.name,
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                CapsuleTextButton(onClick = { showAddToPlaylistDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun QualityBadge(small: Boolean = false) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "SQ",
            fontSize = if (small) 9.sp else 10.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun RowScope.SelectionAction(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val actionTint = if (enabled) tint else tint.copy(alpha = 0.38f)
    Column(
        modifier = Modifier
            .weight(1f)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = actionTint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(5.dp))
        Text(label, fontSize = 11.sp, color = actionTint, maxLines = 1)
    }
}
