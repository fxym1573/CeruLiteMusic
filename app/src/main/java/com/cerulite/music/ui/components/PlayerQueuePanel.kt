package com.cerulite.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import com.cerulite.music.ui.theme.AppIcons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.data.Song
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.util.TimeUtils
import kotlinx.coroutines.launch

@Composable
fun PlayerQueuePanel(
    songs: List<Song>,
    currentIndex: Int,
    modifier: Modifier = Modifier,
    onJump: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    containerColor: Color? = null,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var showClearConfirm by remember { mutableStateOf(false) }
    val indexWidth = when {
        songs.size >= 1000 -> 40.dp
        songs.size >= 100 -> 32.dp
        else -> 22.dp
    }

    LaunchedEffect(currentIndex) {
        if (currentIndex in songs.indices) {
            listState.animateScrollToItem(currentIndex)
        }
    }

    val panelShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val panelColor = containerColor
        ?: if (AppTheme.dark) Color.Black.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.62f)
    Surface(
        shape = panelShape,
        color = panelColor,
        tonalElevation = 0.dp,
        shadowElevation = 18.dp,
        modifier = modifier.border(
            width = 1.dp,
            color = colors.outlineVariant.copy(alpha = 0.35f),
            shape = panelShape,
        ),
    ) {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "播放列表 (${songs.size})",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = colors.onSurfaceVariant,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                itemsIndexed(songs) { index, song ->
                    val isCurrent = index == currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = 12.dp, vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isCurrent) colors.primaryContainer.copy(alpha = 0.45f)
                                else Color.Transparent,
                            )
                            .clickable { onJump(index) }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = (index + 1).toString().padStart(2, '0'),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isCurrent) Brand else colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width(indexWidth),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                fontSize = 14.sp,
                                color = if (isCurrent) Brand else colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = song.artist.ifBlank { "未知歌手" },
                                fontSize = 12.sp,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = TimeUtils.format(song.durationMs),
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                        IconButton(
                            onClick = { onRemove(index) },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "移除",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        if (currentIndex in songs.indices) {
                            scope.launch { listState.animateScrollToItem(currentIndex) }
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("定位当前播放", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = { showClearConfirm = true },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(AppIcons.Delete, contentDescription = null, tint = Brand, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("清空播放列表", fontSize = 13.sp)
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp),
            title = {
                Text(
                    "清空播放列表",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1F2329),
                )
            },
            text = {
                Text(
                    "确定要清空当前播放列表吗？",
                    fontSize = 13.sp,
                    color = Color(0xFF646A73),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirm = false
                        onClear()
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFEECEC),
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("清空", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Button(
                    onClick = { showClearConfirm = false },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF2F4F7),
                        contentColor = Color(0xFF1F2329),
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("取消", fontSize = 14.sp)
                }
            },
        )
    }
}
