package com.cerulite.music.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cerulite.music.ui.components.DirectoryPickerChooser
import com.cerulite.music.ui.components.FileAccess
import com.cerulite.music.ui.components.PickerTarget
import com.cerulite.music.ui.components.rememberDirectoryPickerController
import com.cerulite.music.data.MusicRepository
import androidx.compose.ui.unit.sp
import com.cerulite.music.data.ScanFoldersRepository
import com.cerulite.music.ui.theme.Brand
import java.io.File

private fun folderDisplayName(path: String): String =
    File(path).name.ifBlank { path }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var folders by remember { mutableStateOf(ScanFoldersRepository.load(context)) }

    val folderPicker = rememberDirectoryPickerController()

    fun removeFolder(path: String) {
        ScanFoldersRepository.remove(context, path)
        folders = ScanFoldersRepository.load(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("扫描设置", fontSize = 20.sp, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "本地音乐扫描",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "后台整理会先显示歌曲，再补齐专辑、艺术家和时长",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "后台整理",
                        fontSize = 14.sp,
                        color = Brand,
                    )
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Button(
                onClick = { folderPicker.pick() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Brand),
                contentPadding = PaddingValues(vertical = 16.dp),
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("选择音乐文件夹", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }

            if (folders.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "还没有添加扫描目录",
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(folders.toList(), key = { it }) { path ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.FolderOpen,
                                contentDescription = null,
                                tint = Brand,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = folderDisplayName(path),
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { removeFolder(path) }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    DirectoryPickerChooser(
        controller = folderPicker,
        target = PickerTarget.DIRECTORY,
    ) { result ->
        // 两条入口统一存绝对路径：应用内浏览器直接给 path，系统浏览器给的 tree Uri 转成 path。
        // 应用持有「所有文件访问权限」，按路径扫描，不再依赖 SAF 持久授权。
        val path = result.path ?: result.uri?.let { FileAccess.uriToPath(context, it) }
        if (!path.isNullOrBlank()) {
            ScanFoldersRepository.add(context, path)
            folders = ScanFoldersRepository.load(context)
            MusicRepository.scanAsync(context)
        } else {
            android.widget.Toast.makeText(context, "无法识别所选目录", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
