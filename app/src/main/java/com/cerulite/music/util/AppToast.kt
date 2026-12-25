package com.cerulite.music.util

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 顶部提示可触发的应用内跳转动作。 */
enum class ToastAction {
    OPEN_DOWNLOADS,
}

/** 顶部提示消息；[seq] 用于连续相同文案时也能触发重组刷新。 */
data class ToastNotice(
    val text: String,
    val long: Boolean,
    val seq: Long,
    val subtitle: String? = null,
    val action: ToastAction? = null,
)

/**
 * 应用内统一的顶部提示：
 * - 前台 Activity 存在时走 Compose 顶部提示层，避免 OEM ROM 忽略 Toast.setGravity 而仍显示在底部；
 * - 后台（如桌面歌词悬浮窗服务关闭歌词）时回退系统 Toast，并尽量设置到顶部。
 */
object AppToast {
    const val SHORT = Toast.LENGTH_SHORT
    const val LONG = Toast.LENGTH_LONG

    private val handler = Handler(Looper.getMainLooper())
    private val _notice = MutableStateFlow<ToastNotice?>(null)
    val notice: StateFlow<ToastNotice?> = _notice.asStateFlow()
    private val clearRunnable = Runnable { _notice.value = null }
    @Volatile private var foregroundActivity: Activity? = null
    @Volatile private var actionHandler: ((ToastAction) -> Unit)? = null
    private var seq = 0L

    fun attach(activity: Activity) {
        foregroundActivity = activity
    }

    fun detach(activity: Activity) {
        if (foregroundActivity === activity) foregroundActivity = null
    }

    fun registerActionHandler(handler: (ToastAction) -> Unit) {
        actionHandler = handler
    }

    fun unregisterActionHandler(handler: (ToastAction) -> Unit) {
        if (actionHandler === handler) actionHandler = null
    }

    fun performAction(action: ToastAction) {
        handler.removeCallbacks(clearRunnable)
        _notice.value = null
        actionHandler?.invoke(action)
    }

    @JvmStatic
    fun show(context: Context, text: CharSequence, duration: Int = SHORT) {
        showInternal(context, text.toString(), null, null, duration)
    }

    /** 带副标题与点击跳转的提示卡片，如「开始下载 / 点击可查看下载进度 >」。 */
    fun showAction(
        context: Context,
        text: CharSequence,
        subtitle: CharSequence,
        action: ToastAction,
        duration: Int = SHORT,
    ) {
        showInternal(context, text.toString(), subtitle.toString(), action, duration)
    }

    private fun showInternal(
        context: Context,
        message: String,
        subtitle: String?,
        action: ToastAction?,
        duration: Int,
    ) {
        if (message.isBlank()) return
        val activity = foregroundActivity
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            handler.post {
                runCatching {
                    val combined = if (subtitle.isNullOrBlank()) message else "$message\n$subtitle"
                    Toast.makeText(context.applicationContext, combined, duration).apply {
                        setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, topOffset(context))
                    }.show()
                }
            }
            return
        }
        handler.post {
            handler.removeCallbacks(clearRunnable)
            _notice.value = ToastNotice(message, duration == LONG, ++seq, subtitle, action)
            handler.postDelayed(clearRunnable, if (duration == LONG) 3500L else if (action != null) 3000L else 2000L)
        }
    }

    fun show(context: Context, textRes: Int, duration: Int = SHORT) =
        show(context, context.getString(textRes), duration)

    private fun topOffset(context: Context): Int {
        val res = context.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        val statusBar = if (id > 0) res.getDimensionPixelSize(id) else 0
        return statusBar + (20 * res.displayMetrics.density).toInt()
    }
}
