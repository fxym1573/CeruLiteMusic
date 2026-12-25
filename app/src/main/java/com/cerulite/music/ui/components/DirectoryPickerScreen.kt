package com.cerulite.music.ui.components

import com.cerulite.music.util.AppToast

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.File

private val PickerGreen = Color(0xFF4CAF50)
private val PickerText = Color(0xFF1F2329)
private val PickerSecondary = Color(0xFF8F959E)
private val PickerBorder = Color(0xFFE5E7EB)
private val PickerFolder = Color(0xFFFFB300)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectoryPickerScreen(
    initialPath: String,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
    allowFile: Boolean = false,
) {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(FileAccess.hasAccess(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    var currentDir by remember {
        mutableStateOf(
            File(initialPath).takeIf { it.exists() && it.isDirectory }
                ?: File("/storage/emulated/0").takeIf { it.exists() }
                ?: Environment.getExternalStorageDirectory(),
        )
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasAccess = FileAccess.hasAccess(context)
        refresh++
    }

    val entries = remember(currentDir, refresh, hasAccess, allowFile) {
        if (!hasAccess) {
            emptyList()
        } else {
            runCatching {
                currentDir.listFiles { file -> allowFile || file.isDirectory }
                    ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                    ?: emptyList()
            }.getOrDefault(emptyList())
        }
    }

    fun selectCurrent() {
        if (!hasAccess) {
            AppToast.show(context, "请先授予文件访问权限", AppToast.SHORT)
            return
        }
        onSelect(currentDir.absolutePath)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (allowFile) "选择文件" else "选择文件夹",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = PickerText,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭", tint = PickerText)
                    }
                },
                actions = {
                    IconButton(onClick = { selectCurrent() }) {
                        Icon(Icons.Filled.Check, contentDescription = "确认", tint = PickerGreen)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White),
            )
        },
        containerColor = Color.White,
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { currentDir.parentFile?.let { currentDir = it } }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "上级目录", tint = PickerSecondary)
                Spacer(Modifier.width(8.dp))
                Text(
                    com.cerulite.music.util.displayStoragePath(currentDir.absolutePath),
                    fontSize = 16.sp,
                    color = PickerSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(color = PickerBorder)

            if (!hasAccess) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFF8FAFC)),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("需要文件访问权限", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = PickerText)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "要浏览手机存储目录，请授予“所有文件访问权限”。",
                            fontSize = 13.sp,
                            color = PickerSecondary,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { FileAccess.requestAccess(context) },
                            colors = ButtonDefaults.buttonColors(containerColor = PickerGreen),
                        ) {
                            Text("授予权限", color = Color.White)
                        }
                    }
                }
                return@Column
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "当前位置: ${com.cerulite.music.util.displayStoragePath(currentDir.absolutePath)}",
                    fontSize = 14.sp,
                    color = PickerSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(12.dp))
                Button(
                    onClick = { selectCurrent() },
                    colors = ButtonDefaults.buttonColors(containerColor = PickerGreen),
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(if (allowFile) "选择当前目录" else "选择此文件夹", fontSize = 13.sp, color = Color.White)
                }
            }
            HorizontalDivider(color = PickerBorder)

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(entries, key = { it.absolutePath }) { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (entry.isDirectory) {
                                    currentDir = entry
                                } else {
                                    onSelect(entry.absolutePath)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (entry.isDirectory) {
                            Icon(Icons.Filled.Folder, contentDescription = null, tint = PickerFolder)
                        } else {
                            Icon(Icons.Filled.Description, contentDescription = null, tint = PickerSecondary)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            entry.name,
                            fontSize = 16.sp,
                            color = PickerText,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (entry.isDirectory) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = PickerSecondary)
                        }
                    }
                    HorizontalDivider(color = PickerBorder)
                }
            }
        }
    }
}
