package com.cerulite.music

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.core.content.ContextCompat
import com.cerulite.music.data.AppStyleStore
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.PrivateTemplateSource
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.CeruLiteApp
import com.cerulite.music.ui.screens.SplashScreen
import com.cerulite.music.ui.theme.CeruLiteTheme
import com.cerulite.music.util.AppLogger

class MainActivity : AppCompatActivity() {
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val storagePermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            if (result[storagePermission] == true) MusicRepository.scanAsync(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PrivateTemplateSource.initialize(applicationContext)
        AppLogger.verbose(this, "MainActivity", "应用启动")
        // 尽早发起播放服务异步连接，避免用户进入歌单点播放时控制器尚未就绪。
        PlayerRepository.connect(applicationContext)
        setContent {
            val appStyle by AppStyleStore.state(this).collectAsState()
            CeruLiteTheme(style = appStyle) {
                var showSplash by remember { mutableStateOf(true) }
                if (showSplash) {
                    SplashScreen(onFinished = { showSplash = false })
                } else {
                    CeruLiteApp()
                }
            }
        }
        requestPermissions()
    }

    override fun onStart() {
        super.onStart()
        PlayerRepository.connect(this)
    }

    override fun onDestroy() {
        PlayerRepository.disconnect()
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
        if (needed.isEmpty()) MusicRepository.scanAsync(this) else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}
