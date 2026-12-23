package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import coil.compose.AsyncImage
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.FavoritePlaylistStore
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.Playlist
import com.cerulite.music.data.PlaylistImporter
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSource
import com.cerulite.music.ui.components.SongRow
import com.cerulite.music.ui.components.rememberSongs
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.BrandDark
import com.cerulite.music.ui.theme.BrandDeep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun FavoritesScreen(
    onBack: () -> Unit,
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    onOpenPlaylist: (Long) -> Unit = {},
) {
    val context = LocalContext.current
    val store = remember { PlaylistStore(context) }
    val songs = rememberSongs()
    var refreshKey by remember { mutableIntStateOf(0) }
    var selectedTab by remember { mutableIntStateOf(0) }

    val favoriteSongIds = remember(songs, refreshKey) { store.songs(PlaylistStore.FAVORITES_ID) }
    // 插件音源的歌曲只注册在 SongRegistry；重启后注册表为空时再从 imported_songs 恢复，
    // 与歌单详情页保持一致，避免收藏数有值但列表为空。
    val favoriteSongs = remember(favoriteSongIds, refreshKey) {
        favoriteSongIds.mapNotNull { songId ->
            SongRegistry.find(songId) ?: store.importedSong(songId)?.let { raw ->
                runCatching { PlaylistImporter.restore(raw) }.getOrNull()?.also { SongRegistry.register(it) }
            }
        }
    }
    val favoritePlaylists = remember(refreshKey) {
        val likedIds = FavoritePlaylistStore.get(context)
        store.playlists().filter { it.id in likedIds }
    }
    // 封面取第一首单曲（含本地内嵌封面与在线歌曲封面），与「我的歌单」页一致
    val favoritePlaylistFirstSongs = remember(favoritePlaylists, songs, refreshKey) {
        favoritePlaylists.associate { playlist ->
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

    val tabs = listOf(
        FavoriteTab(stringResource(R.string.favorites_tab_songs), favoriteSongs.size),
        FavoriteTab(stringResource(R.string.favorites_tab_playlists), favoritePlaylists.size),
    )

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
            Text(
                text = stringResource(R.string.favorites_title),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, tab ->
                val selected = selectedTab == index
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Brand.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { selectedTab = index }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = tab.label,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) BrandDeep else Color(0xFF7A838E),
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(if (selected) Brand else MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tab.count.toString(),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) AppTheme.palette.onAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(
                        modifier = Modifier
                            .width(24.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (selected) Brand else Color.Transparent),
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

        if (selectedTab == 0 && favoriteSongs.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
            ) {
                items(favoriteSongs, key = { it.id }) { song ->
                    SongRow(
                        song = song,
                        isFavorite = true,
                        onFavoriteClick = {
                            store.remove(PlaylistStore.FAVORITES_ID, song.id)
                            refreshKey += 1
                        },
                        onClick = { onPlayOne(song) },
                        onMoreClick = { onSongMoreClick(song) },
                    )
                }
            }
        } else if (selectedTab == 1 && favoritePlaylists.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
            ) {
                items(favoritePlaylists, key = { it.id }) { playlist ->
                    FavoritePlaylistRow(
                        playlist = playlist,
                        firstSong = favoritePlaylistFirstSongs[playlist.id],
                        onClick = { onOpenPlaylist(playlist.id) },
                        onFavoriteClick = {
                            FavoritePlaylistStore.set(context, playlist.id, false)
                            refreshKey += 1
                        },
                    )
                }
            }
        } else {
            FavoriteEmptyState(
                icon = if (selectedTab == 1) Icons.AutoMirrored.Filled.PlaylistPlay else Icons.Filled.Favorite,
                title = if (selectedTab == 1) {
                    stringResource(R.string.favorites_empty_playlists)
                } else {
                    stringResource(R.string.favorites_empty_songs)
                },
                hint = if (selectedTab == 1) {
                    stringResource(R.string.favorites_empty_playlists_hint)
                } else {
                    stringResource(R.string.favorites_empty_songs_hint)
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun FavoritePlaylistRow(
    playlist: Playlist,
    firstSong: Song?,
    onClick: () -> Unit,
    onFavoriteClick: () -> Unit,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(8.dp))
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
                Icon(
                    Icons.Filled.QueueMusic,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = playlist.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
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
        IconButton(onClick = onFavoriteClick, modifier = Modifier.size(36.dp)) {
            Icon(
                Icons.Filled.Favorite,
                contentDescription = null,
                tint = Color(0xFFE53935),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun FavoriteEmptyState(
    icon: ImageVector,
    title: String,
    hint: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(92.dp)
                .clip(CircleShape)
                .background(Brand.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = Brand,
                modifier = Modifier.size(44.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF4C545E),
        )
        if (hint != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = hint,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private data class FavoriteTab(val label: String, val count: Int)
