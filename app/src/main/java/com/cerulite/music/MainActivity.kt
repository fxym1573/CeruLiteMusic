package com.cerulite.music

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.core.content.ContextCompat
import com.cerulite.music.data.AppStyleStore
import com.cerulite.music.data.AudioQualityStore
import com.cerulite.music.data.BackupManager
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.PrivateTemplateSource
import com.cerulite.music.player.DesktopLyricsService
import com.cerulite.music.player.PlaybackService
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.CeruLiteApp
import com.cerulite.music.ui.components.AppToastOverlay
import com.cerulite.music.ui.screens.SplashScreen
import com.cerulite.music.ui.theme.CeruLiteTheme
import com.cerulite.music.update.ApkDownloader
import com.cerulite.music.update.MirrorHubSource
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.AppToast
import kotlinx.coroutines.runBlocking

class MainActivity : AppCompatActivity() {
    companion object {
        /** 同一进程内只在首次冷启动时展示加载页，避免后台播放中重建 Activity 时重复看到启动画面 */
        private var splashShownInProcess = false
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val storagePermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            if (result[storagePermission] == true || granted(storagePermission)) {
                MusicRepository.scanAsync(this)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppToast.attach(this)
        AppLogger.attach(applicationContext)
        PrivateTemplateSource.initialize(applicationContext)
        BackupManager.repairStringSetPrefs(applicationContext)
        // 先恢复上次扫描的本地歌曲与音质缓存，冷启动即可直接显示完整列表与音质图标，随后后台刷新。
        MusicRepository.restoreCache(applicationContext)
        AudioQualityStore.restoreCache(applicationContext)
        // 在线更新安装完成后自动清理本次下载的 APK。
        Thread { runCatching { ApkDownloader.cleanupAfterInstall(applicationContext) } }.start()
        // 后台预热 MirrorHub 节点清单（带 6 小时缓存），避免用户点「立即更新」时同步等清单拉取。
        Thread { runBlocking { runCatching { MirrorHubSource.load(applicationContext) } } }.start()
        AppLogger.info(this, "MainActivity", "应用启动")
        // 尽早发起播放服务异步连接，避免用户进入歌单点播放时控制器尚未就绪。
        PlayerRepository.connect(applicationContext)
        // 已开启桌面歌词时随应用启动立即拉起悬浮窗，无需等用户进入「更多设置」页才启动。
        DesktopLyricsService.setAppForeground(true)
        if (PlayerSettings.isDesktopLyricEnabled(applicationContext) && Settings.canDrawOverlays(this)) {
            DesktopLyricsService.start(this)
        }
        val serviceRunning = PlaybackService.isRunning
        val showSplash = !splashShownInProcess && !serviceRunning && savedInstanceState == null
        splashShownInProcess = true
        if (!showSplash) {
            AppLogger.debug(this, "MainActivity", "跳过启动加载页（进程内恢复），服务运行中=$serviceRunning")
        }
        setContent {
            val appStyle by AppStyleStore.state(this).collectAsState()
            val themeMode by AppStyleStore.themeModeState(this).collectAsState()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                AppStyleStore.THEME_LIGHT -> false
                AppStyleStore.THEME_DARK -> true
                else -> systemDark
            }
            CeruLiteTheme(style = appStyle, darkTheme = darkTheme) {
                var splashVisible by remember { mutableStateOf(showSplash) }
                if (splashVisible) {
                    SplashScreen(onFinished = { splashVisible = false })
                } else {
                    CeruLiteApp()
                }
                AppToastOverlay()
            }
        }
        requestPermissions()
    }

    override fun onStart() {
        super.onStart()
        AppToast.attach(this)
        PlayerRepository.connect(this)
        DesktopLyricsService.setAppForeground(true)
    }

    override fun onStop() {
        AppToast.detach(this)
        DesktopLyricsService.setAppForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        AppToast.detach(this)
        // 配置变更时 Activity 会立即重建，保持播放服务连接不断开，避免界面状态空窗。
        if (!isChangingConfigurations) {
            PlayerRepository.disconnect()
        }
        super.onDestroy()
    }

    private fun requestPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!granted(Manifest.permission.READ_MEDIA_AUDIO)) {
                needed += Manifest.permission.READ_MEDIA_AUDIO
            }
            if (!granted(Manifest.permission.POST_NOTIFICATIONS)) {
                needed += Manifest.permission.POST_NOTIFICATIONS
            }
        } else if (!granted(Manifest.permission.READ_EXTERNAL_STORAGE)) {
            needed += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        // 音频权限已授予时（例如仅缺通知权限）无需等授权回调，直接开始后台刷新扫描。
        if (needed.isEmpty() || granted(storagePermission())) MusicRepository.scanAsync(this)
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
    }

    private fun storagePermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}
