package com.cerulite.music.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import com.cerulite.music.data.AppStyle
import com.cerulite.music.ui.theme.AppTheme
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val palette = AppTheme.palette
    val styled = palette.style != AppStyle.ORIGINAL
    val bg = if (styled) palette.rootGradient.first() else if (darkTheme) Color(0xFF121212) else Color(0xFFFFFFFF)
    val textPrimary = if (styled) palette.ink else if (darkTheme) Color(0xFFF2F4F7) else Color(0xFF333333)
    val textSecondary = if (styled) palette.inkMuted else if (darkTheme) Color(0xFF9AA1AB) else Color(0xFF666666)
    val textDisabled = if (styled) palette.inkMuted else if (darkTheme) Color(0xFF6B7078) else Color(0xFFCCCCCC)
    val splashBrush = Brush.linearGradient(
        if (styled) palette.splashGradient else listOf(Color(0xFF42D392), Color(0xFF647EFF)),
    )

    var progress by remember { mutableFloatStateOf(0f) }
    var loadingText by remember { mutableStateOf("正在初始化核心服务...") }

    LaunchedEffect(Unit) {
        val stages = listOf(
            0L to "正在初始化核心服务...",
            180L to "读取插件列表...",
            380L to "恢复已启用插件和首页...",
            600L to "恢复上次歌曲和播放进度...",
        )
        val start = System.currentTimeMillis()
        while (progress < 90f) {
            val elapsed = System.currentTimeMillis() - start
            for ((at, label) in stages) {
                if (elapsed >= at) loadingText = label
            }
            progress = (progress + if (progress > 80f) 1.5f else 6f).coerceAtMost(90f)
            delay(100)
        }
        loadingText = "准备就绪"
        val remaining = 900L - (System.currentTimeMillis() - start)
        if (remaining > 0) delay(remaining)
        progress = 100f
        delay(320)
        onFinished()
    }

    val floatTransition = rememberInfiniteTransition(label = "splashFloat")
    val floatX by floatTransition.animateFloat(
        initialValue = 0f,
        targetValue = 20f,
        animationSpec = infiniteRepeatable(tween(2000), RepeatMode.Reverse),
        label = "splashFloatX",
    )
    val floatY by floatTransition.animateFloat(
        initialValue = 0f,
        targetValue = 30f,
        animationSpec = infiniteRepeatable(tween(2000), RepeatMode.Reverse),
        label = "splashFloatY",
    )

    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val logoAlpha by animateFloatAsState(if (visible) 1f else 0.9f, tween(300), label = "logoAlpha")
    val textAlpha by animateFloatAsState(if (visible) 1f else 0f, tween(1000, delayMillis = 200), label = "textAlpha")
    val bottomAlpha by animateFloatAsState(if (visible) 1f else 0f, tween(1000, delayMillis = 400), label = "bottomAlpha")
    val logoOffset by animateFloatAsState(if (visible) 0f else 30f, tween(1000), label = "logoOffset")
    val textOffset by animateFloatAsState(if (visible) 0f else 30f, tween(1000, delayMillis = 200), label = "textOffset")
    val bottomOffset by animateFloatAsState(if (visible) 0f else 30f, tween(1000, delayMillis = 400), label = "bottomOffset")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .systemBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(300.dp)
                .offset(x = (-90 + floatX).dp, y = (-110 + floatY).dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFFA8EDEA), Color(0xFFFED6E3)),
                        start = Offset.Zero,
                        end = Offset.Infinite,
                    ),
                )
                .alpha(if (darkTheme) 0.15f else 0.4f)
                .blur(80.dp),
        )
        Box(
            modifier = Modifier
                .size(260.dp)
                .offset(x = (80 - floatX).dp, y = (140 - floatY).dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFFE0C3FC), Color(0xFF8EC5FC)),
                        start = Offset.Zero,
                        end = Offset.Infinite,
                    ),
                )
                .alpha(if (darkTheme) 0.15f else 0.4f)
                .blur(80.dp),
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(180.dp)
                    .alpha(logoAlpha)
                    .offset(y = logoOffset.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(240.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(Color(0x6642D392), Color(0x0042D392)),
                            ),
                        )
                        .blur(30.dp),
                )
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data("file:///android_asset/logo.svg")
                        .decoderFactory(SvgDecoder.Factory())
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Spacer(Modifier.height(24.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .alpha(textAlpha)
                    .offset(y = textOffset.dp),
            ) {
            Text(
                text = "Ceru Lite",
                fontSize = 38.sp,
                fontWeight = FontWeight.ExtraBold,
                style = TextStyle(
                    brush = splashBrush,
                ),
                textAlign = TextAlign.Center,
                letterSpacing = (-1.5).sp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "纯净 · 极致 · 自由",
                fontSize = 12.sp,
                color = textSecondary,
                textAlign = TextAlign.Center,
                letterSpacing = 3.sp,
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Hi-Res Audio", "Minimalist", "Plugins", "Offline").forEach { label ->
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        color = textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .background(
                                if (darkTheme) Color.White.copy(alpha = 0.08f)
                                else Color.White.copy(alpha = 0.5f),
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 36.dp)
                .alpha(bottomAlpha)
                .offset(y = bottomOffset.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = loadingText, fontSize = 12.sp, color = textSecondary)
                Text(
                    text = "${progress.toInt()}%",
                    fontSize = 12.sp,
                    color = textSecondary,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (darkTheme) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.05f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction = progress / 100f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(splashBrush),
                )
            }
        }

        Text(
            text = "v1.0",
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = textDisabled,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 8.dp)
                .alpha(bottomAlpha),
        )
    }
}
