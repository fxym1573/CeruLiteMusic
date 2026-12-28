package com.cerulite.music.ui.components

import com.cerulite.music.util.AppToast
import com.cerulite.music.util.ToastAction

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOn
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.cerulite.music.R
import com.cerulite.music.data.AudioQualityInfo
import com.cerulite.music.data.AudioQualityInspector
import com.cerulite.music.data.AudioQualityStore
import com.cerulite.music.data.DownloadCancelledException
import com.cerulite.music.data.DownloadExecutor
import com.cerulite.music.data.DownloadStatus
import com.cerulite.music.data.DownloadStore
import com.cerulite.music.data.DownloadTask
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.Playlist
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.QualityLabel
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongQuality
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSource
import com.cerulite.music.player.CrossSourceResolver
import com.cerulite.music.player.DesktopLyricsService
import com.cerulite.music.player.PlaybackResolver
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.theme.AppIcons
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.BrandDark
import com.cerulite.music.ui.theme.Ink
import com.cerulite.music.ui.theme.InkMuted
import com.cerulite.music.ui.theme.QualityBlue
import com.cerulite.music.ui.theme.QualityNormalBg
import com.cerulite.music.ui.theme.QualitySelectedBg
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.PlatformNames
import com.cerulite.music.util.TimeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// 下载弹窗档位顺序（原生 level）。clear=蝰蛇超清在 qualityRank 里与 lossless 同为 7，
// 这里单独提到 atmos 之后，保证酷狗 6 档顺序一致：标准→超高→无损→Hi-Res→全景声→超清。
private fun kuwoDownloadRank(value: String?): Int = when (value?.lowercase()) {
    "32k" -> 1
    "64k", "aac_164" -> 2
    "128k", "standard" -> 3
    "192k", "bili192" -> 4
    "256k" -> 5
    "320k", "exhigh", "hq", "aac_224", "mp3_32" -> 6
    "flac", "lossless", "ape", "wav" -> 7
    "flac24bit", "flac32bit" -> 8
    "hires" -> 9
    "atmos", "atmos_plus", "dolby", "sur", "sky", "jyeffect", "jyeffect_sur", "master", "jymaster", "vinyl" -> 10
    "clear" -> 11
    else -> 0
}

@Composable
fun rememberSongs(): List<Song> {
    val version by MusicRepository.updated.observeAsState(0)
    return remember(version) { MusicRepository.all() }
}

@Composable
fun rememberAudioQualities(songs: List<Song>): Map<Long, AudioQualityInfo> {
    val context = LocalContext.current
    val version by AudioQualityStore.updated.observeAsState(0)
    LaunchedEffect(songs) {
        withContext(Dispatchers.IO) {
            AudioQualityStore.ensure(context, songs)
        }
    }
    // 歌曲列表就绪或音质缓存更新时都要重新取快照：
    // 冷启动首次进入本地界面时 songs 可能还是空的，且音质全部命中缓存不会递增 version，
    // 若只以 version 为 key，首次组合会一直持有空快照，直到切走再切回才显示音质图标。
    return remember(version, songs) { AudioQualityStore.snapshot() }
}

/** 本地歌曲优先读取内嵌封面，与迷你播放器/播放页共用缓存；其它来源用 coverUrl。 */
@Composable
fun rememberSongCover(song: Song): Any? {
    val context = LocalContext.current
    var embedded by remember(song.id, song.filePath, song.uri) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(song.id, song.filePath, song.uri) {
        embedded = if (song.sourceType == SongSource.LOCAL) {
            withContext(Dispatchers.IO) { MusicRepository.coverBytes(context, song) }
        } else {
            null
        }
    }
    return embedded ?: song.coverUrl
}

@Composable
fun CoverImage(
    uri: Any?,
    size: Int,
    modifier: Modifier = Modifier,
    radius: Int = 10,
) {
    AsyncImage(
        model = uri ?: R.drawable.default_cover,
        contentDescription = null,
        placeholder = painterResource(R.drawable.default_cover),
        error = painterResource(R.drawable.default_cover),
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size.dp).clip(RoundedCornerShape(radius.dp)),
    )
}

@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onActionClick: () -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            CapsuleTextButton(onClick = onActionClick) {
                Text(text = action, color = Brand, fontSize = 13.sp)
            }
        }
    }
}

