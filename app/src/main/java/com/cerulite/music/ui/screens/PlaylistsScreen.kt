package com.cerulite.music.ui.screens

import com.cerulite.music.util.AppToast

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import coil.compose.AsyncImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import com.cerulite.music.ui.theme.AppIcons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cerulite.music.R
import com.cerulite.music.data.BackupManager
import com.cerulite.music.data.ExternalBackupKind
import com.cerulite.music.data.ExternalBackupPlaylist
import com.cerulite.music.data.ExternalPlaylistBackup
import com.cerulite.music.data.FavoritePlaylistStore
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.Playlist
import com.cerulite.music.data.PlaylistImporter
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSortMode
import com.cerulite.music.data.SongSource
import com.cerulite.music.data.plugin.v3.BuiltinPlaylistImporter
import com.cerulite.music.data.plugin.v3.V3ImporterRegistry
import com.cerulite.music.data.plugin.v3.V3RuntimeState
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.components.SongRow
import com.cerulite.music.ui.components.rememberSongs
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.BrandDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class PlatformImportOption(
    val key: String,
    val pluginId: String,
    val importerId: String,
    val providerId: String,
    val title: String,
    val description: String,
    val placeholder: String,
    val instructions: List<String>,
    val examples: List<Pair<String, String>>,
    val pluginName: String,
    val builtin: Boolean = false,
)

private val playlistCategories = listOf(
    R.string.playlist_cat_all,
    R.string.playlist_cat_self,
    R.string.playlist_cat_xiaoyun,
    R.string.playlist_cat_xiaowo,
    R.string.playlist_cat_xiaoq,
    R.string.playlist_cat_xiaogou,
    R.string.playlist_cat_qishui,
    R.string.playlist_cat_bili,
)

// 与 playlistCategories 一一对应；综合/自建不绑定平台。
private val playlistCategoryProviders = listOf(null, null, "wy", "kw", "tx", "kg", "qs", "bili")

/** 歌单分类下拉选项持久化；默认「综合」（索引 0）。 */
private object PlaylistCategoryPrefs {
    private const val PREF_NAME = "cerulite_playlist_category"
    private const val KEY_SELECTED = "selected_category"
    private const val DEFAULT = 0

