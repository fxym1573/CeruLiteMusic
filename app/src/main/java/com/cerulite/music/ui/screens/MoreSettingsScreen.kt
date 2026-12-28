package com.cerulite.music.ui.screens

import com.cerulite.music.util.AppToast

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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil.Coil
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import com.cerulite.music.R
import com.cerulite.music.data.AppStyle
import com.cerulite.music.data.AppStyleStore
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
import com.cerulite.music.ui.theme.currentBrandArgb
import com.cerulite.music.ui.theme.Ink
import com.cerulite.music.ui.theme.InkMuted
import com.cerulite.music.ui.theme.InkSoft
import com.cerulite.music.ui.theme.InkSubtle
import com.cerulite.music.ui.theme.SettingsGradientBottom
import com.cerulite.music.ui.theme.SettingsGradientMid
import com.cerulite.music.ui.theme.SettingsGradientTop
import com.cerulite.music.ui.theme.SurfaceMuted
import com.cerulite.music.util.AppLogger
import com.cerulite.music.ui.screens.LogViewerDialog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SettingGroupInfo(
    val title: String,
    val count: Int,
    val icon: ImageVector,
    val tint: Color,
    val iconTint: Color,
)

private data class SettingSearchEntry(
    val group: Int,
    val groupTitle: String,
    val title: String,
    val desc: String,
    val value: String,
)

