package com.cerulite.music.ui.screens

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import coil.Coil
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import com.cerulite.music.R
import com.cerulite.music.data.DownloadSettings
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.player.DesktopLyricsService
import com.cerulite.music.player.FFmpegInstaller
import com.cerulite.music.player.PlaybackCache
import com.cerulite.music.player.PlaybackResolver
import com.cerulite.music.ui.components.DirectoryPickerChooser
import com.cerulite.music.ui.components.FileAccess
import com.cerulite.music.ui.components.PickerTarget
import com.cerulite.music.ui.components.rememberDirectoryPickerController
import com.cerulite.music.ui.theme.BorderMuted
import com.cerulite.music.ui.theme.BorderSoft
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.Ink
import com.cerulite.music.ui.theme.InkMuted
import com.cerulite.music.ui.theme.InkSoft
import com.cerulite.music.ui.theme.InkSubtle
import com.cerulite.music.ui.theme.SettingsGradientBottom
import com.cerulite.music.ui.theme.SettingsGradientMid
import com.cerulite.music.ui.theme.SettingsGradientTop
import com.cerulite.music.ui.theme.SettingsDivider
import com.cerulite.music.ui.theme.SurfaceMuted
import com.cerulite.music.util.AppLogger
import com.cerulite.music.ui.screens.LogViewerDialog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, coil.annotation.ExperimentalCoilApi::class)
@Composable
fun MoreSettingsScreen(
    onBack: () -> Unit,
    onOpenPlaybackCacheSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val lyricMode by PlayerSettings.lyricMode.observeAsState(PlayerSettings.getLyricMode(context))
    val lyricModeLabel = if (lyricMode == PlayerSettings.LYRIC_MODE_WORD) "逐字优先" else "逐行优先"
    var softwareCacheBytes by remember { mutableLongStateOf(0L) }
    var coverCacheBytes by remember { mutableLongStateOf(0L) }
    var cacheVersion by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (PlayerSettings.isDesktopLyricEnabled(context) && Settings.canDrawOverlays(context)) {
            DesktopLyricsService.start(context)
        }
    }
    LaunchedEffect(cacheVersion) {
        val sizes = withContext(Dispatchers.IO) { measureAppCaches(context) }
        softwareCacheBytes = sizes.software
        coverCacheBytes = sizes.cover
    }
    var downloadSettings by remember { mutableStateOf(DownloadSettings.get(context)) }
    val downloadDirPicker = rememberDirectoryPickerController()
    var embedLyric by remember { mutableStateOf(downloadSettings.embedLyric) }
    var embedCover by remember { mutableStateOf(downloadSettings.embedCover) }
    var extraLyric by remember { mutableStateOf(downloadSettings.extraLyric) }
    var lyricTranslation by remember { mutableStateOf(downloadSettings.lyricTranslation) }
    var extraCover by remember { mutableStateOf(downloadSettings.extraCover) }
    var overwriteSameName by remember { mutableStateOf(downloadSettings.overwriteSameName) }
    var renameMode by remember { mutableIntStateOf(downloadSettings.renameMode) }

    var autoPauseOnOtherAudio by remember { mutableStateOf(PlayerSettings.isAutoPauseOnOtherAudio(context)) }
    var audioOffload by remember { mutableStateOf(false) }
    var bluetoothLyric by remember { mutableStateOf(false) }
    var showTranslationLyric by remember { mutableStateOf(true) }
    var cacheWhilePlaying by remember { mutableStateOf(PlayerSettings.isPlaybackCacheEnabled(context)) }
    var cacheLimitBytes by remember { mutableLongStateOf(PlayerSettings.getPlaybackCacheLimitBytes(context)) }
    var playbackCacheUsedBytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        playbackCacheUsedBytes = withContext(Dispatchers.IO) { PlaybackCache.usedBytes(context) }
    }

    var bilibiliMultiP by remember { mutableStateOf(false) }

    var desktopLyric by remember { mutableStateOf(PlayerSettings.isDesktopLyricEnabled(context)) }
    var desktopLyricTranslate by remember { mutableStateOf(PlayerSettings.isDesktopLyricTranslate(context)) }
    var lyricSize by remember { mutableFloatStateOf(PlayerSettings.desktopLyricSize(context)) }
    var lyricMaxLines by remember { mutableFloatStateOf(PlayerSettings.desktopLyricMaxLines(context).toFloat()) }
    var lyricDelay by remember { mutableFloatStateOf(PlayerSettings.desktopLyricDelay(context)) }
    var lyricTop by remember { mutableFloatStateOf(PlayerSettings.desktopLyricTop(context)) }
    var lyricLeft by remember { mutableFloatStateOf(PlayerSettings.desktopLyricLeft(context)) }
    var lyricAlpha by remember { mutableFloatStateOf(PlayerSettings.desktopLyricAlpha(context)) }
    var lyricColor by remember { mutableStateOf(Color(PlayerSettings.desktopLyricColor(context))) }
    var lyricBgColor by remember { mutableStateOf(Color(PlayerSettings.desktopLyricBgColor(context))) }
    var colorPickerTarget by remember { mutableStateOf(0) }

    var notificationPermission by remember { mutableStateOf(hasNotificationPermission(context)) }
    var ignoreBattery by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted -> notificationPermission = granted }
    LifecycleEventEffect(event = Lifecycle.Event.ON_RESUME) {
        notificationPermission = hasNotificationPermission(context)
        ignoreBattery = isIgnoringBatteryOptimizations(context)
    }

    var themeMode by remember { mutableIntStateOf(0) }

    var fadeEnabled by remember { mutableStateOf(PlayerSettings.isFadeEnabled(context)) }
    var fadeDuration by remember { mutableFloatStateOf(PlayerSettings.fadeDurationMs(context).toFloat()) }
    var gaplessEnabled by remember { mutableStateOf(PlayerSettings.isGaplessEnabled(context)) }

    val searchMaxPages by PlayerSettings.searchMaxPages.observeAsState(PlayerSettings.getSearchMaxPages(context))
    var logLevel by remember { mutableIntStateOf(AppLogger.level(context)) }
    var showLogDialog by remember { mutableStateOf(false) }
    var showSearchPagesDialog by remember { mutableStateOf(false) }
    var draftSearchMaxPages by remember { mutableStateOf(searchMaxPages.toString()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("更多设置", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            SettingsGradientTop,
                            SettingsGradientMid,
                            SettingsGradientBottom,
                        ),
                    ),
                ),
        ) {
            LazyColumn(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                item {
                    GroupHeader("下载设置") {
                        SettingsCard {
                            ClickableSetting("歌曲下载路径", downloadSettings.dirLabel) { downloadDirPicker.pick() }
                            DownloadSwitchSetting("内嵌歌词", "下载到文件时写入歌词元数据", embedLyric) {
                                embedLyric = it
                                DownloadSettings.setEmbedLyric(context, it)
                            }
                            DownloadSwitchSetting("内嵌封面", "下载到文件时嵌入封面图", embedCover) {
                                embedCover = it
                                DownloadSettings.setEmbedCover(context, it)
                            }
                            DownloadSwitchSetting("另外下载歌词文件", "同时保存同名 .lrc 歌词文件", extraLyric) {
                                extraLyric = it
                                DownloadSettings.setExtraLyric(context, it)
                            }
                            DownloadSwitchSetting("下载的歌词是否带翻译", "外置歌词文件是否包含翻译（如果有翻译）", lyricTranslation) {
                                lyricTranslation = it
                                DownloadSettings.setLyricTranslation(context, it)
                            }
                            DownloadSwitchSetting("另外下载歌曲封面文件", "同时保存同名 .jpg 封面文件", extraCover) {
                                extraCover = it
                                DownloadSettings.setExtraCover(context, it)
                            }
                            DownloadSwitchSetting("下载同名是否覆盖", "关闭后同名文件会自动追加序号，避免覆盖原文件", overwriteSameName) {
                                overwriteSameName = it
                                DownloadSettings.setOverwriteSameName(context, it)
                            }
                            DownloadRadioRow("下载文件命名格式", listOf("歌名-歌手", "歌手-歌名"), renameMode) {
                                renameMode = it
                                DownloadSettings.setRenameMode(context, it)
                            }
                        }
                    }
                }
                item {
                    GroupHeader("播放与缓存") {
                        SettingsCard {
                            PlaybackSwitchSetting("其他应用播放声音时，自动暂停播放", "修改后需要重启软件生效；若被其他应用打断后无法继续播放，可关闭此项", autoPauseOnOtherAudio) {
                                autoPauseOnOtherAudio = it
                                PlayerSettings.setAutoPauseOnOtherAudio(context, it)
                            }
                            PlaybackSwitchSetting("启用音频卸载", "默认关闭。开启后省电，但部分设备上会出现播放无声或无法播放完整音频，切换后需要重启软件生效", audioOffload) { audioOffload = it }
                            PlaybackSwitchSetting("显示蓝牙歌词（测试版）", "把当前歌词推送到蓝牙设备（车机）显示，车上可看到歌曲信息与歌词", bluetoothLyric) { bluetoothLyric = it }
                            PlaybackSwitchSetting("播放页显示翻译歌词", "播放页是否显示翻译歌词（如果有翻译）", showTranslationLyric) { showTranslationLyric = it }
                            PlaybackSwitchSetting("淡入淡出", "切歌、暂停与恢复播放时音量平滑过渡，听感更柔和", fadeEnabled) {
                                fadeEnabled = it
                                PlayerSettings.setFadeEnabled(context, it)
                            }
                            SliderSetting("淡入淡出时长", fadeDuration, 200f..5000f, { "${it.toInt()}ms" }) {
                                fadeDuration = it
                                PlayerSettings.setFadeDurationMs(context, it.toInt())
                            }
                            PlaybackSwitchSetting("无感切歌", "歌曲衔接时尽量消除停顿与静音间隙", gaplessEnabled) {
                                gaplessEnabled = it
                                PlayerSettings.setGaplessEnabled(context, it)
                            }
                            ClickableSetting(
                                "歌词显示方式",
                                "有逐字数据时优先显示逐字扫描，否则按整行显示",
                                lyricModeLabel,
                            ) {
                                val next = if (lyricMode == PlayerSettings.LYRIC_MODE_WORD) {
                                    PlayerSettings.LYRIC_MODE_LINE
                                } else {
                                    PlayerSettings.LYRIC_MODE_WORD
                                }
                                PlayerSettings.setLyricMode(context, next)
                            }
                            PlaybackSwitchSetting("边听边缓存", "在线播放时缓存到本地以节省流量，修改后重启软件生效", cacheWhilePlaying) {
                                cacheWhilePlaying = it
                                PlayerSettings.setPlaybackCacheEnabled(context, it)
                            }
                            ClickableSetting("下一曲预加载", "当前歌曲播放5秒后，提前解析下一曲并预读少量缓存", "仅 WI-FI") {}
                            ClickableSetting("本地音乐扫描", "选择先显示歌曲后再整理信息，或等待整理完成后再结束扫描", "后台整理") {}
                            ClickableSetting(
                                "边听边缓存大小",
                                "已用 ${formatCacheSize(playbackCacheUsedBytes)}",
                                formatCacheSize(cacheLimitBytes),
                            ) { onOpenPlaybackCacheSettings() }
                            PlaybackCleanRow("软件缓存", formatCacheSize(softwareCacheBytes)) {
                                scope.launch {
                                    runCatching { Coil.imageLoader(context).diskCache?.clear() }
                                    val freed = withContext(Dispatchers.IO) { clearSoftwareCache(context) }
                                    PlaybackResolver.clearCache()
                                    runCatching { Coil.imageLoader(context).memoryCache?.clear() }
                                    cacheVersion++
                                    Toast.makeText(context, context.getString(R.string.cache_cleared_software, formatCacheSize(freed)), Toast.LENGTH_SHORT).show()
                                }
                            }
                            PlaybackCleanRow("本地音乐库封面缓存", formatCacheSize(coverCacheBytes)) {
                                scope.launch {
                                    val freed = withContext(Dispatchers.IO) { clearCoverCache(context) }
                                    runCatching { Coil.imageLoader(context).memoryCache?.clear() }
                                    cacheVersion++
                                    Toast.makeText(context, context.getString(R.string.cache_cleared_cover, formatCacheSize(freed)), Toast.LENGTH_SHORT).show()
                                }
                            }
                            PlaybackNote("默认播放音质", "按平台汇总已启用音源支持的音质，修改后对后续播放解析生效。")
                        }
                    }
                }
                item {
                    GroupHeader("搜索设置") {
                        SettingsCard {
                            SwitchSetting("哔哩哔哩搜索显示多P结果", "多P是指一个视频中包含P1、P2等多个分集。开启后每个分P会作为独立歌曲显示，可增加搜索时间和结果数量；关闭后每个视频只显示第一P。", bilibiliMultiP) { bilibiliMultiP = it }
                            ClickableSetting(
                                "各线路最多加载页数",
                                "所有搜索线路统一使用此上限，默认 3 页，设置会保存在本机。",
                                "$searchMaxPages 页",
                            ) {
                                draftSearchMaxPages = searchMaxPages.toString()
                                showSearchPagesDialog = true
                            }
                        }
                    }
                }
                item {
                    GroupHeader("桌面歌词") {
                        SettingsCard {
                            SwitchSetting("启用桌面歌词", "在其它应用或桌面上显示当前播放歌词", desktopLyric) { enabled ->
                                if (enabled && !Settings.canDrawOverlays(context)) {
                                    Toast.makeText(context, context.getString(R.string.overlay_permission_required), Toast.LENGTH_LONG).show()
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}"),
                                            ),
                                        )
                                    }
                                } else {
                                    desktopLyric = enabled
                                    PlayerSettings.setDesktopLyricEnabled(context, enabled)
                                    if (enabled) DesktopLyricsService.start(context) else DesktopLyricsService.stop(context)
                                }
                            }
                            SliderSetting("歌词字号", lyricSize, 12f..60f, { "${it.toInt()}px" }) {
                                lyricSize = it
                                PlayerSettings.setDesktopLyricSize(context, it)
                            }
                            SwitchSetting("桌面歌词显示翻译", "是否显示翻译歌词（如果有翻译）", desktopLyricTranslate) {
                                desktopLyricTranslate = it
                                PlayerSettings.setDesktopLyricTranslate(context, it)
                            }
                            SliderSetting("桌面歌词最多显示行数", lyricMaxLines, 1f..20f, { "${it.toInt()}行" }) {
                                lyricMaxLines = it
                                PlayerSettings.setDesktopLyricMaxLines(context, it)
                            }
                            SliderSetting("歌词延迟校准", lyricDelay, -2f..2f, { if (it >= 0) "提前 ${"%.2f".format(it)}s" else "延后 ${"%.2f".format(-it)}s" }) {
                                lyricDelay = it
                                PlayerSettings.setDesktopLyricDelay(context, it)
                            }
                            SliderSetting("上下距离", lyricTop, 0f..300f, { "${it.toInt()}px" }) {
                                lyricTop = it
                                PlayerSettings.setDesktopLyricTop(context, it)
                            }
                            SliderSetting("左右距离", lyricLeft, 0f..300f, { "${it.toInt()}px" }) {
                                lyricLeft = it
                                PlayerSettings.setDesktopLyricLeft(context, it)
                            }
                            SliderSetting("背景透明度", lyricAlpha, 0f..100f, { "${it.toInt()}%" }) {
                                lyricAlpha = it
                                PlayerSettings.setDesktopLyricAlpha(context, it)
                            }
                            ColorSetting("文字颜色", colorHex(lyricColor), lyricColor) { colorPickerTarget = 1 }
                            ColorSetting("背景颜色", "${colorHex(lyricBgColor)} / ${lyricAlpha.toInt()}%", lyricBgColor) { colorPickerTarget = 2 }
                        }
                    }
                }
                item {
                    GroupHeader("后台播放保护") {
                        SettingsCard {
                            SwitchSetting("通知权限", "开启后可显示后台播放通知和播放控制", notificationPermission) { granted ->
                                if (!granted) {
                                    openAppDetails(context)
                                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    notificationPermission = true
                                }
                            }
                            SwitchSetting("忽略电池优化", "建议改成：无限制，可降低后台播放被限制概率", ignoreBattery) { enabled ->
                                if (!enabled) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                } else {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                                Uri.parse("package:${context.packageName}"),
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }.onFailure { openAppDetails(context) }
                                }
                            }
                            ClickableSetting("自启动管理", "允许应用自启动，有助于提高后台播放稳定性", "去设置") {
                                openAutoStartSettings(context)
                            }
                        }
                    }
                }
                item {
                    GroupHeader("主题与外观") {
                        SettingsCard {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
                                Text("主题模式", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                                Spacer(Modifier.height(18.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    listOf("自动", "浅色", "深色").forEachIndexed { index, label ->
                                        Row(modifier = Modifier.clickable { themeMode = index }, verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(
                                                selected = themeMode == index,
                                                onClick = { themeMode = index },
                                                colors = RadioButtonDefaults.colors(selectedColor = Brand),
                                                modifier = Modifier.size(22.dp),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(label, fontSize = 15.sp, color = Ink)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    GroupHeader("调试日志") {
                        SettingsCard {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("日志记录", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                                        Text("用于开发调试，日志会写入 Download/CeruLiteMusic/log/log.txt", fontSize = 13.sp, color = InkMuted)
                                    }
                                    Text(listOf("关闭", "仅错误", "详细")[logLevel], fontSize = 13.sp, color = InkMuted)
                                }
                                Spacer(Modifier.height(18.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    listOf("关闭", "仅错误", "详细").forEachIndexed { index, label ->
                                        Row(modifier = Modifier.clickable {
                                            logLevel = index
                                            AppLogger.setLevel(context, index)
                                        }, verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(
                                                selected = logLevel == index,
                                                onClick = {
                                                    logLevel = index
                                                    AppLogger.setLevel(context, index)
                                                },
                                                colors = RadioButtonDefaults.colors(selectedColor = Brand),
                                                modifier = Modifier.size(22.dp),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(label, fontSize = 15.sp, color = Ink)
                                        }
                                    }
                                }
                            }
                            ClickableSetting("日志文件", AppLogger.logFilePath(), "查看日志") { showLogDialog = true }
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    AppLogger.clearLog(context)
                                    Toast.makeText(context, context.getString(R.string.log_cleared), Toast.LENGTH_SHORT).show()
                                }.padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("清空日志", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                                Text("清理", fontSize = 13.sp, color = Brand)
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }

    if (showSearchPagesDialog) {
        val draftPages = draftSearchMaxPages.toIntOrNull()?.coerceIn(1, 100) ?: searchMaxPages
        AlertDialog(
            onDismissRequest = { showSearchPagesDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "各线路最多加载页数",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Ink,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { showSearchPagesDialog = false }) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Ink)
                    }
                }
            },
            text = {
                Column {
                    Text(
                        text = "所有搜索线路统一使用此上限",
                        fontSize = 12.sp,
                        color = InkMuted,
                    )
                    Spacer(Modifier.height(20.dp))
                    Text(
                        text = "页数上限",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Ink,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceMuted)
                            .border(1.dp, BorderSoft, RoundedCornerShape(10.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { draftSearchMaxPages = (draftPages - 1).coerceIn(1, 100).toString() },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(Icons.Filled.Remove, contentDescription = "减少", tint = Ink)
                        }
                        BasicTextField(
                            value = draftSearchMaxPages,
                            onValueChange = { value ->
                                draftSearchMaxPages = value.filter { it.isDigit() }.take(3)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = TextStyle(
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                color = Ink,
                                textAlign = TextAlign.Center,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "页",
                            fontSize = 14.sp,
                            color = InkMuted,
                        )
                        IconButton(
                            onClick = { draftSearchMaxPages = (draftPages + 1).coerceIn(1, 100).toString() },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "增加", tint = Ink)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "可设置 1-100 页",
                        fontSize = 12.sp,
                        color = InkMuted,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    PlayerSettings.setSearchMaxPages(context, draftPages)
                    showSearchPagesDialog = false
                }) { Text("保存", color = Brand) }
            },
            dismissButton = {
                TextButton(onClick = { showSearchPagesDialog = false }) { Text("取消", color = InkMuted) }
            },
        )
    }

    if (showLogDialog) {
        LogViewerDialog(onDismiss = { showLogDialog = false })
    }

    DirectoryPickerChooser(
        controller = downloadDirPicker,
        target = PickerTarget.DIRECTORY,
    ) { result ->
        val uri = result.uri ?: result.path?.let { FileAccess.pathToTreeUri(it) }
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            DownloadSettings.setDownloadDir(context, uri)
            downloadSettings = DownloadSettings.get(context)
            Toast.makeText(context, context.getString(R.string.download_dir_set), Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "无法识别所选目录", Toast.LENGTH_SHORT).show()
        }
    }

    if (colorPickerTarget != 0) {
        val presets = listOf(
            Color(0xFF02B02C), Color(0xFFFFFFFF), Color(0xFF111111),
            Color(0xFFFF5252), Color(0xFF3F7FE0), Color(0xFFFFC107),
            Color(0xFF9B59B6), Color(0xFF00BCD4),
        )
        AlertDialog(
            onDismissRequest = { colorPickerTarget = 0 },
            title = { Text(if (colorPickerTarget == 1) "文字颜色" else "背景颜色") },
            text = {
                Column {
                    presets.forEach { color ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (colorPickerTarget == 1) {
                                        lyricColor = color
                                        PlayerSettings.setDesktopLyricColor(context, color.toArgb())
                                    } else {
                                        lyricBgColor = color
                                        PlayerSettings.setDesktopLyricBgColor(context, color.toArgb())
                                    }
                                    colorPickerTarget = 0
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(color)
                                    .border(1.dp, BorderSoft, RoundedCornerShape(8.dp)),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(colorHex(color), fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { colorPickerTarget = 0 }) { Text("关闭") } },
        )
    }
}

private fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val manager = context.getSystemService(PowerManager::class.java) ?: return false
    return manager.isIgnoringBatteryOptimizations(context.packageName)
}

private fun openAppDetails(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

private fun openAutoStartSettings(context: Context) {
    val candidates = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
        ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
        ComponentName("com.meizu.safe", "com.meizu.safe.security.SHOW_APPSEC"),
    )
    for (component in candidates) {
        val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (context.packageManager.resolveActivity(intent, 0) != null) {
            runCatching { context.startActivity(intent) }
            return
        }
    }
    openAppDetails(context)
}

private fun colorHex(color: Color): String = "#%06X".format(0xFFFFFF and color.toArgb())

@Composable
private fun GroupHeader(title: String, content: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 20.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Ink),
            )
            Spacer(Modifier.width(12.dp))
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = Ink,
                modifier = Modifier.size(24.dp),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(),
            exit = shrinkVertically(),
        ) {
            content()
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
private fun SwitchSetting(title: String, desc: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            if (desc.isNotEmpty()) {
                Text(desc, fontSize = 13.sp, color = InkMuted, maxLines = 3)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Brand),
        )
    }
}

@Composable
private fun SwitchCard(
    title: String,
    desc: String,
    checked: Boolean,
    enabled: Boolean = true,
    titleTrailing: (@Composable () -> Unit)? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .background(SurfaceMuted, RoundedCornerShape(10.dp))
            .border(1.dp, BorderMuted, RoundedCornerShape(10.dp)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = InkSoft)
                    if (titleTrailing != null) {
                        Spacer(Modifier.width(8.dp))
                        titleTrailing()
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(desc, fontSize = 13.sp, color = InkSubtle)
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        }
    }
}

@Composable
private fun ClickableSetting(title: String, desc: String, value: String = "", onClick: () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(desc, fontSize = 13.sp, color = InkMuted, maxLines = 3)
        }
        if (value.isNotEmpty()) Text(value, fontSize = 13.sp, color = Brand)
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = InkMuted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun RadioRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            options.forEachIndexed { index, label ->
                Row(modifier = Modifier.clickable { onSelect(index) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = selected == index,
                        onClick = { onSelect(index) },
                        colors = RadioButtonDefaults.colors(selectedColor = Brand),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(label, fontSize = 14.sp, color = Ink)
                }
            }
        }
    }
}

@Composable
private fun SliderSetting(title: String, value: Float, range: ClosedFloatingPointRange<Float>, label: (Float) -> String, onChange: (Float) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
            Text(label(value), fontSize = 13.sp, color = Brand)
        }
        Spacer(Modifier.height(6.dp))
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Brand, activeTrackColor = Brand),
        )
    }
}