    fun read(context: Context): Int =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SELECTED, DEFAULT)
            .coerceIn(playlistCategories.indices)

    fun write(context: Context, index: Int) {
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_SELECTED, index.coerceIn(playlistCategories.indices)).apply()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(
    initialPlaylistId: Long?,
    onPlaylistOpened: () -> Unit,
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    onBatchOperate: (List<Song>) -> Unit = {},
    /** 歌单详情内的单曲「更多」回调，附带上歌单 ID，用于支持从歌单移除在线单曲。 */
    onSongMoreInPlaylist: ((Song, Long) -> Unit)? = null,
    /** 外部（如单曲弹窗移除歌曲）触发的歌单内容刷新计数。 */
    extraRefreshKey: Int = 0,
) {
    val context = LocalContext.current
    val store = remember { PlaylistStore(context) }
    val songs = rememberSongs()
    var refreshKey by remember { mutableIntStateOf(0) }
    val effectiveRefreshKey = refreshKey + extraRefreshKey
    var detailId by remember { mutableStateOf<Long?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(TextFieldValue("")) }
    var pendingDeleteId by remember { mutableStateOf<Long?>(null) }
    var pendingRenameId by remember { mutableStateOf<Long?>(null) }
    var renameName by remember { mutableStateOf(TextFieldValue("")) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableIntStateOf(PlaylistCategoryPrefs.read(context)) }
    var categoryExpanded by remember { mutableStateOf(false) }
    // 0：按添加时间降序（最新在前）；1：按添加时间升序（最早在前）
    var sortMode by remember { mutableIntStateOf(0) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var showPlatformImport by remember { mutableStateOf(false) }
    var showImportTutorial by remember { mutableStateOf(false) }
    var platformInput by remember { mutableStateOf("") }
    var selectedPlatformKey by remember { mutableStateOf("") }
    var platformImporting by remember { mutableStateOf(false) }
    // 导入弹窗 Tab：0 外部平台 / 1 轻澜备份 / 2 LX 备份 / 3 MusicFree
    var importTab by remember { mutableIntStateOf(0) }
    var backupPickerKind by remember { mutableStateOf(ExternalBackupKind.LIGHT) }
    var backupFileName by remember { mutableStateOf("") }
    var backupPlaylists by remember { mutableStateOf<List<ExternalBackupPlaylist>>(emptyList()) }
    var selectedBackupIndices by remember { mutableStateOf(setOf<Int>()) }
    var backupRestoring by remember { mutableStateOf(false) }
    var favoriteRevision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    val allPlaylists = remember(songs, effectiveRefreshKey) { store.playlists() }
    // 歌单封面取第一首单曲的封面（含本地内嵌封面与在线歌曲封面）
    val playlistFirstSongs = remember(allPlaylists, songs, effectiveRefreshKey) {
        allPlaylists.associate { playlist ->
            val firstSongId = store.songs(playlist.id).firstOrNull()
            val song = firstSongId?.let { SongRegistry.find(it) }
                ?: firstSongId?.let { id -> songs.firstOrNull { it.id == id } }
                ?: firstSongId?.let { id ->
                    store.importedSong(id)?.let { raw ->
                        runCatching { PlaylistImporter.restore(raw) }.getOrNull()
                    }
                }
            playlist.id to song
        }
    }
    val detail = allPlaylists.firstOrNull { it.id == detailId }
    val selfPlaylists = remember(allPlaylists, sortMode, effectiveRefreshKey) {
        val base = allPlaylists.filter { it.id != PlaylistStore.FAVORITES_ID }
        if (sortMode == 0) {
            base.sortedWith(compareByDescending<Playlist> { store.playlistCreatedAt(it.id) }.thenByDescending { it.id })
        } else {
            base.sortedWith(compareBy<Playlist> { store.playlistCreatedAt(it.id) }.thenBy { it.id })
        }
    }
    // 歌单归属以创建时记录的来源为准：手动新建/队列导入及旧歌单归「自建」，
    // 平台导入的歌单才按导入来源平台归类，不再受歌单内歌曲的 providerId 影响。
    fun isSelfPlaylist(playlist: Playlist): Boolean =
        !playlist.origin.startsWith(PlaylistStore.ORIGIN_IMPORTED_PREFIX)
    fun importedProvidersOf(playlist: Playlist): Set<String> =
        if (playlist.origin.startsWith(PlaylistStore.ORIGIN_IMPORTED_PREFIX)) {
            playlist.origin.removePrefix(PlaylistStore.ORIGIN_IMPORTED_PREFIX)
                .split(',').filter { it.isNotBlank() }.toSet()
        } else {
            emptySet()
        }
    val visiblePlaylists = remember(selfPlaylists, selectedCategory) {
        val provider = playlistCategoryProviders.getOrNull(selectedCategory)
        when {
            selectedCategory == 0 -> selfPlaylists
            selectedCategory == 1 -> selfPlaylists.filter(::isSelfPlaylist)
            provider != null -> selfPlaylists.filter { !isSelfPlaylist(it) && provider in importedProvidersOf(it) }
            else -> emptyList()
        }
    }

    val pluginVersion by JsPluginRepository.updated.observeAsState(0)
    val platformOptions = remember(pluginVersion) {
        // 内置导入器提供标准平台名与通用解析；插件仅补充内置未覆盖的平台
        val builtinOptions = BuiltinPlaylistImporter.descriptor(context)?.importers.orEmpty()
            .map { importer ->
                PlatformImportOption(
                    key = "${BuiltinPlaylistImporter.PLUGIN_ID}:${importer.id}",
                    pluginId = BuiltinPlaylistImporter.PLUGIN_ID,
                    importerId = importer.id,
                    providerId = importer.providerId,
                    title = importer.title.ifBlank { importer.id },
                    description = importer.description,
                    placeholder = importer.placeholder,
                    instructions = importer.instructions,
                    examples = importer.examples.map { it.label to it.value },
                    pluginName = "内置导入",
                    builtin = true,
                )
            }
        val builtinProviders = builtinOptions.map { it.providerId }.toSet()
        val pluginOptions = JsPluginRepository.all(context)
            .filter { it.enabled && it.isV3 }
            .flatMap { plugin ->
                val descriptor = JsPluginRepository.pluginDescriptor(context, plugin)
                (descriptor?.importers.orEmpty())
                    .filter { it.providerId !in builtinProviders }
                    .map { importer ->
                        PlatformImportOption(
                            key = "${plugin.id}:${importer.id}",
                            pluginId = plugin.id,
                            importerId = importer.id,
                            providerId = importer.providerId,
                            title = importer.title.ifBlank { importer.id },
                            description = importer.description,
                            placeholder = importer.placeholder,
                            instructions = importer.instructions,
                            examples = importer.examples.map { it.label to it.value },
                            pluginName = plugin.name,
                        )
                    }
            }
        builtinOptions + pluginOptions
    }
    val platformSourceName = if (platformOptions.any { !it.builtin }) {
        platformOptions.firstOrNull()?.pluginName
            ?: JsPluginRepository.all(context)
                .firstOrNull { it.enabled && it.sources.isNotEmpty() }
                ?.name?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.source_default)
    } else "内置导入"

    val categoryLabel = stringResource(playlistCategories[selectedCategory])

    val invertedButtonColors = ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.onBackground,
        contentColor = MaterialTheme.colorScheme.background,
    )

    fun finishImport(tracks: List<PlaylistImporter.ImportedTrack>, playlistName: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val ids = tracks.map { track ->
                        val song = PlaylistImporter.toSong(track)
                        store.saveImportedSong(song.id, track.raw)
                        SongRegistry.register(song)
                        song.id
                    }
                    val providers = tracks.mapNotNull { it.providerId.ifBlank { it.source } }.distinct()
                    val origin = PlaylistStore.ORIGIN_IMPORTED_PREFIX + providers.joinToString(",")
                    val playlistId = store.create(playlistName, origin)
                    ids.forEach { store.add(playlistId, it) }
                    ids.size
                }
            }
            result.onSuccess { count ->
                AppToast.show(context, context.getString(R.string.playlist_import_success, count, playlistName), AppToast.SHORT)
                refreshKey++
            }.onFailure { error ->
                AppToast.show(context, context.getString(R.string.playlist_import_failed, error.message.orEmpty()), AppToast.LONG)
            }
        }
    }

    fun importFromQueue() {
        val queueSongs = PlayerRepository.state.value?.queueSongs.orEmpty()
        if (queueSongs.isEmpty()) {
            AppToast.show(context, R.string.playlist_import_queue_empty, AppToast.SHORT)
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.getString(
                        R.string.playlist_import_queue_name,
                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()),
                    )
                    val playlistId = store.create(name, PlaylistStore.ORIGIN_SELF)
                    queueSongs.forEach { store.add(playlistId, it.id) }
                    name to queueSongs.size
                }
            }
            result.onSuccess { (name, count) ->
                AppToast.show(context, context.getString(R.string.playlist_import_queue_success, count, name), AppToast.SHORT)
                refreshKey++
            }.onFailure { error ->
                AppToast.show(context, context.getString(R.string.playlist_import_failed, error.message.orEmpty()), AppToast.LONG)
            }
        }
    }

    fun importFromClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = clipboard?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        if (text.isBlank()) {
            AppToast.show(context, R.string.playlist_import_empty_clipboard, AppToast.SHORT)
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tracks = PlaylistImporter.decrypt(text)
                    PlaylistImporter.validate(tracks)
                    val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                    tracks to context.getString(R.string.playlist_import_default_name, date)
                }
            }
            result.onSuccess { (tracks, name) -> finishImport(tracks, name) }
                .onFailure { error ->
                    AppToast.show(context, context.getString(R.string.playlist_import_failed, error.message.orEmpty()), AppToast.LONG)
                }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
                    } ?: "import.cmpl"
                    require(
                        displayName.endsWith(".cmpl", ignoreCase = true) ||
                            displayName.endsWith(".cpl", ignoreCase = true),
                    ) { "请选择 .cmpl 或 .cpl 格式的歌单文件" }
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("读取文件失败")
                    val tracks = PlaylistImporter.parse(bytes)
                    PlaylistImporter.validate(tracks)
                    tracks to derivePlaylistName(displayName, context)
                }
            }
            result.onSuccess { (tracks, name) -> finishImport(tracks, name) }
                .onFailure { error ->
                    AppToast.show(context, context.getString(R.string.playlist_import_failed, error.message.orEmpty()), AppToast.LONG)
                }
        }
    }

    fun clearBackupSelection() {
        backupFileName = ""
        backupPlaylists = emptyList()
        selectedBackupIndices = emptySet()
    }

    // 每次关闭导入弹窗都清空备份选择与 Tab，下次打开需重新选择备份文件
    LaunchedEffect(showPlatformImport) {
        if (!showPlatformImport) {
            importTab = 0
            clearBackupSelection()
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val kind = backupPickerKind
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = context.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
                    } ?: "backup"
                    val expectedExt = when (kind) {
                        ExternalBackupKind.LX -> ".lxmc"
                        else -> ".json"
                    }
                    require(displayName.endsWith(expectedExt, ignoreCase = true)) {
                        "请选择 $expectedExt 格式的备份文件"
                    }
                    val text = context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.readBytes().toString(Charsets.UTF_8)
                    } ?: error("读取备份文件失败")
                    displayName to ExternalPlaylistBackup.parse(kind, text)
                }
            }
            result.onSuccess { (name, items) ->
                if (items.isEmpty()) {
                    clearBackupSelection()
                    AppToast.show(context, "该备份文件中没有歌单，请重新选择包含歌单的备份文件", AppToast.SHORT)
                } else {
                    backupFileName = name
                    backupPlaylists = items
                    selectedBackupIndices = items.indices.toSet()
                }
            }.onFailure { error ->
                clearBackupSelection()
                AppToast.show(context, "解析备份失败：${error.message.orEmpty()}", AppToast.LONG)
            }
        }
    }

    fun runBackupPlaylistRestore() {
        val selected = backupPlaylists.filter { it.index in selectedBackupIndices }
        if (selected.isEmpty()) {
            AppToast.show(context, "请先选择要恢复的歌单", AppToast.SHORT)
            return
        }
        backupRestoring = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val enabledPlugins = JsPluginRepository.all(context).filter { it.enabled && it.isV3 }
                    val pluginProviders = enabledPlugins.associate { plugin ->
                        plugin.id to (JsPluginRepository.pluginDescriptor(context, plugin)?.providers?.map { it.id }.orEmpty())
                    }
                    selected.forEach { playlist ->
                        val providers = playlist.tracks.mapNotNull { it.providerId.ifBlank { it.source } }.distinct()
                        val origin = if (playlist.provider.isNotBlank()) {
                            PlaylistStore.ORIGIN_IMPORTED_PREFIX + providers.joinToString(",")
                        } else PlaylistStore.ORIGIN_SELF
                        val targetId = store.findPlaylists(playlist.name, origin).firstOrNull() ?: store.create(playlist.name, origin)
                        playlist.tracks.forEach { track ->
                            val provider = track.providerId.ifBlank { track.source }
                            val pluginId = track.pluginId.ifBlank {
                                enabledPlugins.firstOrNull { plugin ->
                                    pluginProviders[plugin.id]?.contains(provider) == true
                                }?.id.orEmpty()
                            }
                            val resolved = track.copy(pluginId = pluginId, providerId = provider)
                            val song = PlaylistImporter.toSong(resolved)
                            store.saveImportedSong(song.id, PlaylistImporter.rawOf(resolved))
                            SongRegistry.register(song)
                            store.add(targetId, song.id)
                        }
                    }
                    BackupManager.changed.postValue((BackupManager.changed.value ?: 0) + 1)
                    selected.size
                }
            }
            backupRestoring = false
            result.onSuccess { count ->
                showPlatformImport = false
                AppToast.show(context, "已恢复 $count 个歌单", AppToast.SHORT)
                refreshKey++
            }.onFailure { error ->
                AppToast.show(context, "恢复歌单失败：${error.message.orEmpty()}", AppToast.LONG)
            }
        }
    }

    LaunchedEffect(initialPlaylistId) {
        if (initialPlaylistId != null) {
            detailId = initialPlaylistId
            onPlaylistOpened()
        }
    }

    LaunchedEffect(Unit) {
        V3RuntimeState.playlistImportRequests.collect { request ->
            selectedPlatformKey = "${request.pluginId}:${request.importerId}"
            platformInput = request.initialValue
            importTab = 0
            showImport = false
            showPlatformImport = true
        }
    }

    fun runPlatformImport(option: PlatformImportOption) {
        val value = platformInput.trim()
        if (value.isBlank()) {
            AppToast.show(context, R.string.playlist_import_url_empty, AppToast.SHORT)
            return
        }
        platformImporting = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (option.builtin) {
                        BuiltinPlaylistImporter.activate(context)
                    } else {
                        val plugin = JsPluginRepository.all(context).firstOrNull { it.id == option.pluginId }
                            ?: error("插件 ${option.pluginName} 未安装")
                        JsPluginRepository.activateV3(context, plugin)
                    }
                    val collected = V3ImporterRegistry.collect(
                        pluginId = option.pluginId,
                        importerId = option.importerId,
                        value = value,
                        providerId = option.providerId,
                    )
                    if (collected.tracks.isEmpty()) error("没有找到可导入的歌曲")
                    // 内置导入器只负责拉歌单元数据，导入歌曲的 pluginId 按实际平台指向对应音源插件
                    val enabledPlugins = JsPluginRepository.all(context).filter { it.enabled && it.isV3 }
                    val imported = collected.tracks.map { track ->
                        val pluginId = if (option.builtin) {
                            val needProvider = track.ref.providerId.ifBlank { option.providerId }
                            enabledPlugins.firstOrNull { plugin ->
                                JsPluginRepository.pluginDescriptor(context, plugin)
                                    ?.providers?.any { it.id == needProvider } == true
                            }?.id.orEmpty()
                        } else option.pluginId
                        PlaylistImporter.fromV3Track(pluginId, track)
                    }
                    val name = collected.name.ifBlank {
                        context.getString(R.string.playlist_import_default_name,
                            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date()))
                    }
                    val providers = imported.mapNotNull { it.providerId.ifBlank { it.source } }.distinct()
                    val origin = PlaylistStore.ORIGIN_IMPORTED_PREFIX + providers.joinToString(",")
                    val playlistId = store.create(name, origin)
                    imported.forEach { track ->
                        val song = PlaylistImporter.toSong(track)
                        store.saveImportedSong(song.id, track.raw)
                        SongRegistry.register(song)
                        store.add(playlistId, song.id)
                    }
                    Triple(imported.size, name, option.title)
                }
            }
            platformImporting = false
            result.onSuccess { (count, name, title) ->
                showPlatformImport = false
                platformInput = ""
                AppToast.show(context, context.getString(R.string.playlist_import_platform_result, title, count, name), AppToast.SHORT)
                refreshKey++
            }.onFailure { error ->
                AppToast.show(context, context.getString(R.string.playlist_import_failed, error.message.orEmpty()), AppToast.LONG)
            }
        }
    }

    if (detail != null) {
        val currentDetail = detail
        PlaylistDetailScreen(
            localPlaylistId = currentDetail.id,
            fallbackTitle = currentDetail.name,
            onDeletePlaylist = if (currentDetail.id != PlaylistStore.FAVORITES_ID) {
                { pendingDeleteId = currentDetail.id }
            } else null,
            onBack = { detailId = null },
            onPlayAll = onPlayAll,
            onPlayOne = onPlayOne,
            onSongMoreClick = { song ->
                if (onSongMoreInPlaylist != null) onSongMoreInPlaylist(song, currentDetail.id)
                else onSongMoreClick(song)
            },
            onBatchOperate = onBatchOperate,
            refreshKey = effectiveRefreshKey,
        )
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.playlists_title),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { showDeleteAllDialog = true }) {
                        Icon(
                            AppIcons.Delete,
                            contentDescription = stringResource(R.string.delete_all_playlists),
                            tint = Brand,
                        )
                    }
                    IconButton(onClick = { showSortSheet = true }) {
                        Icon(
                            AppIcons.Sort,
                            contentDescription = "排序方式",
                            tint = Brand,
                        )
                    }
                    Box {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.clickable { categoryExpanded = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = categoryLabel,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Icon(
                                    Icons.Filled.ArrowDropDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .rotate(if (categoryExpanded) 180f else 0f),
                                )
                            }
                        }
                        CompositionLocalProvider(
                            LocalRippleConfiguration provides RippleConfiguration(
                                color = Color.Transparent,
                                rippleAlpha = RippleAlpha(0f, 0f, 0f, 0f),
                            ),
                        ) {
                            DropdownMenu(
                                expanded = categoryExpanded,
                                onDismissRequest = { categoryExpanded = false },
                                modifier = Modifier.width(240.dp),
                                shape = RoundedCornerShape(16.dp),
                                containerColor = if (AppTheme.dark) MaterialTheme.colorScheme.surfaceContainer else Color.White,
                                tonalElevation = 0.dp,
                                shadowElevation = 8.dp,
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.playlist_category_heading),
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    onClick = {},
                                    enabled = false,
                                )
                                playlistCategories.forEachIndexed { index, labelRes ->
                                    val selected = index == selectedCategory
                                    val count = when {
                                        index == 0 -> selfPlaylists.size
                                        index == 1 -> selfPlaylists.count(::isSelfPlaylist)
                                        else -> playlistCategoryProviders.getOrNull(index)?.let { provider ->
                                            selfPlaylists.count { !isSelfPlaylist(it) && provider in importedProvidersOf(it) }
                                        } ?: 0
                                    }
                                    DropdownMenuItem(
                                        modifier = Modifier
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                if (selected) {
                                                    if (AppTheme.dark) MaterialTheme.colorScheme.surfaceContainerHigh else Color(0xFFF0F1F3)
                                                } else {
                                                    Color.Transparent
                                                },
                                            ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        text = {
                                            Text(
                                                text = stringResource(labelRes),
                                                fontSize = 14.sp,
                                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            )
                                        },
                                        onClick = {
                                            selectedCategory = index
                                            PlaylistCategoryPrefs.write(context, index)
                                            categoryExpanded = false
                                        },
                                        trailingIcon = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = stringResource(R.string.playlist_category_count, count),
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                if (selected) {
                                                    Spacer(Modifier.width(4.dp))
                                                    Icon(
                                                        Icons.Filled.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { showCreate = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(22.dp),
                        colors = invertedButtonColors,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.new_playlist), fontSize = 14.sp)
                    }
                    OutlinedButton(
                        onClick = { showImport = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Login,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.playlist_import), fontSize = 14.sp)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.playlist_group_title, categoryLabel),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.playlist_group_count, visiblePlaylists.size),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (visiblePlaylists.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = Brand,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.playlist_empty_title, categoryLabel),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.playlist_empty_hint),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 40.dp),
                        )
                        Spacer(Modifier.height(20.dp))
                        Button(
                            onClick = { showImport = true },
                            shape = RoundedCornerShape(20.dp),
                            colors = invertedButtonColors,
                        ) {
                            Text(stringResource(R.string.playlist_import), fontSize = 14.sp)
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 4.dp + com.cerulite.music.ui.MiniPlayerHeight,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        gridItems(visiblePlaylists, key = { it.id }) { playlist ->
                            Box {
                                PlaylistGridItem(
                                    playlist = playlist,
                                    firstSong = playlistFirstSongs[playlist.id],
                                    onClick = { detailId = playlist.id },
                                    onEditClick = {
                                        pendingRenameId = playlist.id
                                        renameName = TextFieldValue(playlist.name)
                                    },
                                    onDeleteClick = { pendingDeleteId = playlist.id },
                                )
                                val liked = favoriteRevision.let {
                                    FavoritePlaylistStore.contains(context, playlist.id)
                                }
                                IconButton(
                                    onClick = {
                                        FavoritePlaylistStore.set(context, playlist.id, !liked)
                                        favoriteRevision += 1
                                    },
                                    modifier = Modifier.align(Alignment.TopEnd),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Favorite,
                                        contentDescription = stringResource(R.string.favorite),
                                        tint = if (liked) Color(0xFFE53935) else Color.White,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            containerColor = Color.White,
            title = { Text(stringResource(R.string.new_playlist)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.playlist_name_hint)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                CapsuleTextButton(onClick = {
                    val name = newName.text.trim()
                    if (name.isNotEmpty()) {
                        store.create(name, PlaylistStore.ORIGIN_SELF)
                        newName = TextFieldValue("")
                        refreshKey++
                    }
                    showCreate = false
                }) { Text(stringResource(R.string.create), color = Brand) }
            },
            dismissButton = { CapsuleTextButton(onClick = { showCreate = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (pendingRenameId != null) {
        AlertDialog(
            onDismissRequest = { pendingRenameId = null },
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.edit_playlist_info),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1F2329),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { pendingRenameId = null },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = Color(0xFF646A73),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            text = {
                Column {
                    Text(
                        stringResource(R.string.playlist_name_hint),
                        fontSize = 13.sp,
                        color = Color(0xFF646A73),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = renameName,
                        onValueChange = { renameName = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Brand,
                            unfocusedBorderColor = Color(0xFFD0D5DD),
                            focusedTextColor = Color(0xFF1F2329),
                            unfocusedTextColor = Color(0xFF1F2329),
                        ),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = pendingRenameId
                        val name = renameName.text.trim()
                        if (id != null && name.isNotEmpty()) {
                            store.rename(id, name)
                            refreshKey++
                        }
                        pendingRenameId = null
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Brand,
                        contentColor = Color.White,
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text(stringResource(R.string.save), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Button(
                    onClick = { pendingRenameId = null },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF2F4F7),
                        contentColor = Color(0xFF1F2329),
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 14.sp)
                }
            },
        )
    }

    if (pendingDeleteId != null) {
        val targetName = allPlaylists.firstOrNull { it.id == pendingDeleteId }?.name.orEmpty()
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp),
            title = {
                Text(
                    stringResource(R.string.delete_playlist),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1F2329),
                )
            },
            text = {
                Text(
                    "是否删除「$targetName」？",
                    fontSize = 13.sp,
                    color = Color(0xFF646A73),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = pendingDeleteId
                        if (id != null) store.delete(id)
                        if (id == detailId) detailId = null
                        pendingDeleteId = null
                        refreshKey++
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFEECEC),
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("确定", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Button(
                    onClick = { pendingDeleteId = null },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF2F4F7),
                        contentColor = Color(0xFF1F2329),
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 14.sp)
                }
            },
        )
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp),
            title = {
                Text(
                    stringResource(R.string.delete_all_playlists),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1F2329),
                )
            },
            text = {
                Text(
                    stringResource(R.string.delete_all_playlists_confirm, selfPlaylists.size) +
                        "\n\n" + stringResource(R.string.delete_all_playlists_note),
                    fontSize = 13.sp,
                    color = Color(0xFF646A73),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        store.clearPlaylistsExceptFavorites()
                        detailId = null
                        showDeleteAllDialog = false
                        refreshKey++
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFEECEC),
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text(stringResource(R.string.delete_all_playlists_confirm_btn), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Button(
                    onClick = { showDeleteAllDialog = false },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF2F4F7),
                        contentColor = Color(0xFF1F2329),
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 14.sp)
                }
            },
        )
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
                val accent = Brand
                listOf(SongSortMode.DATE_DESC, SongSortMode.DATE_ASC).forEachIndexed { index, mode ->
                    val selected = sortMode == index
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
                                sortMode = index
                                showSortSheet = false
                            },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    if (mode == SongSortMode.DATE_DESC) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                                    contentDescription = null,
                                    tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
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

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.playlist_import_choose_method),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { showImport = false }) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ImportOptionCard(
                        title = stringResource(R.string.playlist_import_from_queue),
                        description = stringResource(R.string.playlist_import_from_queue_desc),
                        icon = Icons.Filled.FormatListBulleted,
                        iconTint = Color(0xFF2196F3),
                        highlighted = true,
                        onClick = {
                            showImport = false
                            importFromQueue()
                        },
                    )
                    ImportOptionCard(
                        title = stringResource(R.string.playlist_import_from_file),
                        description = stringResource(R.string.playlist_import_from_file_desc),
                        icon = null,
                        onClick = {
                            showImport = false
                            importLauncher.launch("*/*")
                        },
                    )
                    ImportOptionCard(
                        title = stringResource(R.string.playlist_import_from_platform),
                        description = stringResource(R.string.playlist_import_from_platform_desc),
                        footer = platformSourceName,
                        icon = Icons.Filled.Public,
                        showChevron = true,
                        onClick = {
                            importTab = 0
                            showImport = false
                            showPlatformImport = true
                        },
                    )
                }
            },
            confirmButton = {},
        )
    }

    if (showPlatformImport) {
        val selected = platformOptions.firstOrNull { it.key == selectedPlatformKey }
            ?: platformOptions.firstOrNull()
        val importGreen = Color(0xFF2BB673)
        val buttonGreen = Color(0xFF63D69A)
        val buttonGreenDisabled = Color(0xFFC8EBD9)
        val importTabs = listOf("外部平台", "轻澜备份", "LX 备份", "MusicFree")
        val currentBackupKind = when (importTab) {
            1 -> ExternalBackupKind.LIGHT
            2 -> ExternalBackupKind.LX
            else -> ExternalBackupKind.MUSICFREE
        }
        val backupHint = when (currentBackupKind) {
            ExternalBackupKind.LIGHT -> "请选择本软件生成的 .json 备份文件"
            ExternalBackupKind.LX -> "请选择 LX 备份生成的 .lxmc 文件"
            ExternalBackupKind.MUSICFREE -> "请选择 MusicFree 导出的 .json 备份文件"
        }
        val pickBackup = {
            backupPickerKind = currentBackupKind
            backupLauncher.launch("*/*")
        }
        Dialog(
            onDismissRequest = {
                if (!platformImporting && !backupRestoring) showPlatformImport = false
            },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp,
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "导入歌单",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { showPlatformImport = false }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cancel),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Text(
                        text = "支持外部平台、轻澜备份、LX 备份与 MusicFree 备份",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(18.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFF2F3F5), RoundedCornerShape(12.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        importTabs.forEachIndexed { index, tab ->
                            val isCurrent = index == importTab
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .then(
                                        if (isCurrent) Modifier.shadow(2.dp, RoundedCornerShape(9.dp))
                                        else Modifier,
                                    )
                                    .background(
                                        if (isCurrent) MaterialTheme.colorScheme.surface
                                        else Color.Transparent,
                                    )
                                    .clickable {
                                        if (index != importTab) {
                                            importTab = index
                                            clearBackupSelection()
                                        }
                                    }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = tab,
                                    fontSize = 13.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))

                    if (importTab == 0) {
                        Text(
                            text = "平台",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            platformOptions.forEach { option ->
                                val isSelected = option.key == selected?.key
                                val borderColor = if (isSelected) importGreen else Color(0xFFD8DCE2)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .border(1.dp, borderColor, RoundedCornerShape(20.dp))
                                        .background(
                                            if (isSelected) Color(0xFFF0FBF5)
                                            else MaterialTheme.colorScheme.surface,
                                        )
                                        .clickable {
                                            selectedPlatformKey = option.key
                                            platformInput = ""
                                        }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = option.title,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        color = if (isSelected) importGreen
                                        else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(112.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFFF7F8FA))
                                .border(1.dp, Color(0xFFE6E8EC), RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            if (platformInput.isEmpty()) {
                                Text(
                                    text = "粘贴歌单链接，系统会自动识别平台",
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            BasicTextField(
                                value = platformInput,
                                onValueChange = { platformInput = it },
                                modifier = Modifier.fillMaxSize(),
                                textStyle = TextStyle(
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                maxLines = 5,
                            )
                        }
                    } else {
                        Text(
                            text = when (currentBackupKind) {
                                ExternalBackupKind.LIGHT -> "从轻澜备份文件中仅恢复歌单，不影响收藏、设置与音源"
                                ExternalBackupKind.LX -> "从 LX 备份（.lxmc）中仅恢复歌单，不影响收藏、设置与音源"
                                ExternalBackupKind.MUSICFREE -> "从 MusicFree 备份（JSON）中仅恢复歌单，不影响收藏、设置与音源"
                            },
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        if (backupPlaylists.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(112.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFFF7F8FA))
                                    .border(1.dp, Color(0xFFE6E8EC), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = backupHint,
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = backupFileName,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (selectedBackupIndices.size == backupPlaylists.size) "取消全选" else "全选",
                                    fontSize = 13.sp,
                                    color = Brand,
                                    modifier = Modifier.clickable {
                                        selectedBackupIndices = if (selectedBackupIndices.size == backupPlaylists.size) {
                                            emptySet()
                                        } else {
                                            backupPlaylists.indices.toSet()
                                        }
                                    },
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "重选",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.clickable { clearBackupSelection() },
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFFF7F8FA)),
                            ) {
                                items(backupPlaylists, key = { it.index }) { item ->
                                    val checked = item.index in selectedBackupIndices
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedBackupIndices = if (checked) {
                                                    selectedBackupIndices - item.index
                                                } else {
                                                    selectedBackupIndices + item.index
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { next ->
                                                selectedBackupIndices = if (next) {
                                                    selectedBackupIndices + item.index
                                                } else {
                                                    selectedBackupIndices - item.index
                                                }
                                            },
                                        )
                                        Text(
                                            text = item.name,
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "${item.songCount} 首",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val canPickBackup = importTab > 0 && !backupRestoring && backupPlaylists.isEmpty()
                        val canImport = if (importTab == 0) {
                            !platformImporting && selected != null && platformOptions.isNotEmpty()
                        } else {
                            !backupRestoring && backupPlaylists.isNotEmpty() && selectedBackupIndices.isNotEmpty()
                        }
                        val primaryText = if (importTab == 0) {
                            if (platformImporting) stringResource(R.string.playlist_importing)
                            else stringResource(R.string.playlist_import_start)
                        } else {
                            if (backupRestoring) "恢复中…"
                            else if (canPickBackup) when (currentBackupKind) {
                                ExternalBackupKind.LIGHT -> "选择轻澜备份"
                                ExternalBackupKind.LX -> "选择 LX 备份"
                                ExternalBackupKind.MUSICFREE -> "选择 MF 备份"
                            }
                            else "导入选中项"
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (canImport || canPickBackup) buttonGreen else buttonGreenDisabled)
                                .clickable(
                                    enabled = canImport || canPickBackup,
                                ) {
                                    if (importTab == 0) selected?.let { runPlatformImport(it) }
                                    else if (canPickBackup) pickBackup()
                                    else runBackupPlaylistRestore()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = primaryText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, Color(0xFFD8DCE2), RoundedCornerShape(12.dp))
                                .clickable { showImportTutorial = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "导入教程",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showImportTutorial) {
        AlertDialog(
            onDismissRequest = { showImportTutorial = false },
            title = { Text("导入教程", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (importTab > 0) {
                        val fileDesc = when (importTab) {
                            1 -> "在「设置 → 备份与恢复」中生成的 .json 备份文件，即为轻澜备份"
                            2 -> "LX 音乐导出的 .lxmc 备份文件（Base64 + gzip JSON）"
                            else -> "MusicFree 导出的 v1 / v2 JSON 备份文件"
                        }
                        Text("1. $fileDesc。", fontSize = 13.sp)
                        Text("2. 点击「选择备份」并选中文件，勾选需要恢复的歌单。", fontSize = 13.sp)
                        Text("3. 点击「导入选中项」，仅恢复所选歌单及其歌曲，不影响收藏、设置与音源；同名同归属歌单会合并。", fontSize = 13.sp)
                    } else {
                        Text("1. 在网易云音乐、酷我音乐、QQ音乐、酷狗音乐、汽水音乐或哔哩哔哩中复制歌单分享文案或链接。", fontSize = 13.sp)
                        Text("2. 直接粘贴到输入框，无需删除中文说明文字，系统会自动识别平台并展开短链。", fontSize = 13.sp)
                        Text("3. 也可手动选择平台后粘贴歌单链接或纯数字 ID；歌单需为公开状态。", fontSize = 13.sp)
                        Text("4. 各平台接口有数量限制，单次导入建议不超过 100 首歌曲。", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showImportTutorial = false }) { Text("知道了") }
            },
        )
    }
}

@Composable
private fun ImportOptionCard(
    title: String,
    description: String,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    highlighted: Boolean = false,
    showChevron: Boolean = false,
    footer: String? = null,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (highlighted) Color(0xFF90CAF9) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = description,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (footer != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = footer,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (showChevron) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun PlaylistGridItem(
    playlist: Playlist,
    firstSong: Song?,
    onClick: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val context = LocalContext.current
    var cover by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(firstSong?.id, firstSong?.coverUrl, firstSong?.filePath) {
        val song = firstSong
        cover = withContext(Dispatchers.IO) {
            when {
                song == null -> null
                song.sourceType == SongSource.LOCAL -> MusicRepository.coverBytes(context, song) ?: song.coverUrl
                else -> song.coverUrl
            }
        }
    }
    Card(
        onClick = onClick,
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
                if (cover != null) {
                    AsyncImage(
                        model = cover,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = Color.White, modifier = Modifier.size(38.dp))
                }
            }
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    text = playlist.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.songs_count, playlist.count),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onEditClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = stringResource(R.string.edit_playlist),
                            tint = Brand,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDeleteClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            AppIcons.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = Brand,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun derivePlaylistName(fileName: String, context: Context): String {
    val base = fileName.substringBeforeLast('.', fileName)
    Regex("^cerumusic-songlist-(.+)-\\d{4}-\\d{2}-\\d{2}$").find(base)?.groupValues?.get(1)
        ?.takeIf { it.isNotBlank() }?.let { return it }
    Regex("^cerumusic-(.+)$").find(base)?.groupValues?.get(1)
        ?.takeIf { it.isNotBlank() }?.let { return it }
    val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
    return context.getString(R.string.playlist_import_default_name, date)
}

@Composable
fun PlaylistMenuActionCard(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = Brand, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
fun PlaylistMenuListRow(
    icon: ImageVector,
    label: String,
    trailing: String,
    onClick: () -> Unit,
    iconTint: Color? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = iconTint ?: MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = trailing,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}