@Composable
fun MiniPlayer(
    onClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onQueue: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember { PlaylistStore(context) }
    val snapshot by PlayerRepository.state.observeAsState(PlayerRepository.Snapshot())
    val positionMs by PlayerRepository.progressMs.observeAsState(0L)
    val song = snapshot.mediaId?.toLongOrNull()?.let { SongRegistry.find(it) }
    val progress = if (snapshot.durationMs > 0L) {
        (positionMs.toFloat() / snapshot.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    var isFavorite by remember(song?.id) {
        mutableStateOf(song?.let { store.contains(PlaylistStore.FAVORITES_ID, it.id) } ?: false)
    }
    // 迷你播放器同样优先显示本地内嵌封面，与播放界面共用缓存
    var embeddedCover by remember { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(song?.id, song?.filePath) {
        val current = song
        embeddedCover = if (current != null && current.sourceType == SongSource.LOCAL) {
            withContext(Dispatchers.IO) { MusicRepository.coverBytes(context, current) }
        } else {
            null
        }
    }

    val palette = AppTheme.palette
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .then(
                if (palette.miniPlayerBorder != null) {
                    Modifier.border(1.dp, palette.miniPlayerBorder, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                } else Modifier,
            ),
        color = palette.miniPlayerColor,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(uri = embeddedCover ?: song?.coverUrl, size = 44, radius = 10)
                Text(
                    text = song?.title ?: stringResource(R.string.app_name),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                )
                // 迷你播放器：爱心收藏 / 播放三角 / 播放列表，均为深色图标。
                IconButton(onClick = {
                    song?.let {
                        if (isFavorite) {
                            store.remove(PlaylistStore.FAVORITES_ID, it.id)
                        } else {
                            store.add(PlaylistStore.FAVORITES_ID, it.id)
                        }
                        isFavorite = !isFavorite
                    }
                }) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(R.string.favorite),
                        tint = if (isFavorite) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = onTogglePlay) {
                    Icon(
                        imageVector = if (snapshot.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(26.dp),
                    )
                }
                IconButton(onClick = onQueue) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
                color = Brand,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}

@Composable
fun SongRow(
    song: Song,
    isCurrent: Boolean = false,
    isFavorite: Boolean? = null,
    onFavoriteClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(uri = rememberSongCover(song), size = 46, radius = 8)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = song.title,
                fontSize = 14.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                color = if (isCurrent) Brand else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${song.artist} · ${song.album}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = TimeUtils.format(song.durationMs),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (isFavorite != null && onFavoriteClick != null) {
            IconButton(onClick = onFavoriteClick, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = null,
                    tint = if (isFavorite) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        IconButton(onClick = onMoreClick, modifier = Modifier.size(36.dp)) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun PlaylistCard(
    playlist: Playlist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier.width(116.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(Brush.linearGradient(listOf(Brand, BrandDark))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(36.dp),
                )
            }
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    text = playlist.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.songs_count, playlist.count),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 播放界面「更多」弹窗：保持原有功能与布局不变，与列表单曲更多弹窗相互独立。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongActionsDialog(
    song: Song?,
    onDismiss: () -> Unit,
    onDownloadFormatMismatch: suspend (String, String, Int) -> Boolean = { _, _, _ -> true },
) {
    if (song == null) return
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val store = remember { PlaylistStore(context) }
    var showPicker by remember { mutableStateOf(false) }
    var showDownloadQuality by remember { mutableStateOf(false) }
    var selectedQuality by remember { mutableStateOf("") }
    var showQualityInfo by remember { mutableStateOf(false) }
    var showComments by remember { mutableStateOf(false) }
    var showLyricSettings by remember { mutableStateOf(false) }
    var showCoverSettings by remember { mutableStateOf(false) }
    var showSleepTimer by remember { mutableStateOf(false) }
    var showSongInfo by remember { mutableStateOf(false) }
    val sleepTimerActive by com.cerulite.music.player.SleepTimer.active.observeAsState(false)
    var qualityInfo by remember { mutableStateOf<AudioQualityInfo?>(null) }
    val scope = rememberCoroutineScope()
    val playlists = remember(showPicker) { store.playlists() }
    var screenOn by remember { mutableStateOf(false) }
    val lyricModeState by PlayerSettings.lyricMode.observeAsState(PlayerSettings.getLyricMode(context))
    val lyricModeLabel = stringResource(
        if (lyricModeState == PlayerSettings.LYRIC_MODE_WORD) R.string.lyric_mode_word_first else R.string.lyric_mode_line_first
    )
    val desktopLyricEnabled by PlayerSettings.desktopLyricEnabled.observeAsState(
        PlayerSettings.isDesktopLyricEnabled(context)
    )

    if (showQualityInfo) {
        LocalQualityInfoDialog(song, qualityInfo, onDismiss = { showQualityInfo = false })
        return
    }

    if (showDownloadQuality) {
        val options = song.availableQualities
        // 榜单/歌单/历史里的歌曲可能只有档位名没有大小：打开弹窗时按需向插件补查，
        // 只影响显示；插件未实现 track.quality-sizes 时保持“未知大小”。
        var liveSizes by remember(song.id) { mutableStateOf<Map<String, SongQuality>>(emptyMap()) }
        LaunchedEffect(song.id, showDownloadQuality) {
            if (!showDownloadQuality) return@LaunchedEffect
            // options 为空也要补查：MusicFree 队列/历史里的旧歌曲没带档位，
            // 可从 resourceRef.data 的 musicItem 实时补出；V3 插件仍按 track.quality-sizes 补大小。
            if (options.isEmpty() || options.all { it.sizeBytes <= 0L && it.sizeLabel.isBlank() }) {
                liveSizes = JsPluginRepository.qualitySizesForSong(context, song)
            }
        }
        // 补查成功时直接采用插件返回的完整档位（不再与歌曲自带的少量档位取交集）。
        // 歌单/榜单/历史里的歌曲自带档位可能只有 2 档，但插件 track.quality-sizes 能返回
        // 原版的全部档位（如酷狗 6 档），取交集会导致档位丢失。
        // 补查失败（插件不支持）时保持原列表，不影响旧插件和其它音源。
        val displayOptions = if (liveSizes.isNotEmpty()) {
            // 按下载弹窗顺序：标准→超高→无损→Hi-Res→蝰蛇全景声→蝰蛇超清…
            liveSizes.values.sortedWith(
                compareBy(
                    { kuwoDownloadRank(it.value) },
                    { PlayerSettings.qualityRank(it.value) }
                )
            )
        } else options
        LaunchedEffect(displayOptions) {
            if (selectedQuality.isBlank() || displayOptions.none { it.value == selectedQuality }) {
                selectedQuality = displayOptions.firstOrNull()?.value.orEmpty()
            }
        }
        fun startDownload(qualityValue: String) {
            showDownloadQuality = false
            onDismiss()
            val appContext = context.applicationContext
            AppToast.showAction(
                appContext,
                appContext.getString(R.string.download_started),
                appContext.getString(R.string.download_started_hint),
                ToastAction.OPEN_DOWNLOADS,
            )
            val task = DownloadTask(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                quality = qualityValue,
                status = DownloadStatus.QUEUED,
            )
            DownloadStore.markStarted(task.id)
            DownloadStore.upsert(appContext, task)
            DownloadStore.workScope.launch {
                if (DownloadStore.isCancelled(task.id)) return@launch
                var currentTask = task
                DownloadStore.upsert(appContext, currentTask.copy(status = DownloadStatus.DOWNLOADING))
                val target = song.copy(quality = qualityValue)
                try {
                    // 下载按用户所选档位解析，绕开播放缓存质量上限（默认 flac 会过滤掉母带档）。
                    val resolved = PlaybackResolver.resolve(
                        appContext, target, qualityValue, ignoreQualityLimit = true
                    )
                    if (DownloadStore.isCancelled(task.id)) return@launch
                    val result = DownloadExecutor.download(
                        appContext,
                        resolved,
                        qualityValue,
                        onProgress = { downloaded, total, speed ->
                            val percent = if (total > 0L) {
                                (downloaded * 100L / total).coerceIn(0L, 100L).toInt()
                            } else {
                                0
                            }
                            currentTask = currentTask.copy(
                                status = DownloadStatus.DOWNLOADING,
                                speedBps = speed,
                                downloadedBytes = downloaded,
                                totalBytes = total.coerceAtLeast(0L),
                                progress = percent,
                            )
                            DownloadStore.upsert(appContext, currentTask)
                        },
                        onFormatConfirm = onDownloadFormatMismatch,
                        isCancelled = { DownloadStore.isCancelled(task.id) },
                    )
                    DownloadStore.upsert(
                        appContext,
                        currentTask.copy(
                            status = DownloadStatus.SUCCESS,
                            displayName = result.displayName,
                            uri = result.uri?.toString().orEmpty(),
                            progress = 100,
                            speedBps = 0L,
                        ),
                    )
                    withContext(Dispatchers.Main) {
                        AppToast.show(appContext, appContext.getString(R.string.download_success, result.displayName), AppToast.SHORT)
                    }
                } catch (e: Exception) {
                    val cancelled = e is DownloadCancelledException
                    // 用户主动删除触发的取消不重复弹提示（删除时已提示过）。
                    val deletedByUser = DownloadStore.isCancelled(currentTask.id)
                    val message = e.message ?: context.getString(R.string.unknown_error)
                    if (cancelled) {
                        DownloadStore.remove(appContext, currentTask.id)
                    } else {
                        DownloadStore.upsert(
                            appContext,
                            currentTask.copy(status = DownloadStatus.FAILED, message = message),
                        )
                    }
                    if (!deletedByUser) {
                        withContext(Dispatchers.Main) {
                            AppToast.show(appContext, if (cancelled) {
                                    appContext.getString(R.string.download_cancelled)
                                } else {
                                    appContext.getString(R.string.download_failed, message)
                                }, AppToast.SHORT)
                        }
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showDownloadQuality = false },
            title = {
                Text(
                    text = stringResource(R.string.download_quality_title),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Ink,
                )
            },
            text = {
                if (displayOptions.isEmpty()) {
                    Text(stringResource(R.string.download_no_quality))
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        displayOptions.forEach { option ->
                            val selected = option.value == selectedQuality
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedQuality = option.value },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) QualitySelectedBg else QualityNormalBg,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = option.label.ifBlank { QualityLabel.of(option.value) },
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Normal,
                                        color = Ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = option.sizeLabel.ifBlank {
                                            if (option.sizeBytes > 0L) formatBytes(option.sizeBytes) else stringResource(R.string.size_unknown)
                                        },
                                        fontSize = 14.sp,
                                        color = InkMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { if (selectedQuality.isNotBlank()) startDownload(selectedQuality) },
                    colors = ButtonDefaults.buttonColors(containerColor = QualityBlue),
                    shape = RoundedCornerShape(8.dp),
                ) { Text(stringResource(R.string.download), color = Color.White) }
            },
            dismissButton = {
                Button(
                    onClick = { showDownloadQuality = false },
                    colors = ButtonDefaults.buttonColors(containerColor = QualityBlue),
                    shape = RoundedCornerShape(8.dp),
                ) { Text(stringResource(R.string.cancel), color = Color.White) }
            },
        )
        return
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text(stringResource(R.string.add_to_playlist)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    playlists.forEach { playlist ->
                        CapsuleTextButton(
                            onClick = {
                                store.add(playlist.id, song.id)
                                showPicker = false
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = playlist.name,
                                modifier = Modifier.fillMaxWidth(),
                                color = colors.onSurface,
                            )
                        }
                    }
                }
            },
            confirmButton = { CapsuleTextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.cancel)) } },
        )
        return
    }

    if (showComments) {
        SongCommentsSheet(song = song, onDismiss = { showComments = false })
    }
    if (showLyricSettings) {
        PlayerLyricSettingsSheet(onDismiss = { showLyricSettings = false })
    }
    if (showCoverSettings) {
        CustomCoverSettingsSheet(
            songCoverUrl = song.coverUrl,
            onDismiss = { showCoverSettings = false },
        )
    }
    if (showSleepTimer) {
        SleepTimerSheet(onDismiss = { showSleepTimer = false })
    }
    if (showSongInfo) {
        PlaybackTraceDialog(song = song, onDismiss = { showSongInfo = false })
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(uri = rememberSongCover(song), size = 42, radius = 8)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${song.artist} · ${song.album}",
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (song.sourceType != SongSource.LOCAL) {
                    ActionsGridButton(Icons.Filled.Download, stringResource(R.string.download)) { showDownloadQuality = true }
                }
                ActionsGridButton(
                    icon = Icons.Filled.Lyrics,
                    label = stringResource(R.string.desktop_lyric),
                    tint = if (desktopLyricEnabled) Brand else null,
                ) {
                    val next = !desktopLyricEnabled
                    if (next && !Settings.canDrawOverlays(context)) {
                        AppToast.show(context, context.getString(R.string.overlay_permission_required), AppToast.LONG)
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }
                    } else {
                        PlayerSettings.setDesktopLyricEnabled(context, next)
                        if (next) DesktopLyricsService.start(context) else DesktopLyricsService.stop(context)
                        AppToast.show(context, if (next) "已开启桌面歌词" else "已关闭桌面歌词", AppToast.SHORT)
                    }
                }
                ActionsGridButton(
                    icon = if (sleepTimerActive) Icons.Filled.AlarmOn else Icons.Filled.Alarm,
                    label = stringResource(R.string.timer),
                    tint = if (sleepTimerActive) Brand else null,
                ) { showSleepTimer = true }
                if (song.sourceType != SongSource.LOCAL) {
                    ActionsGridButton(Icons.Filled.ChatBubbleOutline, stringResource(R.string.comment)) { showComments = true }
                }
                ActionsGridButton(Icons.Filled.Add, stringResource(R.string.add_to_playlist)) { showPicker = true }
                ActionsGridButton(Icons.Filled.Info, stringResource(R.string.about)) {
                    if (song.sourceType == SongSource.LOCAL) {
                        qualityInfo = AudioQualityStore.peek(song)
                        showQualityInfo = true
                        if (qualityInfo == null) {
                            scope.launch {
                                qualityInfo = withContext(Dispatchers.IO) {
                                    AudioQualityInspector.inspect(context, song)
                                }
                            }
                        }
                    } else {
                        showSongInfo = true
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(vertical = 2.dp)) {
                    ActionsSettingRow(Icons.Filled.Tune, stringResource(R.string.player_lyric_settings)) { showLyricSettings = true }
                    ActionsSettingRow(
                        icon = Icons.Filled.TextFields,
                        label = stringResource(R.string.lyric_display_mode),
                        value = lyricModeLabel,
                    ) {
                        val next = if (lyricModeState == PlayerSettings.LYRIC_MODE_WORD) {
                            PlayerSettings.LYRIC_MODE_LINE
                        } else {
                            PlayerSettings.LYRIC_MODE_WORD
                        }
                        PlayerSettings.setLyricMode(context, next)
                    }
                    ActionsSettingRow(Icons.Filled.Palette, stringResource(R.string.player_theme)) { }
                    ActionsSettingRow(Icons.Filled.Image, stringResource(R.string.custom_player_cover)) { showCoverSettings = true }
                    ActionsSettingRow(
                        icon = Icons.Filled.Lightbulb,
                        label = stringResource(R.string.player_keep_screen_on),
                        trailing = {
                            Switch(
                                checked = screenOn,
                                onCheckedChange = { screenOn = it },
                            )
                        },
                    ) { screenOn = !screenOn }
                }
            }
        }
    }
}

/** 列表单曲「更多」弹窗：独立变体，本地与在线歌曲的操作项与播放界面不同。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongListItemActionsDialog(
    song: Song?,
    onDismiss: () -> Unit,
    onDownloadFormatMismatch: suspend (String, String, Int) -> Boolean = { _, _, _ -> true },
    onOpenSongInfo: (Song) -> Unit = {},
    /** 在线歌曲点击「看 MV」后打开 MV 搜索页并预填歌名/歌手。 */
    onSearchMv: (Song) -> Unit = {},
    /** 仅「我的歌单」详情内传入：在「关于」后显示「删除」，点击后把在线单曲移出当前歌单。 */
    onRemoveFromPlaylist: (() -> Unit)? = null,
) {
    if (song == null) return
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val store = remember { PlaylistStore(context) }
    var showPicker by remember { mutableStateOf(false) }
    var showDownloadQuality by remember { mutableStateOf(false) }
    var selectedQuality by remember { mutableStateOf("") }
    var showQualityInfo by remember { mutableStateOf(false) }
    var showComments by remember { mutableStateOf(false) }
    var showSongInfo by remember { mutableStateOf(false) }
    var showLocalDeleteConfirm by remember { mutableStateOf(false) }
    var deleteLocalFileToo by remember { mutableStateOf(false) }
    var qualityInfo by remember { mutableStateOf<AudioQualityInfo?>(null) }
    val scope = rememberCoroutineScope()
    val playlists = remember(showPicker) { store.playlists() }

    fun shareLocalFile() {
        val file = song.filePath.takeIf { it.isNotBlank() }?.let { File(it) }
        // Android 7+ 禁止在 Intent 中传递 file:// URI，统一用 FileProvider 转成 content:// 再授予临时读权限
        val shareUri: Uri = when {
            file != null && file.isFile -> runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrElse { error ->
                AppLogger.error(context, "SongActionsDialog", "生成分享 Uri 失败: ${song.title}", error)
                AppToast.show(context, "无法分享该文件", AppToast.SHORT)
                return
            }
            else -> {
                val uri = runCatching { Uri.parse(song.uri) }.getOrNull()
                if (uri != null && uri.scheme == ContentResolver.SCHEME_CONTENT) {
                    uri
                } else {
                    AppToast.show(context, "文件不存在或路径无效", AppToast.SHORT)
                    return
                }
            }
        }
        val ext = (file?.extension ?: song.filePath.substringAfterLast('.', ""))
            .lowercase(java.util.Locale.ROOT)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "audio/*"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, shareUri)
            clipData = ClipData.newUri(context.contentResolver, song.title, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分享本地文件")
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(chooser) }.onFailure {
            AppLogger.error(context, "SongActionsDialog", "分享本地歌曲失败: ${song.title}", it)
            AppToast.show(context, "无法分享该文件", AppToast.SHORT)
        }
    }

    fun deleteLocalFile(deleteFile: Boolean) {
        if (deleteFile) {
            var deleted = false
            runCatching {
                val uri = Uri.parse(song.uri)
                deleted = when {
                    DocumentsContract.isDocumentUri(context, uri) ->
                        DocumentsContract.deleteDocument(context.contentResolver, uri)
                    uri.scheme == ContentResolver.SCHEME_CONTENT ->
                        context.contentResolver.delete(uri, null, null) > 0
                    else -> song.filePath.isNotBlank() && File(song.filePath).delete()
                }
            }.onFailure { AppLogger.error(context, "SongActionsDialog", "删除本地歌曲失败: ${song.title}", it) }
            MusicRepository.scanAsync(context)
            MusicRepository.scanSelectedFoldersAsync(context)
            AppToast.show(context, if (deleted) "已删除歌曲" else "删除失败，可能需要存储权限", AppToast.SHORT)
        } else {
            MusicRepository.removeLocalSong(context, song)
            AppToast.show(context, "已从列表中移除", AppToast.SHORT)
        }
        showLocalDeleteConfirm = false
        deleteLocalFileToo = false
        onDismiss()
    }

    if (showLocalDeleteConfirm) {
        Dialog(onDismissRequest = { showLocalDeleteConfirm = false }) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = Color.White,
                shadowElevation = 8.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 26.dp, bottom = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "确认删除已选中的资源?",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1A1A1A),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { deleteLocalFileToo = !deleteLocalFileToo }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .border(
                                    width = 1.5.dp,
                                    color = if (deleteLocalFileToo) Brand else Color(0xFFC4C6CA),
                                    shape = RoundedCornerShape(6.dp),
                                )
                                .background(if (deleteLocalFileToo) Brand else Color.White),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (deleteLocalFileToo) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "同时删除本地文件",
                            fontSize = 16.sp,
                            color = if (deleteLocalFileToo) Color(0xFF1A1A1A) else Color(0xFF8A8A8A),
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CapsuleTextButton(
                            onClick = { showLocalDeleteConfirm = false },
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1A1A1A)),
                        ) {
                            Text("取消", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                        CapsuleTextButton(
                            onClick = { deleteLocalFile(deleteLocalFileToo) },
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1A1A1A)),
                        ) {
                            Text("删除", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    if (showQualityInfo) {
        LocalQualityInfoDialog(song, qualityInfo, onDismiss = { showQualityInfo = false })
        return
    }

    if (showDownloadQuality) {
        val options = song.availableQualities
        // 榜单/歌单/历史里的歌曲可能只有档位名没有大小：打开弹窗时按需向插件补查，
        // 只影响显示；插件未实现 track.quality-sizes 时保持“未知大小”。
        var liveSizes by remember(song.id) { mutableStateOf<Map<String, SongQuality>>(emptyMap()) }
        LaunchedEffect(song.id, showDownloadQuality) {
            if (!showDownloadQuality) return@LaunchedEffect
            // options 为空也要补查：MusicFree 队列/历史里的旧歌曲没带档位，
            // 可从 resourceRef.data 的 musicItem 实时补出；V3 插件仍按 track.quality-sizes 补大小。
            if (options.isEmpty() || options.all { it.sizeBytes <= 0L && it.sizeLabel.isBlank() }) {
                liveSizes = JsPluginRepository.qualitySizesForSong(context, song)
            }
        }
        // 补查成功时直接采用插件返回的完整档位（不再与歌曲自带的少量档位取交集）。
        // 歌单/榜单/历史里的歌曲自带档位可能只有 2 档，但插件 track.quality-sizes 能返回
        // 原版的全部档位（如酷狗 6 档），取交集会导致档位丢失。
        // 补查失败（插件不支持）时保持原列表，不影响旧插件和其它音源。
        val displayOptions = if (liveSizes.isNotEmpty()) {
            // 按下载弹窗顺序：标准→超高→无损→Hi-Res→蝰蛇全景声→蝰蛇超清…
            liveSizes.values.sortedWith(
                compareBy(
                    { kuwoDownloadRank(it.value) },
                    { PlayerSettings.qualityRank(it.value) }
                )
            )
        } else options
        LaunchedEffect(displayOptions) {
            if (selectedQuality.isBlank() || displayOptions.none { it.value == selectedQuality }) {
                selectedQuality = displayOptions.firstOrNull()?.value.orEmpty()
            }
        }
        fun startDownload(qualityValue: String) {
            showDownloadQuality = false
            onDismiss()
            val appContext = context.applicationContext
            AppToast.showAction(
                appContext,
                appContext.getString(R.string.download_started),
                appContext.getString(R.string.download_started_hint),
                ToastAction.OPEN_DOWNLOADS,
            )
            val task = DownloadTask(
                songId = song.id,
                title = song.title,
                artist = song.artist,
                quality = qualityValue,
                status = DownloadStatus.QUEUED,
            )
            DownloadStore.markStarted(task.id)
            DownloadStore.upsert(appContext, task)
            DownloadStore.workScope.launch {
                if (DownloadStore.isCancelled(task.id)) return@launch
                var currentTask = task
                DownloadStore.upsert(appContext, currentTask.copy(status = DownloadStatus.DOWNLOADING))
                val target = song.copy(quality = qualityValue)
                try {
                    // 下载按用户所选档位解析，绕开播放缓存质量上限（默认 flac 会过滤掉母带档）。
                    val resolved = PlaybackResolver.resolve(
                        appContext, target, qualityValue, ignoreQualityLimit = true
                    )
                    if (DownloadStore.isCancelled(task.id)) return@launch
                    val result = DownloadExecutor.download(
                        appContext,
                        resolved,
                        qualityValue,
                        onProgress = { downloaded, total, speed ->
                            val percent = if (total > 0L) {
                                (downloaded * 100L / total).coerceIn(0L, 100L).toInt()
                            } else {
                                0
                            }
                            currentTask = currentTask.copy(
                                status = DownloadStatus.DOWNLOADING,
                                speedBps = speed,
                                downloadedBytes = downloaded,
                                totalBytes = total.coerceAtLeast(0L),
                                progress = percent,
                            )
                            DownloadStore.upsert(appContext, currentTask)
                        },
                        onFormatConfirm = onDownloadFormatMismatch,
                        isCancelled = { DownloadStore.isCancelled(task.id) },
                    )
                    DownloadStore.upsert(
                        appContext,
                        currentTask.copy(
                            status = DownloadStatus.SUCCESS,
                            displayName = result.displayName,
                            uri = result.uri?.toString().orEmpty(),
                            progress = 100,
                            speedBps = 0L,
                        ),
                    )
                    withContext(Dispatchers.Main) {
                        AppToast.show(appContext, appContext.getString(R.string.download_success, result.displayName), AppToast.SHORT)
                    }
                } catch (e: Exception) {
                    val cancelled = e is DownloadCancelledException
                    // 用户主动删除触发的取消不重复弹提示（删除时已提示过）。
                    val deletedByUser = DownloadStore.isCancelled(currentTask.id)
                    val message = e.message ?: context.getString(R.string.unknown_error)
                    if (cancelled) {
                        DownloadStore.remove(appContext, currentTask.id)
                    } else {
                        DownloadStore.upsert(
                            appContext,
                            currentTask.copy(status = DownloadStatus.FAILED, message = message),
                        )
                    }
                    if (!deletedByUser) {
                        withContext(Dispatchers.Main) {
                            AppToast.show(appContext, if (cancelled) {
                                    appContext.getString(R.string.download_cancelled)
                                } else {
                                    appContext.getString(R.string.download_failed, message)
                                }, AppToast.SHORT)
                        }
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showDownloadQuality = false },
            title = {
                Text(
                    text = stringResource(R.string.download_quality_title),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Ink,
                )
            },
            text = {
                if (displayOptions.isEmpty()) {
                    Text(stringResource(R.string.download_no_quality))
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        displayOptions.forEach { option ->
                            val selected = option.value == selectedQuality
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedQuality = option.value },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) QualitySelectedBg else QualityNormalBg,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = option.label.ifBlank { QualityLabel.of(option.value) },
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Normal,
                                        color = Ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = option.sizeLabel.ifBlank {
                                            if (option.sizeBytes > 0L) formatBytes(option.sizeBytes) else stringResource(R.string.size_unknown)
                                        },
                                        fontSize = 14.sp,
                                        color = InkMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { if (selectedQuality.isNotBlank()) startDownload(selectedQuality) },
                    colors = ButtonDefaults.buttonColors(containerColor = QualityBlue),
                    shape = RoundedCornerShape(8.dp),
                ) { Text(stringResource(R.string.download), color = Color.White) }
            },
            dismissButton = {
                Button(
                    onClick = { showDownloadQuality = false },
                    colors = ButtonDefaults.buttonColors(containerColor = QualityBlue),
                    shape = RoundedCornerShape(8.dp),
                ) { Text(stringResource(R.string.cancel), color = Color.White) }
            },
        )
        return
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text(stringResource(R.string.add_to_playlist)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    playlists.forEach { playlist ->
                        CapsuleTextButton(
                            onClick = {
                                store.add(playlist.id, song.id)
                                showPicker = false
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = playlist.name,
                                modifier = Modifier.fillMaxWidth(),
                                color = colors.onSurface,
                            )
                        }
                    }
                }
            },
            confirmButton = { CapsuleTextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.cancel)) } },
        )
        return
    }

    if (showComments) {
        SongCommentsSheet(song = song, onDismiss = { showComments = false })
    }
    if (showSongInfo) {
        PlaybackTraceDialog(song = song, onDismiss = { showSongInfo = false })
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(uri = rememberSongCover(song), size = 42, radius = 8)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${song.artist} · ${song.album}",
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(10.dp))

            val removeFromPlaylist = onRemoveFromPlaylist
            val showRemoveFromPlaylist = song.sourceType != SongSource.LOCAL && removeFromPlaylist != null
            val actionButtonWidth = if (showRemoveFromPlaylist) 44.dp else 48.dp
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (song.sourceType != SongSource.LOCAL) {
                    ActionsGridButton(Icons.Filled.Download, stringResource(R.string.download), width = actionButtonWidth) { showDownloadQuality = true }
                    ActionsGridButton(Icons.Filled.ChatBubbleOutline, stringResource(R.string.comment), width = actionButtonWidth) { showComments = true }
                    ActionsGridButton(Icons.Filled.Movie, "看 MV", width = actionButtonWidth) {
                        onDismiss()
                        onSearchMv(song)
                    }
                }
                ActionsGridButton(AppIcons.PlayNext, "下一首播放", width = actionButtonWidth) {
                    PlayerRepository.addToQueueNext(song)
                    AppToast.show(context, "已添加到下一首播放", AppToast.SHORT)
                    onDismiss()
                }
                ActionsGridButton(Icons.Filled.Add, stringResource(R.string.add_to_playlist), width = actionButtonWidth) { showPicker = true }
                ActionsGridButton(Icons.Filled.Info, stringResource(R.string.about), width = actionButtonWidth) {
                    if (song.sourceType == SongSource.LOCAL) {
                        qualityInfo = AudioQualityStore.peek(song)
                        showQualityInfo = true
                        if (qualityInfo == null) {
                            scope.launch {
                                qualityInfo = withContext(Dispatchers.IO) {
                                    AudioQualityInspector.inspect(context, song)
                                }
                            }
                        }
                    } else {
                        showSongInfo = true
                    }
                }
                if (showRemoveFromPlaylist && removeFromPlaylist != null) {
                    ActionsGridButton(AppIcons.Delete, "删除", width = actionButtonWidth) {
                        removeFromPlaylist()
                        onDismiss()
                    }
                }
            }

            if (song.sourceType == SongSource.LOCAL) {
                Spacer(Modifier.height(10.dp))
                // 本地音乐：按样版提供三项文件操作，上半部分按钮保持不变。
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(vertical = 2.dp)) {
                        LocalActionRow(AppIcons.EditInfo, "修改信息及封面") {
                            onOpenSongInfo(song)
                            onDismiss()
                        }
                        LocalActionRow(AppIcons.ShareFile, "分享本地文件") { shareLocalFile() }
                        LocalActionRow(AppIcons.Delete, "删除") {
                            deleteLocalFileToo = false
                            showLocalDeleteConfirm = true
                        }
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> "%.2f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun SongInfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp),
        )
        Text(
            text = value,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 本地歌曲「关于」弹窗：播放界面与列表单曲弹窗共用，保证样式与信息项完全一致。 */
@Composable
private fun LocalQualityInfoDialog(
    song: Song,
    qualityInfo: AudioQualityInfo?,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color.White,
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(top = 26.dp, bottom = 18.dp),
            ) {
                Text(
                    text = stringResource(R.string.quality_info),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1A1A1A),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = song.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1A1A1A),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val size = song.fileSize.takeIf { it > 0L }
                        ?: runCatching { File(song.filePath).length() }.getOrDefault(0L)
                    QualityInfoRow("文件大小", if (size > 0L) formatBytes(size) else "未知", onWhite = true)
                    val info = qualityInfo
                    if (info == null) {
                        Text(stringResource(R.string.quality_reading), fontSize = 13.sp, color = Color(0xFF8A8A8A))
                    } else {
                        QualityInfoRow(stringResource(R.string.quality_level), info.qualityLabel, onWhite = true)
                        QualityInfoRow(stringResource(R.string.quality_params), info.detail, onWhite = true)
                        QualityInfoRow(stringResource(R.string.quality_read_from), info.source, onWhite = true)
                    }
                }
                Spacer(Modifier.height(22.dp))
                CapsuleTextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1A1A1A)),
                ) {
                    Text(stringResource(R.string.close), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun QualityInfoRow(label: String, value: String, onWhite: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            fontSize = if (onWhite) 13.sp else 12.sp,
            color = if (onWhite) Color(0xFF8A8A8A) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(if (onWhite) 72.dp else 64.dp),
        )
        Text(
            text = value,
            fontSize = 13.sp,
            color = if (onWhite) Color(0xFF1A1A1A) else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ActionsGridButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color? = null,
    width: androidx.compose.ui.unit.Dp = 52.dp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val iconTint = tint ?: colors.onSurface
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
    ) {
        Surface(
            color = if (tint != null) tint.copy(alpha = 0.18f) else colors.surfaceVariant,
            shape = RoundedCornerShape(10.dp),
        ) {
            Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 10.sp, color = colors.onSurface)
    }
}

@Composable
private fun ActionsSettingRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 13.sp, color = colors.onSurface, modifier = Modifier.weight(1f))
        if (value != null) {
            Text(value, fontSize = 13.sp, color = colors.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
        }
        if (trailing != null) {
            trailing()
        } else {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 本地歌曲操作行：对齐样版的细描边图标 + 文字，无右侧箭头。 */
@Composable
private fun LocalActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 14.sp, color = colors.onSurface)
    }
}

