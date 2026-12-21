package com.cerulite.music.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.cerulite.music.R
import com.cerulite.music.data.EmbeddedTagReader
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.LyricLine
import com.cerulite.music.data.LyricsParser
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSource
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object DesktopLyricsAnchor {
    @Volatile
    var topPx: Int = 0
}

class DesktopLyricsService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private var overlayView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var lyrics = emptyList<LyricLine>()
    private var currentSongKey: String? = null
    private var loadJob: Job? = null

    private val positionObserver = { _: Long -> updateOverlay() }
    private val stateObserver = { _: PlayerRepository.Snapshot -> updateOverlay() }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        PlayerRepository.connect(this)
        createOverlay()
        PlayerRepository.progressMs.observeForever(positionObserver)
        PlayerRepository.state.observeForever(stateObserver)
        updateOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        PlayerRepository.progressMs.removeObserver(positionObserver)
        PlayerRepository.state.removeObserver(stateObserver)
        loadJob?.cancel()
        scope.coroutineContext[Job]?.cancel()
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        super.onDestroy()
    }

    private fun startAsForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "桌面歌词", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("桌面歌词")
            .setContentText("正在显示当前播放歌词")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createOverlay() {
        val view = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = PlayerSettings.desktopLyricSize(this@DesktopLyricsService)
            setLineSpacing(4f, 1.1f)
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
            x = 0
            y = 0
        }
        runCatching { windowManager.addView(view, params) }
            .onSuccess {
                overlayView = view
                layoutParams = params
            }
    }

    private fun updateOverlay() {
        val view = overlayView ?: return
        val song = PlayerRepository.state.value?.mediaId?.toLongOrNull()?.let(SongRegistry::find)
        if (song == null) {
            view.text = ""
            return
        }
        val key = songKey(song)
        if (key != currentSongKey) {
            currentSongKey = key
            lyrics = emptyList()
            loadJob?.cancel()
            loadJob = scope.launch { lyrics = loadLyrics(song); updateOverlay() }
        }
        applyStyle(view)
        render(view, song)
    }

    private suspend fun loadLyrics(song: Song): List<LyricLine> = withContext(Dispatchers.IO) {
        if (song.sourceType == SongSource.PLUGIN) {
            val plugin = JsPluginRepository.cachedLyrics(song)
                ?: runCatching { JsPluginRepository.prefetchLyrics(this@DesktopLyricsService, song) }.getOrNull()
            if (plugin != null) {
                val translate = PlayerSettings.isDesktopLyricTranslate(this@DesktopLyricsService)
                return@withContext plugin.lines.mapNotNull { line ->
                    val text = buildString {
                        append(line.text)
                        if (translate && line.translation.isNotBlank()) {
                            append("\n")
                            append(line.translation)
                        }
                    }.trim()
                    if (text.isBlank()) null else LyricLine(line.timeMs, text, line.words)
                }
            }
        }
        val tags = EmbeddedTagReader.read(this@DesktopLyricsService, song)
        val raw = tags.lyrics?.takeIf { it.isNotBlank() }
            ?: MusicRepository.sideCarLyrics(this@DesktopLyricsService, song)
        LyricsParser.parse(raw)
    }

    private fun render(view: TextView, song: Song) {
        val maxLines = PlayerSettings.desktopLyricMaxLines(this)
        val delayMs = (PlayerSettings.desktopLyricDelay(this) * 1000L).toLong()
        val position = PlayerRepository.progressMs.value ?: 0L
        val adjusted = position + delayMs
        if (lyrics.isEmpty()) {
            view.text = "♪ ${song.title} - ${song.artist} ♪"
            view.post { positionAboveMiniPlayer(view) }
            return
        }
        val index = LyricsParser.indexAt(lyrics, adjusted)
        if (index < 0) {
            view.text = lyrics.take(maxLines).joinToString("\n") { it.text }
            view.post { positionAboveMiniPlayer(view) }
            return
        }
        val start = (index - 1).coerceAtLeast(0)
        val end = (start + maxLines).coerceAtMost(lyrics.size)
        val spanned = SpannableString(
            (start until end).joinToString("\n") { lyrics[it].text },
        )
        val baseColor = PlayerSettings.desktopLyricColor(this)
        for (offset in start until end) {
            val lineStart = (start until offset).sumOf { lyrics[it].text.length + 1 }
            val lineEnd = lineStart + lyrics[offset].text.length
            if (lineEnd > lineStart && lineEnd <= spanned.length) {
                val color = if (offset == index) baseColor else withAlpha(baseColor, 150)
                spanned.setSpan(ForegroundColorSpan(color), lineStart, lineEnd, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        view.text = spanned
        view.post { positionAboveMiniPlayer(view) }
    }

    private fun applyStyle(view: TextView) {
        val size = PlayerSettings.desktopLyricSize(this)
        val transparency = PlayerSettings.desktopLyricAlpha(this).coerceIn(0f, 100f)
        val opacity = 100f - transparency
        val left = dp(PlayerSettings.desktopLyricLeft(this))
        val color = PlayerSettings.desktopLyricColor(this)
        val bgColor = PlayerSettings.desktopLyricBgColor(this)
        if (view.textSize != size) view.textSize = size
        view.setPadding(left, 0, dp(8f), 0)
        view.background = GradientDrawable().apply {
            cornerRadius = dp(8f).toFloat()
            setColor(
                Color.argb(
                    (opacity * 2.55f).toInt().coerceIn(0, 255),
                    Color.red(bgColor),
                    Color.green(bgColor),
                    Color.blue(bgColor),
                ),
            )
        }
        view.setTextColor(color)
        view.post { positionAboveMiniPlayer(view) }
    }

    private fun positionAboveMiniPlayer(view: TextView) {
        val params = layoutParams ?: return
        val gap = dp(8f)
        val anchor = DesktopLyricsAnchor.topPx
        val screenHeight = resources.displayMetrics.heightPixels
        val margin = if (anchor > 0) screenHeight - anchor + gap else dp(146f)
        val y = margin.coerceAtLeast(dp(8f))
        if (params.y != y) {
            params.y = y
            runCatching { windowManager.updateViewLayout(view, params) }
            AppLogger.verbose(
                this,
                "DesktopLyricsService",
                "定位 anchor=$anchor screen=$screenHeight bottomMargin=$y lyricHeight=${view.height}",
            )
        }
    }

    private fun songKey(song: Song): String = "${song.id}-${song.sourceType.name}-${song.title}"

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        private const val CHANNEL_ID = "desktop_lyric"
        private const val NOTIFICATION_ID = 2001

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, DesktopLyricsService::class.java)) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, DesktopLyricsService::class.java)) }
        }
    }
}
