package com.cerulite.music.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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
import com.cerulite.music.ui.theme.currentBrandArgb
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DesktopLyricsService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private var overlayView: FrameLayout? = null
    private var lyricView: TextView? = null
    private var playButton: ImageView? = null
    private var lockButton: ImageView? = null
    private var headerRow: View? = null
    private var controlsRow: LinearLayout? = null
    private var settingsRow: LinearLayout? = null
    private val colorRings = mutableListOf<View>()
    private val colorDots = mutableListOf<View>()
    private var settingsExpanded = false
    private var layoutParams: WindowManager.LayoutParams? = null
    private var lyrics = emptyList<LyricLine>()
    private var currentSongKey: String? = null
    private var loadJob: Job? = null
    private var lastRenderKey: String = ""
    private var lastStyleKey: String = ""
    private var lastMetricsKey: String = ""
    private var lastAppliedLyricSize = -1f
    private var lastPlaying: Boolean? = null
    /** 卡片/控制栏是否展开；解锁状态下数秒后自动收起为无卡片纯歌词。 */
    private var chromeVisible = false
    /** 解锁态下可拖动调整的窗口偏移（gravity=BOTTOM|CENTER_HORIZONTAL，y 增大表示上移）。 */
    private var offsetX = 0
    private var offsetY = 0
    /** 固定窗口高度与标题栏/控制栏实测高度：展开/收起只切可见性与歌词留白，窗口尺寸位置始终不变。 */
    private var cardHeight = 0
    private var baseCardHeight = 0
    private var measuredHeaderH = 0
    private var measuredControlsH = 0
    private var measuredSettingsH = 0
    private var draggingOverlay = false
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var dragStartX = 0
    private var dragStartY = 0
    private var touchSlop = 0
    private var touchableUnlocked: Boolean? = null
    /** addView 失败后短暂节流，避免 50ms 轮询反复申请窗口触发 OEM 限制。 */
    private var lastAddViewFailureMs = 0L
    private var lastAddViewSuccessMs = 0L
    private var lastInvisibleRecreateMs = 0L
    private var invisibleSinceMs = 0L
    private var invisibleRecreateCount = 0
    private var lastLoggedShow: Boolean? = null
    private val handler = Handler(Looper.getMainLooper())
    // 逐字歌词需要在字级时间点切换颜色/加粗，progressMs 的 250ms 更新粒度太粗，
    // 这里用 50ms 轻量轮询；render/applyStyle 内部按渲染键去重，未变时不会重复 setText。
    private val lyricTicker = object : Runnable {
        override fun run() {
            updateOverlay()
            handler.postDelayed(this, 50L)
        }
    }
    private val hideChromeRunnable = Runnable { hideChrome() }
    private val foregroundRunnable = Runnable {
        syncVisibility()
        if (!appInForeground) {
            updateOverlay()
            showChromeAndScheduleAutoHide()
        } else {
            settingsExpanded = false
            handler.removeCallbacks(hideChromeRunnable)
        }
    }

    private val stateObserver = { _: PlayerRepository.Snapshot -> updateOverlay() }
    private val unlockedObserver = { unlocked: Boolean? ->
        handler.post {
            if (unlocked == false) {
                // 锁定：固定歌词位置、不显示卡片、触摸穿透，不能再点击或拖动。
                handler.removeCallbacks(hideChromeRunnable)
                settingsExpanded = false
                chromeVisible = false
                lastStyleKey = ""
                overlayView?.let { applyStyle(it) }
            } else {
                showChromeAndScheduleAutoHide()
            }
        }
        Unit
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        PlayerRepository.connect(this)
        PlayerRepository.state.observeForever(stateObserver)
        PlayerSettings.desktopLyricUnlocked.observeForever(unlockedObserver)
        handler.post(lyricTicker)
        updateOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(lyricTicker)
        handler.removeCallbacks(hideChromeRunnable)
        handler.removeCallbacks(foregroundRunnable)
        PlayerRepository.state.removeObserver(stateObserver)
        PlayerSettings.desktopLyricUnlocked.removeObserver(unlockedObserver)
        loadJob?.cancel()
        scope.coroutineContext[Job]?.cancel()
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        clearOverlayRefs()
        if (instance === this) instance = null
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

    /**
     * 歌词区固定高度：避免 LinearLayout 在 UNSPECIFIED 高度测量下把 weight 子项压成 0。
     * 开启显示翻译时每句歌词占「原文 + 译文」两行，需要预留双倍行高，
     * 否则展开态被标题栏/控制栏挤占后译文会被裁掉（收起态歌词占满整窗所以不受影响）。
     */
    private fun lyricBoxHeight(): Int {
        val density = resources.displayMetrics.density
        val sizePx = PlayerSettings.desktopLyricSize(this) * density
        val lines = PlayerSettings.desktopLyricMaxLines(this).coerceIn(1, 4)
        val visualLines = lines * if (PlayerSettings.isDesktopLyricTranslate(this)) 2 else 1
        val lineHeight = (sizePx * 1.2f + dp(4f)).toInt()
        return (lineHeight * visualLines + dp(28f)).coerceAtLeast(dp(56f))
    }

    private fun createOverlay(): Boolean {
        val white = Color.argb(235, 255, 255, 255)
        val muted = Color.argb(175, 255, 255, 255)

        val header = FrameLayout(this).apply {
            setPadding(dp(12f), dp(6f), dp(6f), 0)
        }
        // 直接使用 App 图标作为标题徽标，固定方形尺寸避免变形。
        val badge = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f))
        }
        val title = TextView(this).apply {
            text = "桌面歌词"
            textSize = 13f
            setTextColor(white)
            setPadding(dp(8f), 0, 0, 0)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(badge)
            addView(title)
        }
        val close = controlIcon(R.drawable.ic_desk_close, white, dp(4f)) {
            PlayerSettings.setDesktopLyricEnabled(this@DesktopLyricsService, false)
            stop(this@DesktopLyricsService)
            Toast.makeText(this@DesktopLyricsService, "已关闭桌面歌词", Toast.LENGTH_SHORT).show()
        }
        header.addView(
            titleRow,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL,
            ),
        )
        header.addView(
            close,
            FrameLayout.LayoutParams(
                dp(28f),
                dp(28f),
                Gravity.END or Gravity.CENTER_VERTICAL,
            ),
        )

        val lyricsText = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = PlayerSettings.desktopLyricSize(this@DesktopLyricsService)
            // 未套 Span 的分支（前奏/无歌词）也必须保持白色，避免继承主题默认深色发暗。
            setTextColor(Color.argb(235, 255, 255, 255))
            setLineSpacing(dp(4f).toFloat(), 1.15f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            // 点击/拖动统一由父容器处理，避免消费事件导致卡片无法拖动。
            isClickable = false
        }

        // 五个按钮等宽均分整行，与样版锁/上一首/播放/下一首/设置均衡分布一致。
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), dp(8f))
        }
        val lock = controlIcon(R.drawable.ic_desk_lock, white, dp(6f)) {
            val unlocked = PlayerSettings.isDesktopLyricUnlocked(this@DesktopLyricsService)
            PlayerSettings.setDesktopLyricUnlocked(this@DesktopLyricsService, !unlocked)
            Toast.makeText(
                this@DesktopLyricsService,
                if (unlocked) "已锁定桌面歌词" else "已解锁桌面歌词",
                Toast.LENGTH_SHORT,
            ).show()
        }
        val prev = controlIcon(R.drawable.ic_desk_prev, white, dp(6f)) {
            PlayerRepository.previous()
            showChromeAndScheduleAutoHide()
        }
        val play = controlIcon(R.drawable.ic_desk_pause, white, dp(6f)) {
            PlayerRepository.togglePlay()
            showChromeAndScheduleAutoHide()
        }
        val next = controlIcon(R.drawable.ic_desk_next, white, dp(6f)) {
            PlayerRepository.next()
            showChromeAndScheduleAutoHide()
        }
        val settings = controlIcon(R.drawable.ic_desk_settings, white, dp(6f)) {
            settingsExpanded = !settingsExpanded
            if (settingsExpanded) {
                // 设置行展开期间保持卡片常驻，避免自动收起导致无法调色/调字号。
                showChrome()
                handler.removeCallbacks(hideChromeRunnable)
            } else {
                showChromeAndScheduleAutoHide()
            }
            lastStyleKey = ""
            overlayView?.let { applyStyle(it) }
        }
        controls.addView(lock)
        controls.addView(prev)
        controls.addView(play)
        controls.addView(next)
        controls.addView(settings)

        // 卡片下方的快捷设置行：前 5 个为文字颜色预设（首项跟随主题色），后 2 个为字号加减。
        // 默认 GONE，仅点击设置按钮时加入显示；窗口向下扩展并同步补偿 bottomMargin，歌词位置不变。
        val settingsContent = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), 0, dp(10f), 0)
        }
        colorRings.clear()
        colorDots.clear()
        PlayerSettings.DESKTOP_LYRIC_TEXT_COLOR_PRESETS.take(5).forEachIndexed { index, preset ->
            val slot = FrameLayout(this)
            slot.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            val ring = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                }
                visibility = View.GONE
            }
            val dot = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(preset ?: currentBrandArgb(this@DesktopLyricsService))
                    setStroke(dp(1f), Color.argb(90, 255, 255, 255))
                }
                setOnClickListener {
                    PlayerSettings.applyDesktopLyricColorPreset(this@DesktopLyricsService, index)
                    updateColorSelection()
                    refreshAfterSettingChange()
                }
            }
            slot.addView(ring)
            slot.addView(dot)
            settingsContent.addView(slot)
            colorRings.add(ring)
            colorDots.add(dot)
        }
        val sizeUp = TextView(this).apply {
            text = "A+"
            textSize = 17f
            setTextColor(white)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener {
                PlayerSettings.adjustDesktopLyricSize(this@DesktopLyricsService, 2f)
                refreshAfterSettingChange()
            }
        }
        val sizeDown = TextView(this).apply {
            text = "A−"
            textSize = 17f
            setTextColor(white)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener {
                PlayerSettings.adjustDesktopLyricSize(this@DesktopLyricsService, -2f)
                refreshAfterSettingChange()
            }
        }
        settingsContent.addView(sizeUp)
        settingsContent.addView(sizeDown)
        val settingsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(
                settingsContent,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT),
            )
        }
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        offsetX = dp(PlayerSettings.desktopLyricOffsetX(this))
        offsetY = dp(PlayerSettings.desktopLyricOffsetY(this))
        val card = FrameLayout(this).apply {
            visibility = View.VISIBLE
            setOnTouchListener { v, event -> handleOverlayTouch(v, event) }
            addView(header, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            addView(lyricsText, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, lyricBoxHeight(), Gravity.TOP))
            addView(controls, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            addView(settingsRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(50f), Gravity.BOTTOM))
        }
        val initialWidth = resources.displayMetrics.widthPixels - dp(16f)
        val widthSpec = View.MeasureSpec.makeMeasureSpec(initialWidth, View.MeasureSpec.EXACTLY)
        val unspecifiedHeight = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        header.measure(widthSpec, unspecifiedHeight)
        controls.measure(widthSpec, unspecifiedHeight)
        measuredHeaderH = header.measuredHeight
        measuredControlsH = controls.measuredHeight
        measuredSettingsH = dp(50f)
        // 歌词在窗口内绝对定位（topMargin = 标题栏高度），高度仅由字号/行数/翻译设置决定；
        // 展开/收起只切标题栏与控制栏可见性，歌词像素位置完全不变，彻底消除位移与闪动。
        (lyricsText.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.height = lyricBoxHeight()
            lp.topMargin = measuredHeaderH
            lyricsText.layoutParams = lp
        }
        (header.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.height = measuredHeaderH
            header.layoutParams = lp
        }
        (controls.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.height = measuredControlsH
            controls.layoutParams = lp
        }
        baseCardHeight = measuredHeaderH + lyricBoxHeight() + measuredControlsH
        cardHeight = baseCardHeight

        headerRow = header
        lyricView = lyricsText
        playButton = play
        lockButton = lock
        controlsRow = controls
        this@DesktopLyricsService.settingsRow = settingsRow

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val unlocked = PlayerSettings.isDesktopLyricUnlocked(this)
        val params = WindowManager.LayoutParams(
            initialWidth,
            cardHeight,
            type,
            if (unlocked) baseFlags else baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = offsetX
            y = offsetY
        }
        clampOffset(card, params)
        params.x = offsetX
        params.y = offsetY
        touchableUnlocked = unlocked
        val added = runCatching { windowManager.addView(card, params) }
        return if (added.isSuccess) {
            lastAddViewFailureMs = 0L
            lastAddViewSuccessMs = System.currentTimeMillis()
            overlayView = card
            layoutParams = params
            true
        } else {
            lastAddViewFailureMs = System.currentTimeMillis()
            Log.e("DesktopLyrics", "addView failed", added.exceptionOrNull())
            false
        }
    }

    private fun controlIcon(
        iconRes: Int,
        tint: Int,
        padding: Int,
        onClick: () -> Unit,
    ): ImageView = ImageView(this).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(padding, padding, padding, padding)
        layoutParams = LinearLayout.LayoutParams(0, dp(40f), 1f)
        setOnClickListener { onClick() }
    }

    /** 解锁态下拖动移动卡片位置或点击歌词重新展开卡片；锁定态直接穿透触摸。 */
    private fun handleOverlayTouch(view: View, event: MotionEvent): Boolean {
        val unlocked = PlayerSettings.isDesktopLyricUnlocked(this)
        if (!unlocked || !shouldShowOverlay()) return false
        val params = layoutParams ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.rawX
                touchDownY = event.rawY
                dragStartX = offsetX
                dragStartY = offsetY
                draggingOverlay = false
                handler.removeCallbacks(hideChromeRunnable)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - touchDownX
                val dy = event.rawY - touchDownY
                if (!draggingOverlay && kotlin.math.hypot(dx, dy) >= touchSlop) {
                    draggingOverlay = true
                    showChrome()
                }
                if (draggingOverlay) {
                    offsetX = dragStartX + dx.toInt()
                    // gravity=BOTTOM，y 增大表示向上移动，故与手指竖直位移反向。
                    offsetY = dragStartY - dy.toInt()
                    clampOffset(view, params)
                    params.x = offsetX
                    params.y = offsetY
                    runCatching { windowManager.updateViewLayout(view, params) }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingOverlay) {
                    draggingOverlay = false
                    persistOffset()
                    handler.removeCallbacks(hideChromeRunnable)
                    handler.postDelayed(hideChromeRunnable, AUTO_HIDE_DELAY_MS)
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    showChromeAndScheduleAutoHide()
                }
                return true
            }
        }
        return false
    }

    /** 拖动结束后以 dp 保存窗口位置，重启 App 或恢复设置后沿用。 */
    private fun persistOffset() {
        val density = resources.displayMetrics.density
        if (density <= 0f) return
        PlayerSettings.setDesktopLyricOffset(this, offsetX / density, offsetY / density)
    }

    private fun clampOffset(view: View, params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        val halfExcess = ((metrics.widthPixels - params.width) / 2).coerceAtLeast(0)
        offsetX = offsetX.coerceIn(-halfExcess, halfExcess)
        val maxUp = (metrics.heightPixels - cardHeight - dp(8f)).coerceAtLeast(0)
        offsetY = offsetY.coerceIn(0, maxUp)
    }

    /**
     * 按展开态测量基础卡片高度，并在设置行展开时向下追加一行高度。
     * 展开/收起卡片本身只切可见性与歌词留白，不改窗口尺寸与位置；
     * 仅点击设置按钮或歌词内容/字号变化导致所需高度变化时更新一次窗口。
     */
    private fun syncCardMetrics(view: FrameLayout) {
        val params = layoutParams ?: return
        val lyric = lyricView ?: return
        val header = headerRow ?: return
        val controls = controlsRow ?: return
        val widthSpec = View.MeasureSpec.makeMeasureSpec(params.width, View.MeasureSpec.EXACTLY)
        val unspecifiedHeight = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        header.measure(widthSpec, unspecifiedHeight)
        controls.measure(widthSpec, unspecifiedHeight)
        measuredHeaderH = header.measuredHeight
        measuredControlsH = controls.measuredHeight
        measuredSettingsH = dp(50f)
        val lyricHeight = lyricBoxHeight()
        // 歌词绝对定位：topMargin 与高度只随设置变化，不随当前歌词文本或展开/收起变化。
        (lyric.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.height != lyricHeight || lp.topMargin != measuredHeaderH) {
                lp.height = lyricHeight
                lp.topMargin = measuredHeaderH
                lyric.layoutParams = lp
            }
        }
        (header.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.height != measuredHeaderH) {
                lp.height = measuredHeaderH
                header.layoutParams = lp
            }
        }
        val showSettings = PlayerSettings.isDesktopLyricUnlocked(this) && chromeVisible && settingsExpanded
        (controls.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            val bottomMargin = if (showSettings) measuredSettingsH else 0
            if (lp.height != measuredControlsH || lp.bottomMargin != bottomMargin) {
                lp.height = measuredControlsH
                lp.bottomMargin = bottomMargin
                controls.layoutParams = lp
            }
        }
        baseCardHeight = measuredHeaderH + lyricHeight + measuredControlsH
        val extra = if (showSettings) measuredSettingsH else 0
        val targetH = baseCardHeight + extra
        val maxUp = (resources.displayMetrics.heightPixels - targetH - dp(8f)).coerceAtLeast(0)
        // gravity=BOTTOM：窗口向下扩展 extra，bottomMargin 同步减少 extra，保证卡片顶部与歌词绝对位置不动。
        val targetY = (offsetY - extra).coerceIn(0, maxUp)
        cardHeight = targetH
        if (params.height != targetH || params.y != targetY) {
            params.height = targetH
            params.y = targetY
            runCatching { windowManager.updateViewLayout(view, params) }
                .onFailure { Log.e("DesktopLyrics", "syncCardMetrics updateViewLayout failed", it) }
        }
    }

    /** 锁定态给窗口加 FLAG_NOT_TOUCHABLE，使桌面触摸完全穿透；解锁态恢复可点击/可拖动。 */
    private fun syncTouchability(view: View, unlocked: Boolean) {
        if (touchableUnlocked == unlocked) return
        touchableUnlocked = unlocked
        val params = layoutParams ?: return
        params.flags = if (unlocked) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { windowManager.updateViewLayout(view, params) }
            .onFailure { Log.e("DesktopLyrics", "syncTouchability updateViewLayout failed", it) }
    }

    private fun showChrome() {
        if (!PlayerSettings.isDesktopLyricUnlocked(this) || !shouldShowOverlay()) return
        chromeVisible = true
        lastStyleKey = ""
        overlayView?.let { applyStyle(it) }
    }

    /** 解锁状态下展开卡片与控制栏，并在数秒后自动收起为无卡片纯歌词。 */
    private fun showChromeAndScheduleAutoHide() {
        if (!PlayerSettings.isDesktopLyricUnlocked(this) || !shouldShowOverlay() || settingsExpanded) return
        showChrome()
        handler.removeCallbacks(hideChromeRunnable)
        handler.postDelayed(hideChromeRunnable, AUTO_HIDE_DELAY_MS)
    }

    private fun hideChrome() {
        if (!PlayerSettings.isDesktopLyricUnlocked(this) || appInForeground || settingsExpanded) return
        chromeVisible = false
        lastStyleKey = ""
        overlayView?.let { applyStyle(it) }
    }

    /** 卡片快捷设置修改颜色/字号后，立即同步渲染并按需调整固定窗口高度。 */
    private fun refreshAfterSettingChange() {
        handler.removeCallbacks(hideChromeRunnable)
        lastStyleKey = ""
        lastRenderKey = ""
        updateOverlay()
        overlayView?.let { syncCardMetrics(it) }
        lastStyleKey = ""
        overlayView?.let { applyStyle(it) }
    }

    /** 圆标选中态与「文字颜色」设置同步；首项显示当前主题色。 */
    private fun updateColorSelection() {
        val selected = PlayerSettings.desktopLyricColorPresetIndex(this)
        val count = colorDots.size
        for (i in 0 until count) {
            colorRings[i].visibility = if (i == selected) View.VISIBLE else View.GONE
            if (i == 0) {
                val dot = colorDots[i]
                val color = currentBrandArgb(this)
                (dot.background as? GradientDrawable)?.setColor(color)
            }
        }
    }

    private fun settingsBarDrawable(opacity: Float, bgColor: Int): GradientDrawable {
        val alpha = ((opacity * 2.55f).toInt() + 45).coerceIn(0, 255)
        val radius = dp(12f).toFloat()
        return GradientDrawable().apply {
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)
            setColor(Color.argb(alpha, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)))
        }
    }

    private fun isPlaying(): Boolean = PlayerRepository.state.value?.isPlaying == true

    /** App 退到后台且有歌曲正在播放时才显示桌面歌词。 */
    private fun shouldShowOverlay(): Boolean = !appInForeground && isPlaying()

    private fun clearOverlayRefs() {
        overlayView = null
        lyricView = null
        playButton = null
        lockButton = null
        headerRow = null
        controlsRow = null
        settingsRow = null
        layoutParams = null
        touchableUnlocked = null
        colorRings.clear()
        colorDots.clear()
        lastStyleKey = ""
        lastMetricsKey = ""
        lastAppliedLyricSize = -1f
        lastRenderKey = ""
        lastPlaying = null
        invisibleSinceMs = 0L
    }

    /**
     * 部分 OEM（如 ColorOS）在切后台/通知栏展开期间会给 overlay 加 mForceHideNonSystemOverlayWindow，
     * 之后即使条件恢复也不自动解除，导致窗口存在却 isVisible=false。
     * 这里检测窗口长期不可见时移除并延迟重建，配合退避避免无限刷新。
     */
    private fun ensureWindowShown(view: FrameLayout) {
        if (view.isShown) {
            invisibleSinceMs = 0L
            invisibleRecreateCount = 0
            lastInvisibleRecreateMs = 0L
            return
        }
        val now = System.currentTimeMillis()
        // 窗口刚 addView 后需要等系统完成首帧布局，且切后台过渡期会被 OEM 短暂强制隐藏，
        // 给足宽限期并要求持续不可见，避免把正常的过渡隐藏误判成窗口失效而移除。
        if (now - lastAddViewSuccessMs < 1500L) return
        if (invisibleSinceMs == 0L) invisibleSinceMs = now
        // 持续不可见超过 1.2s 后，每 500ms 用 updateViewLayout 轻唤醒窗口，
        // 多数 OEM 过渡期强制隐藏会自行恢复，无需 removeView 重建（避免闪一下消失）。
        if (now - invisibleSinceMs >= 1200L) {
            if (now - lastInvisibleRecreateMs >= 500L) {
                lastInvisibleRecreateMs = now
                layoutParams?.let { runCatching { windowManager.updateViewLayout(view, it) } }
            }
        }
        if (now - invisibleSinceMs < 4000L) return
        invisibleSinceMs = 0L
        lastInvisibleRecreateMs = now
        invisibleRecreateCount++
        Log.w("DesktopLyrics", "overlay not shown, recreate attempt=$invisibleRecreateCount")
        if (runCatching { windowManager.removeView(view) }.isSuccess) {
            clearOverlayRefs()
            handler.postDelayed({
                if (shouldShowOverlay()) syncVisibility()
            }, 350L)
        }
    }

    /**
     * 只在需要显示时把悬浮窗添加到 WindowManager，隐藏时直接移除。
     * 避免 Android 16 / 部分 OEM 上「先添加 GONE 窗口、后续仅改 visibility」导致窗口不恢复显示的问题。
     */
    private fun syncVisibility() {
        val show = shouldShowOverlay()
        if (show != lastLoggedShow) {
            lastLoggedShow = show
            Log.d(
                "DesktopLyrics",
                "show=$show fg=$appInForeground playing=${isPlaying()} " +
                    "unlocked=${PlayerSettings.isDesktopLyricUnlocked(this)} hasView=${overlayView != null}",
            )
        }
        val view = overlayView
        if (show) {
            if (view == null) {
                if (System.currentTimeMillis() - lastAddViewFailureMs < 300L) return
                if (createOverlay()) showChromeAndScheduleAutoHide()
            } else if (view.visibility != View.VISIBLE) {
                view.visibility = View.VISIBLE
                layoutParams?.let { runCatching { windowManager.updateViewLayout(view, it) } }
                lastStyleKey = ""
                applyStyle(view)
                showChromeAndScheduleAutoHide()
            }
        } else {
            handler.removeCallbacks(hideChromeRunnable)
            settingsExpanded = false
            chromeVisible = false
            if (view != null) {
                val removed = runCatching { windowManager.removeView(view) }
                if (removed.isSuccess) {
                    clearOverlayRefs()
                } else {
                    Log.e("DesktopLyrics", "removeView failed", removed.exceptionOrNull())
                }
            }
        }
    }

    private fun updateOverlay() {
        syncVisibility()
        if (!shouldShowOverlay()) return
        overlayView?.let { ensureWindowShown(it) }
        val view = overlayView ?: return
        val lyricText = lyricView ?: return
        val song = PlayerRepository.state.value?.mediaId?.toLongOrNull()?.let(SongRegistry::find)
        if (song == null) {
            lastRenderKey = ""
            lyricText.text = ""
            return
        }
        val key = songKey(song)
        if (key != currentSongKey) {
            currentSongKey = key
            lyrics = emptyList()
            lastRenderKey = ""
            loadJob?.cancel()
            loadJob = scope.launch {
                lyrics = loadLyrics(song)
                lastRenderKey = ""
                if (overlayView != null) updateOverlay()
            }
        }
        applyStyle(view)
        val beforeRenderKey = lastRenderKey
        render(lyricText, song)
        // 歌词文本/行数/翻译变化后按需调整固定窗口高度；展开/收起本身不改窗口尺寸与位置。
        if (lastRenderKey != beforeRenderKey) {
            syncCardMetrics(view)
            applyStyle(view)
        }
    }

    private suspend fun loadLyrics(song: Song): List<LyricLine> = withContext(Dispatchers.IO) {
        if (song.sourceType == SongSource.PLUGIN) {
            val plugin = JsPluginRepository.cachedLyrics(song)
                ?: runCatching { JsPluginRepository.prefetchLyrics(this@DesktopLyricsService, song) }.getOrNull()
            if (plugin != null) {
                val translate = PlayerSettings.isDesktopLyricTranslate(this@DesktopLyricsService)
                return@withContext plugin.lines.mapNotNull { line ->
                    if (line.text.isBlank()) null else LyricLine(
                        line.timeMs,
                        line.text,
                        line.words,
                        if (translate) line.translation else "",
                    )
                }
            }
        }
        val tags = EmbeddedTagReader.read(this@DesktopLyricsService, song)
        val raw = tags.lyrics?.takeIf { it.isNotBlank() }
            ?: MusicRepository.sideCarLyrics(this@DesktopLyricsService, song)
        LyricsParser.parse(raw)
    }

    private fun displayLineText(index: Int, translate: Boolean): String {
        val line = lyrics[index]
        val translation = line.translation.takeIf { translate }.orEmpty()
        return if (translation.isBlank()) line.text else "${line.text}\n$translation"
    }

    private fun render(view: TextView, song: Song) {
        if (!shouldShowOverlay()) return
        val playing = PlayerRepository.state.value?.isPlaying == true
        if (lastPlaying != playing) {
            lastPlaying = playing
            playButton?.setImageResource(if (playing) R.drawable.ic_desk_pause else R.drawable.ic_desk_play)
        }
        val maxLines = PlayerSettings.desktopLyricMaxLines(this)
        val delayMs = (PlayerSettings.desktopLyricDelay(this) * 1000f).toLong()
        val position = PlayerRepository.progressMs.value ?: 0L
        val adjusted = (position + delayMs).coerceAtLeast(0L)
        // 已唱字跟随「文字颜色」设置（未自定义时即当前主题色），未唱字/其余行统一白色。
        val accentColor = PlayerSettings.desktopLyricColor(this)
        val translate = PlayerSettings.isDesktopLyricTranslate(this)
        val keyPrefix = "$maxLines|$accentColor|$translate|${lyrics.size}|${song.id}|$playing"

        if (lyrics.isEmpty()) {
            val key = "$keyPrefix|empty|${song.title}"
            if (key == lastRenderKey) return
            lastRenderKey = key
            view.text = "♪ ${song.title} - ${song.artist} ♪"
            return
        }
        val index = LyricsParser.indexAt(lyrics, adjusted)
        if (index < 0) {
            // 前奏阶段（尚未到第一句时间戳）：与正常播放态统一使用白色，译文用柔和白，
            // 避免纯文本继承主题默认深色，导致每首歌第一句发暗、出人声才变白。
            val preview = (0 until maxLines.coerceAtMost(lyrics.size)).map { displayLineText(it, translate) }
            val key = "$keyPrefix|pre|${preview.joinToString("|")}"
            if (key == lastRenderKey) return
            lastRenderKey = key
            val white = Color.argb(235, 255, 255, 255)
            val softWhite = Color.argb(175, 255, 255, 255)
            val spanned = SpannableString(preview.joinToString("\n"))
            var cursor = 0
            for (i in preview.indices) {
                val lineEnd = cursor + preview[i].length
                if (lineEnd <= spanned.length) {
                    spanned.setSpan(
                        ForegroundColorSpan(white),
                        cursor,
                        lineEnd,
                        SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    val translation = lyrics[i].translation.takeIf { translate }.orEmpty()
                    if (translation.isNotBlank()) {
                        val trStart = cursor + lyrics[i].text.length + 1
                        val trEnd = trStart + translation.length
                        if (trEnd <= lineEnd) {
                            spanned.setSpan(
                                ForegroundColorSpan(softWhite),
                                trStart,
                                trEnd,
                                SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                }
                cursor = lineEnd + 1
            }
            view.text = spanned
            return
        }
        // 当前播放行固定显示在第一行并高亮，不再把上一行顶到首行（否则会看起来慢一整行）。
        val start = index.coerceAtLeast(0)
        val end = (start + maxLines).coerceAtMost(lyrics.size)
        val currentWords = lyrics[index].words
        // 逐字高亮随已唱字数变化，把它纳入去重键，避免 50ms 轮询重复 setText 造成抖动。
        val sungCount = if (currentWords.isEmpty()) -1 else currentWords.count { adjusted >= it.startTimeMs }
        val key = "$keyPrefix|$start|$end|$index|$sungCount"
        if (key == lastRenderKey) return
        lastRenderKey = key

        val white = Color.argb(235, 255, 255, 255)
        val softWhite = Color.argb(175, 255, 255, 255)
        val displayLines = (start until end).map { displayLineText(it, translate) }
        val spanned = SpannableString(displayLines.joinToString("\n"))
        var cursor = 0
        for (offset in start until end) {
            val line = lyrics[offset]
            val lineEnd = cursor + displayLines[offset - start].length
            if (lineEnd <= cursor || lineEnd > spanned.length) {
                cursor = lineEnd + 1
                continue
            }
            if (offset == index && line.words.isNotEmpty()) {
                // 参考图样式：已唱字跟随文字颜色并加粗，未唱字白色。
                var wordCursor = cursor
                for (word in line.words) {
                    val wordEnd = wordCursor + word.text.length
                    if (wordEnd > wordCursor && wordEnd <= lineEnd) {
                        val sung = adjusted >= word.startTimeMs
                        spanned.setSpan(
                            ForegroundColorSpan(if (sung) accentColor else white),
                            wordCursor,
                            wordEnd,
                            SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        if (sung) {
                            spanned.setSpan(
                                StyleSpan(Typeface.BOLD),
                                wordCursor,
                                wordEnd,
                                SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                    wordCursor = wordEnd
                }
                val translation = line.translation.takeIf { translate }.orEmpty()
                if (translation.isNotBlank()) {
                    val trStart = cursor + line.text.length + 1
                    val trEnd = trStart + translation.length
                    if (trEnd <= lineEnd) {
                        spanned.setSpan(
                            ForegroundColorSpan(softWhite),
                            trStart,
                            trEnd,
                            SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                }
            } else {
                val color = if (offset == index) accentColor else white
                spanned.setSpan(ForegroundColorSpan(color), cursor, lineEnd, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (offset == index) {
                    spanned.setSpan(StyleSpan(Typeface.BOLD), cursor, lineEnd, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            cursor = lineEnd + 1
        }
        view.text = spanned
    }

    private fun applyStyle(view: FrameLayout) {
        val size = PlayerSettings.desktopLyricSize(this)
        val transparency = PlayerSettings.desktopLyricAlpha(this).coerceIn(0f, 100f)
        val opacity = 100f - transparency
        val bgColor = PlayerSettings.desktopLyricBgColor(this)
        val unlocked = PlayerSettings.isDesktopLyricUnlocked(this)
        // 锁定态强制无卡片、触摸穿透；解锁态按卡片展开标记显示卡片并允许拖动/点击。
        if (!unlocked) chromeVisible = false
        val showChrome = unlocked && chromeVisible
        val showSettings = showChrome && settingsExpanded
        syncTouchability(view, unlocked)
        val metricsKey = "$size|${lyricBoxHeight()}|$showSettings"
        val key = "$metricsKey|$transparency|$bgColor|$unlocked|$showChrome"
        if (key != lastStyleKey) {
            lastStyleKey = key
            // 仅设置或快捷设置行展开时重算窗口；展开/收起只切可见性与背景，不触发任何重排。
            if (metricsKey != lastMetricsKey) {
                lastMetricsKey = metricsKey
                syncCardMetrics(view)
            }
            if (size != lastAppliedLyricSize) {
                lastAppliedLyricSize = size
                lyricView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
                // 歌词区用 weight 占满固定窗口内剩余空间，展开/收起只切标题栏与控制栏可见性，
                // 不再给歌词补 padding（否则收起时上下留白会吃掉歌词高度导致歌词消失）。
                lyricView?.setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            }
            view.background = if (showChrome) {
                GradientDrawable().apply {
                    cornerRadius = dp(12f).toFloat()
                    setColor(
                        Color.argb(
                            (opacity * 2.55f).toInt().coerceIn(0, 255),
                            Color.red(bgColor),
                            Color.green(bgColor),
                            Color.blue(bgColor),
                        ),
                    )
                }
            } else {
                null
            }
            headerRow?.visibility = if (showChrome) View.VISIBLE else View.GONE
            controlsRow?.visibility = if (showChrome) View.VISIBLE else View.GONE
            settingsRow?.background = if (showSettings) settingsBarDrawable(opacity, bgColor) else null
            settingsRow?.visibility = if (showSettings) View.VISIBLE else View.GONE
            if (showSettings) updateColorSelection()
            lockButton?.setImageResource(R.drawable.ic_desk_lock)
        }
    }

    private fun songKey(song: Song): String = "${song.id}-${song.sourceType.name}-${song.title}"

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val CHANNEL_ID = "desktop_lyric"
        private const val NOTIFICATION_ID = 2001
        private const val AUTO_HIDE_DELAY_MS = 3500L
        @Volatile private var appInForeground = false
        @Volatile private var instance: DesktopLyricsService? = null

        /** 由 MainActivity 在 onStart/onStop 调用：前台隐藏、后台显示。 */
        fun setAppForeground(foreground: Boolean) {
            appInForeground = foreground
            instance?.let { service ->
                service.handler.removeCallbacks(service.foregroundRunnable)
                // 切到后台时短暂等待系统完成 Activity 窗口隐藏，随后立即创建窗口；
                // 若 OEM 过渡期拒绝 addView，靠 300ms 重试与不可见唤醒快速恢复。
                service.handler.postDelayed(service.foregroundRunnable, if (foreground) 0L else 250L)
            }
        }

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, DesktopLyricsService::class.java)) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, DesktopLyricsService::class.java)) }
        }
    }
}
