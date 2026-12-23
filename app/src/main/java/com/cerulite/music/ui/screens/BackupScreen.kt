package com.cerulite.music.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudUpload
import com.cerulite.music.ui.theme.AppIcons
import com.cerulite.music.ui.theme.Brand
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.BackupFileInfo
import com.cerulite.music.data.BackupManager
import com.cerulite.music.data.BackupSettings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settingsVersion by BackupSettings.updated.observeAsState(0)
    val backupVersion by BackupManager.changed.observeAsState(0)
    val autoEnabled = remember(settingsVersion) { BackupSettings.isAutoEnabled(context) }
    val intervalDays = remember(settingsVersion) { BackupSettings.intervalDays(context) }
    val lastAuto = remember(settingsVersion) { BackupSettings.lastAutoBackupAt(context) }
    val path = remember(settingsVersion) { BackupSettings.path(context) }
    val counts = remember(backupVersion) { BackupManager.categoryCounts(context) }
    val backupCount = remember(backupVersion) { BackupManager.listBackups(context).size }
    val scopeCustom = remember(settingsVersion) { BackupSettings.scopeCustom(context) }
    val scopePlatform = remember(settingsVersion) { BackupSettings.scopePlatform(context) }
    val scopeFavorites = remember(settingsVersion) { BackupSettings.scopeFavorites(context) }

    var showBackupNow by remember { mutableStateOf(false) }
    var showPathDialog by remember { mutableStateOf(false) }
    var showFiles by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<File?>(null) }
    var showImportConfirm by remember { mutableStateOf(false) }
    var replaceOnImport by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val temp = File(context.cacheDir, "import_backup_${System.currentTimeMillis()}.json")
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
        }.onSuccess { pendingImport = temp; showImportConfirm = true }
            .onFailure { Toast.makeText(context, "读取备份文件失败", Toast.LENGTH_SHORT).show() }
    }

    LaunchedEffect(Unit) {
        if (BackupSettings.shouldAutoBackup(context)) {
            BackupManager.createBackup(
                context,
                includeCustom = BackupSettings.scopeCustom(context),
                includePlatform = BackupSettings.scopePlatform(context),
                includeFavorites = BackupSettings.scopeFavorites(context),
                auto = true,
            )
        }
    }

    if (showFiles) {
        BackupFilesScreen(
            onBack = { showFiles = false },
            onImportClick = { importLauncher.launch("*/*") },
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = com.cerulite.music.ui.MiniPlayerHeight),
    ) {
        BackupTopBar(onBack = onBack, title = stringResource(R.string.backup_title))

        Spacer(Modifier.height(8.dp))

        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF8EE)),
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Color.White),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = Color(0xFFB8833C), modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(if (autoEnabled) R.string.backup_auto_on else R.string.backup_auto_off),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2B2B2B),
                        )
                        Text(
                            text = stringResource(R.string.backup_auto_desc),
                            fontSize = 12.sp,
                            color = Color(0xFF8C8377),
                        )
                    }
                    Switch(
                        checked = autoEnabled,
                        onCheckedChange = { BackupSettings.setAutoEnabled(context, it) },
                    )
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.backup_auto_cycle),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF4A453F),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFEFE8DD)),
                ) {
                    val cycles = listOf(
                        BackupSettings.INTERVAL_DAILY to R.string.backup_cycle_daily,
                        BackupSettings.INTERVAL_3_DAYS to R.string.backup_cycle_3,
                        BackupSettings.INTERVAL_7_DAYS to R.string.backup_cycle_7,
                    )
                    cycles.forEach { (days, labelRes) ->
                        val selected = intervalDays == days
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .padding(3.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color.White else Color.Transparent)
                                .clickable { BackupSettings.setIntervalDays(context, days) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) Color(0xFF2E9E63) else Color(0xFF8C8377),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.75f)),
                ) {
                    BackupStat(
                        label = stringResource(R.string.backup_recent),
                        value = if (lastAuto > 0L) formatDateTime(lastAuto) else stringResource(R.string.backup_never),
                        modifier = Modifier.weight(1f),
                    )
                    Box(Modifier.width(1.dp).height(44.dp).background(Color(0xFFE8E0D4)))
                    BackupStat(
                        label = stringResource(R.string.backup_count),
                        value = stringResource(R.string.backup_count_value, backupCount),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.padding(horizontal = 16.dp).clickable { showPathDialog = true },
        ) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFFE7F5EC)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Folder, contentDescription = null, tint = Color(0xFF3AA76D), modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.backup_path), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(com.cerulite.music.util.displayStoragePath(path), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color(0xFF9AA1AB))
            }
        }

        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.backup_operations), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.backup_operations_hint),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFF3D7BF0), Color(0xFF2FC6B8))))
                        .clickable { showBackupNow = true },
                ) {
                    Row(modifier = Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.CloudUpload, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.backup_now), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(stringResource(R.string.backup_now_hint), fontSize = 11.sp, color = Color.White.copy(alpha = 0.85f))
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White)
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row {
                    BackupOperationCard(
                        icon = Icons.Filled.Folder,
                        title = stringResource(R.string.backup_view),
                        subtitle = stringResource(R.string.backup_files_count, backupCount),
                        background = Color(0xFFE8F0FF),
                        tint = Color(0xFF5B8FF9),
                        modifier = Modifier.weight(1f),
                        onClick = { showFiles = true },
                    )
                    Spacer(Modifier.width(12.dp))
                    BackupOperationCard(
                        icon = Icons.Filled.CloudUpload,
                        title = stringResource(R.string.backup_import),
                        subtitle = stringResource(R.string.backup_import_hint),
                        background = Color(0xFFFFF0DC),
                        tint = Color(0xFFE0A23C),
                        modifier = Modifier.weight(1f),
                        onClick = { importLauncher.launch("*/*") },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.backup_scope), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text(
                        stringResource(R.string.backup_scope_all),
                        fontSize = 11.sp,
                        color = Color(0xFF2E9E63),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFFE7F5EC)).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Text(stringResource(R.string.backup_scope_hint), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))

                ScopeRow(
                    icon = Icons.AutoMirrored.Filled.List,
                    title = stringResource(R.string.backup_scope_custom),
                    count = "${counts.customPlaylists} 个",
                    checked = scopeCustom,
                    background = Color(0xFFE7F5EC),
                    tint = Color(0xFF3AA76D),
                    onToggle = { BackupSettings.setScopeCustom(context, !scopeCustom) },
                )
                ScopeRow(
                    icon = Icons.Filled.MusicNote,
                    title = stringResource(R.string.backup_scope_platform),
                    count = "${counts.platformPlaylists} 个",
                    checked = scopePlatform,
                    background = Color(0xFFE7F5EC),
                    tint = Color(0xFF3AA76D),
                    onToggle = { BackupSettings.setScopePlatform(context, !scopePlatform) },
                )
                ScopeRow(
                    icon = Icons.Filled.Favorite,
                    title = stringResource(R.string.backup_scope_favorites),
                    count = stringResource(R.string.backup_favorites_summary, counts.favorites),
                    checked = scopeFavorites,
                    background = Color(0xFFE7F5EC),
                    tint = Color(0xFF3AA76D),
                    onToggle = { BackupSettings.setScopeFavorites(context, !scopeFavorites) },
                )
            }
        }

        Row(modifier = Modifier.padding(20.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Info, contentDescription = null, tint = Color(0xFF9AA1AB), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.backup_note),
                fontSize = 11.sp,
                color = Color(0xFF8B939D),
            )
        }
    }

    if (showBackupNow) {
        BackupNowDialog(
            initialCustom = scopeCustom,
            initialPlatform = scopePlatform,
            initialFavorites = scopeFavorites,
            onDismiss = { showBackupNow = false },
            onConfirm = { custom, platform, favorites ->
                val file = BackupManager.createBackup(context, custom, platform, favorites)
                if (file != null) {
                    Toast.makeText(context, context.getString(R.string.backup_saved, com.cerulite.music.util.displayStoragePath(file.absolutePath)), Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(context, context.getString(R.string.backup_failed), Toast.LENGTH_LONG).show()
                }
                showBackupNow = false
            },
        )
    }

    if (showPathDialog) {
        BackupPathDialog(
            current = path,
            onDismiss = { showPathDialog = false },
            onConfirm = { BackupSettings.setPath(context, it); showPathDialog = false },
        )
    }

    val importFile = pendingImport
    if (showImportConfirm && importFile != null) {
        AlertDialog(
            onDismissRequest = { showImportConfirm = false },
            title = { Text(stringResource(R.string.backup_import)) },
            text = {
                Column {
                    Text(stringResource(R.string.backup_import_confirm))
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = replaceOnImport, onCheckedChange = { replaceOnImport = it })
                        Text(stringResource(R.string.backup_replace), fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val result = BackupManager.restore(context, importFile, replaceOnImport)
                    val message = result.fold(
                        onSuccess = { context.getString(R.string.backup_imported, it) },
                        onFailure = { "导入失败：${it.message ?: "未知错误"}" },
                    )
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    showImportConfirm = false
                    pendingImport = null
                }) { Text(stringResource(R.string.backup_import)) }
            },
            dismissButton = { TextButton(onClick = { showImportConfirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun BackupTopBar(onBack: () -> Unit, title: String) {
    Row(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
        }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
private fun BackupStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, fontSize = 11.sp, color = Color(0xFF8C8377))
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF3A3631))
    }
}

@Composable
private fun BackupOperationCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    background: Color,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(120.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .clickable { onClick() }
            .padding(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.align(Alignment.TopEnd),
        )
        Column(modifier = Modifier.align(Alignment.BottomStart)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2B2B2B))
            Spacer(Modifier.height(4.dp))
            Text(subtitle, fontSize = 11.sp, color = Color(0xFF7A838E))
        }
    }
}

