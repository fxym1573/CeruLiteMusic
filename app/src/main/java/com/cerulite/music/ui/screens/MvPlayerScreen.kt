package com.cerulite.music.ui.screens

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cerulite.music.data.DownloadCancelledException
import com.cerulite.music.data.DownloadSettings
import com.cerulite.music.data.DownloadStatus
import com.cerulite.music.data.DownloadStore
import com.cerulite.music.data.DownloadTask
import com.cerulite.music.data.MvDownloadExecutor
import com.cerulite.music.data.mv.MvContract
import com.cerulite.music.data.mv.MvItem
import com.cerulite.music.data.mv.MvManager
import com.cerulite.music.data.mv.MvQuality
import com.cerulite.music.data.mv.MvStore
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.AppToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 在线 MV 全屏播放页：使用独立于音乐服务的 ExoPlayer 实例，避免污染音乐队列/歌词/DSP。
 * 进入时若音乐正在播放则暂停，退出后恢复。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MvPlayerScreen(
    item: MvItem,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var wasMusicPlaying by remember { mutableStateOf(false) }
    var isFavorite by remember { mutableStateOf(MvStore.isFavorite(context, item.key)) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var qualities by remember { mutableStateOf<List<MvQuality>>(emptyList()) }
    var channelLabel by remember { mutableStateOf(item.sourceKey) }
    var selectedQuality by remember { mutableStateOf(MvStore.getQuality(context)) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var downloadQuality by remember { mutableStateOf(MvStore.getQuality(context)) }
    var reloadTick by remember { mutableIntStateOf(0) }

    val dataSourceFactory = remember {
        DefaultHttpDataSource.Factory()
            .setUserAgent(MvContract.DEFAULT_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
    }
    val exoPlayer = remember(dataSourceFactory) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(context).setDataSourceFactory(dataSourceFactory),
            )
            .build()
            .apply {
                playWhenReady = true
                repeatMode = Player.REPEAT_MODE_OFF
            }
    }

    DisposableEffect(Unit) {
        wasMusicPlaying = PlayerRepository.isCurrentlyPlaying()
        if (wasMusicPlaying) PlayerRepository.pause()
        onDispose {
            exoPlayer.release()
            if (wasMusicPlaying) PlayerRepository.resume()
        }
    }

    suspend fun loadPlayUrl(qualityName: String?, keepPositionMs: Long = 0L) {
        loading = true
        errorMessage = null
        try {
            val list = withContext(Dispatchers.IO) { MvManager.qualities(context, item) }
            qualities = list
            // 偏好画质不可用时回退到最低可用画质，与默认「标清」策略一致。
            val preferred = qualityName?.takeIf { name -> list.any { it.name == name } }
                ?: list.lastOrNull()?.name
            val chosen = preferred ?: MvStore.getQuality(context)
            selectedQuality = chosen
            val stream = withContext(Dispatchers.IO) {
                MvManager.resolve(context, item, chosen, list)
            }
            if (stream == null) {
                errorMessage = "无法获取 MV 播放地址，请稍后重试"
                exoPlayer.stop()
                return
            }
            withContext(Dispatchers.Main) {
                dataSourceFactory.setUserAgent(stream.headers["User-Agent"] ?: MvContract.DEFAULT_USER_AGENT)
                dataSourceFactory.setDefaultRequestProperties(stream.headers)
                exoPlayer.setMediaItem(MediaItem.fromUri(stream.url))
                exoPlayer.prepare()
                if (keepPositionMs > 0L) exoPlayer.seekTo(keepPositionMs)
                exoPlayer.play()
            }
            MvStore.addHistory(context, item)
        } catch (e: Exception) {
            AppLogger.error("MvPlayerScreen", "加载 MV 失败 ${item.title}", e)
            errorMessage = e.message?.takeIf { it.isNotBlank() } ?: "加载 MV 失败"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(item.key, reloadTick) {
        channelLabel = MvManager.channels(context)
            .firstOrNull { it.key == item.sourceKey && (item.pluginId.isBlank() || it.pluginId == item.pluginId) }?.lineName
            ?: item.sourceKey
        loadPlayUrl(MvStore.getQuality(context))
    }

    fun startDownload(qualityName: String) {
        val task = DownloadTask(
            songId = -1L,
            title = item.title,
            artist = item.artist.orEmpty(),
            quality = qualityName,
            status = DownloadStatus.QUEUED,
            isMv = true,
        )
        DownloadStore.markStarted(task.id)
        DownloadStore.upsert(context, task)
        AppToast.show(context, "开始下载 MV（$qualityName）", AppToast.SHORT)
        DownloadStore.workScope.launch {
            val base = task.copy(status = DownloadStatus.DOWNLOADING)
            DownloadStore.upsert(context, base)
            try {
                val list = if (qualities.isNotEmpty()) qualities else MvManager.qualities(context, item)
                val stream = MvManager.resolve(context, item, qualityName, list)
                    ?: throw IllegalStateException("无法获取 MV 下载链接")
                val result = MvDownloadExecutor.download(
                    context = context,
                    item = item,
                    qualityName = qualityName,
                    url = stream.url,
                    headers = stream.headers,
                    onProgress = { downloaded, total, speed ->
                        val progress = if (total > 0L) (downloaded * 100 / total).toInt().coerceIn(0, 99) else 0
                        DownloadStore.upsert(
                            context,
                            base.copy(downloadedBytes = downloaded, totalBytes = total, speedBps = speed, progress = progress),
                        )
                    },
                    isCancelled = { DownloadStore.isCancelled(task.id) },
                )
                DownloadStore.upsert(
                    context,
                    base.copy(
                        status = DownloadStatus.SUCCESS,
                        displayName = result.displayName,
                        uri = result.uri?.toString().orEmpty(),
                        downloadedBytes = result.bytes,
                        totalBytes = result.bytes,
                        speedBps = 0L,
                        progress = 100,
                    ),
                )
                AppToast.show(context, "MV 下载成功", AppToast.SHORT)
            } catch (e: DownloadCancelledException) {
                // 任务已被用户删除，DownloadStore 会拦截后续写回。
            } catch (e: Exception) {
                AppLogger.error("MvPlayerScreen", "MV 下载失败 ${item.title} ($qualityName)", e)
                DownloadStore.upsert(
                    context,
                    base.copy(status = DownloadStatus.FAILED, message = e.message.orEmpty(), speedBps = 0L),
                )
                AppToast.show(context, "MV 下载失败：${e.message ?: "请稍后重试"}", AppToast.SHORT)
            }
        }
    }

    // 留出系统状态栏与导航栏安全区：targetSdk 36 默认 edge-to-edge，
    // 不加 padding 时顶部返回/清晰度等按钮会顶进状态栏被系统手势拦截，底部播放控制条也会被导航条挡住。
    // padding 放在 background 之前，状态栏区域透出下层主题背景，保证状态栏图标颜色仍可辨识。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .background(Color.Black),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    player = exoPlayer
                    useController = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    controllerShowTimeoutMs = 3500
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                }
            },
        )

        // 顶部标题栏：渐变遮罩保证在亮色 MV 画面上仍可辨识。
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)
                    )
                )
                .padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull(item.artist, channelLabel).joinToString(" · "),
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF0F5C66))
                        .clickable { showQualityDialog = true }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "清晰度",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                IconButton(onClick = {
                    isFavorite = MvStore.toggleFavorite(context, item)
                    AppToast.show(context, if (isFavorite) "已收藏 MV" else "已取消收藏", AppToast.SHORT)
                }) {
                    Icon(
                        if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = "收藏",
                        tint = if (isFavorite) Color(0xFFFF6B81) else Color.White,
                    )
                }
                IconButton(onClick = {
                    downloadQuality = selectedQuality.takeIf { name -> qualities.any { it.name == name } }
                        ?: qualities.lastOrNull()?.name
                        ?: MvStore.getQuality(context)
                    showDownloadDialog = true
                }) {
                    Icon(Icons.Filled.Download, contentDescription = "下载 MV", tint = Color.White)
                }
            }
        }

        if (loading || errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (loading) 0.35f else 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    CircularProgressIndicator(color = Color.White)
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            color = Color.White,
                            fontSize = 14.sp,
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White.copy(alpha = 0.16f))
                                .clickable { reloadTick++ }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Text("重试", color = Color.White, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }

    if (showQualityDialog) {
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            title = { Text("选择清晰度") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (qualities.isEmpty()) {
                        Text(
                            text = "暂无可用画质信息",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 14.sp,
                        )
                    } else {
                        qualities.forEach { quality ->
                            val selected = quality.name == selectedQuality
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        else Color.Transparent
                                    )
                                    .clickable {
                                        showQualityDialog = false
                                        if (quality.name != selectedQuality) {
                                            MvStore.setQuality(context, quality.name)
                                            val pos = exoPlayer.currentPosition
                                            scope.launch { loadPlayUrl(quality.name, pos) }
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = quality.name,
                                    fontSize = 15.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!quality.sizeText.isNullOrBlank()) {
                                    Text(
                                        text = quality.sizeText,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .padding(start = 10.dp)
                                            .size(18.dp),
                                    )
                                } else {
                                    Spacer(Modifier.size(28.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQualityDialog = false }) { Text("关闭") }
            },
        )
    }

    if (showDownloadDialog) {
        AlertDialog(
            onDismissRequest = { showDownloadDialog = false },
            title = { Text("下载 MV") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (qualities.isEmpty()) {
                        Text(
                            text = "暂无可用画质信息",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 14.sp,
                        )
                    } else {
                        Text(
                            text = run {
                                val settings = DownloadSettings.get(context)
                                val dir = if (settings.dirUri.isNotBlank()) settings.dirLabel else "Download/CeruLiteMusic/mv"
                                "选择清晰度（下载到 $dir）"
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        qualities.forEach { quality ->
                            val selected = quality.name == downloadQuality
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        else Color.Transparent
                                    )
                                    .clickable { downloadQuality = quality.name }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = quality.name,
                                    fontSize = 15.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!quality.sizeText.isNullOrBlank()) {
                                    Text(
                                        text = quality.sizeText,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(start = 10.dp).size(18.dp),
                                    )
                                } else {
                                    Spacer(Modifier.size(28.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = qualities.isNotEmpty(),
                    onClick = {
                        showDownloadDialog = false
                        startDownload(downloadQuality)
                    },
                ) { Text("下载") }
            },
            dismissButton = {
                TextButton(onClick = { showDownloadDialog = false }) { Text("取消") }
            },
        )
    }
}