@OptIn(ExperimentalMaterial3Api::class, coil.annotation.ExperimentalCoilApi::class)
@Composable
fun MoreSettingsScreen(
    onBack: () -> Unit,
    onOpenPlaybackCacheSettings: () -> Unit,
    onAudioDspVisibilityChange: (Boolean) -> Unit = {},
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

    val desktopLyric by PlayerSettings.desktopLyricEnabled.observeAsState(PlayerSettings.isDesktopLyricEnabled(context))
    // 直接观察 LiveData：卡片上锁按钮修改状态后，设置页开关实时同步。
    val desktopLyricUnlocked by PlayerSettings.desktopLyricUnlocked.observeAsState(PlayerSettings.isDesktopLyricUnlocked(context))
    var desktopLyricTranslate by remember { mutableStateOf(PlayerSettings.isDesktopLyricTranslate(context)) }
    var lyricSize by remember { mutableFloatStateOf(PlayerSettings.desktopLyricSize(context)) }
    var lyricMaxLines by remember { mutableFloatStateOf(PlayerSettings.desktopLyricMaxLines(context).toFloat()) }
    var lyricDelay by remember { mutableFloatStateOf(PlayerSettings.desktopLyricDelay(context)) }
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
        // 卡片上的快捷调色/字号按钮会写入同一份设置，回到设置页时同步刷新。
        lyricSize = PlayerSettings.desktopLyricSize(context)
        lyricColor = Color(PlayerSettings.desktopLyricColor(context))
    }

    var themeMode by remember { mutableIntStateOf(AppStyleStore.getThemeMode(context)) }
    val currentStyle by AppStyleStore.state(context).collectAsState()

    var fadeEnabled by remember { mutableStateOf(PlayerSettings.isFadeEnabled(context)) }
    var fadeDuration by remember { mutableFloatStateOf(PlayerSettings.fadeDurationMs(context).toFloat()) }
    var gaplessEnabled by remember { mutableStateOf(PlayerSettings.isGaplessEnabled(context)) }

    val searchMaxPages by PlayerSettings.searchMaxPages.observeAsState(PlayerSettings.getSearchMaxPages(context))
    var logLevel by remember { mutableIntStateOf(AppLogger.level(context)) }
    var showLogDialog by remember { mutableStateOf(false) }
    var showSearchPagesDialog by remember { mutableStateOf(false) }
    var preloadMode by remember { mutableIntStateOf(PlayerSettings.getNextSongPreloadMode(context)) }
    var showPreloadDialog by remember { mutableStateOf(false) }
    var localScanMode by remember { mutableIntStateOf(PlayerSettings.getLocalScanMode(context)) }
    var showLocalScanModeDialog by remember { mutableStateOf(false) }
    var draftSearchMaxPages by remember { mutableStateOf(searchMaxPages.toString()) }

    // 选项类弹窗统一白底与深色文字，确保三套主题下对比度一致
    val dialogInk = Color(0xFF1B2320)
    val dialogMuted = Color(0xFF7A8881)
    val dialogDivider = Color(0xFFE3E8E5)
    val dialogAccent = Color(0xFF0284C7)

    // 新版信息架构：总览 / 分组详情 / 搜索
    var showAudioDsp by remember { mutableStateOf(false) }
    var selectedGroup by remember { mutableStateOf<Int?>(null) }
    var searchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searchActive) {
        if (searchActive) runCatching { searchFocus.requestFocus() }
    }

    val groups = listOf(
        SettingGroupInfo("下载设置", 8, Icons.Filled.Download, Color(0xFFE8F6EE), Color(0xFF12A868)),
        SettingGroupInfo("播放与缓存", 15, Icons.Filled.PlayArrow, Color(0xFFEAF1FE), Color(0xFF3B7DD8)),
        SettingGroupInfo("搜索设置", 2, Icons.Filled.Search, Color(0xFFF1ECFB), Color(0xFF8B5CF6)),
        SettingGroupInfo("桌面歌词", 9, Icons.Filled.Lyrics, Color(0xFFFFF2E6), Color(0xFFE8951A)),
        SettingGroupInfo("后台播放保护", 3, Icons.Filled.Shield, Color(0xFFFDECEC), Color(0xFFE5484D)),
        SettingGroupInfo("主题与外观", 2, Icons.Filled.Palette, Color(0xFFE6F7F7), Color(0xFF0EA5A4)),
        SettingGroupInfo("调试日志", 3, Icons.Filled.BugReport, Color(0xFFEFF1F3), Color(0xFF64748B)),
    )

    // target = -1 表示直达「音效」界面，其余为分组索引
    val quickChips = listOf(
        "全部" to null,
        "下载" to 0,
        "播放" to 1,
        "音效" to -1,
        "歌词" to 3,
        "后台" to 4,
        "外观" to 5,
        "调试" to 6,
    )
    val searchEntries = listOf(
        SettingSearchEntry(0, "下载设置", "歌曲下载路径", "选择歌曲保存位置", downloadSettings.dirLabel),
        SettingSearchEntry(0, "下载设置", "内嵌歌词", "下载到文件时写入歌词元数据", if (embedLyric) "开" else "关"),
        SettingSearchEntry(0, "下载设置", "内嵌封面", "下载到文件时嵌入封面图", if (embedCover) "开" else "关"),
        SettingSearchEntry(0, "下载设置", "另外下载歌词文件", "同时保存同名 .lrc 歌词文件", if (extraLyric) "开" else "关"),
        SettingSearchEntry(0, "下载设置", "下载的歌词是否带翻译", "外置歌词文件是否包含翻译", if (lyricTranslation) "开" else "关"),
        SettingSearchEntry(0, "下载设置", "另外下载歌曲封面文件", "同时保存同名 .jpg 封面文件", if (extraCover) "开" else "关"),
        SettingSearchEntry(0, "下载设置", "下载同名是否覆盖", "关闭后同名文件自动追加序号", if (overwriteSameName) "开" else "关"),
        SettingSearchEntry(0, "下载设置", "下载文件命名格式", "歌名-歌手 或 歌手-歌名", listOf("歌名-歌手", "歌手-歌名").getOrNull(renameMode).orEmpty()),
        SettingSearchEntry(1, "播放与缓存", "其他应用播放声音时自动暂停", "修改后需要重启软件生效", if (autoPauseOnOtherAudio) "开" else "关"),
        SettingSearchEntry(1, "播放与缓存", "启用音频卸载", "省电，但部分设备播放无声", if (audioOffload) "开" else "关"),
        SettingSearchEntry(1, "播放与缓存", "显示蓝牙歌词", "推送歌词到蓝牙设备显示（测试版）", if (bluetoothLyric) "开" else "关"),
        SettingSearchEntry(1, "播放与缓存", "播放页显示翻译歌词", "播放页是否显示翻译歌词", if (showTranslationLyric) "开" else "关"),
        SettingSearchEntry(1, "播放与缓存", "淡入淡出", "切歌、暂停与恢复时音量平滑过渡", if (fadeEnabled) "开" else "关"),
        SettingSearchEntry(1, "播放与缓存", "淡入淡出时长", "音量过渡时长", "${fadeDuration.toInt()}ms"),
        SettingSearchEntry(1, "播放与缓存", "无感切歌", "消除歌曲衔接停顿与静音", if (gaplessEnabled) "开" else "关"),
        SettingSearchEntry(1, "播放与缓存", "歌词显示方式", "逐字或逐行显示歌词", lyricModeLabel),
        SettingSearchEntry(1, "播放与缓存", "边听边缓存", "在线播放时缓存到本地", if (cacheWhilePlaying) "开" else "关"),
        SettingSearchEntry(
            1, "播放与缓存", "下一曲预加载", "当前歌曲播放 5 秒后准备下一曲",
            listOf("关闭", "仅 Wi-Fi", "始终开启")[preloadMode],
        ),
        SettingSearchEntry(
            1, "播放与缓存", "本地音乐扫描", "扫描时先显示歌曲或等待整理完成",
            listOf("后台整理", "完整整理")[localScanMode],
        ),
        SettingSearchEntry(1, "播放与缓存", "边听边缓存大小", "缓存上限", formatCacheSize(cacheLimitBytes)),
        SettingSearchEntry(1, "播放与缓存", "软件缓存", "临时文件与解析缓存", formatCacheSize(softwareCacheBytes)),
        SettingSearchEntry(1, "播放与缓存", "本地音乐库封面缓存", "专辑封面缩略图", formatCacheSize(coverCacheBytes)),
        SettingSearchEntry(-1, "音效", "音效", "10 段均衡器、内置多种音效与高级音效", "设置"),
        SettingSearchEntry(2, "搜索设置", "哔哩哔哩搜索显示多P结果", "每个分P作为独立歌曲显示", if (bilibiliMultiP) "开" else "关"),
        SettingSearchEntry(2, "搜索设置", "各线路最多加载页数", "统一搜索分页上限", "$searchMaxPages 页"),
        SettingSearchEntry(3, "桌面歌词", "启用桌面歌词", "在其它应用或桌面显示歌词", if (desktopLyric) "开" else "关"),
        SettingSearchEntry(3, "桌面歌词", "桌面歌词解锁", "", if (desktopLyricUnlocked) "开" else "关"),
        SettingSearchEntry(3, "桌面歌词", "歌词字号", "桌面歌词字体大小", "${lyricSize.toInt()}px"),
        SettingSearchEntry(3, "桌面歌词", "桌面歌词显示翻译", "是否显示翻译歌词", if (desktopLyricTranslate) "开" else "关"),
        SettingSearchEntry(3, "桌面歌词", "桌面歌词最多显示行数", "歌词显示行数上限", "${lyricMaxLines.toInt()}行"),
        SettingSearchEntry(3, "桌面歌词", "歌词延迟校准", "提前或延后歌词时间", "%.2fs".format(lyricDelay)),
        SettingSearchEntry(3, "桌面歌词", "背景透明度", "歌词背景透明度", "${lyricAlpha.toInt()}%"),
        SettingSearchEntry(3, "桌面歌词", "文字颜色", "歌词文字颜色", colorHex(lyricColor)),
        SettingSearchEntry(3, "桌面歌词", "背景颜色", "歌词背景颜色", colorHex(lyricBgColor)),
        SettingSearchEntry(4, "后台播放保护", "通知权限", "显示后台播放通知与控制", if (notificationPermission) "已开启" else "未开启"),
        SettingSearchEntry(4, "后台播放保护", "忽略电池优化", "降低后台播放被限制概率", if (ignoreBattery) "已开启" else "未开启"),
        SettingSearchEntry(4, "后台播放保护", "自启动管理", "提高后台播放稳定性", "去设置"),
        SettingSearchEntry(5, "主题与外观", "主题模式", "自动、浅色或深色（对默认风格生效）", listOf("自动", "浅色", "深色").getOrNull(themeMode).orEmpty()),
        SettingSearchEntry(5, "主题与外观", "界面风格", "默认、活力渐变风或玻璃拟态风", currentStyle.title),
        SettingSearchEntry(6, "调试日志", "日志记录", "关闭、信息、错误或调试", AppLogger.levelLabel(logLevel)),
        SettingSearchEntry(6, "调试日志", "日志文件", "查看应用日志", "查看"),
        SettingSearchEntry(6, "调试日志", "清空日志", "清理应用日志", "清理"),
    )
    val matchedEntries = if (searchActive) {
        val q = searchQuery.trim()
        if (q.isEmpty()) searchEntries else searchEntries.filter {
            it.title.contains(q, true) || it.desc.contains(q, true) || it.groupTitle.contains(q, true)
        }
    } else emptyList()

    @Composable
    fun GroupSettingsBody(index: Int) {
        SettingsCard {
            when (index) {
                0 -> {
                    ClickableSetting("歌曲下载路径", downloadSettings.dirLabel) { downloadDirPicker.pick() }
                    DownloadSwitchSetting("内嵌歌词", "下载到文件时写入歌词元数据", embedLyric) {
                        embedLyric = it; DownloadSettings.setEmbedLyric(context, it)
                    }
                    DownloadSwitchSetting("内嵌封面", "下载到文件时嵌入封面图", embedCover) {
                        embedCover = it; DownloadSettings.setEmbedCover(context, it)
                    }
                    DownloadSwitchSetting("另外下载歌词文件", "同时保存同名 .lrc 歌词文件", extraLyric) {
                        extraLyric = it; DownloadSettings.setExtraLyric(context, it)
                    }
                    DownloadSwitchSetting("下载的歌词是否带翻译", "外置歌词文件是否包含翻译（如果有翻译）", lyricTranslation) {
                        lyricTranslation = it; DownloadSettings.setLyricTranslation(context, it)
                    }
                    DownloadSwitchSetting("另外下载歌曲封面文件", "同时保存同名 .jpg 封面文件", extraCover) {
                        extraCover = it; DownloadSettings.setExtraCover(context, it)
                    }
                    DownloadSwitchSetting("下载同名是否覆盖", "关闭后同名文件会自动追加序号，避免覆盖原文件", overwriteSameName) {
                        overwriteSameName = it; DownloadSettings.setOverwriteSameName(context, it)
                    }
                    DownloadRadioRow("下载文件命名格式", listOf("歌名-歌手", "歌手-歌名"), renameMode) {
                        renameMode = it; DownloadSettings.setRenameMode(context, it)
                    }
                }
                1 -> {
                    SectionLabel("播放行为")
                    PlaybackSwitchSetting("其他应用播放声音时，自动暂停播放", "修改后需要重启软件生效；若被其他应用打断后无法继续播放，可关闭此项", autoPauseOnOtherAudio) {
                        autoPauseOnOtherAudio = it; PlayerSettings.setAutoPauseOnOtherAudio(context, it)
                    }
                    PlaybackSwitchSetting("启用音频卸载", "默认关闭。开启后省电，但部分设备上会出现播放无声或无法播放完整音频，切换后需要重启软件生效", audioOffload) { audioOffload = it }
                    PlaybackSwitchSetting("显示蓝牙歌词（测试版）", "把当前歌词推送到蓝牙设备（车机）显示，车上可看到歌曲信息与歌词", bluetoothLyric) { bluetoothLyric = it }
                    PlaybackSwitchSetting("播放页显示翻译歌词", "播放页是否显示翻译歌词（如果有翻译）", showTranslationLyric) { showTranslationLyric = it }
                    PlaybackSwitchSetting("淡入淡出", "切歌、暂停与恢复播放时音量平滑过渡，听感更柔和", fadeEnabled) {
                        fadeEnabled = it; PlayerSettings.setFadeEnabled(context, it)
                    }
                    SliderSetting("淡入淡出时长", fadeDuration, 200f..5000f, { "${it.toInt()}ms" }) {
                        fadeDuration = it; PlayerSettings.setFadeDurationMs(context, it.toInt())
                    }
                    PlaybackSwitchSetting("无感切歌", "歌曲衔接时尽量消除停顿与静音间隙", gaplessEnabled) {
                        gaplessEnabled = it; PlayerSettings.setGaplessEnabled(context, it)
                    }
                    SectionLabel("歌词与缓存")
                    ClickableSetting("歌词显示方式", "有逐字数据时优先显示逐字扫描，否则按整行显示", lyricModeLabel) {
                        val next = if (lyricMode == PlayerSettings.LYRIC_MODE_WORD) PlayerSettings.LYRIC_MODE_LINE else PlayerSettings.LYRIC_MODE_WORD
                        PlayerSettings.setLyricMode(context, next)
                    }
                    PlaybackSwitchSetting("边听边缓存", "在线播放时缓存到本地以节省流量，修改后重启软件生效", cacheWhilePlaying) {
                        cacheWhilePlaying = it; PlayerSettings.setPlaybackCacheEnabled(context, it)
                    }
                    ClickableSetting(
                        "下一曲预加载",
                        "当前歌曲播放 5 秒后准备下一曲，失败不会影响正常播放",
                        listOf("关闭", "仅 Wi-Fi", "始终开启")[preloadMode],
                    ) { showPreloadDialog = true }
                    ClickableSetting(
                        "本地音乐扫描",
                        "选择先显示歌曲后再整理信息，或等待整理完成后再结束扫描",
                        listOf("后台整理", "完整整理")[localScanMode],
                    ) { showLocalScanModeDialog = true }
                    ClickableSetting("边听边缓存大小", "已用 ${formatCacheSize(playbackCacheUsedBytes)}", formatCacheSize(cacheLimitBytes)) {
                        onOpenPlaybackCacheSettings()
                    }
                    SectionLabel("存储空间")
                    PlaybackCleanRow("软件缓存", formatCacheSize(softwareCacheBytes)) {
                        scope.launch {
                            runCatching { Coil.imageLoader(context).diskCache?.clear() }
                            val freed = withContext(Dispatchers.IO) { clearSoftwareCache(context) }
                            PlaybackResolver.clearCache()
                            runCatching { Coil.imageLoader(context).memoryCache?.clear() }
                            cacheVersion++
                            AppToast.show(context, context.getString(R.string.cache_cleared_software, formatCacheSize(freed)), AppToast.SHORT)
                        }
                    }
                    PlaybackCleanRow("本地音乐库封面缓存", formatCacheSize(coverCacheBytes)) {
                        scope.launch {
                            val freed = withContext(Dispatchers.IO) { clearCoverCache(context) }
                            runCatching { Coil.imageLoader(context).memoryCache?.clear() }
                            cacheVersion++
                            AppToast.show(context, context.getString(R.string.cache_cleared_cover, formatCacheSize(freed)), AppToast.SHORT)
                        }
                    }
                }
                2 -> {
                    SwitchSetting("哔哩哔哩搜索显示多P结果", "多P是指一个视频中包含P1、P2等多个分集。开启后每个分P会作为独立歌曲显示，可增加搜索时间和结果数量；关闭后每个视频只显示第一P。", bilibiliMultiP) { bilibiliMultiP = it }
                    ClickableSetting("各线路最多加载页数", "所有搜索线路统一使用此上限，默认 3 页，设置会保存在本机。", "$searchMaxPages 页") {
                        draftSearchMaxPages = searchMaxPages.toString()
                        showSearchPagesDialog = true
                    }
                }
                3 -> {
                    SwitchSetting("启用桌面歌词", "在其它应用或桌面上显示当前播放歌词", desktopLyric) { enabled ->
                        if (enabled && !Settings.canDrawOverlays(context)) {
                            AppToast.show(context, context.getString(R.string.overlay_permission_required), AppToast.LONG)
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                            }
                        } else {
                            PlayerSettings.setDesktopLyricEnabled(context, enabled)
                            if (enabled) DesktopLyricsService.start(context) else DesktopLyricsService.stop(context)
                        }
                    }
                    SwitchSetting("桌面歌词解锁", "", desktopLyricUnlocked) {
                        PlayerSettings.setDesktopLyricUnlocked(context, it)
                    }
                    SwitchSetting("桌面歌词显示翻译", "是否显示翻译歌词（如果有翻译）", desktopLyricTranslate) {
                        desktopLyricTranslate = it; PlayerSettings.setDesktopLyricTranslate(context, it)
                    }
                    SliderSetting("歌词字号", lyricSize, PlayerSettings.desktopLyricSizeRange, { "${it.toInt()}px" }) {
                        lyricSize = it; PlayerSettings.setDesktopLyricSize(context, it)
                    }
                    SliderSetting("桌面歌词最多显示行数", lyricMaxLines, 1f..20f, { "${it.toInt()}行" }) {
                        lyricMaxLines = it; PlayerSettings.setDesktopLyricMaxLines(context, it)
                    }
                    SliderSetting("歌词延迟校准", lyricDelay, -2f..2f, { if (it >= 0) "提前 ${"%.2f".format(it)}s" else "延后 ${"%.2f".format(-it)}s" }) {
                        lyricDelay = it; PlayerSettings.setDesktopLyricDelay(context, it)
                    }
                    SliderSetting("背景透明度", lyricAlpha, 0f..100f, { "${it.toInt()}%" }) {
                        lyricAlpha = it; PlayerSettings.setDesktopLyricAlpha(context, it)
                    }
                    ColorSetting("文字颜色", colorHex(lyricColor), lyricColor) { colorPickerTarget = 1 }
                    ColorSetting("背景颜色", "${colorHex(lyricBgColor)} / ${lyricAlpha.toInt()}%", lyricBgColor) { colorPickerTarget = 2 }
                }
                4 -> {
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
                            runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        } else {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }.onFailure { openAppDetails(context) }
                        }
                    }
                    ClickableSetting("自启动管理", "允许应用自启动，有助于提高后台播放稳定性", "去设置") { openAutoStartSettings(context) }
                }
                5 -> {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
                        Text("主题模式", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(4.dp))
                        Text("控制「默认」风格的明暗，自动模式跟随系统", fontSize = 12.sp, color = InkMuted)
                        Spacer(Modifier.height(14.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            listOf("自动", "浅色", "深色").forEachIndexed { index, label ->
                                Row(modifier = Modifier.clickable {
                                    themeMode = index
                                    AppStyleStore.setThemeMode(context, index)
                                }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = themeMode == index,
                                        onClick = {
                                            themeMode = index
                                            AppStyleStore.setThemeMode(context, index)
                                        },
                                        colors = RadioButtonDefaults.colors(selectedColor = Brand),
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(label, fontSize = 15.sp, color = Ink)
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        HorizontalDivider(color = BorderSoft)
                        Spacer(Modifier.height(18.dp))
                        Text("界面风格", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Spacer(Modifier.height(4.dp))
                        Text("选择整个 App 使用的视觉风格，切换后立即生效", fontSize = 12.sp, color = InkMuted)
                        Spacer(Modifier.height(12.dp))
                        AppStyle.entries.forEach { style ->
                            val selected = currentStyle == style
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) SurfaceMuted else Color.Transparent)
                                    .border(1.dp, if (selected) Brand else BorderSoft, RoundedCornerShape(12.dp))
                                    .clickable { AppStyleStore.set(context, style) }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(style.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                                    Text(style.subtitle, fontSize = 12.sp, color = InkMuted)
                                }
                                if (selected) {
                                    Icon(
                                        Icons.Filled.CheckCircle,
                                        contentDescription = null,
                                        tint = Brand,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
                6 -> {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("日志记录", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                                Text("用于开发调试，日志会写入 Download/CeruLiteMusic/log/log.txt", fontSize = 13.sp, color = InkMuted)
                            }
                            Text(AppLogger.levelLabel(logLevel), fontSize = 13.sp, color = Brand)
                        }
                        Spacer(Modifier.height(18.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            listOf(
                                AppLogger.LEVEL_OFF,
                                AppLogger.LEVEL_INFO,
                                AppLogger.LEVEL_ERROR,
                                AppLogger.LEVEL_DEBUG,
                            ).forEach { value ->
                                val label = AppLogger.levelLabel(value)
                                Row(modifier = Modifier.clickable {
                                    logLevel = value
                                    AppLogger.setLevel(context, value)
                                }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(
                                        selected = logLevel == value,
                                        onClick = { logLevel = value; AppLogger.setLevel(context, value) },
                                        colors = RadioButtonDefaults.colors(selectedColor = Brand),
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(label, fontSize = 14.sp, color = Ink)
                                }
                            }
                        }
                    }
                    ClickableSetting("日志文件", AppLogger.logFilePath(), "查看日志") { showLogDialog = true }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            AppLogger.clearLog(context)
                            AppToast.show(context, context.getString(R.string.log_cleared), AppToast.SHORT)
                        }.padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("清空日志", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                        Text("清理", fontSize = 13.sp, color = Brand)
                    }
                }
            }
        }
    }

    fun closeSearch() {
        searchActive = false
        searchQuery = ""
    }

    if (showAudioDsp) {
        AudioDspScreen(onBack = {
            showAudioDsp = false
            onAudioDspVisibilityChange(false)
        })
    } else {
    Scaffold(
        topBar = {
            if (searchActive) {
                TopAppBar(
                    title = {
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 15.sp, color = Ink),
                            decorationBox = { inner ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Search, contentDescription = null, tint = InkMuted, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Box(Modifier.weight(1f)) {
                                        if (searchQuery.isEmpty()) Text("搜索设置项", fontSize = 15.sp, color = InkMuted)
                                        inner()
                                    }
                                }
                            },
                            modifier = Modifier.focusRequester(searchFocus).fillMaxWidth(),
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { closeSearch() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    },
                    actions = {
                        CapsuleTextButton(onClick = { closeSearch() }) { Text("取消", color = Brand) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            } else {
                TopAppBar(
                    title = {
                        Text(
                            selectedGroup?.let { groups.getOrNull(it)?.title } ?: "更多设置",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selectedGroup != null) selectedGroup = null else onBack()
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    },
                    actions = {
                        IconButton(onClick = { searchActive = true }) {
                            Icon(Icons.Filled.Search, contentDescription = "搜索设置", tint = Ink)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            }
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(listOf(SettingsGradientTop, SettingsGradientMid, SettingsGradientBottom)),
                ),
        ) {
            when {
                searchActive -> {
                    LazyColumn(
                        modifier = Modifier.padding(padding).fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 10.dp,
                            bottom = 10.dp + com.cerulite.music.ui.MiniPlayerHeight,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item { Text("找到 ${matchedEntries.size} 项设置", fontSize = 12.sp, color = InkMuted) }
                        items(matchedEntries.size) { i ->
                            val e = matchedEntries[i]
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = colors.surface),
                                modifier = Modifier.fillMaxWidth().clickable {
                                    if (e.group == -1) {
                                        showAudioDsp = true
                                        onAudioDspVisibilityChange(true)
                                    } else {
                                        selectedGroup = e.group
                                    }
                                    closeSearch()
                                },
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(e.groupTitle, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Brand)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(e.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                                        if (e.value.isNotEmpty()) Text(e.value, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Brand)
                                    }
                                    Text(e.desc, fontSize = 11.sp, color = InkMuted)
                                }
                            }
                        }
                        item { Text("没有找到？试试「歌词」「通知」「主题」", fontSize = 11.sp, color = InkMuted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
                selectedGroup != null -> {
                    val gi = selectedGroup!!
                    LazyColumn(
                        modifier = Modifier.padding(padding).fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 10.dp,
                            bottom = 10.dp + com.cerulite.music.ui.MiniPlayerHeight,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item { Text("更多设置   /   ${groups[gi].title}", fontSize = 12.sp, color = InkMuted) }
                        item { GroupSettingsBody(gi) }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.padding(padding).fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 10.dp,
                            bottom = 10.dp + com.cerulite.music.ui.MiniPlayerHeight,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().height(46.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(SurfaceMuted)
                                    .clickable { searchActive = true }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Search, contentDescription = null, tint = InkMuted, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("搜索设置项", fontSize = 14.sp, color = InkMuted, modifier = Modifier.weight(1f))
                            }
                        }
                        item { Text("快速跳转", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkMuted) }
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                quickChips.forEach { (label, target) ->
                                    val active = target != -1 && selectedGroup == target
                                    Box(
                                        modifier = Modifier
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(if (active) Brand else colors.surface)
                                            .clickable {
                                                if (target == -1) {
                                                    showAudioDsp = true
                                                    onAudioDspVisibilityChange(true)
                                                } else {
                                                    selectedGroup = target
                                                }
                                            }
                                            .padding(horizontal = 16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(label, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, color = if (active) Color.White else Ink)
                                    }
                                }
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                        item { Text("全部分组  ·  ${groups.size + 1}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkMuted) }
                        items(groups.size + 1) { i ->
                            val isSound = i == 2
                            val gi = if (i > 2) i - 1 else i
                            val g = groups[gi]
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = colors.surface),
                                modifier = Modifier.fillMaxWidth().clickable {
                                    if (isSound) {
                                        showAudioDsp = true
                                        onAudioDspVisibilityChange(true)
                                    } else {
                                        selectedGroup = gi
                                    }
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                                            .background(if (isSound) Color(0xFFE6F7F7) else g.tint),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            if (isSound) Icons.Filled.GraphicEq else g.icon,
                                            contentDescription = null,
                                            tint = if (isSound) Color(0xFF0EA5A4) else g.iconTint,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(if (isSound) "音效" else g.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                                        Text(
                                            if (isSound) "均衡器、内置多种音效" else "${g.count} 项设置",
                                            fontSize = 12.sp,
                                            color = InkMuted,
                                        )
                                    }
                                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = InkMuted, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        item {
                            Text("点击分组展开详细设置", fontSize = 11.sp, color = InkMuted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }

    if (showPreloadDialog) {
        val preloadOptions = listOf(
            PlayerSettings.PRELOAD_OFF to ("关闭" to "切歌时再解析下一曲"),
            PlayerSettings.PRELOAD_WIFI_ONLY to ("仅 Wi-Fi" to "只在 Wi-Fi 网络下提前准备下一曲，默认选项"),
            PlayerSettings.PRELOAD_ALWAYS to ("始终开启" to "移动网络下也会提前解析和预读少量数据"),
        )
        AlertDialog(
            onDismissRequest = { showPreloadDialog = false },
            containerColor = Color.White,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("下一曲预加载", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = dialogInk, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showPreloadDialog = false }) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭", tint = dialogInk)
                    }
                }
            },
            text = {
                Column {
                    Text("当前歌曲播放 5 秒后准备下一曲，失败不会影响正常播放", fontSize = 13.sp, color = dialogMuted)
                    Spacer(Modifier.height(14.dp))
                    preloadOptions.forEachIndexed { index, (value, option) ->
                        if (index > 0) HorizontalDivider(color = dialogDivider, thickness = 1.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                preloadMode = value
                                PlayerSettings.setNextSongPreloadMode(context, value)
                                showPreloadDialog = false
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(option.first, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = dialogInk)
                                Text(option.second, fontSize = 12.sp, color = dialogMuted)
                            }
                            RadioButton(
                                selected = preloadMode == value,
                                onClick = {
                                    preloadMode = value
                                    PlayerSettings.setNextSongPreloadMode(context, value)
                                    showPreloadDialog = false
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = dialogAccent),
                            )
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }

    if (showLocalScanModeDialog) {
        val scanOptions = listOf(
            PlayerSettings.SCAN_MODE_BACKGROUND to (
                "后台整理" to "扫描到歌曲后立即可用，再在后台补齐专辑、艺术家和时长，默认选项"
                ),
            PlayerSettings.SCAN_MODE_FULL to (
                "完整整理" to "等待歌曲信息整理完成后才结束扫描，专辑和艺术家分类会一次性显示"
                ),
        )
        AlertDialog(
            onDismissRequest = { showLocalScanModeDialog = false },
            containerColor = Color.White,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("本地音乐扫描", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = dialogInk, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showLocalScanModeDialog = false }) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭", tint = dialogInk)
                    }
                }
            },
            text = {
                Column {
                    Text("选择扫描歌曲和整理歌曲信息的方式", fontSize = 13.sp, color = dialogMuted)
                    Spacer(Modifier.height(14.dp))
                    scanOptions.forEachIndexed { index, (value, option) ->
                        if (index > 0) HorizontalDivider(color = dialogDivider, thickness = 1.dp)
                        val selected = localScanMode == value
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                localScanMode = value
                                PlayerSettings.setLocalScanMode(context, value)
                                showLocalScanModeDialog = false
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(option.first, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = dialogInk)
                                Text(option.second, fontSize = 12.sp, color = dialogMuted)
                            }
                            Spacer(Modifier.width(12.dp))
                            if (selected) {
                                Icon(
                                    Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = dialogAccent,
                                    modifier = Modifier.size(22.dp),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .border(1.5.dp, Color(0xFFC4CEC8), RoundedCornerShape(50))
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }

    if (showSearchPagesDialog) {
        val draftPages = draftSearchMaxPages.toIntOrNull()?.coerceIn(1, 100) ?: searchMaxPages
        AlertDialog(
            onDismissRequest = { showSearchPagesDialog = false },
            containerColor = Color.White,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("各线路最多加载页数", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = dialogInk, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showSearchPagesDialog = false }) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭", tint = dialogInk)
                    }
                }
            },
            text = {
                Column {
                    Text("所有搜索线路统一使用此上限", fontSize = 12.sp, color = dialogMuted)
                    Spacer(Modifier.height(20.dp))
                    Text("页数上限", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = dialogInk)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFF4F6F5)).border(1.dp, dialogDivider, RoundedCornerShape(10.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { draftSearchMaxPages = (draftPages - 1).coerceIn(1, 100).toString() }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Filled.Remove, contentDescription = "减少", tint = dialogInk)
                        }
                        BasicTextField(
                            value = draftSearchMaxPages,
                            onValueChange = { value -> draftSearchMaxPages = value.filter { it.isDigit() }.take(3) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = dialogInk, textAlign = TextAlign.Center),
                            modifier = Modifier.weight(1f),
                        )
                        Text("页", fontSize = 14.sp, color = dialogMuted)
                        IconButton(onClick = { draftSearchMaxPages = (draftPages + 1).coerceIn(1, 100).toString() }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Filled.Add, contentDescription = "增加", tint = dialogInk)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("可设置 1-100 页", fontSize = 12.sp, color = dialogMuted)
                }
            },
            confirmButton = {
                CapsuleTextButton(onClick = { PlayerSettings.setSearchMaxPages(context, draftPages); showSearchPagesDialog = false }) { Text("保存", color = dialogAccent) }
            },
            dismissButton = {
                CapsuleTextButton(onClick = { showSearchPagesDialog = false }) { Text("取消", color = dialogMuted) }
            },
        )
    }

    if (showLogDialog) {
        LogViewerDialog(onDismiss = { showLogDialog = false })
    }

    DirectoryPickerChooser(controller = downloadDirPicker, target = PickerTarget.DIRECTORY) { result ->
        val uri = result.uri ?: result.path?.let { FileAccess.pathToTreeUri(it) }
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            DownloadSettings.setDownloadDir(context, uri)
            downloadSettings = DownloadSettings.get(context)
            AppToast.show(context, context.getString(R.string.download_dir_set), AppToast.SHORT)
        } else {
            AppToast.show(context, "无法识别所选目录", AppToast.SHORT)
        }
    }

    if (colorPickerTarget != 0) {
        val presets: List<Color?> = if (colorPickerTarget == 1) {
            PlayerSettings.DESKTOP_LYRIC_TEXT_COLOR_PRESETS.map { it?.let(::Color) }
        } else {
            PlayerSettings.DESKTOP_LYRIC_TEXT_COLOR_PRESETS.mapNotNull { it?.let(::Color) }
        }
        AlertDialog(
            onDismissRequest = { colorPickerTarget = 0 },
            containerColor = Color.White,
            title = { Text(if (colorPickerTarget == 1) "文字颜色" else "背景颜色", color = dialogInk) },
            text = {
                Column {
                    presets.forEach { color ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (colorPickerTarget == 1) {
                                    if (color == null) {
                                        PlayerSettings.resetDesktopLyricColor(context)
                                        lyricColor = Color(currentBrandArgb(context))
                                    } else {
                                        lyricColor = color
                                        PlayerSettings.setDesktopLyricColor(context, color.toArgb())
                                    }
                                } else if (color != null) {
                                    lyricBgColor = color
                                    PlayerSettings.setDesktopLyricBgColor(context, color.toArgb())
                                }
                                colorPickerTarget = 0
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(color ?: Brand).border(1.dp, dialogDivider, RoundedCornerShape(8.dp)),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(if (color == null) "跟随主题色" else colorHex(color), fontSize = 14.sp, color = dialogInk)
                        }
                    }
                }
            },
            confirmButton = { CapsuleTextButton(onClick = { colorPickerTarget = 0 }) { Text("关闭", color = dialogAccent) } },
        )
    }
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
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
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
private fun SectionLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkMuted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp))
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
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Brand))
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
    val callback = rememberUpdatedState(onChange)
    val ratio = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    val trackColor = BorderMuted
    val activeColor = Brand.copy(alpha = 0.35f)
    val thumbColor = Brand
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
            Text(label(value), fontSize = 13.sp, color = Brand)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.pressed) {
                                val fraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                callback.value(range.start + fraction * (range.endInclusive - range.start))
                                change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        ) {
            val h = size.height
            val trackH = 6.dp.toPx()
            val y = (h - trackH) / 2f
            val thumbR = 11.dp.toPx()
            val thumbX = (ratio * (size.width - thumbR * 2f) + thumbR).coerceIn(thumbR, size.width - thumbR)
            val radius = CornerRadius(3.dp.toPx())
            drawRoundRect(color = trackColor, topLeft = Offset(0f, y), size = Size(size.width, trackH), cornerRadius = radius)
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(0f, y),
                size = Size(thumbX, trackH),
                cornerRadius = radius,
            )
            drawCircle(color = thumbColor, radius = thumbR, center = Offset(thumbX, h / 2f))
        }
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
        Box(modifier = Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(color).border(1.dp, BorderSoft, RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(10.dp))
        Text("选择", fontSize = 13.sp, color = Brand)
    }
}

@Composable
private fun DownloadSwitchSetting(title: String, desc: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) =
    SwitchSetting(title, desc, checked, onCheckedChange)

@Composable
private fun DownloadRadioRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) =
    RadioRow(title, options, selected, onSelect)

@Composable
private fun PlaybackSwitchSetting(title: String, desc: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) =
    SwitchSetting(title, desc, checked, onCheckedChange)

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
            file.listFiles()?.forEach { child -> if (!isCoverCacheFile(child)) child.deleteRecursivelySafely() }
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
    if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { runCatching { it.length() }.getOrDefault(0L) }
}.getOrDefault(0L)

private fun File.deleteRecursivelySafely() {
    runCatching { deleteRecursively() }
}
