package com.cerulite.music.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.QualityLabel
import com.cerulite.music.player.PlaybackCache
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.BorderMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val SettingsContentBg: Color @Composable get() = MaterialTheme.colorScheme.background
private val SettingsGroupBg: Color @Composable get() = MaterialTheme.colorScheme.surface
private val SettingsFeatureBg: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
private val SettingsBorder: Color @Composable get() = BorderMuted
private val SettingsTextPrimary: Color @Composable get() = TextPrimaryCompat
private val SettingsTextSecondary: Color @Composable get() = TextSecondaryCompat
private val TdBlu: Color @Composable get() = AppTheme.palette.accent
private val TdDanger: Color @Composable get() = MaterialTheme.colorScheme.error
private val TagBlueBg: Color @Composable get() = AppTheme.palette.accent.copy(alpha = 0.16f)

private val TextPrimaryCompat: Color
    @Composable get() = if (AppTheme.style == com.cerulite.music.data.AppStyle.ORIGINAL) {
        Color(0xFF1E293B)
    } else {
        MaterialTheme.colorScheme.onSurface
    }

private val TextSecondaryCompat: Color
    @Composable get() = if (AppTheme.style == com.cerulite.music.data.AppStyle.ORIGINAL) {
        Color(0xFF64748B)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
private val QualityColors = listOf(
    Color(0xFF93B8F5),
    Color(0xFF0052D9),
    Color(0xFF366EF4),
    Color(0xFF2447A8),
    Color(0xFF182F7A),
)
private val UnknownColor = Color(0xFFB8BCC4)

private const val CACHE_GB = 1024L * 1024L * 1024L

private val cacheQualityOptions = listOf(
    "" to "不限制（缓存所有音质）",
    "128k" to QualityLabel.of("128k"),
    "320k" to QualityLabel.of("320k"),
    "flac" to QualityLabel.of("flac"),
    "flac24bit" to QualityLabel.of("flac24bit"),
    "hires" to QualityLabel.of("hires"),
    "atmos" to QualityLabel.of("atmos"),
    "master" to QualityLabel.of("master"),
)

private data class QualitySegment(
    val label: String,
    val count: Int,
    val bytes: Long,
    val percent: Float,
    val color: Color,
    val unknown: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaybackCacheSettingsScreen(
    onBack: () -> Unit,
    onOpenDirectoryPicker: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var limitInput by remember {
        mutableStateOf((PlayerSettings.getPlaybackCacheLimitBytes(context) / CACHE_GB).coerceAtLeast(1).toString())
    }
    var qualityLimit by remember { mutableStateOf(PlayerSettings.getPlaybackCacheQualityLimit(context)) }
    var cacheEnabled by remember { mutableStateOf(PlayerSettings.isPlaybackCacheEnabled(context)) }
    var cacheDirLabel by remember { mutableStateOf(PlaybackCache.directory(context).absolutePath) }
    var stats by remember { mutableStateOf(PlaybackCache.Stats(0L, 0, emptyList())) }
    var minor by remember { mutableStateOf(PlaybackCache.MinorStat(0L, 0) to PlaybackCache.MinorStat(0L, 0)) }
    var version by remember { mutableIntStateOf(0) }
    var clearing by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var qualityMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(version) {
        stats = withContext(Dispatchers.IO) { PlaybackCache.stats(context) }
        minor = withContext(Dispatchers.IO) { PlaybackCache.minorStats(context) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SettingsTextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = SettingsTextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SettingsContentBg),
            )
        },
        containerColor = SettingsContentBg,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text("下载与存储", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = SettingsTextPrimary)
            }

            item {
                SettingsGroup("存储目录配置", "设置歌曲缓存与下载文件在磁盘上的存放位置") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = {
                                PlayerSettings.resetPlaybackCacheDir(context)
                                cacheDirLabel = PlaybackCache.directory(context).absolutePath
                                Toast.makeText(context, "已重置为默认目录，重启后生效", Toast.LENGTH_SHORT).show()
                            },
                        ) {
                            Text("重置为默认", fontSize = 13.sp, color = SettingsTextSecondary)
                        }
                    }
                    FeatureBox {
                        Text("缓存目录", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = SettingsTextPrimary)
                        Spacer(Modifier.height(4.dp))
                        Text("用于存储歌曲缓存文件，提高播放速度", fontSize = 13.sp, color = SettingsTextSecondary)
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                cacheDirLabel,
                                fontSize = 14.sp,
                                color = SettingsTextPrimary,
                                softWrap = true,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .background(TagBlueBg, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(formatCacheSize(stats.usedBytes), fontSize = 12.sp, color = TdBlu)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onOpenDirectoryPicker() },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("选择目录", fontSize = 13.sp)
                            }
                            TextButton(
                                onClick = { openDirectory(context, PlaybackCache.directory(context)) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("打开目录", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            item {
                SettingsGroup("本地歌曲缓存", "播放时缓存歌曲文件，加速后续播放") {
                    val limitBytes = limitInput.toLongOrNull()?.coerceIn(1L, 1024L)?.times(CACHE_GB) ?: CACHE_GB
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(formatCacheSize(stats.usedBytes), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = SettingsTextPrimary)
                            Spacer(Modifier.width(6.dp))
                            Text("/ ${formatCacheSize(limitBytes)}", fontSize = 13.sp, color = SettingsTextSecondary)
                        }
                        Box(
                            modifier = Modifier
                                .background(SettingsFeatureBg, RoundedCornerShape(50))
                                .border(1.dp, SettingsBorder, RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                if (stats.fileCount > 0) "${stats.fileCount} 个文件" else "暂无缓存文件",
                                fontSize = 12.sp,
                                color = SettingsTextSecondary,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val percent = (stats.usedBytes.toFloat() / limitBytes.coerceAtLeast(1L) * 100f).coerceIn(0f, 100f)
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                        color = if (percent >= 90f) Color(0xFFE37318) else TdBlu,
                        trackColor = SettingsBorder,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(
                            onClick = { showClearConfirm = true },
                            enabled = stats.fileCount > 0 && !clearing,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TdDanger),
                            border = androidx.compose.foundation.BorderStroke(1.dp, SettingsBorder),
                        ) {
                            Text(if (clearing) "正在清除..." else "清除本地缓存", fontSize = 13.sp, color = TdDanger)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = SettingsBorder)
                    Spacer(Modifier.height(12.dp))
                    Text("音质占比", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = SettingsTextPrimary)
                    Spacer(Modifier.height(12.dp))
                    val segments = remember(stats.qualityStats) { buildSegments(stats.qualityStats) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DonutChart(segments, stats.qualityStats.sumOf { it.bytes })
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            if (segments.isEmpty()) {
                                Text("暂无缓存数据", fontSize = 12.sp, color = SettingsTextSecondary)
                            } else {
                                segments.forEach { LegendRow(it) }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        MinorText("封面", minor.first)
                        MinorText("歌词", minor.second)
                    }
                }
            }

            item {
                SettingsGroup("容量与音质") {
                    SettingItemRow("最大缓存容量", "超出后自动按最近最少播放顺序清理旧缓存") {
                        OutlinedTextField(
                            value = limitInput,
                            onValueChange = { limitInput = it.filter { char -> char.isDigit() }.take(4) },
                            singleLine = true,
                            suffix = { Text("GB", fontSize = 12.sp, color = SettingsTextSecondary) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(160.dp).height(56.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingItemRow("缓存音质上限", "高于该音质的歌曲不写入缓存，避免占用过多空间") {
                        ExposedDropdownMenuBox(
                            expanded = qualityMenuExpanded,
                            onExpandedChange = { qualityMenuExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = cacheQualityOptions.firstOrNull { it.first == qualityLimit }?.second.orEmpty(),
                                onValueChange = {},
                                readOnly = true,
                                singleLine = true,
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = qualityMenuExpanded) },
                                modifier = Modifier.width(160.dp).height(56.dp).menuAnchor(
                                    MenuAnchorType.PrimaryNotEditable,
                                    enabled = true,
                                ),
                            )
                            ExposedDropdownMenu(
                                expanded = qualityMenuExpanded,
                                onDismissRequest = { qualityMenuExpanded = false },
                            ) {
                                cacheQualityOptions.forEach { (value, label) ->
                                    DropdownMenuItem(
                                        text = { Text(label, fontSize = 13.sp) },
                                        onClick = {
                                            qualityLimit = value
                                            PlayerSettings.setPlaybackCacheQualityLimit(context, value)
                                            qualityMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = SettingsBorder)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(onClick = {
                            val gb = limitInput.toLongOrNull()?.coerceIn(1L, 1024L)
                            if (gb == null) {
                                Toast.makeText(context, "请输入有效容量", Toast.LENGTH_SHORT).show()
                            } else {
                                PlayerSettings.setPlaybackCacheLimitBytes(context, gb * CACHE_GB)
                                Toast.makeText(context, "缓存策略已保存", Toast.LENGTH_SHORT).show()
                                version++
                            }
                        }) {
                            Text("保存策略", fontSize = 13.sp)
                        }
                        TextButton(onClick = {
                            scope.launch {
                                val freed = withContext(Dispatchers.IO) { PlaybackCache.enforceLimit(context) }
                                version++
                                Toast.makeText(
                                    context,
                                    if (freed > 0L) "已清理 ${formatCacheSize(freed)} 旧缓存" else "当前缓存未超出上限",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }) {
                            Text("立即清理到上限", fontSize = 13.sp, color = TdBlu)
                        }
                    }
                }
            }

            item {
                SettingsGroup("缓存策略", "控制缓存写入时机与容量上限") {
                    FeatureBox {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("自动缓存音乐", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = SettingsTextPrimary)
                                Spacer(Modifier.height(4.dp))
                                Text("播放时自动读取/写入缓存，加速后续播放", fontSize = 13.sp, color = SettingsTextSecondary)
                            }
                            Switch(
                                checked = cacheEnabled,
                                onCheckedChange = {
                                    cacheEnabled = it
                                    PlayerSettings.setPlaybackCacheEnabled(context, it)
                                    Toast.makeText(context, "重启后生效", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("确认清除缓存吗", color = SettingsTextPrimary) },
            text = { Text("这可能会导致歌曲加载缓慢，你确定要清除所有缓存吗？", color = SettingsTextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    scope.launch {
                        clearing = true
                        withContext(Dispatchers.IO) { PlaybackCache.clear(context) }
                        clearing = false
                        version++
                        Toast.makeText(context, "缓存清除成功", Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text("确定清除", color = TdDanger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("我再想想", color = SettingsTextSecondary)
                }
            },
        )
    }

}

private fun openDirectory(context: Context, directory: File) {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val fileUri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", directory)
    }.getOrNull()
    if (fileUri != null) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(fileUri, "resource/folder")
            addFlags(flags)
        }
        if (intent.resolveActivity(context.packageManager) != null) {
            runCatching { context.startActivity(intent) }
                .onFailure { openDocumentTree(context, directory, flags) }
            return
        }
    }
    openDocumentTree(context, directory, flags)
}

private fun openDocumentTree(context: Context, directory: File, flags: Int) {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        addFlags(flags or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        treeUriFromFile(directory)?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
    }
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "无法打开目录", Toast.LENGTH_SHORT).show() }
}

private fun treeUriFromFile(directory: File): Uri? {
    val path = directory.absolutePath.trimEnd('/')
    val primaryRoot = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
    val documentId = when {
        path == primaryRoot -> "primary:"
        path.startsWith("$primaryRoot/") -> "primary:" + path.removePrefix("$primaryRoot/")
        else -> {
            val match = Regex("^/storage/([^/]+)/(.*)$").find(path) ?: return null
            "${match.groupValues[1]}:${match.groupValues[2]}"
        }
    }
    return runCatching {
        DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", documentId)
    }.getOrNull()
}

private fun buildSegments(stats: List<PlaybackCache.QualityStat>): List<QualitySegment> {
    val total = stats.sumOf { it.bytes }.coerceAtLeast(1L)
    return stats.mapIndexed { index, item ->
        val unknown = item.label == "未知"
        QualitySegment(
            label = item.label,
            count = item.count,
            bytes = item.bytes,
            percent = item.bytes.toFloat() / total * 100f,
            color = if (unknown) UnknownColor else QualityColors[index % QualityColors.size],
            unknown = unknown,
        )
    }
}

@Composable
private fun DonutChart(segments: List<QualitySegment>, totalBytes: Long) {
    val borderColor = SettingsBorder
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(96.dp)) {
        Canvas(modifier = Modifier.size(96.dp)) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            if (segments.isEmpty()) {
                drawArc(
                    color = borderColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke),
                )
            } else {
                var start = -90f
                segments.forEach { segment ->
                    val sweep = 360f * segment.percent / 100f
                    drawArc(
                        color = segment.color,
                        startAngle = start,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke),
                    )
                    start += sweep
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(formatCacheSize(totalBytes), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = SettingsTextPrimary)
            Text("音频", fontSize = 11.sp, color = SettingsTextSecondary)
        }
    }
}

@Composable
private fun LegendRow(segment: QualitySegment) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(segment.color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            segment.label,
            fontSize = 11.sp,
            color = SettingsTextPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(58.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "${segment.count} 首",
            fontSize = 11.sp,
            color = SettingsTextSecondary,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            formatCacheSize(segment.bytes),
            fontSize = 11.sp,
            color = SettingsTextSecondary,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1.2f),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "${segment.percent.toInt()}%",
            fontSize = 11.sp,
            color = SettingsTextPrimary,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(30.dp),
        )
    }
}

@Composable
private fun MinorText(name: String, stat: PlaybackCache.MinorStat) {
    Text(
        buildString {
            append(name)
            append(" ")
            append(formatCacheSize(stat.sizeBytes))
            if (stat.count > 0) append(" ${stat.count} 个")
        },
        fontSize = 12.sp,
        color = SettingsTextSecondary,
    )
}

@Composable
private fun SettingsGroup(
    title: String,
    desc: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = SettingsGroupBg),
        border = androidx.compose.foundation.BorderStroke(1.dp, SettingsBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SettingsTextPrimary)
            if (desc != null) {
                Spacer(Modifier.height(4.dp))
                Text(desc, fontSize = 13.sp, color = SettingsTextSecondary)
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = SettingsBorder)
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun FeatureBox(content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(SettingsFeatureBg, RoundedCornerShape(10.dp))
            .border(1.dp, SettingsBorder, RoundedCornerShape(10.dp)),
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
private fun SettingItemRow(
    title: String,
    desc: String,
    control: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(SettingsFeatureBg, RoundedCornerShape(10.dp)).border(1.dp, SettingsBorder, RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = SettingsTextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(desc, fontSize = 12.sp, color = SettingsTextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        control()
    }
}

@Composable
internal fun CacheInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp, color = SettingsTextPrimary, modifier = Modifier.weight(1f))
        Text(value, fontSize = 14.sp, color = SettingsTextPrimary)
    }
}

internal fun formatCacheSize(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb.toLong() -> {
            val value = bytes / gb
            if (value % 1.0 == 0.0) "${value.toLong()} GB" else "%.1f GB".format(value)
        }
        bytes >= mb.toLong() -> {
            val value = bytes / mb
            if (value % 1.0 == 0.0 && value >= 100) "${value.toLong()} MB" else "%.2f MB".format(value)
        }
        bytes >= kb.toLong() -> "%.1f KB".format(bytes / kb)
        else -> "$bytes B"
    }
}
