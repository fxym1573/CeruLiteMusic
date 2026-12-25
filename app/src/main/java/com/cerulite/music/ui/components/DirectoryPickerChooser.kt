package com.cerulite.music.ui.components

import com.cerulite.music.util.AppToast

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.File

/** 文件访问权限工具：检测与跳转授权界面（供各选目录入口共用）。 */
object FileAccess {
    fun hasAccess(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    fun requestAccess(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            runCatching { context.startActivity(intent) }.onFailure {
                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        } else {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            runCatching { context.startActivity(intent) }.onFailure {
                AppToast.show(context, "请到系统设置中授予文件访问权限", AppToast.LONG)
            }
        }
    }

    /** SAF tree/document Uri -> 绝对路径。 */
    fun uriToPath(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: return null
        val parts = docId.split(":", limit = 2)
        if (parts.size < 2) return null
        val relative = Uri.decode(parts[1])
        return when (parts[0]) {
            "primary" -> File(Environment.getExternalStorageDirectory(), relative).absolutePath
            "raw" -> if (relative.startsWith("/")) relative else File("/storage", relative).absolutePath
            else -> null
        }
    }

    /** 绝对路径 -> SAF tree Uri（externalstorage provider）。 */
    fun pathToTreeUri(path: String): Uri? {
        val p = path.trimEnd('/')
        val primaryRoot = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        val documentId = when {
            p == primaryRoot -> "primary:"
            p.startsWith("$primaryRoot/") -> "primary:" + p.removePrefix("$primaryRoot/")
            else -> {
                val match = Regex("^/storage/([^/]+)/(.*)$").find(p) ?: return null
                "${match.groupValues[1]}:${match.groupValues[2]}"
            }
        }
        return runCatching {
            DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", documentId)
        }.getOrNull()
    }
}

enum class PickerTarget { DIRECTORY, FILE }

/** 统一的选择结果：系统浏览器给 uri，应用内浏览器给 path，二者至少有一个。 */
data class PickerResult(val uri: Uri?, val path: String?)

class DirectoryPickerController {
    var requestId by mutableIntStateOf(0)
        private set

    fun pick() { requestId++ }
}

@Composable
fun rememberDirectoryPickerController(): DirectoryPickerController = remember { DirectoryPickerController() }

/**
 * 公共选目录/选文件组件：先弹「系统文件浏览器 / 应用内浏览器」选择框。
 * 选应用内时检测文件访问权限，未授权跳转授权界面，授权返回后自动打开应用内浏览器。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectoryPickerChooser(
    controller: DirectoryPickerController,
    target: PickerTarget = PickerTarget.DIRECTORY,
    initialPath: String = "/storage/emulated/0",
    onResult: (PickerResult) -> Unit,
) {
    val context = LocalContext.current
    var showChoice by remember { mutableStateOf(false) }
    var showInApp by remember { mutableStateOf(false) }
    var pendingInApp by remember { mutableStateOf(false) }
    var hasAccess by remember { mutableStateOf(FileAccess.hasAccess(context)) }

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            onResult(PickerResult(uri = uri, path = null))
        }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onResult(PickerResult(uri = uri, path = null))
    }

    fun refreshAccess() { hasAccess = FileAccess.hasAccess(context) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshAccess()
        if (pendingInApp && hasAccess) {
            pendingInApp = false
            showInApp = true
        }
    }

    LaunchedEffect(controller.requestId) {
        if (controller.requestId > 0) {
            refreshAccess()
            showChoice = true
        }
    }

    if (showChoice) {
        Dialog(
            onDismissRequest = { showChoice = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.White,
                modifier = Modifier.width(IntrinsicSize.Max),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (target == PickerTarget.FILE) "选择文件方式" else "选择目录方式",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF1F2329),
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clickable { showChoice = false },
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "关闭",
                                tint = Color(0xFF8F959E),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                showChoice = false
                                if (target == PickerTarget.DIRECTORY) treeLauncher.launch(null)
                                else fileLauncher.launch("*/*")
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                        ) { Text("系统文件浏览器", fontSize = 13.sp) }
                        OutlinedButton(
                            onClick = {
                                showChoice = false
                                refreshAccess()
                                if (hasAccess) {
                                    showInApp = true
                                } else {
                                    pendingInApp = true
                                    FileAccess.requestAccess(context)
                                }
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF1F2329)),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD5D9DE)),
                        ) { Text("应用内浏览器", fontSize = 13.sp) }
                    }
                }
            }
        }
    }

    if (showInApp) {
        Dialog(
            onDismissRequest = { showInApp = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(modifier = Modifier.fillMaxSize()) {
                DirectoryPickerScreen(
                    initialPath = initialPath,
                    allowFile = target == PickerTarget.FILE,
                    onBack = { showInApp = false },
                    onSelect = { path ->
                        showInApp = false
                        onResult(PickerResult(uri = null, path = path))
                    },
                )
            }
        }
    }
}
