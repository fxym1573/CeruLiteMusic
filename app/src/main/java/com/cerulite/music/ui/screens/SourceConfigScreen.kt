package com.cerulite.music.ui.screens

import com.cerulite.music.data.plugin.v3.V3SandboxManager
import com.cerulite.music.util.AppToast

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import com.cerulite.music.ui.theme.AppIcons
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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cerulite.music.R
import com.cerulite.music.data.JsPlugin
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PluginSourceType
import com.cerulite.music.data.PrivateTemplateSource
import com.cerulite.music.data.SourceProviderStore
import com.cerulite.music.data.SourceUpdateSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

private data class FeatureItemData(
    val icon: ImageVector,
    val titleRes: Int,
    val descRes: Int,
    val iconColor: Color,
    val iconBg: Color,
    val themeTint: Boolean = false,
)

private const val CARD_TITLE_FONT_SP = 14f
private const val CARD_STATUS_FONT_SP = 12f
private const val CARD_LABEL_FONT_SP = 11f
private const val CARD_PADDING_DP = 12f
private const val CARD_ICON_SIZE_DP = 39.45f
private const val CARD_SWITCH_SCALE = 0.59f

/** 令牌弹窗等待状态：仅在无令牌或令牌失效时产生，确认后执行对应重试。 */
private data class PendingPrivateToken(
    val reason: String? = null,
    val retry: () -> Unit,
)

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
    var pendingPrivateTemplate by remember { mutableStateOf<PendingPrivateToken?>(null) }
    var detailPlugin by remember { mutableStateOf<JsPlugin?>(null) }
    var probeRevision by remember { mutableIntStateOf(0) }
    var pendingUpdates by remember { mutableStateOf(SourceUpdateSettings.getPending(context)) }
    var lastCheckTime by remember { mutableLongStateOf(SourceUpdateSettings.lastCheckTime(context)) }
    val scope = rememberCoroutineScope()
    // 自动检查已移到应用级（CeruLiteApp）启动时执行并弹窗；这里只同步待确认更新，避免页面级协程被销毁时取消检查。
    LaunchedEffect(Unit) {
        lastCheckTime = SourceUpdateSettings.lastCheckTime(context)
        pendingUpdates = SourceUpdateSettings.getPending(context)
    }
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
        onAuthRequired: ((String?) -> Unit)? = null,
        importAction: suspend () -> JsPluginRepository.ImportResult,
    ) {
        scope.launch {
            try {
                val result = importAction()
                val msg = successMessage?.invoke(result.plugin, result.count)
                    ?: context.getString(R.string.source_plugin_installed, result.plugin.name)
                AppToast.show(context, msg, AppToast.SHORT)
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, logTag, logMessage, e)
                AppToast.show(context, context.getString(R.string.source_plugin_import_failed, e.message.orEmpty()), AppToast.SHORT)
                if (PrivateTemplateSource.isAuthRequired(e)) {
                    onAuthRequired?.invoke(PrivateTemplateSource.authMessage(e))
                }
            }
        }
    }

    fun doNetworkImport(url: String, sourceType: PluginSourceType) {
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
            onAuthRequired = { reason ->
                pendingPrivateTemplate = PendingPrivateToken(reason) { doNetworkImport(url, sourceType) }
            },
        ) { JsPluginRepository.importUrlResult(context, url, sourceType) }
    }

    fun startNetworkImport(url: String, sourceType: PluginSourceType) {
        // 命中中文私有口令时优先复用已保存的令牌；仅令牌缺失或失效才弹出输入框。
        doNetworkImport(url, sourceType)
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

    /** 刷新单个音源配置：网络音源重新下载，本地音源重读文件，保持启用状态与排序。 */
    fun refreshPlugin(plugin: JsPlugin) {
        scope.launch {
            try {
                val beforeOrder = JsPluginRepository.all(context).map { it.id }
                val wasEnabled = plugin.enabled
                if (SourceUpdateSettings.isNetworkOrigin(plugin.origin)) {
                    JsPluginRepository.importUrlResult(context, plugin.origin, plugin.sourceType)
                } else {
                    val file = File(context.filesDir, "js_plugins").resolve(plugin.fileName)
                    if (!file.exists()) throw IllegalStateException("未找到本地音源文件")
                    JsPluginRepository.importCode(
                        context,
                        file.readText(Charsets.UTF_8),
                        plugin.origin,
                        plugin.sourceType,
                    )
                }
                if (!wasEnabled) JsPluginRepository.setEnabled(context, plugin.id, false)
                JsPluginRepository.reorder(context, beforeOrder)
                val refreshed = JsPluginRepository.all(context).firstOrNull { it.id == plugin.id }
                // 覆盖写入磁盘后旧沙箱仍运行旧代码，需销毁并按新代码重新激活
                if (refreshed?.isV3 == true) {
                    V3SandboxManager.destroy(refreshed.id)
                    if (refreshed.enabled) JsPluginRepository.activateV3(context, refreshed)
                }
                // 配置重新加载后，旧的线路检测结果失效，恢复为未检测灰点
                refreshed?.sources?.forEach { providerId ->
                    SourceProviderStore.setProbeStatus(context, plugin.id, providerId, SourceProviderStore.PROBE_NONE)
                    SourceProviderStore.setProbeDetail(context, plugin.id, providerId, "")
                }
                SourceProviderStore.noteProbe(context, plugin.id, 0L)
                probeRevision += 1
                AppToast.show(context, R.string.source_refresh_success, AppToast.SHORT)
            } catch (e: Exception) {
                AppLogger.error(context.applicationContext, "SourceConfigScreen", "刷新音源配置失败：${plugin.name}", e)
                AppToast.show(context, context.getString(R.string.source_refresh_failed, e.message.orEmpty()), AppToast.SHORT)
                if (PrivateTemplateSource.isAuthRequired(e)) {
                    pendingPrivateTemplate = PendingPrivateToken(PrivateTemplateSource.authMessage(e)) {
                        refreshPlugin(plugin)
                    }
                }
            }
        }
    }

    val localPicker = rememberDirectoryPickerController()

    fun readAndImport(result: PickerResult) {
        try {
            val text = result.path?.let { File(it).bufferedReader(Charsets.UTF_8).use { r -> r.readText() } }
                ?: result.uri?.let { context.contentResolver.openInputStream(it)?.bufferedReader(Charsets.UTF_8)?.use { r -> r.readText() } }
            if (text != null) {
                importCode(text, context.getString(R.string.source_local_file))
            } else {
                AppToast.show(context, context.getString(R.string.source_read_file_failed, ""), AppToast.SHORT)
            }
        } catch (e: Exception) {
            AppLogger.error(context.applicationContext, "SourceConfigScreen", context.getString(R.string.source_read_file_failed, e.message.orEmpty()), e)
            AppToast.show(context, context.getString(R.string.source_read_file_failed, e.message.orEmpty()), AppToast.SHORT)
        }
    }

    val featureItems = listOf(
        FeatureItemData(Icons.Filled.DeviceHub, R.string.source_feature_route, R.string.source_feature_route_desc, PluginPurple, PluginPurpleBg),
        FeatureItemData(Icons.Filled.Download, R.string.source_feature_import, R.string.source_feature_import_desc, PluginGreen, PluginGreenBg),
        FeatureItemData(AppIcons.Sort, R.string.source_feature_sort, R.string.source_feature_sort_desc, PluginPurple, PluginPurpleBg, themeTint = true),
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
                .padding(horizontal = 16.dp)
                .padding(bottom = com.cerulite.music.ui.MiniPlayerHeight),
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
                CapsuleTextButton(onClick = {}) {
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
                // 「优先播放源」只标记列表中第一个启用的插件，与播放/搜索的实际优先级一致
                val priorityPluginId = plugins.firstOrNull { it.enabled }?.id
                plugins.forEachIndexed { index, plugin ->
                    key(plugin.id) {
                        JsPluginCard(
                            plugin = plugin,
                            dimmed = draggingId != null && draggingId != plugin.id,
                            isPriority = plugin.id == priorityPluginId,
                            probeRevision = probeRevision,
                            canMoveUp = index > 0,
                            canMoveDown = index < plugins.lastIndex,
                            onToggle = { JsPluginRepository.setEnabled(context, plugin.id, it) },
                            onRemove = {
                                JsPluginRepository.remove(context, plugin.id)
                                AppToast.show(context, context.getString(R.string.source_plugin_removed), AppToast.SHORT)
                            },
                            onDetail = { detailPlugin = plugin },
                            onRefresh = { refreshPlugin(plugin) },
                            onDragStart = { draggingId = plugin.id },
                            onMove = { direction ->
                                // 按当前 id 实时定位，避免拖动后索引失效。
                                val current = plugins.indexOfFirst { it.id == plugin.id }
                                val target = current + direction
                                if (current >= 0 && target in plugins.indices) {
                                    val moved = plugins.removeAt(current)
                                    plugins.add(target, moved)
                                    JsPluginRepository.reorder(context, plugins.map { it.id })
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
                            AppToast.show(context, context.getString(R.string.source_need_plugin), AppToast.SHORT)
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

    detailPlugin?.let { current ->
        val cardIndex = plugins.indexOfFirst { it.id == current.id }
        PluginDetailDialog(
            plugin = plugins.getOrNull(cardIndex) ?: current,
            onDismiss = { detailPlugin = null },
            onRefresh = { refreshPlugin(current) },
            onProviderChanged = {
                probeRevision += 1
                if (cardIndex >= 0) plugins[cardIndex] = plugins[cardIndex].copy()
            },
        )
    }
    if (showSettingsDialog) {
        SourceSettingsDialog(
            pendingUpdates = pendingUpdates,
            lastCheckTime = lastCheckTime,
            onPendingChange = { pendingUpdates = it },
            onLastCheckChange = { lastCheckTime = it },
            onAuthRequired = { reason, retry ->
                pendingPrivateTemplate = PendingPrivateToken(reason, retry)
            },
            onDismiss = { showSettingsDialog = false },
        )
    }
    if (showImportDialog) {
        NetworkImportDialog(
            onDismiss = { showImportDialog = false },
            onConfirm = { url, sourceType ->
                showImportDialog = false
                startNetworkImport(url, sourceType)
            },
        )
    }
    pendingPrivateTemplate?.let { request ->
        PrivateTokenDialog(
            reason = request.reason,
            onDismiss = { pendingPrivateTemplate = null },
            onConfirm = { pat ->
                PrivateTemplateSource.setSessionPat(pat)
                pendingPrivateTemplate = null
                request.retry()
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
    isPriority: Boolean = false,
    probeRevision: Int = 0,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onDetail: () -> Unit,
    onRefresh: () -> Unit,
    onDragStart: () -> Unit = {},
    onMove: (Int) -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }
    // 拖拽累计纵向位移，每跨过一格高度就通知父层交换相邻项。
    var dragAccum by remember { mutableFloatStateOf(0f) }
    val stepPx = with(LocalDensity.current) { 64.dp.toPx() }
    val undeclared = stringResource(R.string.source_undeclared)
    val chipEntries = remember(plugin, probeRevision, undeclared) {
        val labels = plugin.sourceLabels
        val sources = plugin.sources
        val list = if (labels.isNotEmpty()) {
            labels.mapIndexed { i, name -> (sources.getOrNull(i) ?: name) to name }
        } else {
            sources.map { it to it }
        }
        list.filter { (id, name) -> isDisplayProvider(id, name) }.distinctBy { it.first }
            .ifEmpty { listOf(undeclared to undeclared) }
    }
    val enabledCount = if (!plugin.enabled) 0
    else if (plugin.sources.isNotEmpty()) plugin.sources.count { isDisplayProvider(it, it) && SourceProviderStore.isProviderEnabled(context, plugin.id, it) }
    else chipEntries.size

    // 「已安装音源」卡片：浅蓝→浅青绿渐变背景 + 顶部小标签 + 拼图图标 + 状态行 + 音源标签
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
                        if (plugin.enabled && isPriority) {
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
                            text = " · ${plugin.version} · $enabledCount/${chipEntries.size} 个启用",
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
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.widthIn(min = 172.dp),
                        shape = RoundedCornerShape(12.dp),
                        containerColor = Color.White,
                        tonalElevation = 0.dp,
                        shadowElevation = 8.dp,
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.source_menu_detail), fontSize = 14.sp, color = SettingsText) },
                            leadingIcon = {
                                Icon(Icons.Filled.Tune, contentDescription = null, tint = ImportBlue, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onDetail()
                            },
                        )
                        HorizontalDivider(color = SettingsDivider)
                        DropdownMenuItem(
                            enabled = canMoveUp,
                            text = { Text(stringResource(R.string.source_menu_move_up), fontSize = 14.sp, color = SettingsText) },
                            leadingIcon = {
                                Icon(Icons.Filled.ArrowUpward, contentDescription = null, tint = Color(0xFF8A9099), modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onMove(-1)
                            },
                        )
                        DropdownMenuItem(
                            enabled = canMoveDown,
                            text = { Text(stringResource(R.string.source_menu_move_down), fontSize = 14.sp, color = SettingsText) },
                            leadingIcon = {
                                Icon(Icons.Filled.ArrowDownward, contentDescription = null, tint = Color(0xFF8A9099), modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onMove(1)
                            },
                        )
                        HorizontalDivider(color = SettingsDivider)
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.source_menu_refresh), fontSize = 14.sp, color = SettingsText) },
                            leadingIcon = {
                                Icon(Icons.Filled.Refresh, contentDescription = null, tint = SettingsGreen, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onRefresh()
                            },
                        )
                        HorizontalDivider(color = SettingsDivider)
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.source_menu_delete), fontSize = 14.sp, color = Color(0xFFE5484D)) },
                            leadingIcon = {
                                Icon(AppIcons.Delete, contentDescription = null, tint = Brand, modifier = Modifier.size(18.dp))
                            },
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
                chipEntries.forEach { (providerId, name) ->
                    val status = SourceProviderStore.probeStatus(context, plugin.id, providerId)
                    SourceDotChip(name = name, dotColor = probeDotColor(status))
                }
            }
        }
    }
}

