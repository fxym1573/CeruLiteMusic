package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.ui.components.SongRow
import com.cerulite.music.ui.components.rememberSongs
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.BrandDeep

@Composable
fun FavoritesScreen(
    onBack: () -> Unit,
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
) {
    val context = LocalContext.current
    val store = remember { PlaylistStore(context) }
    val songs = rememberSongs()
    var refreshKey by remember { mutableIntStateOf(0) }
    var selectedTab by remember { mutableIntStateOf(0) }

    val favoriteSongIds = remember(songs, refreshKey) { store.songs(PlaylistStore.FAVORITES_ID) }
    // 插件音源（青听等）的歌曲只注册在 SongRegistry，不在本机 MusicRepository 里。
    // 用 SongRegistry.find 同时覆盖 plugin/local/本机三处，避免收藏数有值但列表为空。
    val favoriteSongs = remember(favoriteSongIds, refreshKey) {
        favoriteSongIds.mapNotNull { SongRegistry.find(it) }
    }

    val tabs = listOf(
        FavoriteTab(stringResource(R.string.favorites_tab_songs), favoriteSongIds.size),
        FavoriteTab(stringResource(R.string.favorites_tab_playlists), 0),
        FavoriteTab(stringResource(R.string.favorites_tab_mv), 0),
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
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(favoriteSongs, key = { it.id }) { song ->
                    SongRow(
                        song = song,
                        onClick = { onPlayOne(song) },
                        onMoreClick = { onSongMoreClick(song) },
                    )
                }
            }
        } else {
            FavoriteEmptyState(
                icon = when (selectedTab) {
                    1 -> Icons.AutoMirrored.Filled.PlaylistPlay
                    2 -> Icons.Filled.MusicNote
                    else -> Icons.Filled.Favorite
                },
                title = when (selectedTab) {
                    1 -> stringResource(R.string.favorites_empty_playlists)
                    2 -> stringResource(R.string.favorites_empty_mv)
                    else -> stringResource(R.string.favorites_empty_songs)
                },
                hint = if (selectedTab == 0) stringResource(R.string.favorites_empty_songs_hint) else null,
                modifier = Modifier.weight(1f),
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
