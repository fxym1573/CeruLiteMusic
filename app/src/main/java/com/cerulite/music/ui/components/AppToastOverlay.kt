package com.cerulite.music.ui.components

import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.cerulite.music.util.AppToast

/**
 * 顶部提示覆盖层：白色圆角卡片 + 蓝色信息图标，支持可选的副标题与点击跳转。
 * 用独立透明小窗口显示，确保位于播放界面 ModalBottomSheet 等弹窗之上，
 * 也不受 OEM ROM 对系统 Toast 位置的限制；纯文字提示整窗触摸穿透。
 */
@Composable
fun AppToastOverlay() {
    val notice by AppToast.notice.collectAsState()
    val current = notice ?: return
    val context = LocalContext.current
    // 每次提示都重建窗口，保证新提示总在其它后打开的弹窗之上
    androidx.compose.runtime.key(current.seq) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
            ),
        ) {
            val view = LocalView.current
            // 必须在首帧绘制前同步设置窗口位置与尺寸；用 LaunchedEffect 会晚一帧，
            // 导致提示先出现在屏幕中间再跳到顶部。
            SideEffect {
                val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setDimAmount(0f)
                window.setWindowAnimations(0)
                val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    if (current.action == null) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0
                window.setFlags(flags, flags)
                window.attributes = window.attributes.apply {
                    width = WindowManager.LayoutParams.WRAP_CONTENT
                    height = WindowManager.LayoutParams.WRAP_CONTENT
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    val res = context.resources
                    val statusBarId = res.getIdentifier("status_bar_height", "dimen", "android")
                    val statusBar = if (statusBarId > 0) res.getDimensionPixelSize(statusBarId) else 0
                    x = 0
                    y = statusBar + (14 * res.displayMetrics.density).toInt()
                }
            }
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = Color.White,
                shadowElevation = 10.dp,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .widthIn(max = 340.dp)
                    .clickable(
                        enabled = current.action != null,
                        indication = null,
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    ) { current.action?.let { AppToast.performAction(it) } },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF2B8CFF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "i",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 14.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = current.text,
                            color = Color(0xFF1A1A1A),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                        )
                        if (!current.subtitle.isNullOrBlank()) {
                            Text(
                                text = current.subtitle,
                                color = Color(0xFF8C8C8C),
                                fontSize = 13.sp,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
    }
}
