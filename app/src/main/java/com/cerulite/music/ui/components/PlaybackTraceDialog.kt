package com.cerulite.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cerulite.music.data.Song
import com.cerulite.music.player.PlaybackTrace
import com.cerulite.music.player.PlaybackTraceStore
import com.cerulite.music.ui.theme.Brand

@Composable
fun PlaybackTraceDialog(
    song: Song,
    onDismiss: () -> Unit,
) {
    val traces = remember { PlaybackTraceStore.snapshot() }
    val colors = MaterialTheme.colorScheme
    val currentSongTrace = remember(traces, song.title) {
        traces.firstOrNull { it.songName == song.title } ?: traces.firstOrNull()
    }
    val statusText = when (currentSongTrace?.status) {
        "resolving" -> "正在解析"
        "ready" -> "音频就绪"
        "playing" -> "已开始播放"
        "failed" -> "播放失败"
        "cancelled" -> "已取消"
        else -> "未知"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerLow,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("歌曲来源链路", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.onSurface, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = null, tint = colors.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (currentSongTrace == null) {
                    Text("暂无播放记录", fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
                    return@Column
                }
                TraceHero(trace = currentSongTrace, song = song, statusText = statusText)
                Spacer(Modifier.height(14.dp))
                Text("播放步骤", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (currentSongTrace.omitted > 0) {
                        item {
                            Text(
                                "已折叠 ${currentSongTrace.omitted} 个较早步骤",
                                fontSize = 11.sp,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    itemsIndexed(currentSongTrace.steps.drop(1)) { index, step ->
                        TraceStepItem(step = step, index = index)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun TraceHero(trace: PlaybackTrace, song: Song, statusText: String) {
    val colors = MaterialTheme.colorScheme
    val route = buildList {
        add(platformName(trace.source))
        if (trace.targetSource.isNotBlank()) {
            val target = platformName(trace.targetSource)
            if (target != firstOrNull()) add(target)
        }
    }.joinToString(" → ")
    val output = buildList {
        if (route.isNotBlank()) add(route)
        if (trace.targetQuality.isNotBlank()) add(trace.targetQuality)
    }.joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceContainer)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (song.coverUrl != null) {
                AsyncImage(
                    model = song.coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(50.dp),
                )
            } else {
                Icon(Icons.Filled.MusicNote, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(trace.songName.ifBlank { "未知歌曲" }, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.onSurface, maxLines = 1)
            if (output.isNotBlank()) {
                Text(output, fontSize = 11.sp, color = colors.onSurfaceVariant, maxLines = 2)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(statusText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Brand)
            Text("%.2f s".format(trace.elapsedMs / 1000f), fontSize = 11.sp, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun TraceStepItem(step: com.cerulite.music.player.TraceStep, index: Int) {
    val colors = MaterialTheme.colorScheme
    val tint = when (step.type) {
        "error" -> androidx.compose.ui.graphics.Color(0xFFCC4852)
        "warning" -> androidx.compose.ui.graphics.Color(0xFFAA610F)
        "success" -> androidx.compose.ui.graphics.Color(0xFF168957)
        else -> colors.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainer.copy(alpha = 0.6f))
            .padding(10.dp),
    ) {
        Text("${index + 1}.", fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.width(22.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(step.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface, modifier = Modifier.weight(1f))
                Text("+%.2f s".format(step.elapsedMs / 1000f), fontSize = 11.sp, color = colors.onSurfaceVariant)
            }
            if (step.detail.isNotBlank()) {
                Text(step.detail, fontSize = 11.sp, color = tint)
            }
            val labels = buildList {
                if (step.source.isNotBlank()) add(platformName(step.source))
            }.distinct()
            if (labels.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(labels.joinToString(" · "), fontSize = 10.sp, color = colors.onSurfaceVariant)
            }
        }
    }
}

private fun platformName(source: String): String = when {
    source.equals("local", ignoreCase = true) -> "本地音乐"
    source.equals("netease", ignoreCase = true) || source.equals("wy", ignoreCase = true) -> "网易云音乐"
    source.equals("qq", ignoreCase = true) || source.equals("tx", ignoreCase = true) -> "QQ音乐"
    source.equals("kugou", ignoreCase = true) || source.equals("kg", ignoreCase = true) -> "酷狗音乐"
    source.equals("kuwo", ignoreCase = true) || source.equals("kw", ignoreCase = true) -> "酷我音乐"
    source.equals("bilibili", ignoreCase = true) || source.equals("bili", ignoreCase = true) -> "哔哩哔哩"
    else -> source
}

private fun pluginName(id: String): String = id
