package com.cerulite.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.ui.theme.BorderMuted
import com.cerulite.music.ui.theme.Brand

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerLyricSettingsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = MaterialTheme.colorScheme
    var lyricSize by remember { mutableFloatStateOf(PlayerSettings.playerLyricSize(context)) }
    var translationSize by remember { mutableFloatStateOf(PlayerSettings.playerTranslationSize(context)) }
    var delay by remember { mutableFloatStateOf(PlayerSettings.playerLyricDelay(context)) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = colors.onSurface)
                }
                Text(
                    text = "歌词设置",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                CapsuleTextButton(onClick = {
                    PlayerSettings.setPlayerLyricSize(context, PlayerSettings.DEFAULT_PLAYER_LYRIC_SIZE)
                    PlayerSettings.setPlayerTranslationSize(context, PlayerSettings.DEFAULT_PLAYER_TRANSLATION_SIZE)
                    PlayerSettings.setPlayerLyricDelay(context, PlayerSettings.DEFAULT_PLAYER_LYRIC_DELAY)
                    lyricSize = PlayerSettings.DEFAULT_PLAYER_LYRIC_SIZE
                    translationSize = PlayerSettings.DEFAULT_PLAYER_TRANSLATION_SIZE
                    delay = PlayerSettings.DEFAULT_PLAYER_LYRIC_DELAY
                }) {
                    Text("恢复默认", fontSize = 13.sp, color = Brand)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = null, tint = colors.onSurface)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .background(colors.surfaceContainer, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LyricSlider(
                    title = "普通歌词大小",
                    value = lyricSize,
                    range = 10f..30f,
                    label = { it.toInt().toString() },
                ) {
                    lyricSize = it
                    PlayerSettings.setPlayerLyricSize(context, it)
                }
                LyricSlider(
                    title = "翻译歌词大小",
                    value = translationSize,
                    range = 12f..24f,
                    label = { it.toInt().toString() },
                ) {
                    translationSize = it
                    PlayerSettings.setPlayerTranslationSize(context, it)
                }
                LyricSlider(
                    title = "歌词延迟校准",
                    value = delay,
                    range = -2f..2f,
                    label = { if (it >= 0) "+${"%.2f".format(it)}s" else "${"%.2f".format(it)}s" },
                ) {
                    delay = it
                    PlayerSettings.setPlayerLyricDelay(context, it)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("延后", fontSize = 11.sp, color = colors.onSurfaceVariant)
                    Text("提前", fontSize = 11.sp, color = colors.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun LyricSlider(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    label: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val callback = rememberUpdatedState(onChange)
    val ratio = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    val trackColor = BorderMuted
    val activeColor = Brand.copy(alpha = 0.35f)
    val thumbColor = Brand
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 15.sp, color = colors.onSurface, modifier = Modifier.weight(1f))
            Text(label(value), fontSize = 13.sp, color = Brand, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(2.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.pressed) {
                                val fraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                callback.value(range.start + fraction * (range.endInclusive - range.start))
                                change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        ) {
            val h = size.height
            val trackH = 6.dp.toPx()
            val y = (h - trackH) / 2f
            val thumbR = 11.dp.toPx()
            val thumbX = (ratio * (size.width - thumbR * 2f) + thumbR).coerceIn(thumbR, size.width - thumbR)
            val radius = CornerRadius(3.dp.toPx())
            drawRoundRect(color = trackColor, topLeft = Offset(0f, y), size = Size(size.width, trackH), cornerRadius = radius)
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(0f, y),
                size = Size(thumbX, trackH),
                cornerRadius = radius,
            )
            drawCircle(color = thumbColor, radius = thumbR, center = Offset(thumbX, h / 2f))
        }
    }
}