@Composable
private fun SourceDotChip(name: String, dotColor: Color = Color(0xFFB7BAC2)) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.widthIn(max = 104.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(dotColor),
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
            Icon(
                item.icon,
                contentDescription = null,
                tint = if (item.themeTint) Brand else item.iconColor,
                modifier = Modifier.size(18.dp),
            )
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

private val SettingsGreen = Color(0xFF35B85A)
private val SettingsOptionBg = Color(0xFFF3F4F6)
private val SettingsDivider = Color(0xFFE3E8E5)
private val SettingsText = Color(0xFF1F2329)
private val SettingsTextSub = Color(0xFF8A9099)

/** 聚合（mix）只用于内部混源搜索，不在平台状态列表与卡片中展示。 */
private fun isDisplayProvider(id: String, name: String): Boolean =
    id.isNotBlank() && id != "mix" && name != "聚合"

private fun probeDotColor(status: Int): Color = when (status) {
    SourceProviderStore.PROBE_OK -> Color(0xFF22C55E)
    SourceProviderStore.PROBE_FAIL -> Color(0xFFE5484D)
    SourceProviderStore.PROBE_PROBING -> Color(0xFF4C6EF5)
    SourceProviderStore.PROBE_TIMEOUT -> DotOrange
    else -> Color(0xFFB7BAC2)
}

private fun formatSourceCheckTime(ms: Long): String {
    if (ms <= 0L) return "从未检查"
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    val sameDay = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
    if (sameDay) return "今天 $time"
    val yesterday = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
    val yesterdaySame = yesterday.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
        yesterday.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
    return if (yesterdaySame) "昨天 $time" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}

@Composable
private fun SourceSettingsDialog(
    pendingUpdates: List<SourceUpdateSettings.PendingUpdate>,
    lastCheckTime: Long,
    onPendingChange: (List<SourceUpdateSettings.PendingUpdate>) -> Unit,
    onLastCheckChange: (Long) -> Unit,
    onAuthRequired: (String?, () -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var autoCheck by remember { mutableStateOf(SourceUpdateSettings.isAutoCheckEnabled(context)) }
    var selectedInterval by remember { mutableIntStateOf(SourceUpdateSettings.intervalIndex(context)) }
    var checking by remember { mutableStateOf(false) }
    var busyPluginId by remember { mutableStateOf<String?>(null) }
    val intervals = listOf(
        R.string.source_interval_each,
        R.string.source_interval_1h,
        R.string.source_interval_3h,
        R.string.source_interval_6h,
        R.string.source_interval_12h,
        R.string.source_interval_24h,
    )
    val intervalRows = listOf(intervals.take(3), intervals.drop(3))

    fun refreshFromStore() {
        onPendingChange(SourceUpdateSettings.getPending(context))
        onLastCheckChange(SourceUpdateSettings.lastCheckTime(context))
    }

    fun runCheck() {
        if (checking) return
        scope.launch {
            checking = true
            try {
                val result = SourceUpdateSettings.checkUpdates(context)
                refreshFromStore()
                val msg = when {
                    result.pendingCount > 0 -> context.getString(R.string.source_update_found, result.pendingCount)
                    result.failureCount > 0 -> context.getString(R.string.source_check_failed)
                    else -> context.getString(R.string.source_no_update)
                }
                AppToast.show(context, msg, AppToast.SHORT)
            } catch (e: Exception) {
                AppToast.show(context, context.getString(R.string.source_check_failed), AppToast.SHORT)
            } finally {
                checking = false
            }
        }
    }

    fun applyUpdate(item: SourceUpdateSettings.PendingUpdate) {
        scope.launch {
            busyPluginId = item.pluginId
            try {
                SourceUpdateSettings.applyUpdate(context, item)
                val updated = JsPluginRepository.all(context).firstOrNull { it.id == item.pluginId }
                if (updated?.isV3 == true) {
                    V3SandboxManager.destroy(updated.id)
                    if (updated.enabled) JsPluginRepository.activateV3(context, updated)
                }
                refreshFromStore()
                AppToast.show(context, context.getString(R.string.source_update_success, item.name), AppToast.SHORT)
            } catch (e: Exception) {
                AppToast.show(context, context.getString(R.string.source_update_failed, e.message.orEmpty()), AppToast.SHORT)
                if (PrivateTemplateSource.isAuthRequired(e)) {
                    onAuthRequired(PrivateTemplateSource.authMessage(e)) { applyUpdate(item) }
                }
            } finally {
                busyPluginId = null
            }
        }
    }

    fun ignoreUpdate(item: SourceUpdateSettings.PendingUpdate) {
        SourceUpdateSettings.ignoreUpdate(context, item)
        refreshFromStore()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp),
        title = null,
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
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
                        Text(stringResource(R.string.source_settings_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = SettingsText)
                        Text(stringResource(R.string.source_settings_desc), fontSize = 11.sp, color = SettingsTextSub)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel), tint = SettingsText)
                    }
                }

                Spacer(Modifier.height(18.dp))
                Text(stringResource(R.string.source_update_check), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = SettingsText)
                Spacer(Modifier.height(8.dp))
                Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFF5F6F8))) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.source_auto_check), fontSize = 14.sp, color = SettingsText)
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.source_auto_check_desc), fontSize = 11.sp, lineHeight = 16.sp, color = SettingsTextSub)
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = autoCheck,
                            onCheckedChange = {
                                autoCheck = it
                                SourceUpdateSettings.setAutoCheckEnabled(context, it)
                            },
                            modifier = Modifier.scale(0.85f),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = SettingsGreen,
                                uncheckedThumbColor = Color.White,
                                uncheckedTrackColor = Color(0xFFD8DDE3),
                            ),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.source_check_interval), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = SettingsText)
                Text(stringResource(R.string.source_check_interval_desc), fontSize = 11.sp, color = SettingsTextSub)
                Spacer(Modifier.height(10.dp))
                intervalRows.forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { res ->
                            val index = intervals.indexOf(res)
                            val selected = index == selectedInterval
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) SettingsGreen else SettingsOptionBg)
                                    .clickable {
                                        selectedInterval = index
                                        SourceUpdateSettings.setIntervalIndex(context, index)
                                    }
                                    .padding(vertical = 11.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(res),
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                    color = if (selected) Color.White else Color(0xFF5A6068),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(2.dp))
                HorizontalDivider(color = SettingsDivider)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !checking) { runCheck() }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = SettingsGreen, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (checking) stringResource(R.string.source_checking) else stringResource(R.string.source_check_now),
                            fontSize = 13.sp,
                            color = SettingsText,
                        )
                        Text(
                            stringResource(R.string.source_last_check, formatSourceCheckTime(lastCheckTime)),
                            fontSize = 10.sp,
                            color = SettingsTextSub,
                        )
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = SettingsTextSub)
                }
                HorizontalDivider(color = SettingsDivider)
                Spacer(Modifier.height(12.dp))
                if (pendingUpdates.isEmpty()) {
                    Text(stringResource(R.string.source_no_pending), fontSize = 12.sp, color = SettingsTextSub)
                } else {
                    Text(stringResource(R.string.source_pending_updates), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = SettingsText)
                    Spacer(Modifier.height(6.dp))
                    pendingUpdates.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, fontSize = 12.sp, color = SettingsText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${item.currentVersion} → ${item.newVersion}", fontSize = 11.sp, color = SettingsTextSub)
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (busyPluginId == item.pluginId) SettingsOptionBg else SettingsGreen)
                                    .clickable(enabled = busyPluginId == null) { applyUpdate(item) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(stringResource(R.string.source_update_action), fontSize = 11.sp, color = Color.White)
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SettingsOptionBg)
                                    .clickable(enabled = busyPluginId == null) { ignoreUpdate(item) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(stringResource(R.string.source_ignore_action), fontSize = 11.sp, color = Color(0xFF5A6068))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.source_local_not_checked), fontSize = 11.sp, color = SettingsTextSub)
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
    var showRiskDialog by remember { mutableStateOf(false) }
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
                onClick = { if (url.isNotBlank()) showRiskDialog = true },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ImportBlue),
                modifier = Modifier.width(132.dp),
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
                modifier = Modifier.width(132.dp),
            ) {
                Text(stringResource(R.string.cancel), fontSize = 13.sp)
            }
        },
    )
    if (showRiskDialog) {
        SourceRiskNoticeDialog(
            onDismiss = { showRiskDialog = false },
            onAgree = {
                showRiskDialog = false
                onConfirm(url.trim(), typeEntries[selectedType].first)
            },
        )
    }
}

