package com.cerulite.music.ui.screens

import com.cerulite.music.ui.components.DirectoryPickerChooser
import com.cerulite.music.ui.components.PickerResult
import com.cerulite.music.ui.components.PickerTarget
import com.cerulite.music.ui.components.rememberDirectoryPickerController
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DeviceHub
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.JsPlugin
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PluginSourceType
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.DialogGray
import com.cerulite.music.ui.theme.DotOrange
import com.cerulite.music.ui.theme.DotRed
import com.cerulite.music.ui.theme.ImportBlue
import com.cerulite.music.ui.theme.ImportBlueBg
import com.cerulite.music.ui.theme.ImportBlueSelectedBg
import com.cerulite.music.ui.theme.PluginGreen
import com.cerulite.music.ui.theme.PluginGreenBg
import com.cerulite.music.ui.theme.PluginOrange
import com.cerulite.music.ui.theme.PluginOrangeBg
import com.cerulite.music.ui.theme.PluginPurple
import com.cerulite.music.ui.theme.PluginPurpleBg
import com.cerulite.music.ui.theme.PluginPurpleCard
import com.cerulite.music.ui.theme.PluginPurpleIconBg
import com.cerulite.music.ui.theme.StatusGreen
import com.cerulite.music.ui.theme.StatusGreenBg
import com.cerulite.music.util.AppLogger

private data class FeatureItemData(val icon: ImageVector, val titleRes: Int, val descRes: Int, val iconColor: Color, val iconBg: Color)

