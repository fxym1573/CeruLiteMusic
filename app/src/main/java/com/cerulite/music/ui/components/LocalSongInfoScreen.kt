package com.cerulite.music.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cerulite.music.data.AudioQualityStore
import com.cerulite.music.data.AudioTagWriter
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.util.TimeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val InfoTextPrimary = Color(0xFF1A1A1A)
private val InfoTextValue = Color(0xFF5A5A5A)
private val InfoTextLabel = Color(0xFF8C8C8C)
private val InfoChevron = Color(0xFFB8B8B8)

private enum class InfoField(val label: String) {
    TITLE("歌曲"),
    ARTIST("歌手"),
    ALBUM("专辑"),
}

/** 本地歌曲「歌曲信息」独立页面：展示封面与完整元数据，点击歌曲/歌手/专辑弹窗编辑，点击封面更换内嵌封面。 */
@Composable
fun LocalSongInfoScreen(
    song: Song,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    var currentSong by remember(song.id) { mutableStateOf(song) }
    var title by remember(song.id) { mutableStateOf(song.title) }
    var artist by remember(song.id) { mutableStateOf(song.artist) }
    var album by remember(song.id) { mutableStateOf(song.album) }
    var coverOverride by remember(song.id) { mutableStateOf<ByteArray?>(null) }
    var editingField by remember { mutableStateOf<InfoField?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val originalCover = rememberSongCover(currentSong)

    fun commit(
        newTitle: String = title,
        newArtist: String = artist,
        newAlbum: String = album,
        newCover: ByteArray? = coverOverride,
        successMessage: String,
    ) {
        if (saving) return
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                AudioTagWriter.update(context, currentSong, newTitle, newArtist, newAlbum, newCover)
            }
            saving = false
            result.onSuccess {
                title = newTitle.trim().ifBlank { currentSong.title }
                artist = newArtist.trim()
                album = newAlbum.trim()
                coverOverride = newCover
                SongRegistry.find(currentSong.id)?.let { currentSong = it }
                Toast.makeText(context, successMessage, Toast.LENGTH_SHORT).show()
                onSaved()
            }.onFailure { error ->
                Toast.makeText(
                    context,
                    "保存失败：${error.message ?: "无法写入音频标签"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (bytes != null && bytes.isNotEmpty()) {
                    commit(newCover = bytes, successMessage = "已更新封面")
                } else {
                    Toast.makeText(context, "读取封面图片失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val quality = AudioQualityStore.peek(currentSong)?.qualityLabel?.takeIf { it.isNotBlank() } ?: "未知"
    val fileSize = remember(currentSong.filePath, currentSong.fileSize) {
        val bytes = if (currentSong.fileSize > 0L) currentSong.fileSize else {
            runCatching { File(currentSong.filePath).length() }.getOrDefault(0L)
        }
        formatFileSize(bytes)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 96.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = InfoTextPrimary,
                modifier = Modifier
                    .size(24.dp)
                    .clickable(onClick = onBack),
            )
            Spacer(Modifier.width(12.dp))
            Text("歌曲信息", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = InfoTextPrimary)
        }

        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .size(150.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { pickCover.launch("image/*") },
        ) {
            CoverImage(uri = coverOverride ?: originalCover, size = 150, radius = 12)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))),
                    ),
                contentAlignment = Alignment.BottomStart,
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("修改封面", fontSize = 12.sp, color = Color.White)
                }
            }
        }

        Spacer(Modifier.height(26.dp))

        InfoEditRow(InfoField.TITLE.label, title) { editingField = InfoField.TITLE }
        InfoEditRow(InfoField.ARTIST.label, artist) { editingField = InfoField.ARTIST }
        InfoEditRow(InfoField.ALBUM.label, album) { editingField = InfoField.ALBUM }

        InfoReadRow("时长", TimeUtils.format(currentSong.durationMs))
        InfoReadRow("音质", quality)
        InfoReadRow("文件大小", fileSize)

        Spacer(Modifier.height(20.dp))
        Text("文件路径", fontSize = 14.sp, color = InfoTextLabel)
        Spacer(Modifier.height(6.dp))
        Text(
            text = currentSong.filePath.ifBlank { currentSong.uri },
            fontSize = 14.sp,
            color = InfoTextValue,
            lineHeight = 21.sp,
        )
    }

    editingField?.let { field ->
        val initial = when (field) {
            InfoField.TITLE -> title
            InfoField.ARTIST -> artist
            InfoField.ALBUM -> album
        }
        SongInfoEditDialog(
            label = field.label,
            initialValue = initial,
            onCancel = { editingField = null },
            onConfirm = { value ->
                editingField = null
                when (field) {
                    InfoField.TITLE -> commit(newTitle = value, successMessage = "已保存歌曲名")
                    InfoField.ARTIST -> commit(newArtist = value, successMessage = "已保存歌手")
                    InfoField.ALBUM -> commit(newAlbum = value, successMessage = "已保存专辑")
                }
            },
        )
    }
}

@Composable
private fun InfoEditRow(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
    ) {
        Text(label, fontSize = 14.sp, color = InfoTextLabel)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = value.ifBlank { "未填写" },
                fontSize = 16.sp,
                color = InfoTextValue,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = InfoChevron,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun InfoReadRow(
    label: String,
    value: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
    ) {
        Text(label, fontSize = 14.sp, color = InfoTextLabel)
        Spacer(Modifier.height(6.dp))
        Text(
            text = value,
            fontSize = 16.sp,
            color = InfoTextValue,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SongInfoEditDialog(
    label: String,
    initialValue: String,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initialValue) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    Dialog(onDismissRequest = onCancel) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color.White,
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(top = 26.dp, bottom = 20.dp),
            ) {
                Text(
                    text = label,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = InfoTextPrimary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(22.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 16.sp, color = InfoTextPrimary),
                            cursorBrush = SolidColor(Brand),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            decorationBox = { innerTextField ->
                                Box {
                                    if (text.isEmpty()) {
                                        Text("请输入$label", fontSize = 16.sp, color = InfoTextLabel)
                                    }
                                    innerTextField()
                                }
                            },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(InfoChevron)
                            .clickable { text = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "清空",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Brand),
                )
                Spacer(Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CapsuleTextButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = InfoTextPrimary),
                    ) {
                        Text("取消", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                    CapsuleTextButton(
                        onClick = { onConfirm(text) },
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = InfoTextPrimary),
                    ) {
                        Text("确认", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val value = bytes.toDouble()
    return when {
        bytes >= 1024L * 1024L * 1024L ->
            String.format(Locale.US, "%.2f GB", value / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L ->
            String.format(Locale.US, "%.1f MB", value / (1024.0 * 1024.0))
        bytes >= 1024L ->
            String.format(Locale.US, "%.1f KB", value / 1024.0)
        else -> "$bytes B"
    }
}
