package com.cerulite.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import com.cerulite.music.ui.components.CapsuleTextButton
import com.cerulite.music.ui.components.LocalSongInfoScreen
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.cerulite.music.R
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.MvRepository
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.data.QualityLabel
import com.cerulite.music.data.PluginRankBoard
import com.cerulite.music.data.SourceUpdateSettings
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.plugin.v3.V3PluginUpdateRequest
import com.cerulite.music.data.plugin.v3.V3RuntimeState
import com.cerulite.music.data.plugin.v3.V3SandboxManager
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.components.DirectoryPickerChooser
import com.cerulite.music.ui.components.FileAccess
import com.cerulite.music.ui.components.MiniPlayer
import com.cerulite.music.ui.components.PickerTarget
import com.cerulite.music.ui.components.PlayerQueuePanel
import com.cerulite.music.ui.components.rememberDirectoryPickerController
import com.cerulite.music.ui.components.PluginUpdateDialog
import com.cerulite.music.ui.components.SongListItemActionsDialog
import com.cerulite.music.ui.components.rememberSongs
import com.cerulite.music.ui.screens.*
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.util.AppToast
import com.cerulite.music.util.ToastAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 悬浮迷你播放器高度：封面 44dp + 上下 padding 16dp + 进度条 3dp
val MiniPlayerHeight = 63.dp