/** 网络导入音源前的第三方风险告知：仅「同意并导入」才继续导入，取消/关闭均不导入。 */
@Composable
private fun SourceRiskNoticeDialog(
    onDismiss: () -> Unit,
    onAgree: () -> Unit,
) {
    val notices = listOf(
        "第三方音源及其脚本不由 CeruLiteMusic 开发、发布或运营。音源提供者应对其内容、服务、授权及合法性负责。",
        "音源脚本可能执行代码、请求网络资源或访问播放相关信息。由此产生的安全、隐私、版权及服务风险，应由用户结合来源可信度自行评估。",
        "CeruLiteMusic 仅提供音源导入和运行能力，不对第三方音源的适用性、安全性、准确性或持续可用性作出保证。",
        "对加密、混淆或无法完整审查的脚本，应用的基础运行验证不构成安全审核。请勿导入来源不明或无法确认授权状态的内容。",
        "因用户导入或使用第三方音源产生的相关风险和后果，由用户自行承担。",
    )
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "第三方音源使用风险告知",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1A1A1A),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel), tint = Color(0xFF999999))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("请你在使用第三方音源前认真阅读本提示。", fontSize = 12.sp, color = Color(0xFF999999))
            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFF6F6F6))
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                notices.forEachIndexed { index, text ->
                    if (index > 0) Spacer(Modifier.height(10.dp))
                    Text(
                        "${index + 1}.  $text",
                        fontSize = 13.sp,
                        lineHeight = 21.sp,
                        color = Color(0xFF333333),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "点击「同意并导入」，视为你已阅读、理解并同意本提示内容。",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = Color(0xFF999999),
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF2F3F5))
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color(0xFF333333))
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFFF2442))
                        .clickable(onClick = onAgree)
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("同意并导入", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun PrivateTokenDialog(
    reason: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var token by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Text("私有音源访问令牌", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = SettingsText)
            Spacer(Modifier.height(8.dp))
            Text(
                "输入仅授权 fxym1573/Library 只读的 GitHub PAT。令牌仅保存在本机应用私有数据中，后续导入自动复用，失效时会提示重新输入。",
                fontSize = 12.sp,
                color = SettingsTextSub,
            )
            if (!reason.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    reason,
                    fontSize = 12.sp,
                    color = Color(0xFFD9480F),
                )
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                placeholder = { Text("ghp_... / github_pat_...", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF2F4F7))
                        .clickable { onDismiss() }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 14.sp, color = SettingsText)
                }
                Box(
                    modifier = Modifier
                        .weight(1.4f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF4C6EF5))
                        .clickable(enabled = token.isNotBlank()) { onConfirm(token.trim()) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("确认导入", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun PluginDetailDialog(
    plugin: JsPlugin,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onProviderChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val entries = remember(plugin) {
        val labels = plugin.sourceLabels
        val sources = plugin.sources
        val list = if (labels.isNotEmpty()) {
            labels.mapIndexed { i, name -> (sources.getOrNull(i) ?: name) to name }
        } else {
            sources.map { it to it }
        }
        list.filter { (id, name) -> isDisplayProvider(id, name) }.distinctBy { it.first }
    }
    var enabledMap by remember(plugin.id, entries) {
        mutableStateOf(entries.associate { it.first to SourceProviderStore.isProviderEnabled(context, plugin.id, it.first) })
    }
    var probeMap by remember(plugin.id, entries) {
        mutableStateOf(entries.associate { it.first to SourceProviderStore.probeStatus(context, plugin.id, it.first) })
    }
    var detailMap by remember(plugin.id, entries) {
        mutableStateOf(entries.associate { it.first to SourceProviderStore.probeDetail(context, plugin.id, it.first) })
    }
    var lastProbe by remember(plugin.id) {
        mutableLongStateOf(SourceProviderStore.lastProbeTime(context, plugin.id))
    }
    var probing by remember { mutableStateOf(false) }

    // 弹窗中途关闭时协程会被取消，清掉残留的「检测中」状态，避免卡片一直显示蓝点。
    DisposableEffect(plugin.id, entries) {
        onDispose {
            entries.forEach { (providerId, _) ->
                if (SourceProviderStore.probeStatus(context, plugin.id, providerId) == SourceProviderStore.PROBE_PROBING) {
                    SourceProviderStore.setProbeStatus(context, plugin.id, providerId, SourceProviderStore.PROBE_NONE)
                    SourceProviderStore.setProbeDetail(context, plugin.id, providerId, "")
                }
            }
        }
    }

    fun runProbe() {
        if (probing || entries.isEmpty()) return
        scope.launch {
            probing = true
            val startedAt = System.currentTimeMillis()
            SourceProviderStore.noteProbe(context, plugin.id, startedAt)
            lastProbe = startedAt
            probeMap = entries.associate { it.first to SourceProviderStore.PROBE_PROBING }
            detailMap = entries.associate { it.first to "" }
            entries.forEach { (providerId, _) ->
                SourceProviderStore.setProbeStatus(context, plugin.id, providerId, SourceProviderStore.PROBE_PROBING)
                SourceProviderStore.setProbeDetail(context, plugin.id, providerId, "")
            }
            coroutineScope {
                entries.map { (providerId, _) ->
                    async(Dispatchers.IO) {
                        val outcome = JsPluginRepository.probeProviderDetail(context, plugin, providerId)
                        SourceProviderStore.setProbeStatus(context, plugin.id, providerId, outcome.status)
                        SourceProviderStore.setProbeDetail(context, plugin.id, providerId, outcome.detail)
                        withContext(Dispatchers.Main) {
                            probeMap = probeMap + (providerId to outcome.status)
                            detailMap = detailMap + (providerId to outcome.detail)
                        }
                    }
                }.awaitAll()
            }
            probing = false
            onProviderChanged()
            AppToast.show(context, R.string.source_probe_done, AppToast.SHORT)
        }
    }

    // 只让平台列表滚动，头部与底部「音源链接 + 完成」固定可见。
    val maxProviderListHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.38f).dp
    Dialog(onDismissRequest = onDismiss) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 18.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            plugin.name,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = SettingsText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "版本 ${plugin.version}",
                            fontSize = 11.sp,
                            color = SettingsTextSub,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel), tint = SettingsText)
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFF5F6F8))
                            .clickable(enabled = !probing) { runProbe() }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.ShowChart, contentDescription = null, tint = SettingsGreen, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                stringResource(if (probing) R.string.source_probe_running else R.string.source_probe_lines),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = SettingsGreen,
                                maxLines = 1,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFF5F6F8))
                            .clickable { onRefresh() }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color(0xFF4C6EF5), modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                stringResource(R.string.source_menu_refresh),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF4C6EF5),
                                maxLines = 1,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Schedule, contentDescription = null, tint = SettingsTextSub, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (lastProbe <= 0L) stringResource(R.string.source_detail_no_probe)
                        else stringResource(R.string.source_detail_last_probe, formatSourceCheckTime(lastProbe)),
                        fontSize = 10.sp,
                        color = SettingsTextSub,
                    )
                }

                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxProviderListHeight)
                        .verticalScroll(rememberScrollState()),
                ) {
                entries.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (providerId, name) ->
                            val enabled = enabledMap[providerId] != false
                            val status = probeMap[providerId] ?: SourceProviderStore.PROBE_NONE
                            val dotColor = probeDotColor(status)
                            val detail = detailMap[providerId].orEmpty()
                            val detailLines = detail.split('\n')
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFFF5F6F8))
                                    .padding(horizontal = 7.dp, vertical = 7.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(dotColor),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        name,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SettingsText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Box(
                                        modifier = Modifier.requiredSize(width = 22.dp, height = 14.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Switch(
                                            checked = enabled,
                                            onCheckedChange = {
                                                SourceProviderStore.setProviderEnabled(context, plugin.id, providerId, it)
                                                enabledMap = enabledMap + (providerId to it)
                                                onProviderChanged()
                                            },
                                            modifier = Modifier
                                                .requiredSize(width = 52.dp, height = 32.dp)
                                                .scale(0.40f),
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = Color.White,
                                                checkedTrackColor = Color(0xFF4C6EF5),
                                                uncheckedThumbColor = Color.White,
                                                uncheckedTrackColor = Color(0xFFD8DDE3),
                                            ),
                                        )
                                    }
                                }
                                if (detail.isNotBlank()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        detailLines.firstOrNull().orEmpty(),
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = dotColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (detailLines.size > 1) {
                                        Text(
                                            detailLines[1],
                                            fontSize = 7.5.sp,
                                            color = dotColor.copy(alpha = 0.85f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                }

                if (entries.isEmpty()) {
                    Text(
                        stringResource(R.string.source_undeclared),
                        fontSize = 12.sp,
                        color = SettingsTextSub,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                }

                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.source_detail_link), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = SettingsText)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        plugin.origin.ifBlank { stringResource(R.string.source_local) },
                        fontSize = 12.sp,
                        color = SettingsTextSub,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFF0F3FF))
                            .clickable {
                                clipboard.setText(AnnotatedString(plugin.origin))
                                AppToast.show(context, R.string.source_detail_copied, AppToast.SHORT)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = Color(0xFF4C6EF5), modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4C6EF5)),
                ) {
                    Text(stringResource(R.string.source_detail_done), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
    }
}