@Composable
private fun ColorSetting(title: String, hex: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(hex, fontSize = 13.sp, color = InkMuted)
        }
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(color)
                .border(1.dp, BorderSoft, RoundedCornerShape(6.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Text("选择", fontSize = 13.sp, color = Brand)
    }
}

@Composable
private fun DownloadSwitchSetting(title: String, desc: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    SwitchSetting(title, desc, checked, onCheckedChange)
}

@Composable
private fun DownloadRadioRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    RadioRow(title, options, selected, onSelect)
}

@Composable
private fun PlaybackSwitchSetting(title: String, desc: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    SwitchSetting(title, desc, checked, onCheckedChange)
}

@Composable
private fun PlaybackCleanRow(title: String, size: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(size, fontSize = 13.sp, color = InkMuted)
        }
        Text("清理", fontSize = 13.sp, color = Brand)
    }
}

@Composable
private fun PlaybackNote(title: String, note: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Spacer(Modifier.height(6.dp))
        Text(note, fontSize = 13.sp, color = InkMuted)
    }
}

private data class CacheSizes(val software: Long, val cover: Long)

private fun measureAppCaches(context: Context): CacheSizes {
    val cover = coverCacheFiles(context).sumOf { runCatching { it.length() }.getOrDefault(0L) }
    val total = dirSize(context.cacheDir)
    return CacheSizes((total - cover).coerceAtLeast(0L), cover)
}

