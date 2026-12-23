package com.cerulite.music.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.cerulite.music.data.plugin.v3.V3ImporterRegistry
import com.cerulite.music.data.plugin.v3.V3RuntimeState
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.components.SongRow
import com.cerulite.music.ui.components.rememberSongs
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
    var selectedCategory by remember { mutableIntStateOf(1) }
    var categoryExpanded by remember { mutableStateOf(false) }
    var deleteMode by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf(0) }
    var showImport by remember { mutableStateOf(false) }
    var showPlatformImport by remember { mutableStateOf(false) }
    var showPlaylistMenu by remember { mutableStateOf(false) }
    var showAddAllDialog by remember { mutableStateOf(false) }
    var showNoCoverDialog by remember { mutableStateOf(false) }
    var showDuplicateDialog by remember { mutableStateOf(false) }
    var platformInput by remember { mutableStateOf("") }
    var selectedPlatformKey by remember { mutableStateOf("") }
    var platformImporting by remember { mutableStateOf(false) }
    var favoriteRevision by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    val allPlaylists = remember(songs, refreshKey) { store.playlists() }
    // 按歌单内歌曲的 providerId 推断歌单来源，平台分类据此过滤。
    val playlistProviders = remember(allPlaylists, refreshKey) {
        allPlaylists.associate { playlist ->
            val providers = store.songs(playlist.id).mapNotNull { songId ->
                SongRegistry.find(songId)?.providerId?.takeIf { it.isNotBlank() }
                    ?: store.importedSong(songId)?.let { raw ->
                        runCatching { PlaylistImporter.restore(raw).providerId }.getOrNull()
                    }?.takeIf { it.isNotBlank() }
            }.toSet()
            playlist.id to providers
        }
    }
    val detail = allPlaylists.firstOrNull { it.id == detailId }
    val detailSongs = remember(detailId, songs, refreshKey) {
        detailId?.let { id ->
            store.songs(id).mapNotNull { songId ->
                SongRegistry.find(songId) ?: store.importedSong(songId)?.let { raw ->
                    runCatching { PlaylistImporter.restore(raw) }.getOrNull()?.also { SongRegistry.register(it) }
                }
            }
        }.orEmpty()
    }
    val noCoverSongs = remember(detailSongs) {
        detailSongs.filter { it.coverUrl.isNullOrBlank() && it.albumId == 0L }
    }
    val duplicateSongs = remember(detailSongs) { findDuplicateSongs(detailSongs) }
    val selfPlaylists = remember(allPlaylists, sortMode) {
        val base = allPlaylists.filter { it.id != PlaylistStore.FAVORITES_ID }
        when (sortMode) {
            1 -> base.sortedBy { it.name }
            2 -> base.sortedByDescending { it.count }
            else -> base
        }
    }
    val visiblePlaylists = remember(selfPlaylists, selectedCategory, playlistProviders) {
        val provider = playlistCategoryProviders.getOrNull(selectedCategory)
        when {
            selectedCategory == 0 -> selfPlaylists
            selectedCategory == 1 -> selfPlaylists.filter { playlistProviders[it.id].isNullOrEmpty() }
            provider != null -> selfPlaylists.filter { provider in playlistProviders[it.id].orEmpty() }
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
    val sortLabels = listOf(R.string.playlist_sort_default, R.string.playlist_sort_name, R.string.playlist_sort_count)
    val sortLabel = stringResource(sortLabels[sortMode])
    val deleteHint = stringResource(R.string.playlist_delete_hint)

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
                    val playlistId = store.create(playlistName)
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
                    val playlistId = store.create(name)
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
                    val playlistId = store.create(name)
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
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { detailId = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
                Text(
                    text = detail.name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { showPlaylistMenu = true }) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "更多",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (detail.id != PlaylistStore.FAVORITES_ID) {
                    IconButton(onClick = { pendingDeleteId = detail.id }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .height(110.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(listOf(Brand, BrandDark))),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.songs_count, detail.count),
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                    )
                }
            }

            Button(
                onClick = { if (detailSongs.isNotEmpty()) onPlayAll(detailSongs, 0) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Brand),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.play_all))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
            ) {
                items(detailSongs, key = { it.id }) { song ->
                    SongRow(song = song, onClick = { onPlayOne(song) }, onMoreClick = { onSongMoreClick(song) })
                }
            }
        }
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
                    IconButton(
                        onClick = {
                            deleteMode = !deleteMode
                            if (deleteMode) Toast.makeText(context, deleteHint, Toast.LENGTH_SHORT).show()
                        },
                        enabled = visiblePlaylists.isNotEmpty(),
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = if (deleteMode) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = {
                            sortMode = (sortMode + 1) % sortLabels.size
                            Toast.makeText(context, sortLabel, Toast.LENGTH_SHORT).show()
                        },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Sort,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        DropdownMenu(
                            expanded = categoryExpanded,
                            onDismissRequest = { categoryExpanded = false },
                            modifier = Modifier.width(240.dp),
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
                                    index == 1 -> selfPlaylists.count { playlistProviders[it.id].isNullOrEmpty() }
                                    else -> playlistCategoryProviders.getOrNull(index)?.let { provider ->
                                        selfPlaylists.count { provider in playlistProviders[it.id].orEmpty() }
                                    } ?: 0
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(labelRes),
                                            fontSize = 14.sp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = {
                                        selectedCategory = index
                                        deleteMode = false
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
                                    onClick = {
                                        if (deleteMode) pendingDeleteId = playlist.id else detailId = playlist.id
                                    },
                                )
                                if (deleteMode) {
                                    IconButton(
                                        onClick = { pendingDeleteId = playlist.id },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.error),
                                    ) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = stringResource(R.string.delete),
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    val liked = favoriteRevision.let {
                                        FavoritePlaylistStore.contains(context, playlist.id)
                                    }
                                    IconButton(
                                        onClick = {
                                            FavoritePlaylistStore.set(context, playlist.id, !liked)
                                            favoriteRevision += 1
                                        },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.88f)),
                                    ) {
                                        Icon(
                                            imageVector = if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                            contentDescription = null,
                                            tint = if (liked) Color(0xFFE53935) else Color(0xFF8A939E),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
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
                TextButton(onClick = {
                    val name = newName.text.trim()
                    if (name.isNotEmpty()) {
                        store.create(name)
                        newName = TextFieldValue("")
                        refreshKey++
                    }
                    showCreate = false
                }) { Text(stringResource(R.string.create), color = Brand) }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (pendingDeleteId != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text(stringResource(R.string.delete_playlist)) },
            text = { Text(stringResource(R.string.delete_playlist_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    val id = pendingDeleteId
                    if (id != null) store.delete(id)
                    if (id == detailId) detailId = null
                    pendingDeleteId = null
                    deleteMode = false
                    refreshKey++
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteId = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (showPlaylistMenu && detail != null) {
        val currentDetail = detail
        ModalBottomSheet(
            onDismissRequest = { showPlaylistMenu = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(Brand, BrandDark))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = currentDetail.name,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        Text(
                            text = "共 ${currentDetail.count} 首 · 歌单设置",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                            onBatchOperate(detailSongs)
                        },
                    )
                }

                Spacer(Modifier.height(12.dp))
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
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
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PlaylistMenuListRow(
                        icon = Icons.AutoMirrored.Filled.Sort,
                        label = "歌曲检测去重",
                        trailing = "${duplicateSongs.size} 首",
                        onClick = {
                            showPlaylistMenu = false
                            showDuplicateDialog = true
                        },
                    )
                }
            }
        }
    }

    if (showAddAllDialog && detail != null) {
        val currentDetail = detail
        val targets = allPlaylists.filter { it.id != currentDetail.id }
        AlertDialog(
            onDismissRequest = { showAddAllDialog = false },
            title = { Text("全部加入歌单") },
            text = {
                if (targets.isEmpty()) {
                    Text("暂无其他歌单")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(targets, key = { it.id }) { target ->
                            TextButton(
                                onClick = {
                                    val ids = detailSongs.map { it.id }
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            ids.forEach { songId -> store.add(target.id, songId) }
                                        }
                                        refreshKey++
                                        Toast.makeText(context, "已加入《${target.name}》 ${ids.size} 首", Toast.LENGTH_SHORT).show()
                                    }
                                    showAddAllDialog = false
                                },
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
                TextButton(onClick = { showAddAllDialog = false }) { Text(stringResource(R.string.cancel)) }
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (noCoverSongs.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                            items(noCoverSongs, key = { it.id }) { song ->
                                Text(
                                    text = song.title,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (noCoverSongs.isNotEmpty()) {
                        MusicRepository.scanAsync(context)
                        Toast.makeText(context, "已重新扫描本地音乐", Toast.LENGTH_SHORT).show()
                    }
                    showNoCoverDialog = false
                }) { Text(if (noCoverSongs.isEmpty()) "知道了" else "重新扫描", color = Brand) }
            },
            dismissButton = {
                TextButton(onClick = { showNoCoverDialog = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showDuplicateDialog && detail != null) {
        val currentDetail = detail
        AlertDialog(
            onDismissRequest = { showDuplicateDialog = false },
            title = { Text("歌曲检测去重") },
            text = {
                Column {
                    Text(
                        text = if (duplicateSongs.isEmpty()) "没有检测到重复歌曲" else "检测到 ${duplicateSongs.size} 首重复歌曲，将保留每组的第一首",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (duplicateSongs.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                            items(duplicateSongs, key = { it.id }) { song ->
                                Text(
                                    text = song.title,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (duplicateSongs.isNotEmpty()) {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                duplicateSongs.forEach { song -> store.remove(currentDetail.id, song.id) }
                            }
                            refreshKey++
                            Toast.makeText(context, "已移除 ${duplicateSongs.size} 首重复歌曲", Toast.LENGTH_SHORT).show()
                        }
                    }
                    showDuplicateDialog = false
                }) { Text(if (duplicateSongs.isEmpty()) "知道了" else "移除重复项", color = Brand) }
            },
            dismissButton = {
                TextButton(onClick = { showDuplicateDialog = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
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
                TextButton(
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
                TextButton(onClick = { showPlatformImport = false }) {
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
    onClick: () -> Unit,
) {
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
                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = Color.White, modifier = Modifier.size(38.dp))
            }
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    text = playlist.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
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
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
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

private fun findDuplicateSongs(songs: List<Song>): List<Song> {
    val seen = mutableSetOf<String>()
    val duplicates = mutableListOf<Song>()
    songs.forEach { song ->
        val name = song.fileName.ifBlank { song.title }
            .trim()
            .lowercase(Locale.ROOT)
        val key = if (name.isNotBlank()) {
            "name:$name|size:${if (song.fileSize > 0L) song.fileSize.toString() else "unknown"}"
        } else if (song.filePath.isNotBlank()) {
            "path:" + java.io.File(song.filePath).absolutePath.lowercase(Locale.ROOT)
        } else {
            "uri:${song.uri.lowercase(Locale.ROOT)}|id:${song.id}"
        }
        if (!seen.add(key)) duplicates += song
    }
    return duplicates
}
