package com.cerulite.music.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cerulite.music.BuildConfig
import com.cerulite.music.update.ApkDownloader
import com.cerulite.music.update.ApkInstaller
import com.cerulite.music.update.MirrorSelector
import com.cerulite.music.update.UpdateChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 应用更新弹窗：完整的「检查 -> 展示 -> 镜像测速 -> 下载 -> 安装」流程。
 * 与电脑端/ClashMeta 的更新体验一致，配色跟随 App 主题。
 * 点击「关于 Ceru Lite」触发。
 */
@Composable
fun AppUpdateDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    var phase by remember { mutableStateOf<Phase>(Phase.Checking) }
    var result by remember { mutableStateOf<UpdateChecker.Result?>(null) }
    var mirrors by remember { mutableStateOf<List<MirrorSelector.Mirror>>(emptyList()) }
    var selectedMirror by remember { mutableStateOf("") }
    var probeDone by remember { mutableStateOf(false) }
    var showMirrorPicker by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ApkDownloader.Progress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var downloadUri by remember { mutableStateOf<Uri?>(null) }
    var cancelling by remember { mutableStateOf(false) }
    var retryTick by remember { mutableIntStateOf(0) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    val installPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (ApkInstaller.canInstallUnknownApps(context)) {
            downloadUri?.let { launchInstall(context, it) }
        }
    }

    fun startInstall(uri: Uri) {
        if (ApkInstaller.canInstallUnknownApps(context)) {
            launchInstall(context, uri)
            phase = Phase.Installing
        } else {
            installPermissionLauncher.launch(ApkInstaller.unknownSourcesSettingsIntent(context))
            phase = Phase.Installing
        }
    }

    // 检查更新（进入即执行，retryTick 变化时重试）
    LaunchedEffect(retryTick) {
        phase = Phase.Checking
        error = null
        try {
            val r = UpdateChecker.checkLatest(context)
            if (r.downloadUrl.isBlank()) {
                error = "最新版本暂无可供下载的 APK 安装包"
                phase = Phase.Error
                return@LaunchedEffect
            }
            if (!UpdateChecker.isNewer(r.version, BuildConfig.VERSION_NAME)) {
                phase = Phase.NoUpdate
                return@LaunchedEffect
            }
            result = r
            phase = Phase.Found
            // 镜像测速延后到点击「立即更新」后进行
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "检查更新失败"
            phase = Phase.Error
        }
    }

    // 离开弹窗时取消下载
    DisposableEffect(Unit) {
        onDispose { downloadJob?.cancel() }
    }

    // 点击「立即更新」：先弹出独立的镜像测速选择窗，再开始测速
    fun openMirrorPicker() {
        showMirrorPicker = true
        probeDone = false
        mirrors = emptyList()
        selectedMirror = ""
        scope.launch {
            val probed = MirrorSelector.probeAll(context)
            mirrors = probed
            val best = probed.firstOrNull { !it.isDirect && it.latencyMs != null }?.url ?: ""
            selectedMirror = best
            probeDone = true
        }
    }

    fun startDownload(r: UpdateChecker.Result) {
        cancelling = false
        progress = null
        phase = Phase.Downloading
        downloadJob = scope.launch {
            try {
                val url = MirrorSelector.buildUrl(selectedMirror, r.downloadUrl)
                val uri = ApkDownloader.download(
                    context,
                    url,
                    r.downloadName,
                    onProgress = { p -> withContext(Dispatchers.Main) { progress = p } },
                    isCancelled = { cancelling },
                )
                downloadUri = uri
                startInstall(uri)
            } catch (e: CancellationException) {
                phase = Phase.Found
            } catch (e: Exception) {
                error = e.message ?: "下载失败"
                phase = Phase.Error
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = true),
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                shape = RoundedCornerShape(8.dp),
                color = colors.surfaceContainerLow,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
            ) {
                Column(modifier = Modifier.heightIn(max = 560.dp)) {
                    // 标题栏
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "检查更新",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = colors.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)

                    // 内容区
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                    ) {
                        when (phase) {
                            Phase.Checking -> CheckingView()
                            Phase.NoUpdate -> NoUpdateView(colors)
                            is Phase.Error -> ErrorView(error.orEmpty(), colors)
                            Phase.Found -> result?.let { r -> FoundView(r = r, colors = colors) } ?: CheckingView()
                            Phase.Downloading -> result?.let { r ->
                                DownloadingView(r, progress, colors)
                            } ?: CheckingView()
                            Phase.Installing -> InstallingView(colors)
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)

                    // 底部按钮
                    Actions(
                        phase = phase,
                        canCancel = cancelling,
                        onDismiss = onDismiss,
                        onUpdate = { openMirrorPicker() },
                        onRetry = { retryTick++ },
                        onCancel = { cancelling = true },
                    )
                }
            }
        }
    }

    // 独立的镜像测速选择弹窗（对齐 ClashMeta：点「立即更新」后才弹出并测速）
    if (showMirrorPicker) {
        MirrorPickerDialog(
            mirrors = mirrors,
            selectedMirror = selectedMirror,
            probeDone = probeDone,
            onSelect = { selectedMirror = it },
            onStart = {
                showMirrorPicker = false
                result?.let { startDownload(it) }
            },
            onDismiss = { showMirrorPicker = false },
            colors = colors,
        )
    }
}