private const val CARD_TITLE_FONT_SP = 14f
private const val CARD_STATUS_FONT_SP = 12f
private const val CARD_LABEL_FONT_SP = 11f
private const val CARD_PADDING_DP = 12f
private const val CARD_ICON_SIZE_DP = 39.45f
private const val CARD_SWITCH_SCALE = 0.59f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceConfigScreen(
    onBack: () -> Unit,
    onOpenConfig: (JsPlugin) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showPreferredSourceDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pluginVersion by JsPluginRepository.updated.observeAsState(0)
    // 本地可变列表用于拖拽排序；仓库顺序变化时重新装载。
    val plugins = remember { mutableStateListOf<JsPlugin>() }
    LaunchedEffect(pluginVersion) {
        val fresh = JsPluginRepository.all(context)
        if (fresh.map { it.id } != plugins.map { it.id }) {
            plugins.clear()
            plugins.addAll(fresh)
        } else {
            // id 顺序一致时也要同步字段（如 enabled），否则开关切换后 UI 不刷新。
            // 逐项替换保持列表项引用稳定，不影响 key 与拖拽状态。
            fresh.forEachIndexed { index, plugin ->
                if (plugins[index] != plugin) plugins[index] = plugin
            }
        }
    }
    var draggingId by remember { mutableStateOf<String?>(null) }

    fun importPlugin(
        logTag: String,
        logMessage: String,
        successMessage: ((JsPlugin, Int) -> String)? = null,
        importAction: suspend () -> JsPluginRepository.ImportResult,
    ) {
        scope.launch {
            try {
                val result = importAction()
                val msg = successMessage?.invoke(result.plugin, result.count)
                    ?: context.getString(R.string.source_plugin_installed, result.plugin.name)
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, logTag, logMessage, e)
                Toast.makeText(
                    context,
                    context.getString(R.string.source_plugin_import_failed, e.message.orEmpty()),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    /** 旧接口：单插件导入（本地文件等调用点）。 */
    fun importPluginLegacy(logTag: String, logMessage: String, importAction: suspend () -> JsPlugin) {
        importPlugin(logTag, logMessage) { importAction().let { JsPluginRepository.ImportResult(it, 1) } }
    }

    fun importCode(code: String, origin: String) {
        importPluginLegacy(
            logTag = "SourceConfigScreen",
            logMessage = context.getString(R.string.source_plugin_import_local_error),
        ) { JsPluginRepository.importCode(context, code, origin) }
    }

    val localPicker = rememberDirectoryPickerController()

    fun readAndImport(result: PickerResult) {
        try {
            val text = result.path?.let { File(it).bufferedReader(Charsets.UTF_8).use { r -> r.readText() } }
                ?: result.uri?.let { context.contentResolver.openInputStream(it)?.bufferedReader(Charsets.UTF_8)?.use { r -> r.readText() } }
            if (text != null) {
                importCode(text, context.getString(R.string.source_local_file))
            } else {
                Toast.makeText(context, context.getString(R.string.source_read_file_failed, ""), Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            AppLogger.error(context.applicationContext, "SourceConfigScreen", context.getString(R.string.source_read_file_failed, e.message.orEmpty()), e)
            Toast.makeText(context, context.getString(R.string.source_read_file_failed, e.message.orEmpty()), Toast.LENGTH_SHORT).show()
        }
    }

    val featureItems = listOf(
        FeatureItemData(Icons.Filled.DeviceHub, R.string.source_feature_route, R.string.source_feature_route_desc, PluginPurple, PluginPurpleBg),
        FeatureItemData(Icons.Filled.Download, R.string.source_feature_import, R.string.source_feature_import_desc, PluginGreen, PluginGreenBg),
        FeatureItemData(Icons.Filled.Sort, R.string.source_feature_sort, R.string.source_feature_sort_desc, PluginPurple, PluginPurpleBg),
        FeatureItemData(Icons.Filled.Route, R.string.source_feature_check, R.string.source_feature_check_desc, PluginOrange, PluginOrangeBg),
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.source_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.source_settings_title))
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
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.source_route),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground,
            )
            Text(
                text = stringResource(R.string.source_advanced),
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = PluginPurpleCard),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showPreferredSourceDialog = true }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(PluginPurpleIconBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = null, tint = PluginPurple, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.source_preferred),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.source_preferred_hint),
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = stringResource(R.string.source_default),
                        fontSize = 12.sp,
                        color = Brand,
                    )
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }

            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.source_import),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground,
            )
            Text(
                text = stringResource(R.string.source_import_hint),
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ImportCard(
                    icon = Icons.Filled.Link,
                    title = stringResource(R.string.source_network),
                    hint = stringResource(R.string.source_network_hint),
                    iconColor = ImportBlue,
                    iconBg = ImportBlueBg,
                    modifier = Modifier.weight(1f),
                    onClick = { showImportDialog = true },
                )
                ImportCard(
                    icon = Icons.Filled.Description,
                    title = stringResource(R.string.source_local),
                    hint = stringResource(R.string.source_local_hint),
                    iconColor = Brand,
                    iconBg = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.weight(1f),
                    onClick = { localPicker.pick() },
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.source_support),
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
                TextButton(onClick = {}) {
                    Text(stringResource(R.string.source_view_guide), color = Brand, fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.source_installed),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.source_plugin_count, plugins.size),
                        fontSize = 10.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.source_installed_hint),
                    fontSize = 9.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            if (plugins.isEmpty()) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.surfaceVariant),
                ) {
                    Text(
                        stringResource(R.string.source_no_plugins),
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                plugins.forEach { plugin ->
                    key(plugin.id) {
                        JsPluginCard(
                            plugin = plugin,
                            dimmed = draggingId != null && draggingId != plugin.id,
                            onToggle = { JsPluginRepository.setEnabled(context, plugin.id, it) },
                            onRemove = {
                                JsPluginRepository.remove(context, plugin.id)
                                Toast.makeText(context, context.getString(R.string.source_plugin_removed), Toast.LENGTH_SHORT).show()
                            },
                            onTest = {
                                Toast.makeText(context, context.getString(R.string.source_test_in_search), Toast.LENGTH_SHORT).show()
                            },
                            onDragStart = { draggingId = plugin.id },
                            onMove = { direction ->
                                // 按当前 id 实时定位，避免拖动后索引失效。
                                val current = plugins.indexOfFirst { it.id == plugin.id }
                                val target = current + direction
                                if (current >= 0 && target in plugins.indices) {
                                    val moved = plugins.removeAt(current)
                                    plugins.add(target, moved)
                                }
                            },
                            onDragEnd = {
                                if (draggingId == plugin.id) draggingId = null
                                JsPluginRepository.reorder(context, plugins.map { it.id })
                            },
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = PluginPurpleCard),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val target = plugins.firstOrNull { it.enabled && it.sources.isNotEmpty() }
                            ?: plugins.firstOrNull { it.sources.isNotEmpty() }
                        if (target != null) {
                            onOpenConfig(target)
                        } else {
                            Toast.makeText(context, context.getString(R.string.source_need_plugin), Toast.LENGTH_SHORT).show()
                        }
                    },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(PluginPurpleIconBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = null, tint = PluginPurple, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.source_config_label),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.source_config_desc),
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }

            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.source_features),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onBackground,
            )
            Text(
                text = stringResource(R.string.source_features_hint),
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            featureItems.forEach { item ->
                FeatureExplanation(item = item)
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSettingsDialog) {
        SourceSettingsDialog(onDismiss = { showSettingsDialog = false })
    }
    if (showImportDialog) {
        NetworkImportDialog(
            onDismiss = { showImportDialog = false },
            onConfirm = { url, sourceType ->
                showImportDialog = false
                importPlugin(
                    logTag = "SourceConfigScreen",
                    logMessage = context.getString(R.string.source_plugin_import_network_error, url),
                    successMessage = { plugin, count ->
                        if (count > 1) {
                            context.getString(R.string.source_subscription_imported, count)
                        } else {
                            context.getString(R.string.source_plugin_installed, plugin.name)
                        }
                    },
                ) { JsPluginRepository.importUrlResult(context, url, sourceType) }
            },
        )
    }

    DirectoryPickerChooser(
        controller = localPicker,
        target = PickerTarget.FILE,
    ) { result -> readAndImport(result) }

    if (showPreferredSourceDialog) {
        PreferredSourceDialog(onDismiss = { showPreferredSourceDialog = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JsPluginCard(
    plugin: JsPlugin,
    dimmed: Boolean = false,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onTest: () -> Unit,
    onDragStart: () -> Unit = {},
    onMove: (Int) -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    // 拖拽累计纵向位移，每跨过一格高度就通知父层交换相邻项。
    var dragAccum by remember { mutableFloatStateOf(0f) }
    val stepPx = with(LocalDensity.current) { 64.dp.toPx() }
    val undeclared = stringResource(R.string.source_undeclared)
    val sourceNames = plugin.sourceLabels.ifEmpty { plugin.sources }.ifEmpty { listOf(undeclared) }
    val enabledCount = if (plugin.enabled) sourceNames.size else 0

    // 复刻青听音乐「已安装音源」卡片：浅蓝→浅青绿渐变背景 + 顶部小标签 + 拼图图标 + 状态行 + 音源标签
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (dimmed) 0.55f else 1f)
                .background(
                    Brush.horizontalGradient(
                        if (AppTheme.dark) {
                            listOf(Color(0xFF1B1B36), Color(0xFF1E1A38), Color(0xFF211B3A))
                        } else {
                            listOf(Color(0xFFEDF6FA), Color(0xFFEDF7F6), Color(0xFFFDFDF5))
                        },
                    ),
                )
                .clip(RoundedCornerShape(16.dp))
                .padding(14.dp),
        ) {
            // 顶部小标签：蓝色竖条 + 蓝色名称
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(width = 3.dp, height = 13.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(ImportBlue),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.source_label),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ImportBlue,
                )
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x14000000))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = {
                                    dragAccum = 0f
                                    onDragStart()
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragAccum += dragAmount.y
                                    while (dragAccum >= stepPx) {
                                        onMove(1)
                                        dragAccum -= stepPx
                                    }
                                    while (dragAccum <= -stepPx) {
                                        onMove(-1)
                                        dragAccum += stepPx
                                    }
                                },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.source_drag_sort), tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(8.dp))

            // 主体行：拼图图标 + (标题/状态) + Switch + 更多菜单
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(PluginPurpleIconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Extension,
                        contentDescription = null,
                        tint = PluginPurple,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = plugin.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (plugin.enabled) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(StatusGreenBg)
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.source_priority),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = StatusGreen,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (plugin.enabled) PluginGreen else colors.onSurfaceVariant),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(if (plugin.enabled) R.string.source_running else R.string.source_disabled),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (plugin.enabled) StatusGreen else colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Text(
                            text = " · ${plugin.version} · $enabledCount/${sourceNames.size} 个启用",
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Switch(
                    checked = plugin.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.scale(CARD_SWITCH_SCALE),
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Brand),
                )
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.source_more), tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.source_test_search)) },
                            leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onTest()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.source_uninstall_plugin)) },
                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onRemove()
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                sourceNames.forEach { name ->
                    SourceDotChip(name = name)
                }
            }
        }
    }
}

