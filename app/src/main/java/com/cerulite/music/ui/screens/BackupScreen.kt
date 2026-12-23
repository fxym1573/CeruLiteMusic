package com.cerulite.music.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.cerulite.music.R
import com.cerulite.music.data.BackupCategoryCounts
import com.cerulite.music.data.BackupFileInfo
import com.cerulite.music.data.BackupManager
import com.cerulite.music.data.BackupSettings
import com.cerulite.music.data.WebDavClient
import com.cerulite.music.ui.theme.AppIcons
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.util.displayStoragePath
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val BackupCardBorder = Color(0xFFE0E0E0)
private val BackupTextSecondary = Color(0xFF757575)
private val BackupTextPrimary = Color(0xFF1A1A1A)
private val BackupIconSurface = Color(0xFFF5F5F5)
private val BackupIconTint = Color(0xFF616161)

@Composable
fun BackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settingsVersion by BackupSettings.updated.observeAsState(0)
    val backupVersion by BackupManager.changed.observeAsState(0)

    val scopeCustom = remember(settingsVersion) { BackupSettings.scopeCustom(context) }
    val scopePlatform = remember(settingsVersion) { BackupSettings.scopePlatform(context) }
    val scopeFavorites = remember(settingsVersion) { BackupSettings.scopeFavorites(context) }
    val scopeSettings = remember(settingsVersion) { BackupSettings.scopeSettings(context) }
    val scopeSources = remember(settingsVersion) { BackupSettings.scopeSources(context) }
    val counts = remember(backupVersion) { BackupManager.categoryCounts(context) }
    val files = remember(backupVersion) { BackupManager.listBackups(context) }

    var showHistory by remember { mutableStateOf(false) }
    var historyTab by remember { mutableIntStateOf(0) }
    var selectorCreateAfterConfirm by remember { mutableStateOf<Boolean?>(null) }
    var showWebdavDialog by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<File?>(null) }
    var pendingRestoreIsWebdav by remember { mutableStateOf(false) }
    var replaceOnImport by remember { mutableStateOf(false) }
    var webdavFiles by remember { mutableStateOf<List<BackupFileInfo>>(emptyList()) }
    var webdavLoading by remember { mutableStateOf(false) }
    var webdavBackupBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refreshWebdav() {
        if (webdavLoading) return
        webdavLoading = true
        scope.launch {
            val result = runCatching { listWebdavBackups(context) }
            webdavLoading = false
            result.fold(
                onSuccess = { webdavFiles = it },
                onFailure = {
                    Toast.makeText(context, "读取 WebDAV 备份失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }

    fun startWebdavBackup() {
        if (webdavBackupBusy) return
        val url = BackupSettings.webdavUrl(context).trim()
        val username = BackupSettings.webdavUsername(context).trim()
        val password = BackupSettings.webdavPassword(context)
        if (!WebDavClient.isConfigured(url, username, password)) {
            Toast.makeText(context, "未配置 WebDAV，请先设置", Toast.LENGTH_SHORT).show()
            showWebdavDialog = true
            return
        }
        webdavBackupBusy = true
        scope.launch {
            val check = withContext(Dispatchers.IO) {
                WebDavClient(url, username, password).checkConnectionDetailed()
            }
            if (!check.success) {
                webdavBackupBusy = false
                Toast.makeText(context, "WebDAV 连接失败（${check.detail}），请检查配置", Toast.LENGTH_LONG).show()
                showWebdavDialog = true
                return@launch
            }
            val message = uploadWebdavBackup(context).fold(
                onSuccess = { "已备份到 WebDAV：$it" },
                onFailure = { it.message ?: "WebDAV 备份失败" },
            )
            webdavBackupBusy = false
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(showHistory, historyTab) {
        if (showHistory && historyTab == 1) refreshWebdav()
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val temp = File(context.cacheDir, "import_backup_${System.currentTimeMillis()}.json")
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
        }.onSuccess {
            replaceOnImport = false
            pendingRestore = temp
        }.onFailure {
            Toast.makeText(context, "读取备份文件失败", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        if (BackupSettings.shouldAutoBackup(context)) {
            BackupManager.createBackup(
                context,
                includeCustom = BackupSettings.scopeCustom(context),
                includePlatform = BackupSettings.scopePlatform(context),
                includeFavorites = BackupSettings.scopeFavorites(context),
                includeSettings = BackupSettings.scopeSettings(context),
                includeSources = BackupSettings.scopeSources(context),
                auto = true,
            )
        }
    }

    if (showHistory) {
        BackupHistoryScreen(
            tab = historyTab,
            onTabChange = { historyTab = it },
            files = files,
            webdavFiles = webdavFiles,
            webdavLoading = webdavLoading,
            onBack = { showHistory = false },
            onRestore = {
                replaceOnImport = false
                pendingRestoreIsWebdav = historyTab == 1
                pendingRestore = it.file
            },
            onExport = { info ->
                if (historyTab == 1) {
                    scope.launch {
                        val result = downloadWebdavBackup(context, info.file.name)
                        result.fold(
                            onSuccess = { exportBackupFile(context, it) },
                            onFailure = { Toast.makeText(context, it.message ?: "下载失败", Toast.LENGTH_SHORT).show() },
                        )
                    }
                } else {
                    exportBackupFile(context, info.file)
                }
            },
            onDelete = { info ->
                if (historyTab == 1) {
                    scope.launch {
                        val message = deleteWebdavBackup(context, info.file.name).fold(
                            onSuccess = { "已删除 WebDAV 备份" },
                            onFailure = { it.message ?: "删除失败" },
                        )
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        refreshWebdav()
                    }
                } else {
                    BackupManager.delete(info.file)
                }
            },
            onRefresh = {
                if (historyTab == 1) {
                    refreshWebdav()
                } else {
                    BackupManager.changed.value = (BackupManager.changed.value ?: 0) + 1
                    Toast.makeText(context, "已刷新备份记录", Toast.LENGTH_SHORT).show()
                }
            },
        )
    } else {
        BackupSettingsContent(
            counts = counts,
            backupCount = files.size,
            onBack = onBack,
            onOpenSelector = { selectorCreateAfterConfirm = false },
            onBackupNow = { selectorCreateAfterConfirm = true },
            onViewRecords = { historyTab = 0; showHistory = true },
            onViewWebdavRecords = { historyTab = 1; showHistory = true },
            onImportClick = { importLauncher.launch("*/*") },
            onConfigureWebdav = { showWebdavDialog = true },
            onWebdavBackup = { startWebdavBackup() },
        )
    }

    val createAfterConfirm = selectorCreateAfterConfirm
    if (createAfterConfirm != null) {
        BackupSelectorDialog(
            initialCustom = scopeCustom,
            initialPlatform = scopePlatform,
            initialFavorites = scopeFavorites,
            initialSettings = scopeSettings,
            initialSources = scopeSources,
            counts = counts,
            onDismiss = { selectorCreateAfterConfirm = null },
            onConfirm = { custom, platform, favorites, settings, sources ->
                BackupSettings.setScopeCustom(context, custom)
                BackupSettings.setScopePlatform(context, platform)
                BackupSettings.setScopeFavorites(context, favorites)
                BackupSettings.setScopeSettings(context, settings)
                BackupSettings.setScopeSources(context, sources)
                if (createAfterConfirm) {
                    val created = BackupManager.createBackup(
                        context,
                        includeCustom = custom,
                        includePlatform = platform,
                        includeFavorites = favorites,
                        includeSettings = settings,
                        includeSources = sources,
                    )
                    val message = if (created != null) {
                        context.getString(R.string.backup_saved, displayStoragePath(created.absolutePath))
                    } else {
                        context.getString(R.string.backup_failed)
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(context, "备份范围已更新", Toast.LENGTH_SHORT).show()
                }
                selectorCreateAfterConfirm = null
            },
        )
    }

    if (showWebdavDialog) {
        WebDavSettingsDialog(
            onDismiss = { showWebdavDialog = false },
            onBackup = { startWebdavBackup() },
        )
    }

    val restoreTarget = pendingRestore
    if (restoreTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            containerColor = Color.White,
            title = { Text("恢复备份") },
            text = {
                Column {
                    Text(stringResource(R.string.backup_import_confirm), fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = replaceOnImport, onCheckedChange = { replaceOnImport = it })
                        Text(stringResource(R.string.backup_replace), fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                CapsuleTextButton(onClick = {
                    val target = restoreTarget
                    val fromWebdav = pendingRestoreIsWebdav
                    val replace = replaceOnImport
                    pendingRestore = null
                    if (fromWebdav) {
                        scope.launch {
                            val result = runCatching {
                                val downloaded = downloadWebdavBackup(context, target.name).getOrThrow()
                                BackupManager.restore(context, downloaded, replace).getOrThrow()
                            }
                            val message = result.fold(
                                onSuccess = { context.getString(R.string.backup_imported, it) },
                                onFailure = { "导入失败：${it.message ?: "未知错误"}" },
                            )
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    } else {
                        val result = BackupManager.restore(context, target, replace)
                        val message = result.fold(
                            onSuccess = { context.getString(R.string.backup_imported, it) },
                            onFailure = { "导入失败：${it.message ?: "未知错误"}" },
                        )
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }) { Text("确定") }
            },
            dismissButton = { CapsuleTextButton(onClick = { pendingRestore = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun BackupSettingsContent(
    counts: BackupCategoryCounts,
    backupCount: Int,
    onBack: () -> Unit,
    onOpenSelector: () -> Unit,
    onBackupNow: () -> Unit,
    onViewRecords: () -> Unit,
    onViewWebdavRecords: () -> Unit,
    onImportClick: () -> Unit,
    onConfigureWebdav: () -> Unit,
    onWebdavBackup: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = com.cerulite.music.ui.MiniPlayerHeight),
    ) {
        BackupHeaderBar(onBack = onBack, title = "备份设置")
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 17.5.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BackupSelectorCard(onClick = onOpenSelector)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(17.5.dp),
            ) {
                Text("手动备份", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = BackupTextPrimary)

                Spacer(Modifier.height(10.dp))
                Text("本地备份", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BackupTextPrimary)
                Text(
                    "在本设备的应用数据目录中创建备份。",
                    fontSize = 12.sp,
                    color = BackupTextSecondary,
                    modifier = Modifier.padding(top = 5.dp),
                )
                BackupActionRow(
                    modifier = Modifier.padding(top = 10.dp),
                    primaryText = "备份",
                    onPrimary = onBackupNow,
                    secondaryText = "查看记录",
                    onSecondary = onViewRecords,
                    tertiaryText = "导入备份",
                    onTertiary = onImportClick,
                )

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(thickness = 1.dp, color = BackupCardBorder)
                Spacer(Modifier.height(10.dp))

                Text("WebDAV", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BackupTextPrimary)
                Text(
                    "配置 WebDAV 后，可直接上传备份到服务器。",
                    fontSize = 12.sp,
                    color = BackupTextSecondary,
                    modifier = Modifier.padding(top = 5.dp),
                )
                BackupActionRow(
                    modifier = Modifier.padding(top = 10.dp),
                    primaryText = "备份",
                    onPrimary = onWebdavBackup,
                    secondaryText = "查看记录",
                    onSecondary = onViewWebdavRecords,
                    tertiaryText = "配置 WEBDAV",
                    onTertiary = onConfigureWebdav,
                )
            }

            Text(
                "当前可备份：设置 ${counts.settings} 项 · 音源 ${counts.sources} 个 · 自建歌单 ${counts.customPlaylists} 个 · 平台歌单 ${counts.platformPlaylists} 个 · 我的喜欢 ${counts.favorites} 首 / ${counts.favoritePlaylists} 个歌单",
                fontSize = 11.sp,
                color = BackupTextSecondary,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
            if (backupCount == 0) {
                Text(
                    "尚无本地备份记录，点击「备份」创建第一份备份。",
                    fontSize = 11.sp,
                    color = BackupTextSecondary,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun BackupSelectorCard(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, BackupCardBorder, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(17.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("备份选择器", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = BackupTextPrimary)
            Text("选择需要包含在备份中的数据分类", fontSize = 12.sp, color = BackupTextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Brand,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun BackupActionRow(
    modifier: Modifier = Modifier,
    primaryText: String,
    onPrimary: () -> Unit,
    secondaryText: String,
    onSecondary: () -> Unit,
    tertiaryText: String,
    onTertiary: () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Brand)
                .clickable { onPrimary() },
            contentAlignment = Alignment.Center,
        ) {
            Text(primaryText, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color.White)
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, Brand, RoundedCornerShape(4.dp))
                .clickable { onSecondary() },
            contentAlignment = Alignment.Center,
        ) {
            Text(secondaryText, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Brand)
        }
        Box(
            modifier = Modifier
                .width(116.dp)
                .height(36.dp)
                .clickable { onTertiary() }
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(tertiaryText, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Brand)
        }
    }
}

@Composable
private fun BackupHeaderBar(onBack: () -> Unit, title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(start = 17.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(6.5.dp))
        Text(title, fontSize = 20.sp, color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
private fun BackupHistoryScreen(
    tab: Int,
    onTabChange: (Int) -> Unit,
    files: List<BackupFileInfo>,
    webdavFiles: List<BackupFileInfo>,
    webdavLoading: Boolean,
    onBack: () -> Unit,
    onRestore: (BackupFileInfo) -> Unit,
    onExport: (BackupFileInfo) -> Unit,
    onDelete: (BackupFileInfo) -> Unit,
    onRefresh: () -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<BackupFileInfo?>(null) }
    val visibleFiles = if (tab == 0) files else webdavFiles
    val latestTime = visibleFiles.firstOrNull()?.createdAt ?: 0L

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = com.cerulite.music.ui.MiniPlayerHeight),
    ) {
        BackupHeaderBar(onBack = onBack, title = "备份记录")

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tabs = listOf("本地备份", "WebDAV 备份")
            tabs.forEachIndexed { index, label ->
                val selected = tab == index
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onTabChange(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        label,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        color = if (selected) Brand else BackupTextSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .size(width = 32.dp, height = 2.dp)
                            .background(if (selected) Brand else Color.Transparent),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clickable { onRefresh() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "刷新",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 17.5.dp, end = 17.5.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                BackupSummaryCard(count = visibleFiles.size, latestTime = latestTime)
            }
            item {
                Text(
                    "备份记录",
                    fontSize = 13.sp,
                    color = BackupTextSecondary,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                )
            }
            if (visibleFiles.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (tab == 0) {
                                stringResource(R.string.backup_empty)
                            } else if (webdavLoading) {
                                "正在读取 WebDAV 备份..."
                            } else {
                                "暂无 WebDAV 备份记录"
                            },
                            fontSize = 13.sp,
                            color = BackupTextSecondary,
                        )
                    }
                }
            } else {
                items(visibleFiles, key = { it.file.absolutePath }) { info ->
                    BackupRecordCard(
                        info = info,
                        onRestore = { onRestore(info) },
                        onExport = { onExport(info) },
                        onDelete = { pendingDelete = info },
                    )
                }
            }
        }
    }

    val deleteTarget = pendingDelete
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = Color.White,
            title = { Text(stringResource(R.string.delete)) },
            text = { Text(stringResource(R.string.backup_delete_confirm)) },
            confirmButton = {
                CapsuleTextButton(onClick = {
                    onDelete(deleteTarget)
                    pendingDelete = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { CapsuleTextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun BackupSummaryCard(count: Int, latestTime: Long) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Brand.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.CloudUpload,
            contentDescription = null,
            tint = Brand,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("共 $count 份备份", fontSize = 16.sp, color = BackupTextPrimary)
            Text(
                if (latestTime > 0L) "最近 ${formatRelativeTime(latestTime)}" else "暂无备份时间",
                fontSize = 12.sp,
                color = BackupIconTint,
            )
        }
    }
}

@Composable
private fun BackupRecordCard(
    info: BackupFileInfo,
    onRestore: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, BackupCardBorder.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(displayBackupRecordName(info.file.name), fontSize = 15.sp, color = BackupTextPrimary, maxLines = 1)
            Text(
                "CeruLite · ${formatDateTime(info.createdAt)}",
                fontSize = 12.sp,
                color = BackupTextSecondary,
            )
        }
        Spacer(Modifier.width(8.dp))
        BackupIconButton(
            icon = Icons.Filled.Refresh,
            contentDescription = "恢复",
            background = Brand.copy(alpha = 0.14f),
            tint = Brand,
            onClick = onRestore,
        )
        Spacer(Modifier.width(6.dp))
        BackupIconButton(
            icon = Icons.Filled.CloudUpload,
            contentDescription = "导出",
            background = BackupIconSurface,
            tint = BackupIconTint,
            onClick = onExport,
        )
        Spacer(Modifier.width(6.dp))
        BackupIconButton(
            icon = AppIcons.Delete,
            contentDescription = stringResource(R.string.delete),
            background = BackupIconSurface,
            tint = BackupIconTint,
            onClick = onDelete,
        )
    }
}

@Composable
private fun BackupIconButton(
    icon: ImageVector,
    contentDescription: String,
    background: Color,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun BackupSelectorDialog(
    initialCustom: Boolean,
    initialPlatform: Boolean,
    initialFavorites: Boolean,
    initialSettings: Boolean,
    initialSources: Boolean,
    counts: BackupCategoryCounts,
    onDismiss: () -> Unit,
    onConfirm: (Boolean, Boolean, Boolean, Boolean, Boolean) -> Unit,
) {
    var custom by remember { mutableStateOf(initialCustom) }
    var platform by remember { mutableStateOf(initialPlatform) }
    var favorites by remember { mutableStateOf(initialFavorites) }
    var settings by remember { mutableStateOf(initialSettings) }
    var sources by remember { mutableStateOf(initialSources) }
    val items = listOf(
        Triple("设置", "${counts.settings} 项", settings) to { v: Boolean -> settings = v },
        Triple("音源", "${counts.sources} 个", sources) to { v: Boolean -> sources = v },
        Triple("自建歌单", "${counts.customPlaylists} 个", custom) to { v: Boolean -> custom = v },
        Triple("平台歌单", "${counts.platformPlaylists} 个", platform) to { v: Boolean -> platform = v },
        Triple("我的喜欢", "歌曲 ${counts.favorites} · 歌单 ${counts.favoritePlaylists}", favorites) to { v: Boolean -> favorites = v },
    )
    val selectedCount = listOf(custom, platform, favorites, settings, sources).count { it }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("备份选择器", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = BackupTextPrimary)
                Text("已选 $selectedCount/${items.size}", fontSize = 14.sp, color = Brand)
            }
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(thickness = 1.dp, color = BackupCardBorder)
            items.forEach { (entry, toggle) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { toggle(!entry.third) }
                        .padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(entry.first, fontSize = 14.sp, color = BackupTextPrimary, modifier = Modifier.weight(1f))
                    Text(entry.second, fontSize = 12.sp, color = BackupTextSecondary)
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(if (entry.third) Brand else Color(0xFFD9DEE6)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (entry.third) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = BackupCardBorder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "确认",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = Brand,
                    modifier = Modifier.clickable { onConfirm(custom, platform, favorites, settings, sources) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text(
                        "全不选",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Brand,
                        modifier = Modifier.clickable {
                            custom = false; platform = false; favorites = false; settings = false; sources = false
                        },
                    )
                    Text(
                        "全选",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Brand,
                        modifier = Modifier.clickable {
                            custom = true; platform = true; favorites = true; settings = true; sources = true
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WebDavSettingsDialog(onDismiss: () -> Unit, onBackup: () -> Unit) {
    val context = LocalContext.current
    var savedUrl by remember { mutableStateOf(BackupSettings.webdavUrl(context)) }
    var savedUsername by remember { mutableStateOf(BackupSettings.webdavUsername(context)) }
    var savedPassword by remember { mutableStateOf(BackupSettings.webdavPassword(context)) }
    var url by remember { mutableStateOf(savedUrl) }
    var username by remember { mutableStateOf(savedUsername) }
    var password by remember { mutableStateOf(savedPassword) }
    var showPassword by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // 与 ClashMetaForAndroid 一致：配置有改动时主按钮为「保存」，无改动时为「备份」
    val isDirty = url.trim() != savedUrl || username.trim() != savedUsername || password != savedPassword

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("WebDAV 设置", fontSize = 20.sp, color = BackupTextPrimary)
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = BackupTextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WebDavField(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = "WebDAV 服务器地址 http(s)://",
                    keyboardType = KeyboardType.Uri,
                )
                WebDavField(
                    value = username,
                    onValueChange = { username = it },
                    placeholder = "用户名",
                )
                WebDavField(
                    value = password,
                    onValueChange = { password = it },
                    placeholder = "密码",
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Icon(
                            if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                            tint = BackupTextSecondary,
                            modifier = Modifier
                                .size(24.dp)
                                .clickable { showPassword = !showPassword },
                        )
                    },
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Brand)
                        .clickable {
                            val currentUrl = url.trim()
                            val currentUsername = username.trim()
                            val currentPassword = password
                            if (!WebDavClient.isConfigured(currentUrl, currentUsername, currentPassword)) {
                                Toast.makeText(context, "未配置", Toast.LENGTH_SHORT).show()
                                return@clickable
                            }
                            val wasDirty = isDirty
                            BackupSettings.setWebdav(context, currentUrl, currentUsername, currentPassword)
                            savedUrl = currentUrl
                            savedUsername = currentUsername
                            savedPassword = currentPassword
                            if (wasDirty) {
                                Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
                            } else {
                                onDismiss()
                                onBackup()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (isDirty) "保存" else "备份",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .border(1.dp, Brand, RoundedCornerShape(4.dp))
                        .clickable {
                            if (testing) return@clickable
                            val currentUrl = url.trim()
                            val currentUsername = username.trim()
                            val currentPassword = password
                            // 测试使用当前输入内容，但不隐式保存
                            if (!WebDavClient.isConfigured(currentUrl, currentUsername, currentPassword)) {
                                Toast.makeText(context, "未配置", Toast.LENGTH_SHORT).show()
                                return@clickable
                            }
                            testing = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    WebDavClient(currentUrl, currentUsername, currentPassword)
                                        .checkConnectionDetailed()
                                }
                                testing = false
                                val message = if (result.success) {
                                    "连接成功"
                                } else {
                                    "连接失败（${result.detail}）"
                                }
                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (testing) "测试中..." else "连接测试",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Brand,
                    )
                }
            }
        }
    }
}

@Composable
private fun WebDavField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, fontSize = 14.sp, color = BackupTextSecondary) },
        singleLine = true,
        shape = RoundedCornerShape(4.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        trailingIcon = trailingIcon,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = BackupTextPrimary,
            unfocusedTextColor = BackupTextPrimary,
            focusedBorderColor = Brand,
            unfocusedBorderColor = BackupTextSecondary,
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
        ),
    )
}

private fun exportBackupFile(context: android.content.Context, file: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "导出备份"))
    }.onFailure {
        Toast.makeText(context, "导出失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
    }
}

private fun formatDateTime(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

private suspend fun listWebdavBackups(context: android.content.Context): List<BackupFileInfo> =
    withContext(Dispatchers.IO) {
        val url = BackupSettings.webdavUrl(context).trim()
        val username = BackupSettings.webdavUsername(context).trim()
        val password = BackupSettings.webdavPassword(context)
        require(WebDavClient.isConfigured(url, username, password)) { "未配置 WebDAV" }
        val client = WebDavClient(url, username, password)
        client.list()
            .map { remote ->
                BackupFileInfo(
                    file = File(WebDavClient.BACKUP_DIR, remote.name),
                    createdAt = parseWebdavTime(remote.modified, remote.name),
                    size = remote.size,
                )
            }
            .sortedByDescending { it.createdAt }
    }

private suspend fun uploadWebdavBackup(context: android.content.Context): Result<String> =
    withContext(Dispatchers.IO) {
        runCatching {
            val url = BackupSettings.webdavUrl(context).trim()
            val username = BackupSettings.webdavUsername(context).trim()
            val password = BackupSettings.webdavPassword(context)
            require(WebDavClient.isConfigured(url, username, password)) { "未配置 WebDAV" }
            val created = BackupManager.createBackup(
                context,
                includeCustom = BackupSettings.scopeCustom(context),
                includePlatform = BackupSettings.scopePlatform(context),
                includeFavorites = BackupSettings.scopeFavorites(context),
                includeSettings = BackupSettings.scopeSettings(context),
                includeSources = BackupSettings.scopeSources(context),
            ) ?: throw IllegalStateException("创建备份失败")
            val client = WebDavClient(url, username, password)
            client.ensureDirectory(WebDavClient.BACKUP_DIR)
            val result = client.upload("${WebDavClient.BACKUP_DIR}/${created.name}", created)
            if (!result.success) throw IllegalStateException("上传失败（${result.detail}）")
            created.name
        }
    }

private suspend fun downloadWebdavBackup(context: android.content.Context, name: String): Result<File> =
    withContext(Dispatchers.IO) {
        runCatching {
            val url = BackupSettings.webdavUrl(context).trim()
            val username = BackupSettings.webdavUsername(context).trim()
            val password = BackupSettings.webdavPassword(context)
            require(WebDavClient.isConfigured(url, username, password)) { "未配置 WebDAV" }
            val target = File(context.cacheDir, "webdav_$name")
            val ok = WebDavClient(url, username, password)
                .download("${WebDavClient.BACKUP_DIR}/$name", target)
            require(ok) { "下载失败" }
            target
        }
    }

private suspend fun deleteWebdavBackup(context: android.content.Context, name: String): Result<Unit> =
    withContext(Dispatchers.IO) {
        runCatching {
            val url = BackupSettings.webdavUrl(context).trim()
            val username = BackupSettings.webdavUsername(context).trim()
            val password = BackupSettings.webdavPassword(context)
            require(WebDavClient.isConfigured(url, username, password)) { "未配置 WebDAV" }
            val ok = WebDavClient(url, username, password)
                .delete("${WebDavClient.BACKUP_DIR}/$name")
            require(ok) { "删除失败" }
        }
    }

/** 优先用备份文件名中的本地时间戳，其次解析 WebDAV getlastmodified（HTTP date）。 */
private fun parseWebdavTime(modified: String, name: String): Long {
    val stamp = Regex("\\d{8}_\\d{6}").find(name)?.value
    if (stamp != null) {
        runCatching {
            val sdf = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
            sdf.isLenient = false
            sdf.parse(stamp)?.let { return it.time }
        }
    }
    if (modified.isNotBlank()) {
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
            "EEE, dd-MMM-yy HH:mm:ss 'GMT'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
        )
        for (pattern in formats) {
            runCatching {
                val sdf = SimpleDateFormat(pattern, Locale.US)
                sdf.timeZone = java.util.TimeZone.getTimeZone("GMT")
                sdf.parse(modified.trim())?.let { return it.time }
            }
        }
    }
    return 0L
}

/** 备份记录标题只显示文件名中 backup 之后的部分（如 20261224_003000.json）。 */
private fun displayBackupRecordName(name: String): String {
    val index = name.lowercase(Locale.getDefault()).indexOf("backup")
    return if (index >= 0) name.substring(index + "backup".length).trimStart('_', '-') else name
}

private fun formatRelativeTime(timestamp: Long): String {
    val diff = System.currentTimeMillis() - timestamp
    if (diff < 0L) return "刚刚"
    val minutes = diff / 60_000L
    if (minutes < 1L) return "刚刚"
    if (minutes < 60L) return "$minutes 分钟前"
    val hours = minutes / 60L
    if (hours < 24L) return "$hours 小时前"
    val days = hours / 24L
    if (days < 30L) return "$days 天前"
    return formatDateTime(timestamp)
}
