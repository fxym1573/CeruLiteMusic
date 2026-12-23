package com.cerulite.music.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cerulite.music.data.JsPlugin
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PlaylistCategory
import com.cerulite.music.data.PluginPlaylist
import com.cerulite.music.ui.components.CategoryChip
import com.cerulite.music.ui.components.PlatformChip
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.SurfaceMuted
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.PlatformNames
import androidx.compose.runtime.livedata.observeAsState

private val ChipTeal = Color(0xFF4E9E9B)

private data class SquarePlatform(val id: String, val label: String)

private fun buildPlatforms(plugins: List<JsPlugin>): List<SquarePlatform> {
    val map = linkedMapOf<String, String>()
    plugins.forEach { plugin ->
        plugin.sources.forEachIndexed { index, source ->
            if (source == "mix") return@forEachIndexed
            val label = plugin.sourceLabels.getOrNull(index).takeUnless { it.isNullOrBlank() } ?: source
            map.putIfAbsent(source, label)
        }
    }
    return map.map { (id, label) -> SquarePlatform(id, label) }
}

private fun shortLabel(label: String): String = PlatformNames.map(label)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistSquareScreen(
    onBack: () -> Unit,
    onPlaylistClick: (String, String, String, String, String?) -> Unit = { _, _, _, _, _ -> },
    initialPlatformId: String? = null,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pluginVersion by JsPluginRepository.updated.observeAsState(0)
    val plugins = remember(pluginVersion) { JsPluginRepository.all(context).filter { it.enabled } }
    val platforms = remember(plugins) { buildPlatforms(plugins) }

    var selectedPlatformId by remember { mutableStateOf(initialPlatformId) }
    val selectedPlatformIdEffective = remember(platforms, selectedPlatformId) {
        platforms.firstOrNull { it.id == selectedPlatformId }?.id ?: platforms.firstOrNull()?.id
    }
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }
    var categories by remember { mutableStateOf<List<PlaylistCategory>>(emptyList()) }
    var playlists by remember { mutableStateOf<List<PluginPlaylist>>(emptyList()) }

    LaunchedEffect(selectedPlatformIdEffective, pluginVersion) {
        categories = try {
            JsPluginRepository.playlistCategories(context, selectedPlatformIdEffective)
        } catch (e: Exception) {
            AppLogger.error(context, "PlaylistSquareScreen", "加载歌单分类失败 platform=$selectedPlatformIdEffective", e)
            emptyList()
        }
    }
    LaunchedEffect(selectedPlatformIdEffective, selectedCategoryId, pluginVersion) {
        playlists = try {
            JsPluginRepository.categoryPlaylists(context, selectedPlatformIdEffective, selectedCategoryId)
        } catch (e: Exception) {
            AppLogger.error(context, "PlaylistSquareScreen", "加载分类歌单失败 platform=$selectedPlatformIdEffective category=$selectedCategoryId", e)
            emptyList()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("歌单", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = SurfaceMuted,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    platforms.forEach { platform ->
                        PlatformChip(
                            label = shortLabel(platform.label),
                            selected = platform.id == selectedPlatformIdEffective,
                            onClick = {
                                selectedPlatformId = platform.id
                                selectedCategoryId = null
                            },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                categories.forEach { category ->
                    CategoryChip(
                        label = category.name,
                        selected = category.id == (selectedCategoryId ?: categories.firstOrNull()?.id),
                        hot = category.hot,
                        onClick = { selectedCategoryId = category.id },
                    )
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = 8.dp,
                    bottom = 8.dp + com.cerulite.music.ui.MiniPlayerHeight,
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (playlists.isEmpty()) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(3) }) {
                        Text(
                            text = "暂无歌单",
                            color = colors.onSurfaceVariant,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else {
                    items(playlists, key = { "${it.pluginId}:${it.providerId}:${it.id}" }) { playlist ->
                        SquarePlaylistCard(
                            playlist = playlist,
                            onClick = {
                                onPlaylistClick(
                                    playlist.pluginId,
                                    playlist.originId.ifBlank { playlist.providerId },
                                    playlist.id,
                                    playlist.title,
                                    playlist.coverUrl,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SquarePlaylistCard(
    playlist: PluginPlaylist,
    onClick: () -> Unit,
) {
    Column(modifier = Modifier.clickable { onClick() }) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(Brand, Brand.copy(alpha = 0.5f)))),
        ) {
            if (!playlist.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = playlist.coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = playlist.title,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