@Composable
private fun CheckingView() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text("正在检查更新…", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NoUpdateView(colors: androidx.compose.material3.ColorScheme) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("✓", fontSize = 40.sp, color = colors.primary)
        Spacer(Modifier.height(12.dp))
        Text("已是最新版本", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(
            "当前版本 v${BuildConfig.VERSION_NAME}",
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun ErrorView(message: String, colors: androidx.compose.material3.ColorScheme) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
        Text("检查更新失败", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.error)
        Spacer(Modifier.height(8.dp))
        Text(message, fontSize = 13.sp, lineHeight = 20.sp, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun FoundView(
    r: UpdateChecker.Result,
    colors: androidx.compose.material3.ColorScheme,
) {
    Text("发现新版本", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.primary)
    Spacer(Modifier.height(12.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp))
            .padding(16.dp),
    ) {
        InfoRow("当前版本", "v${BuildConfig.VERSION_NAME}", colors)
        Spacer(Modifier.height(8.dp))
        InfoRow("新版本", r.tag, colors, colors.primary, true)
        Spacer(Modifier.height(8.dp))
        InfoRow("发布时间", r.publishedAt, colors)
    }
    val notes = r.changes.ifBlank { r.body }
    if (notes.isNotBlank()) {
        Spacer(Modifier.height(16.dp))
        Text("更新说明", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        Spacer(Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp))
                .padding(16.dp),
        ) {
            Text(notes, fontSize = 13.sp, lineHeight = 20.sp, color = colors.onSurfaceVariant)
        }
    }
}

/** 独立的镜像测速选择弹窗：对齐 ClashMeta 的下载源选择体验。 */
@Composable
private fun MirrorPickerDialog(
    mirrors: List<MirrorSelector.Mirror>,
    selectedMirror: String,
    probeDone: Boolean,
    onSelect: (String) -> Unit,
    onStart: () -> Unit,
    onDismiss: () -> Unit,
    colors: androidx.compose.material3.ColorScheme,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = true),
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                shape = RoundedCornerShape(8.dp),
                color = colors.surfaceContainerLow,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
            ) {
                Column(modifier = Modifier.heightIn(max = 520.dp)) {
                    // 标题栏
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "选择下载线路",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = colors.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)

                    // 线路列表
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        if (!probeDone) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    color = colors.primary,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text("正在测速下载线路…", fontSize = 13.sp, color = colors.onSurfaceVariant)
                            }
                        } else {
                            mirrors.forEach { m ->
                                val isSelected = m.url == selectedMirror
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            if (isSelected) colors.primaryContainer else colors.surfaceContainer,
                                        )
                                        .border(
                                            1.dp,
                                            if (isSelected) colors.primary else colors.outlineVariant,
                                            RoundedCornerShape(6.dp),
                                        )
                                        .clickable { onSelect(m.url) }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    androidx.compose.material3.RadioButton(
                                        selected = isSelected,
                                        onClick = { onSelect(m.url) },
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = mirrorLabelOne(m),
                                        fontSize = 13.sp,
                                        color = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = onDismiss) { Text("取消") }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = onStart,
                            enabled = probeDone,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary,
                            ),
                        ) { Text("开始下载") }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadingView(
    r: UpdateChecker.Result,
    progress: ApkDownloader.Progress?,
    colors: androidx.compose.material3.ColorScheme,
) {
    Text("正在下载 ${r.tag}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
    Spacer(Modifier.height(16.dp))
    val pct = progress?.percent ?: -1
    if (pct >= 0) {
        LinearProgressIndicator(
            progress = { pct / 100f },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = colors.primary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "$pct%  ${formatBytes(progress?.downloaded ?: 0L)} / ${formatBytes(progress?.total ?: 0L)}",
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
        )
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
        Spacer(Modifier.height(8.dp))
        Text("已下载 ${formatBytes(progress?.downloaded ?: 0L)}", fontSize = 12.sp, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun InstallingView(colors: androidx.compose.material3.ColorScheme) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("下载完成", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.primary)
        Spacer(Modifier.height(8.dp))
        Text("已拉起系统安装器，请完成安装", fontSize = 13.sp, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun Actions(
    phase: Phase,
    canCancel: Boolean,
    onDismiss: () -> Unit,
    onUpdate: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (phase) {
            Phase.Checking -> OutlinedButton(onClick = onDismiss) { Text("取消") }
            Phase.NoUpdate -> Button(onClick = onDismiss) { Text("确定") }
            is Phase.Error -> {
                OutlinedButton(onClick = onDismiss) { Text("关闭") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onRetry) { Text("重试") }
            }
            Phase.Found -> {
                OutlinedButton(onClick = onDismiss) { Text("稍后") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onUpdate,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) { Text("立即更新") }
            }
            Phase.Downloading -> {
                OutlinedButton(onClick = onCancel, enabled = !canCancel) {
                    Text(if (canCancel) "取消中…" else "取消下载")
                }
            }
            Phase.Installing -> Button(onClick = onDismiss) { Text("关闭") }
        }
    }
}

private sealed interface Phase {
    data object Checking : Phase
    data object NoUpdate : Phase
    data object Error : Phase
    data object Found : Phase
    data object Downloading : Phase
    data object Installing : Phase
}

@Composable
private fun InfoRow(label: String, value: String, colors: androidx.compose.material3.ColorScheme, valueColor: Color? = null, bold: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, color = colors.onSurfaceVariant)
        Text(value, fontSize = 12.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium, color = valueColor ?: colors.onSurface)
    }
}

private fun mirrorLabelOne(m: MirrorSelector.Mirror): String {
    if (m.isDirect) return "GitHub 直连${m.latencyMs?.let { " (${it}ms)" } ?: ""}"
    val host = m.url.trim().trimEnd('/').removePrefix("https://").removePrefix("http://")
    return "$host${m.latencyMs?.let { " (${it}ms)" } ?: " (超时)"}"
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    return if (unit == 0) "${value.toLong()} ${units[unit]}" else "%.1f ${units[unit]}".format(value)
}

private fun launchInstall(context: Context, uri: Uri) {
    val intent: Intent = ApkInstaller.installIntent(uri)
    context.startActivity(intent)
}