@Composable
private fun SourceDotChip(name: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.widthIn(max = 104.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(Color(0xFFB7BAC2)),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = name,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ImportCard(
    icon: ImageVector,
    title: String,
    hint: String,
    iconColor: Color,
    iconBg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    Card(
        modifier = modifier.clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    hint,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FeatureExplanation(item: FeatureItemData) {
    Row(
        modifier = Modifier.padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(item.iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(item.icon, contentDescription = null, tint = item.iconColor, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(item.titleRes),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(item.descRes),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun SourceSettingsDialog(onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var autoCheck by remember { mutableStateOf(true) }
    var selectedInterval by remember { mutableIntStateOf(3) }
    val intervals = listOf(
        R.string.source_interval_each,
        R.string.source_interval_1h,
        R.string.source_interval_3h,
        R.string.source_interval_6h,
        R.string.source_interval_12h,
        R.string.source_interval_24h,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DialogGray,
        shape = RoundedCornerShape(20.dp),
        title = null,
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ImportBlueBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, tint = ImportBlue, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.source_settings_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                        Text(stringResource(R.string.source_settings_desc), fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel), tint = colors.onSurfaceVariant)
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.source_update_check), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(Modifier.height(8.dp))
                Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = colors.surface)) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.source_auto_check), fontSize = 14.sp, color = colors.onSurface)
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.source_auto_check_desc), fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }
                        Switch(
                            checked = autoCheck,
                            onCheckedChange = { autoCheck = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PluginGreen),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.source_check_interval), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Text(stringResource(R.string.source_check_interval_desc), fontSize = 11.sp, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                intervals.forEachIndexed { index, res ->
                    val selected = index == selectedInterval
                    Box(
                        modifier = Modifier
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) PluginGreen else colors.surface)
                            .clickable { selectedInterval = index }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(res),
                            fontSize = 12.sp,
                            color = if (selected) Color.White else colors.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = colors.outlineVariant)
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = PluginGreen, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.source_check_now), fontSize = 13.sp, color = colors.onSurface)
                        Text(stringResource(R.string.source_last_check), fontSize = 10.sp, color = colors.onSurfaceVariant)
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant)
                }
                HorizontalDivider(color = colors.outlineVariant)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.source_no_pending), fontSize = 12.sp, color = colors.onSurfaceVariant)
                Text(stringResource(R.string.source_local_not_checked), fontSize = 11.sp, color = colors.onSurfaceVariant)
            }
        },
        confirmButton = {},
        dismissButton = {},
    )
}

