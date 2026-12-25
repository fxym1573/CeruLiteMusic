package com.cerulite.music.ui.screens

import com.cerulite.music.util.AppToast

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.util.AppLogger

@Composable
fun LogViewerDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(AppLogger.readLog(context)) }
    var size by remember { mutableLongStateOf(AppLogger.logFileSize(context)) }

    fun shareLogFile() {
        val uri = AppLogger.logShareUri(context)
        if (uri == null) {
            AppToast.show(context, "日志文件不存在", AppToast.SHORT)
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "log.txt", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分享日志")
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(chooser) }.onFailure {
            AppLogger.error(context, "LogViewerDialog", "分享日志文件失败", it)
            AppToast.show(context, "无法分享日志文件", AppToast.SHORT)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(
                        "调试日志",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = null)
                    }
                }

                Text(
                    text = "${formatSize(size)} / ${AppLogger.logFilePath()}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                        .padding(12.dp),
                ) {
                    val verticalScroll = rememberScrollState()
                    Text(
                        text = text.ifBlank { "暂无日志" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(verticalScroll),
                    )
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CapsuleTextButton(
                        onClick = ::shareLogFile,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("分享", fontSize = 13.sp, color = Brand)
                    }
                    CapsuleTextButton(
                        onClick = {
                            AppLogger.clearLog(context)
                            text = ""
                            size = 0L
                            AppToast.show(context, "日志已清空", AppToast.SHORT)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("清理", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    }
                    CapsuleTextButton(
                        onClick = {
                            copyToClipboard(context, text)
                            AppToast.show(context, "已复制", AppToast.SHORT)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("复制", fontSize = 13.sp, color = Brand)
                    }
                    CapsuleTextButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("关闭", fontSize = 13.sp, color = Brand)
                    }
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "${bytes / (1024 * 1024)} MB"
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("log", text))
}
