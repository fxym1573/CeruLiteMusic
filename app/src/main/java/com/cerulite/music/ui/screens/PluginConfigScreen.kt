package com.cerulite.music.ui.screens

import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.JsPlugin
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.QualityLabel
import com.cerulite.music.data.SourceQualityStore
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.ImportBlueSelectedBg
import com.cerulite.music.ui.theme.SurfaceMuted

private data class ProviderOption(
    val pluginId: String,
    val providerId: String,
    val name: String,
    val qualities: List<String>,
    val iconSvg: String? = null,
    val hostIconName: String? = null,
)

private fun hostIconName(name: String): String? = when (name.lowercase()) {
    "platform.tx", "platform.wy", "platform.kg", "platform.kw", "platform.mg" -> name.lowercase()
    else -> null
}

private fun hostIconRawRes(name: String): Int? = when (name) {
    "platform.tx" -> R.raw.platform_tx
    "platform.wy" -> R.raw.platform_wy
    "platform.kg" -> R.raw.platform_kg
    "platform.kw" -> R.raw.platform_kw
    "platform.mg" -> R.raw.platform_mg
    else -> null
}

private fun readRawSvg(context: android.content.Context, resId: Int): String =
    context.resources.openRawResource(resId).bufferedReader(Charsets.UTF_8).use { it.readText() }

