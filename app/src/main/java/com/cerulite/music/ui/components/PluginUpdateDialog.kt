package com.cerulite.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.sp

/**
 * 与电脑端 PluginNoticeDialog.vue（TDesign t-dialog）同款样式的插件更新弹窗：
 * 标题栏（关闭按钮 + 下边框）、message、版本信息卡片、底部分隔线 + 右对齐双按钮。
 * 配色跟随 App 自身主题（电脑端用 TDesign 品牌蓝，Android 端用翡翠绿品牌色）。
 */
@Composable
fun PluginUpdateDialog(
    pluginName: String,
    currentVersion: String,
    newVersion: String,
    notes: String,
    updating: Boolean,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = true),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                shape = RoundedCornerShape(8.dp),
                color = colors.surfaceContainerLow,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
            ) {
                Column {
                    // 标题栏：标题 + 关闭按钮，底部分隔线
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "插件更新",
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

                    // 内容区：message + 版本信息卡片
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                        val message = notes.ifBlank { "插件 \"$pluginName\" 有新版本可用" }
                        Text(text = message, fontSize = 14.sp, lineHeight = 21.sp, color = colors.onSurface)
                        Spacer(modifier = Modifier.height(16.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceContainer)
                                .border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp))
                                .padding(20.dp),
                        ) {
                            VersionRow("当前版本:", currentVersion, colors)
                            Spacer(modifier = Modifier.height(8.dp))
                            VersionRow("新版本:", newVersion, colors, valueColor = colors.primary, bold = true)
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)

                    // 底部：右对齐双按钮，主按钮带 loading
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = onDismiss, enabled = !updating) {
                            Text(text = "稍后更新")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onUpdate,
                            enabled = !updating,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary,
                            ),
                        ) {
                            if (updating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.onPrimary,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(text = if (updating) "更新中…" else "立即更新")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionRow(
    label: String,
    value: String,
    colors: ColorScheme,
    valueColor: Color? = null,
    bold: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, fontSize = 12.sp, color = colors.onSurfaceVariant)
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
            color = valueColor ?: colors.onSurface,
        )
    }
}