/** 手动换源弹窗：列出跨源同平台 + 跨平台候选，点选后替换当前播放。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceSwitchSheet(
    song: Song,
    candidates: List<CrossSourceResolver.Candidate>,
    loading: Boolean,
    onDismiss: () -> Unit,
    onPick: (CrossSourceResolver.Candidate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.SwapHoriz, contentDescription = null, tint = Brand, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("换源播放", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Text(
                        "${song.title} · ${song.artist}",
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(12.dp))
            when {
                loading -> {
                    Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Brand)
                    }
                }
                candidates.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        Text("没有可用的换源", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                }
                else -> {
                    val pluginCandidates = candidates.filter { it.strategy == CrossSourceResolver.STRATEGY_PLUGIN }
                    val sourceCandidates = candidates.filter { it.strategy == CrossSourceResolver.STRATEGY_SOURCE }
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        if (pluginCandidates.isNotEmpty()) {
                            Text("同平台其他音源", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp))
                            pluginCandidates.forEach { candidate ->
                                SourceCandidateRow(candidate, onPick)
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        if (sourceCandidates.isNotEmpty()) {
                            Text("其他平台", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp))
                            sourceCandidates.forEach { candidate ->
                                SourceCandidateRow(candidate, onPick)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceCandidateRow(
    candidate: CrossSourceResolver.Candidate,
    onPick: (CrossSourceResolver.Candidate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isSource = candidate.strategy == CrossSourceResolver.STRATEGY_SOURCE
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onPick(candidate) }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.MusicNote, contentDescription = null, tint = Brand, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                if (isSource) candidate.song.title else candidate.label,
                fontSize = 13.sp,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isSource) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 跨平台候选：歌手前的品牌色平台标签胶囊（小号）
                    val providerId = candidate.song.providerId
                    Text(
                        PlatformNames.fullName(providerId),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .background(Color(PlatformNames.tagColor(providerId)), RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        candidate.song.artist,
                        fontSize = 10.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}

/** 统一带胶囊背景的文字按钮，用于弹窗取消/确定/删除等操作。 */
@Composable
fun CapsuleTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(50),
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    content: @Composable RowScope.() -> Unit,
) {
    androidx.compose.material3.TextButton(
        onClick = onClick,
        modifier = modifier.background(
            color = if (enabled) Color(0xFFF2F4F7) else Color(0xFFECEEF1),
            shape = shape,
        ),
        enabled = enabled,
        shape = shape,
        colors = colors,
        content = content,
    )
}