private fun qualityLabel(value: String): String = QualityLabel.of(value)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PluginConfigScreen(
    plugin: JsPlugin,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pluginVersion by JsPluginRepository.updated.observeAsState(0)

    // 当前界面正在配置的音源（插件），可在右上角切换为任意已启用音源。
    var activePluginId by remember(plugin.id) { mutableStateOf(plugin.id) }
    val enabledPlugins = remember(pluginVersion) {
        JsPluginRepository.all(context).filter { it.enabled }
    }
    // 传入的 plugin 若被禁用，则回退到第一个已启用音源。
    val activePlugin = remember(enabledPlugins, activePluginId) {
        enabledPlugins.firstOrNull { it.id == activePluginId } ?: enabledPlugins.firstOrNull()
    }
    var pluginMenuExpanded by remember { mutableStateOf(false) }

    // 只显示当前音源自己的 provider，不再把多个音源混在一起。
    // V3 走 descriptor，MusicFree（非 V3）由 Repository 从子脚本静态提取平台与音质档位。
    val providerOptions = remember(activePlugin, pluginVersion) {
        val current = activePlugin ?: return@remember emptyList<ProviderOption>()
        JsPluginRepository.qualityOptionsFor(context, current).map { option ->
            ProviderOption(
                pluginId = current.id,
                providerId = option.providerId,
                name = option.name,
                qualities = option.qualities,
                iconSvg = option.iconSvg,
                hostIconName = option.hostIconName?.let { hostIconName(it) },
            )
        }.distinctBy { it.providerId }
    }

    // 点击平台/音质后递增，驱动下方 remember 从存储重新读取选中态。
    var qualityTick by remember { mutableIntStateOf(0) }

    // 每个音源单独记住选中的 providerId。
    // qualityTick 必须作为 key：点击平台时写入存储后靠它触发重算，否则要切音源才会刷新。
    val selectedProviderId = remember(activePlugin?.id, providerOptions, qualityTick) {
        val saved = activePlugin?.let { SourceQualityStore.selectedProviderId(context, it.id) }.orEmpty()
        providerOptions.firstOrNull { it.providerId == saved }?.providerId
            ?: providerOptions.firstOrNull()?.providerId.orEmpty()
    }
    val selectedOption = providerOptions.firstOrNull { it.providerId == selectedProviderId }
    val qualityValues = remember(selectedOption) {
        selectedOption?.qualities?.distinct().orEmpty()
    }
    val selectedQuality = remember(selectedOption, qualityTick) {
        val saved = selectedOption?.let {
            SourceQualityStore.qualityFor(context, it.pluginId, it.providerId)
        }
        saved?.takeIf { it in qualityValues } ?: qualityValues.firstOrNull().orEmpty()
    }

    var scope by remember { mutableStateOf("本目录") }
    var scopeExpanded by remember { mutableStateOf(false) }

    val sourceColors = listOf(
        Color(0xFF22C55E),
        Color(0xFFE53935),
        Color(0xFF2F80ED),
        Color(0xFFFFA726),
        Color(0xFFEC4899),
        Color(0xFF111827),
        Color(0xFF3B82F6),
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = com.cerulite.music.ui.MiniPlayerHeight),
        ) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("音乐源与音质", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = colors.onBackground)
                Spacer(Modifier.weight(1f))
                Box {
                    CapsuleTextButton(onClick = { scopeExpanded = true }) {
                        Text(scope, fontSize = 13.sp, color = colors.onSurfaceVariant)
                        Icon(
                            Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = scopeExpanded,
                        onDismissRequest = { scopeExpanded = false },
                    ) {
                        listOf("本目录", "全部").forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option, fontSize = 13.sp) },
                                onClick = {
                                    scope = option
                                    scopeExpanded = false
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text("选择音乐来源、平台实现和默认播放音质。", fontSize = 12.sp, color = colors.onSurfaceVariant)
            Spacer(Modifier.height(18.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = Brand,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "音乐源选择",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Box {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(SurfaceMuted)
                                        .clickable { pluginMenuExpanded = true }
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        activePlugin?.name ?: plugin.name,
                                        fontSize = 9.sp,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                    Icon(
                                        Icons.Filled.ArrowDropDown,
                                        contentDescription = null,
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                DropdownMenu(
                                    expanded = pluginMenuExpanded,
                                    onDismissRequest = { pluginMenuExpanded = false },
                                ) {
                                    enabledPlugins.forEach { candidate ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    candidate.name,
                                                    fontSize = 12.sp,
                                                    color = if (candidate.id == activePlugin?.id) Brand else colors.onSurface,
                                                )
                                            },
                                            onClick = {
                                                activePluginId = candidate.id
                                                pluginMenuExpanded = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        if (providerOptions.isEmpty()) {
                            Text(
                                "暂无启用的音源",
                                fontSize = 12.sp,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                providerOptions.forEach { option ->
                                    val selected = option.providerId == selectedProviderId
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) ImportBlueSelectedBg else SurfaceMuted)
                                            .then(
                                                if (selected) {
                                                    Modifier.border(1.dp, Color(0xFF5B8FF9), RoundedCornerShape(10.dp))
                                                } else {
                                                    Modifier
                                                }
                                            )
                                            .clickable {
                                                activePlugin?.let { current ->
                                                    SourceQualityStore.setSelectedProviderId(
                                                        context, current.id, option.providerId
                                                    )
                                                }
                                                qualityTick++
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        val hostIconName = option.hostIconName
                                        val iconData = option.iconSvg
                                            ?: hostIconName?.let { name -> hostIconRawRes(name)?.let { readRawSvg(context, it) } }
                                        if (!iconData.isNullOrBlank()) {
                                            AsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(iconData.toByteArray(Charsets.UTF_8))
                                                    .decoderFactory(SvgDecoder.Factory())
                                                    .build(),
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            option.name,
                                            fontSize = 12.sp,
                                            color = if (selected) if (AppTheme.dark) Color(0xFF93C5FD) else Color(0xFF3B6FE0) else colors.onSurface,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("默认音质", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                        Spacer(Modifier.height(14.dp))
                        if (qualityValues.isEmpty()) {
                            Text(
                                "暂无可用的音质",
                                fontSize = 12.sp,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                qualityValues.forEach { value ->
                                    val selected = value == selectedQuality
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) ImportBlueSelectedBg else SurfaceMuted)
                                            .clickable {
                                                selectedOption?.let {
                                                    SourceQualityStore.setQualityFor(
                                                        context,
                                                        it.pluginId,
                                                        it.providerId,
                                                        value,
                                                    )
                                                }
                                                qualityTick++
                                            }
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            qualityLabel(value),
                                            fontSize = 12.sp,
                                            color = if (selected) if (AppTheme.dark) Color(0xFF93C5FD) else Color(0xFF3B6FE0) else colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