private fun clearSoftwareCache(context: Context): Long {
    val before = measureAppCaches(context).software
    context.cacheDir.listFiles()?.forEach { file ->
        if (file.name == "audio_decode") {
            file.listFiles()?.forEach { child ->
                if (!isCoverCacheFile(child)) child.deleteRecursivelySafely()
            }
        } else {
            file.deleteRecursivelySafely()
        }
    }
    return (before - measureAppCaches(context).software).coerceAtLeast(0L)
}

private fun clearCoverCache(context: Context): Long {
    val before = measureAppCaches(context).cover
    coverCacheFiles(context).forEach { file -> runCatching { file.delete() } }
    return (before - measureAppCaches(context).cover).coerceAtLeast(0L)
}

private fun coverCacheFiles(context: Context): List<File> =
    File(context.cacheDir, "audio_decode").listFiles { file -> isCoverCacheFile(file) }.orEmpty().toList()

private fun isCoverCacheFile(file: File): Boolean =
    file.isFile && file.name.endsWith("_cover.jpg", ignoreCase = true)

private fun dirSize(dir: File): Long = runCatching {
    if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf {
        runCatching { it.length() }.getOrDefault(0L)
    }
}.getOrDefault(0L)

private fun File.deleteRecursivelySafely() {
    runCatching { deleteRecursively() }
}
