package com.cerulite.music.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** 品牌主色：温润翡翠绿，在浅色与深色背景上都保持辨识度 */
val Brand = Color(0xFF10B981)
val BrandDark = Color(0xFF059669)
val BrandLight = Color(0xFF6EE7B7)
val BrandDeep = Color(0xFF065F46)

/** 辅助色：用于榜单、标签、评分等需要视觉分层的场景 */
val AccentCyan = Color(0xFF22D3EE)
val AccentGold = Color(0xFFFBBF24)
val AccentRose = Color(0xFFFB7185)

/** 通用中性色：设置页、对话框的文字与描边 */
val Ink = Color(0xFF1C1E21)
val InkSoft = Color(0xFF1E293B)
val InkMuted = Color(0xFF9AA1AB)
val InkSubtle = Color(0xFF64748B)
val SurfaceMuted = Color(0xFFF8FAFC)
val BorderMuted = Color(0xFFE2E8F0)
val BorderSoft = Color(0xFFD9D9D9)
val DialogGray = Color(0xFFF5F6FA)

/** 音源插件卡片语义色 */
val PluginPurple = Color(0xFF8A6FE8)
val PluginPurpleBg = Color(0xFFF0ECFF)
val PluginPurpleCard = Color(0xFFF3EFFF)
val PluginPurpleIconBg = Color(0xFFE2D9FF)
val PluginGreen = Color(0xFF3FB89A)
val PluginGreenBg = Color(0xFFE4F7F1)
val PluginGreenStatus = Color(0xFF279A61)
val StatusGreen = Color(0xFF279A61)
val StatusGreenBg = Color(0xFFE4F7EE)
val PluginOrange = Color(0xFFF0A23C)
val PluginOrangeBg = Color(0xFFFFF3E0)
val DotOrange = Color(0xFFFFA726)
val DotRed = Color(0xFFE85B5B)

/** 网络导入 / 下载音质配色 */
val ImportBlue = Color(0xFF5B8FF9)
val ImportBlueBg = Color(0xFFE8F0FF)
val ImportBlueSelectedBg = Color(0xFFEAF2FF)
val QualityBlue = Color(0xFF5B9BD5)
val QualitySelectedBg = Color(0xFFC9E2F5)
val QualityNormalBg = Color(0xFFF2F2F2)

/** 设置页渐变背景与日志颜色 */
val SettingsGradientTop = Color(0xFFFAF7FF)
val SettingsGradientMid = Color(0xFFF3F0FA)
val SettingsGradientBottom = Color(0xFFF0F8F4)
val SettingsDivider = Color(0xFFE8EAED)
val LogTextMuted = Color(0xFF9AA1AB)

private val LightColors = lightColorScheme(
    primary = Color(0xFF00876A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC8F2E3),
    onPrimaryContainer = Color(0xFF003B2C),
    secondary = Color(0xFF137A70),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC6EDE7),
    onSecondaryContainer = Color(0xFF063B36),
    tertiary = Color(0xFF8A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE3A8),
    onTertiaryContainer = Color(0xFF2E1D00),
    background = Color(0xFFF5F8F6),
    onBackground = Color(0xFF111A16),
    surface = Color.White,
    onSurface = Color(0xFF111A16),
    surfaceVariant = Color(0xFFE7EFEA),
    onSurfaceVariant = Color(0xFF596A61),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F8F6),
    surfaceContainer = Color(0xFFEFF4F1),
    surfaceContainerHigh = Color(0xFFE8F0EC),
    surfaceContainerHighest = Color(0xFFE1EAE5),
    outline = Color(0xFF7A8B82),
    outlineVariant = Color(0xFFCDD8D2),
    error = Color(0xFFC53737),
    onError = Color.White,
    errorContainer = Color(0xFFFFDADB),
    onErrorContainer = Color(0xFF410606),
    inverseSurface = Color(0xFF26322C),
    inverseOnSurface = Color(0xFFF0F5F2),
    inversePrimary = Color(0xFF6EE7B7),
    scrim = Color.Black,
    surfaceTint = Color(0xFF00876A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF063224),
    primaryContainer = Color(0xFF0E5C43),
    onPrimaryContainer = Color(0xFFB6F5DB),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF06302C),
    secondaryContainer = Color(0xFF145049),
    onSecondaryContainer = Color(0xFFB4F0E7),
    tertiary = Color(0xFFFCD34D),
    onTertiary = Color(0xFF3A2900),
    tertiaryContainer = Color(0xFF4D3A0B),
    onTertiaryContainer = Color(0xFFFFE9A8),
    background = Color(0xFF0B100E),
    onBackground = Color(0xFFEFF5F1),
    surface = Color(0xFF131A17),
    onSurface = Color(0xFFEFF5F1),
    surfaceVariant = Color(0xFF1F2925),
    onSurfaceVariant = Color(0xFFA6B5AD),
    surfaceContainerLowest = Color(0xFF070A09),
    surfaceContainerLow = Color(0xFF0E1411),
    surfaceContainer = Color(0xFF131A17),
    surfaceContainerHigh = Color(0xFF1B2420),
    surfaceContainerHighest = Color(0xFF243029),
    outline = Color(0xFF3B4A43),
    outlineVariant = Color(0xFF2A3631),
    error = Color(0xFFFF7A7A),
    onError = Color(0xFF3A0808),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFD6D6),
    inverseSurface = Color(0xFFEFF5F1),
    inverseOnSurface = Color(0xFF131A17),
    inversePrimary = Color(0xFF0B7A5A),
    scrim = Color.Black,
    surfaceTint = Color(0xFF34D399),
)

/** 统一的排版层级：紧凑的信息密度 + 清晰的主次关系 */
val AppTypography = Typography(
    displayLarge = TextStyle(fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
    displayMedium = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
    displaySmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    headlineLarge = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

/** 圆润但不过分的圆角体系，贴近主流音乐 App 的质感 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(28.dp),
)

@Composable
fun CeruLiteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (view.context as Activity).window
        val insetsController = WindowCompat.getInsetsController(window, view)
        SideEffect {
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
            window.statusBarColor = colorScheme.background.toArgb()
            window.navigationBarColor = colorScheme.surfaceContainer.toArgb()
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
