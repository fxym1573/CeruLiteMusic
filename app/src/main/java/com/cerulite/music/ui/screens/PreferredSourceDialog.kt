package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cerulite.music.data.JsPlugin
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PluginSourceType
import com.cerulite.music.data.PreferredSourceStore
import com.cerulite.music.ui.theme.ImportBlue
import com.cerulite.music.ui.theme.ImportBlueSelectedBg

/** 平台清单：id 与音源 sources 对应，name 为界面展示全称。顺序对齐青听音乐。 */
private data class PreferredPlatform(val id: String, val name: String)

private val PREFERRED_PLATFORMS = listOf(
    PreferredPlatform("wy", "网易云"),
    PreferredPlatform("tx", "QQ音乐"),
    PreferredPlatform("kg", "酷狗"),
    PreferredPlatform("kw", "酷我"),
    PreferredPlatform("mg", "咪咕"),
    PreferredPlatform("bili", "哔哩哔哩"),
    PreferredPlatform("qs", "汽水"),
)

private val DialogTitleColor = Color(0xFF1A1A1A)
private val DialogSubColor = Color(0xFF9A9EA6)
private val DialogTextColor = Color(0xFF1F2329)

/**
 * 线路首选音源：两级弹窗。
 * 第一级列出平台，第二级为指定平台选择优先音源。
 */
@Composable
fun PreferredSourceDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    // 只保留启用的音源
    val usable = remember { JsPluginRepository.all(context).filter { it.enabled } }
    var selectedPlatform by remember { mutableStateOf<PreferredPlatform?>(null) }

    val platform = selectedPlatform
    if (platform == null) {
        PlatformListDialog(
            plugins = usable,
            onDismiss = onDismiss,
            onPick = { selectedPlatform = it },
        )
    } else {
        PlatformSourceDialog(
            platform = platform,
            plugins = usable,
            onBack = { selectedPlatform = null },
            onDismiss = onDismiss,
            onSelected = { selectedPlatform = null },
        )
    }
}

@Composable
private fun PlatformListDialog(
    plugins: List<JsPlugin>,
    onDismiss: () -> Unit,
    onPick: (PreferredPlatform) -> Unit,
) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.White,
            modifier = Modifier.width(324.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "线路首选音源",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = DialogTitleColor,
                        modifier = Modifier.weight(1f),
                    )
                    CloseButton(onClick = onDismiss)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "指定后该平台始终优先使用所选音源；默认 = 自动选择",
                    fontSize = 13.sp,
                    color = DialogSubColor,
                )
                Spacer(Modifier.height(16.dp))
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PREFERRED_PLATFORMS.forEach { platform ->
                        val chosenId = PreferredSourceStore.get(context, platform.id)
                        val chosenName = if (chosenId.isBlank()) {
                            "默认（自动）"
                        } else {
                            plugins.firstOrNull { it.id == chosenId }?.name ?: "默认（自动）"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(platform) }
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = platform.name,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = DialogTextColor,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = chosenName,
                                fontSize = 14.sp,
                                color = DialogSubColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                Icons.Filled.ChevronRight,
                                contentDescription = null,
                                tint = DialogSubColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlatformSourceDialog(
    platform: PreferredPlatform,
    plugins: List<JsPlugin>,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
    onSelected: () -> Unit,
) {
    val context = LocalContext.current
    // 支持该平台的已启用音源（按 sources id 判定）
    val supporting = remember(platform.id, plugins) {
        plugins.filter { platform.id in it.sources }
    }
    val currentId = PreferredSourceStore.get(context, platform.id)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.White,
            modifier = Modifier.width(324.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = DialogTextColor,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${platform.name}优先音源",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = DialogTextColor,
                        modifier = Modifier.weight(1f),
                    )
                    CloseButton(onClick = onDismiss)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "指定后该线路优先使用所选音源，失败时继续回退",
                    fontSize = 13.sp,
                    color = DialogSubColor,
                )
                Spacer(Modifier.height(18.dp))

                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    // 默认（自动）项
                    val autoSelected = currentId.isBlank()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (autoSelected) ImportBlueSelectedBg else Color(0xFFF7F8FA))
                            .clickable {
                                PreferredSourceStore.set(context, platform.id, "")
                                onSelected()
                            }
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                    ) {
                        Column {
                            Text(
                                text = "默认（自动）",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (autoSelected) ImportBlue else DialogTextColor,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "按音源列表顺序选择可用配置",
                                fontSize = 13.sp,
                                color = DialogSubColor,
                            )
                        }
                        if (autoSelected) {
                            CheckBadge(modifier = Modifier.align(Alignment.CenterEnd))
                        }
                    }

                    supporting.forEach { plugin ->
                        Spacer(Modifier.height(12.dp))
                        val selected = plugin.id == currentId
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) ImportBlueSelectedBg else Color(0xFFF7F8FA))
                                .clickable {
                                    PreferredSourceStore.set(context, platform.id, plugin.id)
                                    onSelected()
                                }
                                .padding(horizontal = 16.dp, vertical = 16.dp),
                        ) {
                            Column(modifier = Modifier.padding(end = 40.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = plugin.name,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) ImportBlue else DialogTextColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    SourceTypeTag(plugin)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "版本 ${plugin.version}${pluginInfo(plugin)}",
                                    fontSize = 13.sp,
                                    color = DialogSubColor,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (selected) {
                                CheckBadge(modifier = Modifier.align(Alignment.CenterEnd))
                            }
                        }
                    }

                    if (supporting.isEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "暂无支持该平台的已启用音源",
                            fontSize = 13.sp,
                            color = DialogSubColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceTypeTag(plugin: JsPlugin) {
    val label = when (plugin.sourceType) {
        PluginSourceType.LINGLAN -> "聆澜"
        PluginSourceType.LX -> "LX"
        PluginSourceType.MUSICFREE -> "MusicFree"
        PluginSourceType.AUTO -> when {
            plugin.name.contains("青听") -> "青听"
            plugin.name.contains("聆澜") || plugin.name.contains("澜音") -> "聆澜"
            plugin.origin.contains("MusicFree", ignoreCase = true) -> "MusicFree"
            else -> "音源"
        }
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(ImportBlue.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text = label, fontSize = 11.sp, color = ImportBlue, fontWeight = FontWeight.Medium)
    }
}

private fun pluginInfo(plugin: JsPlugin): String {
    val author = plugin.author.trim()
    return if (author.isNotBlank()) " · $author" else ""
}

@Composable
private fun CheckBadge(modifier: Modifier) {
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(RoundedCornerShape(50))
            .background(ImportBlue),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun CloseButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(34.dp),
    ) {
        Icon(
            Icons.Filled.Close,
            contentDescription = "关闭",
            tint = DialogSubColor,
            modifier = Modifier.size(22.dp),
        )
    }
}