@Composable
private fun ScopeRow(
    icon: ImageVector,
    title: String,
    count: String,
    checked: Boolean,
    background: Color,
    tint: Color,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(background),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(title, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(count, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (checked) Color(0xFF35B36B) else Color(0xFFD9DEE6)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun BackupNowDialog(
    initialCustom: Boolean,
    initialPlatform: Boolean,
    initialFavorites: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Boolean, Boolean, Boolean) -> Unit,
) {
    var custom by remember { mutableStateOf(initialCustom) }
    var platform by remember { mutableStateOf(initialPlatform) }
    var favorites by remember { mutableStateOf(initialFavorites) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_now)) },
        text = {
            Column {
                BackupCheckRow(stringResource(R.string.backup_scope_custom), custom) { custom = it }
                BackupCheckRow(stringResource(R.string.backup_scope_platform), platform) { platform = it }
                BackupCheckRow(stringResource(R.string.backup_scope_favorites), favorites) { favorites = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(custom, platform, favorites) }) { Text(stringResource(R.string.backup_now)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun BackupCheckRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, fontSize = 14.sp)
    }
}

@Composable
private fun BackupPathDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var draft by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_path)) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text(stringResource(R.string.backup_path_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(draft) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun BackupFilesScreen(onBack: () -> Unit, onImportClick: () -> Unit) {
    val context = LocalContext.current
    val version by BackupManager.changed.observeAsState(0)
    val files = remember(version) { BackupManager.listBackups(context) }
    var pendingDelete by remember { mutableStateOf<BackupFileInfo?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        BackupTopBar(onBack = onBack, title = stringResource(R.string.backup_view))
        if (files.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.backup_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(files, key = { it.file.absolutePath }) { info ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onImportClick() }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFFE8F0FF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Folder, contentDescription = null, tint = Color(0xFF5B8FF9), modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(info.file.name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            stringResource(R.string.backup_file_time, formatDateTime(info.createdAt)),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { pendingDelete = info }) {
                        Icon(AppIcons.Delete, contentDescription = stringResource(R.string.delete), tint = Brand)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }

    val deleteTarget = pendingDelete
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.delete)) },
            text = { Text(stringResource(R.string.backup_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    BackupManager.delete(deleteTarget.file)
                    pendingDelete = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun formatDateTime(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
