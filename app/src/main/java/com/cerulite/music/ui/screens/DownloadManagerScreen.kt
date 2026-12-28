package com.cerulite.music.ui.screens

import com.cerulite.music.util.AppToast

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import com.cerulite.music.ui.theme.AppIcons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.data.DownloadStatus
import com.cerulite.music.data.DownloadStore
import com.cerulite.music.data.DownloadTask
import com.cerulite.music.ui.theme.Brand
import java.io.File

private data class DownloadFilter(
    val label: String,
    val icon: ImageVector,
    val count: Int = 0,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadManagerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val version by DownloadStore.updated.observeAsState(0)
    val allTasks = remember(version) { DownloadStore.tasks(context) }
    val filters = listOf(
        DownloadFilter("全部", Icons.Filled.Download, allTasks.size),
        DownloadFilter("排队中", Icons.Filled.Schedule, allTasks.count { it.status == DownloadStatus.QUEUED }),
        DownloadFilter("下载中", Icons.Filled.Download, allTasks.count { it.status == DownloadStatus.DOWNLOADING }),
        DownloadFilter("成功", Icons.Filled.CheckCircle, allTasks.count { it.status == DownloadStatus.SUCCESS }),
        DownloadFilter("失败", Icons.Filled.ErrorOutline, allTasks.count { it.status == DownloadStatus.FAILED }),
    )
    var selected by remember { mutableIntStateOf(0) }
    var pendingDelete by remember { mutableStateOf<DownloadTask?>(null) }
    var deleteFileToo by remember { mutableStateOf(true) }
    val visibleTasks = remember(version, selected) {
        when (selected) {
            1 -> allTasks.filter { it.status == DownloadStatus.QUEUED }
            2 -> allTasks.filter { it.status == DownloadStatus.DOWNLOADING }
            3 -> allTasks.filter { it.status == DownloadStatus.SUCCESS }
            4 -> allTasks.filter { it.status == DownloadStatus.FAILED }
            else -> allTasks
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(colors.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = colors.onBackground)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "下载管理",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { DownloadStore.clear(context) }) {
                Icon(AppIcons.Delete, contentDescription = "清空", tint = Brand)
            }
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(colors.onSurface.copy(alpha = 0.08f))
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            filters.forEachIndexed { index, filter ->
                val active = index == selected
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) Brand else Color.Transparent)
                        .clickable { selected = index }
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            filter.icon,
                            contentDescription = null,
                            tint = if (active) Color.White else colors.onSurfaceVariant,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = filter.label,
                            fontSize = 10.sp,
                            lineHeight = 10.sp,
                            maxLines = 1,
                            color = if (active) Color.White else colors.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "(${filter.count})",
                        fontSize = 9.sp,
                        lineHeight = 9.sp,
                        color = if (active) Color.White.copy(alpha = 0.9f) else colors.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = if (visibleTasks.isEmpty()) Alignment.Center else Alignment.TopStart,
        ) {
            if (visibleTasks.isEmpty()) {
                Text(
                    text = "暂无下载记录",
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 8.dp,
                        bottom = 8.dp + com.cerulite.music.ui.MiniPlayerHeight,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(visibleTasks, key = { it.id }) { task ->
                        DownloadTaskItem(
                            task = task,
                            onDelete = {
                                pendingDelete = task
                                deleteFileToo = task.uri.isNotBlank()
                            },
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除下载任务") },
            text = {
                Column {
                    Text(
                        text = "确定删除《${task.title}》的下载记录吗？",
                        fontSize = 14.sp,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.clickable(enabled = task.uri.isNotBlank()) {
                            deleteFileToo = !deleteFileToo
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = deleteFileToo && task.uri.isNotBlank(),
                            onCheckedChange = { deleteFileToo = it },
                            enabled = task.uri.isNotBlank(),
                        )
                        Text("同时删除已下载的本地文件", fontSize = 13.sp, color = colors.onSurface)
                    }
                    if (task.uri.isBlank()) {
                        Text(
                            text = "该任务没有关联的本地文件",
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                CapsuleTextButton(onClick = {
                    if (deleteFileToo && task.uri.isNotBlank()) {
                        deleteDownloadedFile(context, task.uri)
                    }
                    DownloadStore.cancelAndRemove(context, task.id)
                    pendingDelete = null
                    AppToast.show(context, "已删除下载记录", AppToast.SHORT)
                }) { Text("删除", color = colors.error) }
            },
            dismissButton = {
                CapsuleTextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun DownloadTaskItem(task: DownloadTask, onDelete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val title = buildString {
        if (task.isMv) append("[MV] ")
        append(task.title)
        if (task.artist.isNotBlank()) append(" - ${task.artist}")
    }
    val statusText = when (task.status) {
        DownloadStatus.QUEUED -> "排队中"
        DownloadStatus.DOWNLOADING -> "下载中"
        DownloadStatus.SUCCESS -> "成功"
        DownloadStatus.FAILED -> "失败"
    }
    val statusColor = when (task.status) {
        DownloadStatus.DOWNLOADING -> Color(0xFF3F7FE0)
        DownloadStatus.SUCCESS -> Brand
        DownloadStatus.FAILED -> colors.error
        else -> colors.onSurfaceVariant
    }
    val progress = task.progress.coerceIn(0, 100)
    val canPause = task.status == DownloadStatus.QUEUED || task.status == DownloadStatus.DOWNLOADING

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1.35f)) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = statusText,
                        fontSize = 8.sp,
                        lineHeight = 8.sp,
                        color = statusColor,
                    )
                    Text(
                        text = " ${formatSpeed(task.speedBps)} ${formatByteCount(task.downloadedBytes)} / ${formatByteCount(task.totalBytes)}",
                        fontSize = 8.sp,
                        lineHeight = 8.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.weight(0.9f).height(4.dp),
                color = statusColor,
                trackColor = colors.outlineVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$progress%",
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            if (canPause) {
                Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Filled.Pause,
                        contentDescription = "暂停",
                        tint = colors.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                Spacer(Modifier.size(22.dp))
            }
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "删除任务",
                    tint = colors.error,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
    }
}

private fun formatByteCount(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}

private fun formatSpeed(bytesPerSecond: Long): String = "${formatByteCount(bytesPerSecond)}/s"

private fun deleteDownloadedFile(context: Context, uriString: String) {
    runCatching {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file") {
            uri.path?.let { File(it).delete() }
        } else {
            context.applicationContext.contentResolver.delete(uri, null, null)
        }
    }
}