private data class NavItem(val icon: ImageVector, val labelRes: Int)
private data class PlaylistTarget(
    val pluginId: String,
    val providerId: String,
    val id: String,
    val title: String,
    val cover: String?,
    val isRank: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CeruLiteApp() {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showPlayer by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showPlaylistSquare by remember { mutableStateOf(false) }
    var playlistTarget by remember { mutableStateOf<PlaylistTarget?>(null) }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val palette = AppTheme.palette
    LaunchedEffect(Unit) { PlayerSettings.getLyricMode(appContext) }
    var searchPlatformId by remember { mutableStateOf<String?>(null) }
    var showSourceConfig by remember { mutableStateOf(false) }
    var showDownloadManager by remember { mutableStateOf(false) }
    var showRanking by remember { mutableStateOf(false) }
    var showMoreSettings by remember { mutableStateOf(false) }
    var audioDspVisible by remember { mutableStateOf(false) }
    val hostActivity = androidx.activity.compose.LocalActivity.current
    LaunchedEffect(Unit) {
        if (hostActivity?.intent?.getBooleanExtra("open_more_settings", false) == true) {
            hostActivity.intent?.removeExtra("open_more_settings")
            showMoreSettings = true
        }
    }
    var showPlaybackCacheSettings by remember { mutableStateOf(false) }
    var showPersonalization by remember { mutableStateOf(false) }
    val cacheDirPicker = rememberDirectoryPickerController()
    var configPlugin by remember { mutableStateOf<com.cerulite.music.data.JsPlugin?>(null) }
    var showScanSettings by remember { mutableStateOf(false) }
    var showLocalSearch by remember { mutableStateOf(false) }
    var showSelection by remember { mutableStateOf(false) }
    var selectionSongs by remember { mutableStateOf<List<Song>?>(null) }
    var selectionAllowFileActions by remember { mutableStateOf(true) }
    var showFavorites by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    var showCommunity by remember { mutableStateOf(false) }
    var showMv by remember { mutableStateOf(false) }
    var mvInitialQuery by remember { mutableStateOf<String?>(null) }
    var activeMv by remember { mutableStateOf<MvRepository.MvItem?>(null) }
    fun openMvSearch(query: String? = null) {
        mvInitialQuery = query
        showMv = true
    }
    var pendingPlaylistId by remember { mutableStateOf<Long?>(null) }
    var actionSong by remember { mutableStateOf<Song?>(null) }
    // 仅「歌单」页自建歌单详情内点更多时非空；用于显示「从歌单移除」并定位目标歌单
    var actionSongPlaylistId by remember { mutableStateOf<Long?>(null) }
    var playlistRefreshTick by remember { mutableIntStateOf(0) }
    fun openSongActions(song: Song, playlistId: Long? = null) {
        actionSong = song
        actionSongPlaylistId = playlistId
    }
    var editingSongInfo by remember { mutableStateOf<Song?>(null) }
    var pendingDownloadMismatch by remember { mutableStateOf<Triple<String, String, Int>?>(null) }
    var downloadMismatchContinuation by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var pendingPluginUpdate by remember { mutableStateOf<V3PluginUpdateRequest?>(null) }
    var pluginUpdating by remember { mutableStateOf(false) }
    // 应用级启动检测：按自动检查开关/间隔检查网络音源更新，发现即弹窗，无需进入音源管理页。
    var pendingSourceUpdates by remember { mutableStateOf<List<SourceUpdateSettings.PendingUpdate>>(emptyList()) }
    var sourceUpdateIndex by remember { mutableIntStateOf(0) }
    var sourceUpdating by remember { mutableStateOf(false) }
    val allSongsForSelection = rememberSongs()
    val playerSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        val handler: (ToastAction) -> Unit = { action ->
            when (action) {
                ToastAction.OPEN_DOWNLOADS -> {
                    showPlayer = false
                    showDownloadManager = true
                }
            }
        }
        AppToast.registerActionHandler(handler)
        onDispose { AppToast.unregisterActionHandler(handler) }
    }

    LaunchedEffect(Unit) {
        V3RuntimeState.pluginUpdateRequests.collect { request ->
            pendingPluginUpdate = request
        }
    }

    LaunchedEffect(Unit) {
        if (SourceUpdateSettings.shouldAutoCheck(appContext)) {
            val result = SourceUpdateSettings.checkUpdates(appContext)
            if (result.pendingCount > 0) {
                pendingSourceUpdates = SourceUpdateSettings.getPending(appContext)
                sourceUpdateIndex = 0
            }
        }
    }

    val navItems = listOf(
        NavItem(Icons.Filled.Explore, R.string.tab_discover),
        NavItem(Icons.AutoMirrored.Filled.QueueMusic, R.string.tab_playlists),
        NavItem(Icons.Filled.LibraryMusic, R.string.tab_library),
        NavItem(Icons.Filled.Person, R.string.tab_profile),
    )

    val playAll: (List<Song>, Int) -> Unit = { songs, index ->
        com.cerulite.music.util.AppLogger.debug(
            appContext,
            "CeruLiteApp",
            "播放全部入口 songs=${songs.size} index=$index first=${songs.firstOrNull()?.title}",
        )
        PlayerRepository.playAll(songs, index)
        showPlayer = true
    }
    val playOne: (Song) -> Unit = { song ->
        com.cerulite.music.util.AppLogger.debug(
            appContext,
            "CeruLiteApp",
            "单曲播放入口 id=${song.id} title=${song.title}",
        )
        PlayerRepository.playOne(song)
        showPlayer = true
    }
    val openPlaylist: (Long) -> Unit = { id ->
        showFavorites = false
        pendingPlaylistId = id
        selectedTab = 1
    }

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            Column(
                modifier = Modifier.background(palette.rootGradient.last()),
            ) {
                if (!showSearch && !showDownloadManager && !showRanking && !showMoreSettings && !showPlaybackCacheSettings && !showPersonalization && !showSourceConfig && !showLocalSearch && !showFavorites && !showHistory && !showBackup && !showCommunity && !showMv && activeMv == null && !showSelection && configPlugin == null && playlistTarget == null && editingSongInfo == null) {
                    CompactNavigationBar(
                        items = navItems,
                        selectedIndex = selectedTab,
                        onSelect = { index ->
                            selectedTab = index
                            showPlaylistSquare = false
                        },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = palette.rootGradient,
                        startY = 0f,
                        endY = 900f,
                    )
                ),
        ) {
            if (palette.showAmbientGlow) {
                Box(
                    modifier = Modifier
                        .size(260.dp)
                        .offset(x = (-60).dp, y = (-90).dp)
                        .clip(CircleShape)
                        .background(Color(0xFF4F7CFF).copy(alpha = 0.18f))
                        .blur(80.dp),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(280.dp)
                        .offset(x = 70.dp, y = (-40).dp)
                        .clip(CircleShape)
                        .background(Color(0xFFA855F7).copy(alpha = 0.20f))
                        .blur(80.dp),
                )
            }
            if (editingSongInfo != null) {
                LocalSongInfoScreen(
                    song = editingSongInfo!!,
                    onBack = { editingSongInfo = null },
                    onSaved = { MusicRepository.scanAsync(appContext) },
                )
            } else if (showSelection) {
                // 批量操作优先级需高于在线歌单详情（playlistTarget）：
                // 否则在线歌单点「批量操作」时仍停留在歌单页，必须关闭歌单才看得到选择界面。
                // 关闭时不清 playlistTarget，可自然返回原歌单详情。
                SelectionScreen(
                    songs = selectionSongs ?: allSongsForSelection,
                    allowFileActions = selectionAllowFileActions,
                    onClose = {
                        showSelection = false
                        selectionSongs = null
                    },
                )
            } else if (playlistTarget != null) {
                val target = playlistTarget!!
                PlaylistDetailScreen(
                    pluginId = target.pluginId,
                    providerId = target.providerId,
                    playlistId = target.id,
                    fallbackTitle = target.title,
                    fallbackCover = target.cover,
                    isRank = target.isRank,
                    onBack = { playlistTarget = null },
                    onPlayAll = { songs, index -> playAll(songs, index) },
                    onPlayOne = playOne,
                    onSongMoreClick = { openSongActions(it) },
                    onBatchOperate = { songs ->
                        selectionSongs = songs
                        selectionAllowFileActions = false
                        showSelection = true
                    },
                )
            } else if (showPlaylistSquare) {
                PlaylistSquareScreen(
                    onBack = { showPlaylistSquare = false },
                    onPlaylistClick = { pluginId, providerId, id, title, cover ->
                        playlistTarget = PlaylistTarget(pluginId, providerId, id, title, cover)
                    },
                )
            } else if (showSearch) {
                SearchScreen(
                    onBack = { showSearch = false },
                    onPlayAll = { songs, index ->
                        showSearch = false
                        playAll(songs, index)
                    },
                    onPlayOne = { song ->
                        showSearch = false
                        playOne(song)
                    },
                    onSongMoreClick = { openSongActions(it) },
                    initialPlatformId = searchPlatformId,
                )
            } else if (showDownloadManager) {
                DownloadManagerScreen(onBack = { showDownloadManager = false })
            } else if (showRanking) {
                RankingScreen(
                    onBack = { showRanking = false },
                    onBoardClick = { board ->
                        playlistTarget = PlaylistTarget(
                            board.pluginId,
                            board.providerId,
                            board.id,
                            board.name,
                            board.artworkUrl,
                            isRank = true,
                        )
                    },
                )
            } else if (showPlaybackCacheSettings) {
                PlaybackCacheSettingsScreen(
                    onBack = { showPlaybackCacheSettings = false },
                    onOpenDirectoryPicker = { cacheDirPicker.pick() },
                )
            } else if (showPersonalization) {
                PersonalizationScreen(onBack = { showPersonalization = false })
            } else if (showMoreSettings) {
                MoreSettingsScreen(
                    onBack = {
                        showMoreSettings = false
                        audioDspVisible = false
                    },
                    onOpenPlaybackCacheSettings = { showPlaybackCacheSettings = true },
                    onAudioDspVisibilityChange = { audioDspVisible = it },
                )
            } else if (configPlugin != null) {
                PluginConfigScreen(
                    plugin = configPlugin!!,
                    onBack = { configPlugin = null },
                )
            } else if (showSourceConfig) {
                SourceConfigScreen(
                    onBack = { showSourceConfig = false },
                    onOpenConfig = { configPlugin = it },
                )
            } else if (showLocalSearch) {
                LocalSearchScreen(
                    onBack = { showLocalSearch = false },
                    onPlayAll = { songs, index ->
                        showLocalSearch = false
                        playAll(songs, index)
                    },
                    onPlayOne = { song ->
                        showLocalSearch = false
                        playOne(song)
                    },
                    onSongMoreClick = { openSongActions(it) },
                )
            } else if (showCommunity) {
                CommunityScreen(
                    onBack = { showCommunity = false },
                    onPlaySong = { id ->
                        SongRegistry.find(id)?.let { playOne(it) }
                    },
                )
            } else if (showMv) {
                MvScreen(
                    onBack = { showMv = false },
                    onPlayMv = { activeMv = it },
                    initialQuery = mvInitialQuery,
                )
            } else if (showBackup) {
                BackupScreen(onBack = { showBackup = false })
            } else if (showHistory) {
                HistoryScreen(
                    onBack = { showHistory = false },
                    onPlayAll = { songs, index -> playAll(songs, index) },
                    onPlayOne = playOne,
                    onSongMoreClick = { openSongActions(it) },
                )
            } else if (showFavorites) {
                FavoritesScreen(
                    onBack = { showFavorites = false },
                    onPlayAll = { songs, index -> playAll(songs, index) },
                    onPlayOne = playOne,
                    onSongMoreClick = { openSongActions(it) },
                    onOpenPlaylist = { openPlaylist(it) },
                )
            } else {
                when (selectedTab) {
                    0 -> DiscoverScreen(
                        onSearchClick = { platformId ->
                            searchPlatformId = platformId
                            showSearch = true
                        },
                        onDownloadClick = { showDownloadManager = true },
                        onRankingClick = { showRanking = true },
                        onViewAllPlaylists = { showPlaylistSquare = true },
                        onCommunityClick = { showCommunity = true },
                        onPlaylistClick = { openPlaylist(it.id) },
                        onPluginPlaylistClick = { pluginId, providerId, id, title, cover ->
                            playlistTarget = PlaylistTarget(pluginId, providerId, id, title, cover)
                        },
                        onRankBoardClick = { board ->
                            playlistTarget = PlaylistTarget(
                                board.pluginId,
                                board.providerId,
                                board.id,
                                board.name,
                                board.artworkUrl,
                                isRank = true,
                            )
                        },
                        onPlayAll = playAll,
                        onPlayOne = playOne,
                        onSongMoreClick = { openSongActions(it) },
                        onHistoryClick = { showHistory = true },
                        onMvClick = { openMvSearch() },
                        onOpenSourceConfig = { showSourceConfig = true },
                    )
                    1 -> PlaylistsScreen(
                        initialPlaylistId = pendingPlaylistId,
                        onPlaylistOpened = { pendingPlaylistId = null },
                        onPlayAll = playAll,
                        onPlayOne = playOne,
                        onSongMoreClick = { openSongActions(it) },
                        onSongMoreInPlaylist = { song, playlistId -> openSongActions(song, playlistId) },
                        extraRefreshKey = playlistRefreshTick,
                        onBatchOperate = { songs ->
                            selectionSongs = songs
                            selectionAllowFileActions = true
                            showSelection = true
                        },
                    )
                    2 -> LibraryScreen(
                        onPlayAll = playAll,
                        onPlayOne = playOne,
                        onSongMoreClick = { openSongActions(it) },
                        onScanSettingsClick = { showScanSettings = true },
                        onSearchClick = { showLocalSearch = true },
                        onSelectionClick = {
                            selectionSongs = null
                            selectionAllowFileActions = true
                            showSelection = true
                        },
                    )
                    3 -> ProfileScreen(
                        onOpenFavorites = { showFavorites = true },
                        onOpenLocal = { selectedTab = 2 },
                        onOpenPlaylists = { selectedTab = 1 },
                        onOpenHistory = { showHistory = true },
                        onOpenBackup = { showBackup = true },
                        onOpenSourceConfig = { showSourceConfig = true },
                        onOpenMoreSettings = { showMoreSettings = true },
                        onOpenPersonalization = { showPersonalization = true },
                    )
                }
            }
            // 半透明迷你播放器悬浮在内容之上，可透出后面滚动的列表/卡片文字；
            // 均衡器与音效页不显示迷你播放器
            if (!audioDspVisible && activeMv == null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                ) {
                    MiniPlayer(
                        onClick = { showPlayer = true },
                        onTogglePlay = { PlayerRepository.togglePlay() },
                        onQueue = { showQueueSheet = true },
                    )
                }
            }
        }
    }

    // 全屏 MV 播放页覆盖整个应用（含导航栏与迷你播放器），并在退出后恢复音乐播放。
    activeMv?.let { mv ->
        MvPlayerScreen(item = mv, onBack = { activeMv = null })
    }

    val closePlayer: () -> Unit = {
        scope.launch {
            playerSheetState.hide()
            showPlayer = false
        }
    }

    DirectoryPickerChooser(
        controller = cacheDirPicker,
        target = PickerTarget.DIRECTORY,
        initialPath = PlayerSettings.getPlaybackCachePath(appContext).ifBlank { "/storage/emulated/0" },
    ) { result ->
        val path = result.path ?: result.uri?.let { FileAccess.uriToPath(appContext, it) }
        if (path != null) {
            PlayerSettings.setPlaybackCachePath(appContext, path)
            AppToast.show(appContext, "缓存目录已选择，重启后生效", AppToast.SHORT)
        } else {
            AppToast.show(appContext, "无法识别所选目录", AppToast.SHORT)
        }
    }

    if (showScanSettings) {
        ModalBottomSheet(
            onDismissRequest = { showScanSettings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            containerColor = MaterialTheme.colorScheme.background,
            dragHandle = null,
        ) {
            ScanSettingsScreen(onBack = { showScanSettings = false })
        }
    }


    if (showPlayer) {
        ModalBottomSheet(
            onDismissRequest = closePlayer,
            sheetState = playerSheetState,
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            containerColor = Color.Transparent,
            shape = RoundedCornerShape(0.dp),
            dragHandle = null,
        ) {
            PlayerSheet(
                onClose = closePlayer,
                onOpenSongInfo = { info ->
                    closePlayer()
                    editingSongInfo = info
                },
            )
        }
    }

    // 不在播放界面时点播放列表：直接弹出队列面板，不先打开完整播放页
    if (showQueueSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            containerColor = Color.Transparent,
            shape = RoundedCornerShape(0.dp),
            dragHandle = null,
        ) {
            val queueSnapshot by PlayerRepository.state.observeAsState(PlayerRepository.Snapshot())
            val queueSongs = remember(queueSnapshot.queueSongs, queueSnapshot.mediaId) {
                if (queueSnapshot.queueSongs.isNotEmpty()) {
                    queueSnapshot.queueSongs
                } else {
                    listOfNotNull(queueSnapshot.mediaId?.toLongOrNull()?.let { SongRegistry.find(it) })
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.18f))
                        .clickable { showQueueSheet = false },
                )
                PlayerQueuePanel(
                    songs = queueSongs,
                    currentIndex = queueSnapshot.currentIndex,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(0.62f),
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    onJump = { PlayerRepository.jumpTo(it) },
                    onRemove = { PlayerRepository.removeFromQueue(it) },
                    onClear = {
                        PlayerRepository.clearQueue()
                        showQueueSheet = false
                    },
                    onClose = { showQueueSheet = false },
                )
            }
        }
    }

    SongListItemActionsDialog(
        song = actionSong,
        onDismiss = {
            actionSong = null
            actionSongPlaylistId = null
        },
        onOpenSongInfo = { editingSongInfo = it },
        onSearchMv = { song ->
            val keyword = listOfNotNull(song.title.takeIf { it.isNotBlank() }, song.artist.takeIf { it.isNotBlank() })
                .joinToString(" ")
            openMvSearch(keyword)
        },
        onRemoveFromPlaylist = actionSongPlaylistId?.let { playlistId ->
            {
                val target = actionSong
                if (target != null) {
                    PlaylistStore(appContext).remove(playlistId, target.id)
                    playlistRefreshTick++
                    AppToast.show(appContext, "已从歌单移除", AppToast.SHORT)
                }
            }
        },
        onDownloadFormatMismatch = { requested, actual, kbps ->
            val deferred = CompletableDeferred<Boolean>()
            withContext(Dispatchers.Main) {
                downloadMismatchContinuation = deferred
                pendingDownloadMismatch = Triple(requested, actual, kbps)
            }
            deferred.await()
        },
    )

    pendingDownloadMismatch?.let { (requestedQuality, actualExtension, actualKbps) ->
        AlertDialog(
            onDismissRequest = {
                downloadMismatchContinuation?.complete(false)
                downloadMismatchContinuation = null
                pendingDownloadMismatch = null
            },
            title = { Text("音质格式不一致") },
            text = {
                Text(
                    text = "请求音质：${QualityLabel.of(requestedQuality)}\n" +
                        "实际返回：${formatDownloadExtensionLabel(actualExtension)}" +
                        if (actualKbps > 0) "（约 ${actualKbps} kbps）" else "" +
                        "\n\n是否继续下载？",
                )
            },
            confirmButton = {
                CapsuleTextButton(onClick = {
                    downloadMismatchContinuation?.complete(true)
                    downloadMismatchContinuation = null
                    pendingDownloadMismatch = null
                }) { Text("继续下载") }
            },
            dismissButton = {
                CapsuleTextButton(onClick = {
                    downloadMismatchContinuation?.complete(false)
                    downloadMismatchContinuation = null
                    pendingDownloadMismatch = null
                }) { Text("取消下载") }
            },
        )
    }

    pendingPluginUpdate?.let { request ->
        val plugin = JsPluginRepository.all(appContext).firstOrNull { it.id == request.pluginId }
        val pluginName = plugin?.name ?: "插件"
        val currentVersion = plugin?.version?.takeIf { it.isNotBlank() } ?: "未知"
        PluginUpdateDialog(
            pluginName = pluginName,
            currentVersion = currentVersion,
            newVersion = request.version,
            notes = request.notes,
            updating = pluginUpdating,
            onDismiss = {
                // 与电脑端一致：仅在进程内去重（dispatcher 的 seenPluginUpdates），
                // 不写持久化标记，重启 APP 后同一版本仍会再次提示。
                pendingPluginUpdate = null
            },
            onUpdate = {
                pluginUpdating = true
                scope.launch {
                    // 第一步：下载并覆盖插件文件。
                    val downloadResult = runCatching {
                        JsPluginRepository.importUrl(appContext, request.url)
                    }
                    val message = downloadResult.fold(
                        onSuccess = { updated ->
                            // 第二步：重建沙箱让新代码立即生效。新版本若依赖宿主
                            // 尚未提供的能力会激活失败，此时文件已更新，重启即可。
                            val reloadResult = runCatching {
                                V3SandboxManager.destroy(request.pluginId)
                                if (updated.enabled && updated.isV3) {
                                    JsPluginRepository.activateV3(appContext, updated)
                                }
                            }
                            val failure = reloadResult.exceptionOrNull()
                            if (failure == null) {
                                "插件已更新到 v${updated.version}，已重新加载"
                            } else {
                                "插件已更新到 v${updated.version}，但当前版本暂不兼容，重启APP后重试"
                            }
                        },
                        onFailure = { "插件下载失败：${it.message ?: "未知错误"}" },
                    )
                    pluginUpdating = false
                    pendingPluginUpdate = null
                    AppToast.show(appContext, message, AppToast.LONG)
                }
            },
        )
    }

    val currentSourceUpdate = pendingSourceUpdates.getOrNull(sourceUpdateIndex)
    if (currentSourceUpdate != null && pendingPluginUpdate == null) {
        PluginUpdateDialog(
            pluginName = currentSourceUpdate.name,
            currentVersion = currentSourceUpdate.currentVersion,
            newVersion = currentSourceUpdate.newVersion,
            notes = "",
            updating = sourceUpdating,
            onDismiss = {
                // 与插件主动更新弹窗一致：仅进程内关闭，不写忽略标记，重启仍会提示。
                if (sourceUpdateIndex + 1 < pendingSourceUpdates.size) sourceUpdateIndex++
                else pendingSourceUpdates = emptyList()
            },
            onUpdate = {
                sourceUpdating = true
                scope.launch {
                    val result = runCatching {
                        SourceUpdateSettings.applyUpdate(appContext, currentSourceUpdate)
                    }
                    result.onSuccess {
                        val updated = JsPluginRepository.all(appContext)
                            .firstOrNull { it.id == currentSourceUpdate.pluginId }
                        if (updated != null) {
                            V3SandboxManager.destroy(updated.id)
                            if (updated.enabled && updated.isV3) {
                                JsPluginRepository.activateV3(appContext, updated)
                            }
                        }
                    }
                    sourceUpdating = false
                    pendingSourceUpdates = SourceUpdateSettings.getPending(appContext)
                    sourceUpdateIndex = 0
                    val message = result.fold(
                        onSuccess = { "插件已更新到 v${currentSourceUpdate.newVersion}" },
                        onFailure = { "插件更新失败：${it.message ?: "未知错误"}" },
                    )
                    AppToast.show(appContext, message, AppToast.LONG)
                }
            },
        )
    }
}

@Composable
private fun CompactNavigationBar(
    items: List<NavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val palette = AppTheme.palette
    val styled = palette.style != com.cerulite.music.data.AppStyle.ORIGINAL
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (styled) palette.navContainer else colors.surfaceContainer,
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val tint = if (selected) {
                    if (styled) palette.navSelectedText else colors.primary
                } else {
                    if (styled) palette.navUnselectedText else colors.onSurfaceVariant
                }
                val itemModifier = if (styled && selected && palette.navSelectedGradient != null) {
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.horizontalGradient(palette.navSelectedGradient))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                } else {
                    Modifier.padding(vertical = 6.dp)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(index) }
                        .then(itemModifier),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(item.labelRes),
                        color = tint,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun formatDownloadExtensionLabel(extension: String): String = when (extension.lowercase()) {
    "mp3" -> "MP3"
    "flac" -> "FLAC"
    "wav" -> "WAV"
    "ape" -> "APE"
    "m4a" -> "M4A / AAC"
    "alac" -> "ALAC"
    "ogg" -> "OGG"
    "opus" -> "Opus"
    "wma" -> "WMA"
    "dsf", "dff" -> "DSD"
    else -> extension.uppercase()
}
