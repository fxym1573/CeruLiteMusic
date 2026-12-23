package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.PlaybackHistoryStore
import com.cerulite.music.data.Song
import com.cerulite.music.ui.components.PlayAllButton
import com.cerulite.music.ui.components.SongRow
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.BrandDeep
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onPlayAll: (List<Song>, Int) -> Unit,
    onPlayOne: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit,
) {
    val context = LocalContext.current
    val version by PlaybackHistoryStore.updated.observeAsState(0)
    val entries = remember(version) { PlaybackHistoryStore.entries(context) }
    val songs = remember(entries) { entries.map { it.song } }
    var showClearConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { PlaybackHistoryStore.ensureLoaded(context) }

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
                text = stringResource(R.string.profile_history),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            CapsuleTextButton(
                onClick = { showClearConfirm = true },
                enabled = entries.isNotEmpty(),
            ) {
                Text(stringResource(R.string.history_clear))
            }
        }

        if (entries.isEmpty()) {
            HistoryEmptyState(modifier = Modifier.weight(1f))
            return@Column
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.history_count, entries.size),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }

        PlayAllButton(
            onPlayAll = { onPlayAll(songs, 0) },
            count = songs.size,
            containerColor = Brand,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = com.cerulite.music.ui.MiniPlayerHeight),
        ) {
            items(entries, key = { "${it.song.id}-${it.song.sourceType.name}-${it.playedAt}" }) { entry ->
                Column {
                    SongRow(
                        song = entry.song,
                        onClick = { onPlayOne(entry.song) },
                        onMoreClick = { onSongMoreClick(entry.song) },
                    )
                    Text(
                        text = stringResource(R.string.history_played_at, formatPlayedAt(entry.playedAt)),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 74.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.history_clear)) },
            text = { Text(stringResource(R.string.history_clear_confirm)) },
            confirmButton = {
                CapsuleTextButton(
                    onClick = {
                        PlaybackHistoryStore.clear(context)
                        showClearConfirm = false
                    },
                ) {
                    Text(stringResource(R.string.history_clear))
                }
            },
            dismissButton = {
                CapsuleTextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun HistoryEmptyState(modifier: Modifier = Modifier) {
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
                Icons.Filled.History,
                contentDescription = null,
                tint = BrandDeep,
                modifier = Modifier.size(44.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.history_empty),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF4C545E),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.history_empty_hint),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatPlayedAt(timestamp: Long): String {
    val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    return formatter.format(Date(timestamp))
}
