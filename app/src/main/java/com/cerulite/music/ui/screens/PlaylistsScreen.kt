package com.cerulite.music.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import coil.compose.AsyncImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(
    initialPlaylistId: Long?,
    onPlaylistOpened: () -> Unit,
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    onBatchOperate: (List<Song>) -> Unit = {},
) {
    val context = LocalContext.current
    val store = remember { PlaylistStore(context) }
    val songs = rememberSongs()
    var refreshKey by remember { mutableIntStateOf(0) }
    var detailId by remember { mutableStateOf<Long?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(TextFieldValue("")) }
    var pendingDeleteId by remember { mutableStateOf<Long?>(null) }
    var pendingRenameId by remember { mutableStateOf<Long?>(null) }
    var renameName by remember { mutableStateOf(TextFieldValue("")) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableIntStateOf(1) }
    var categoryExpanded by remember { mutableStateOf(false) }
    // 0：按添加时间降序（最新在前）；1：按添加时间升序（最早在前）
    var sortMode by remember { mutableIntStateOf(0) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var showPlatformImport by remember { mutableStateOf(false) }
    var platformInput by remember { mutableStateOf("") }
    var selectedPlatformKey by remember { mutableStateOf("") }
    var platformImporting by remember { mutableStateOf(false) }
    var favoriteRevision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    val allPlaylists = remember(songs, refreshKey) { store.playlists() }
    // 歌单封面取第一首单曲的封面（含本地内嵌封面与在线歌曲封面）
    val playlistFirstSongs = remember(allPlaylists, songs, refreshKey) {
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
    val selfPlaylists = remember(allPlaylists, sortMode, refreshKey) {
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
        JsPluginRepository.all(context)
            .filter { it.enabled && it.isV3 }
            .flatMap { plugin ->
                val descriptor = JsPluginRepository.pluginDescriptor(context, plugin)
                (descriptor?.importers.orEmpty()).map { importer ->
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
    }
    val platformSourceName = platformOptions.firstOrNull()?.pluginName
        ?: JsPluginRepository.all(context)
            .firstOrNull { it.enabled && it.sources.isNotEmpty() }
            ?.name?.takeIf { it.isNotBlank() }
        ?: context.getString(R.string.source_default)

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
                Toast.makeText(
                    context,
                    context.getString(R.string.playlist_import_success, count, playlistName),
                    Toast.LENGTH_SHORT,
                ).show()
                refreshKey++
            }.onFailure { error ->
                Toast.makeText(
                    context,
                    context.getString(R.string.playlist_import_failed, error.message.orEmpty()),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun importFromQueue() {
        val queueSongs = PlayerRepository.state.value?.queueSongs.orEmpty()
        if (queueSongs.isEmpty()) {
            Toast.makeText(context, R.string.playlist_import_queue_empty, Toast.LENGTH_SHORT).show()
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
                Toast.makeText(
                    context,
                    context.getString(R.string.playlist_import_queue_success, count, name),
                    Toast.LENGTH_SHORT,
                ).show()
                refreshKey++
            }.onFailure { error ->
                Toast.makeText(
                    context,
                    context.getString(R.string.playlist_import_failed, error.message.orEmpty()),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun importFromClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = clipboard?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        if (text.isBlank()) {
            Toast.makeText(context, R.string.playlist_import_empty_clipboard, Toast.LENGTH_SHORT).show()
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
                    Toast.makeText(
                        context,
                        context.getString(R.string.playlist_import_failed, error.message.orEmpty()),
                        Toast.LENGTH_LONG,
                    ).show()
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
                    Toast.makeText(
                        context,
                        context.getString(R.string.playlist_import_failed, error.message.orEmpty()),
                        Toast.LENGTH_LONG,
                    ).show()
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
            showImport = false
            showPlatformImport = true
        }
    }

    fun runPlatformImport(option: PlatformImportOption) {
        val value = platformInput.trim()
        if (value.isBlank()) {
            Toast.makeText(context, R.string.playlist_import_url_empty, Toast.LENGTH_SHORT).show()
            return
        }
        platformImporting = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val plugin = JsPluginRepository.all(context).firstOrNull { it.id == option.pluginId }
                        ?: error("插件 ${option.pluginName} 未安装")
                    JsPluginRepository.activateV3(context, plugin)
                    val collected = V3ImporterRegistry.collect(
                        pluginId = option.pluginId,
                        importerId = option.importerId,
                        value = value,
                        providerId = option.providerId,
                    )
                    if (collected.tracks.isEmpty()) error("没有找到可导入的歌曲")
                    val imported = collected.tracks.map { PlaylistImporter.fromV3Track(option.pluginId, it) }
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
                Toast.makeText(
                    context,
                    context.getString(R.string.playlist_import_platform_result, title, count, name),
                    Toast.LENGTH_SHORT,
                ).show()
                refreshKey++
            }.onFailure { error ->
                Toast.makeText(
                    context,
                    context.getString(R.string.playlist_import_failed, error.message.orEmpty()),
                    Toast.LENGTH_LONG,
                ).show()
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
            onSongMoreClick = onSongMoreClick,
            onBatchOperate = onBatchOperate,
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
        AlertDialog(
            onDismissRequest = { if (!platformImporting) showPlatformImport = false },
            title = {
                Text(
                    text = selected?.title?.let { "导入 $it 歌单" }
                        ?: stringResource(R.string.playlist_import_from_platform),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                if (platformOptions.isEmpty()) {
                    Text(
                        text = stringResource(R.string.playlist_import_no_platform),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column {
                        Text(
                            text = stringResource(R.string.playlist_import_select_platform),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            platformOptions.take(4).forEach { option ->
                                FilterChip(
                                    selected = option.key == selected?.key,
                                    onClick = {
                                        selectedPlatformKey = option.key
                                        platformInput = ""
                                    },
                                    label = { Text(option.title, fontSize = 12.sp) },
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = selected?.description?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.playlist_import_url_default_desc),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = platformInput,
                            onValueChange = { platformInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                Text(
                                    selected?.placeholder?.takeIf { it.isNotBlank() }
                                        ?: stringResource(R.string.playlist_import_url_hint),
                                    fontSize = 13.sp,
                                )
                            },
                            singleLine = true,
                        )
                        val examples = selected?.examples.orEmpty()
                        val instructions = selected?.instructions.orEmpty()
                        if (examples.isNotEmpty() || instructions.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(
                                    if (examples.isNotEmpty()) R.string.playlist_import_supported_formats
                                    else R.string.playlist_import_instructions,
                                ),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            examples.take(3).forEach { (label, value) ->
                                Text(
                                    text = "$label：$value",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            instructions.take(3).forEach { note ->
                                Text(
                                    text = note,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                CapsuleTextButton(
                    onClick = { selected?.let { runPlatformImport(it) } },
                    enabled = !platformImporting && selected != null && platformOptions.isNotEmpty(),
                ) {
                    Text(
                        text = if (platformImporting) stringResource(R.string.playlist_importing)
                        else stringResource(R.string.playlist_import_start),
                        color = Brand,
                    )
                }
            },
            dismissButton = {
                CapsuleTextButton(onClick = { showPlatformImport = false }) {
                    Text(stringResource(R.string.cancel))
                }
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