@Composable
private fun NetworkImportDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, PluginSourceType) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var url by remember { mutableStateOf("") }
    var selectedType by remember { mutableIntStateOf(0) }
    // 选项顺序即界面顺序；每项同时携带解析类型，确认时直接回传，不再只传展示文案。
    val typeEntries = listOf(
        PluginSourceType.AUTO to R.string.source_type_auto,
        PluginSourceType.LINGLAN to R.string.source_type_linglan,
        PluginSourceType.LX to R.string.source_type_lx,
        PluginSourceType.MUSICFREE to R.string.source_type_musicfree,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        shape = RoundedCornerShape(20.dp),
        title = null,
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.source_import_dialog_title), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.onSurface, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel), tint = colors.onSurfaceVariant)
                    }
                }
                Text(stringResource(R.string.source_import_dialog_desc), fontSize = 12.sp, color = colors.onSurfaceVariant)

                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.source_url_label), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = { Text(stringResource(R.string.source_url_hint), fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.source_type_label), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    typeEntries.forEachIndexed { index, entry ->
                        val selected = index == selectedType
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) ImportBlueSelectedBg else colors.surfaceVariant)
                                .then(
                                    if (selected) Modifier.border(1.dp, ImportBlue, RoundedCornerShape(10.dp)) else Modifier
                                )
                                .clickable { selectedType = index }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(entry.second),
                                fontSize = 11.sp,
                                color = if (selected) ImportBlue else colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (url.isNotBlank()) onConfirm(url.trim(), typeEntries[selectedType].first) },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ImportBlue),
                modifier = Modifier.width(140.dp),
            ) {
                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.source_confirm_import), fontSize = 13.sp)
            }
        },
        dismissButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceVariant, contentColor = colors.onSurface),
                modifier = Modifier.width(100.dp),
            ) {
                Text(stringResource(R.string.cancel), fontSize = 13.sp)
            }
        },
    )
}
