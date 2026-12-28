package com.cerulite.music.ui.theme

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.cerulite.music.data.AppStyle
import com.cerulite.music.data.AppStyleStore

/** 品牌主色：清爽天蓝色，在浅色与深色背景上都保持辨识度（默认风格） */
private val OriginalBrand = Color(0xFF0EA5E9)
private val VibrantBrand = Color(0xFFE58A9A)
private val GlassBrand = Color(0xFFB8A6FF)
private val OriginalBrandDark = Color(0xFF0284C7)
private val OriginalBrandLight = Color(0xFF7DD3FC)
private val OriginalBrandDeep = Color(0xFF0369A1)

/** 辅助色：用于榜单、标签、评分等需要视觉分层的场景 */
val AccentCyan = Color(0xFF22D3EE)
val AccentGold = Color(0xFFFBBF24)
val AccentRose = Color(0xFFFB7185)

/** 音源插件卡片语义色；浅色底在玻璃拟态风下自动切换为深色磨砂底，避免浅色文字看不清。 */
val PluginPurple = Color(0xFF8A6FE8)
val PluginPurpleBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF2E2652) else Color(0xFFF0ECFF)
val PluginPurpleCard: Color @Composable get() = if (AppTheme.dark) Color(0xFF221F3E) else Color(0xFFF3EFFF)
val PluginPurpleIconBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF352A5C) else Color(0xFFE2D9FF)
val PluginGreen = Color(0xFF3FB89A)
val PluginGreenBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF17362F) else Color(0xFFE4F7F1)
val PluginGreenStatus = Color(0xFF279A61)
val StatusGreen: Color @Composable get() = if (AppTheme.dark) Color(0xFF4ADE80) else Color(0xFF279A61)
val StatusGreenBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF16382C) else Color(0xFFE4F7EE)
val PluginOrange = Color(0xFFF0A23C)
val PluginOrangeBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF3A2B18) else Color(0xFFFFF3E0)
val DotOrange = Color(0xFFFFA726)
val DotRed = Color(0xFFE85B5B)

/** 网络导入 / 下载音质配色 */
val ImportBlue = Color(0xFF5B8FF9)
val ImportBlueBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF202E5A) else Color(0xFFE8F0FF)
val ImportBlueSelectedBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF2B3B70) else Color(0xFFEAF2FF)
val QualityBlue = Color(0xFF5B9BD5)
val QualitySelectedBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF443573) else Color(0xFFC9E2F5)
val QualityNormalBg: Color @Composable get() = if (AppTheme.dark) Color(0xFF201E38) else Color(0xFFF2F2F2)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF075985),
    secondary = Color(0xFF0EA5E9),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF075985),
    tertiary = Color(0xFF8A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE3A8),
    onTertiaryContainer = Color(0xFF2E1D00),
    background = Color(0xFFF5FAFD),
    onBackground = Color(0xFF111A21),
    surface = Color.White,
    onSurface = Color(0xFF111A21),
    surfaceVariant = Color(0xFFE6F1F8),
    onSurfaceVariant = Color(0xFF526A7A),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5FAFD),
    surfaceContainer = Color(0xFFEDF5FA),
    surfaceContainerHigh = Color(0xFFE4EFF6),
    surfaceContainerHighest = Color(0xFFDCE9F2),
    outline = Color(0xFF6D8798),
    outlineVariant = Color(0xFFC6DAE6),
    error = Color(0xFFC53737),
    onError = Color.White,
    errorContainer = Color(0xFFFFDADB),
    onErrorContainer = Color(0xFF410606),
    inverseSurface = Color(0xFF22313D),
    inverseOnSurface = Color(0xFFEFF6FA),
    inversePrimary = Color(0xFF7DD3FC),
    scrim = Color.Black,
    surfaceTint = Color(0xFF0284C7),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF082F49),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = Color(0xFF7DD3FC),
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFFFCD34D),
    onTertiary = Color(0xFF3A2900),
    tertiaryContainer = Color(0xFF4D3A0B),
    onTertiaryContainer = Color(0xFFFFE9A8),
    background = Color(0xFF0A1118),
    onBackground = Color(0xFFEFF6FA),
    surface = Color(0xFF111B24),
    onSurface = Color(0xFFEFF6FA),
    surfaceVariant = Color(0xFF1B2A36),
    onSurfaceVariant = Color(0xFFA3B8C7),
    surfaceContainerLowest = Color(0xFF070C11),
    surfaceContainerLow = Color(0xFF0D151D),
    surfaceContainer = Color(0xFF111B24),
    surfaceContainerHigh = Color(0xFF182530),
    surfaceContainerHighest = Color(0xFF20303D),
    outline = Color(0xFF3A5263),
    outlineVariant = Color(0xFF283B48),
    error = Color(0xFFFF7A7A),
    onError = Color(0xFF3A0808),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFD6D6),
    inverseSurface = Color(0xFFEFF6FA),
    inverseOnSurface = Color(0xFF111B24),
    inversePrimary = Color(0xFF0284C7),
    scrim = Color.Black,
    surfaceTint = Color(0xFF38BDF8),
)

/** 活力渐变风（小清新）：近白薄荷底 + 柔和墨绿主文字 + 淡樱粉强调 */
private val VibrantColors = lightColorScheme(
    primary = Color(0xFFE58A9A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE8EE),
    onPrimaryContainer = Color(0xFF7D4352),
    secondary = Color(0xFF8AC4D0),
    onSecondary = Color(0xFF1B4A54),
    secondaryContainer = Color(0xFFE2F4F7),
    onSecondaryContainer = Color(0xFF1B4A54),
    tertiary = Color(0xFFA8D5BA),
    onTertiary = Color(0xFF1F4A38),
    tertiaryContainer = Color(0xFFE6F6EE),
    onTertiaryContainer = Color(0xFF1F4A38),
    background = Color(0xFFFCFDFC),
    onBackground = Color(0xFF2F3A36),
    surface = Color.White,
    onSurface = Color(0xFF2F3A36),
    surfaceVariant = Color(0xFFF2F6F4),
    onSurfaceVariant = Color(0xFF8B9A94),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF9FBFA),
    surfaceContainer = Color(0xFFF1F6F3),
    surfaceContainerHigh = Color(0xFFEAF1ED),
    surfaceContainerHighest = Color(0xFFE2EBE6),
    outline = Color(0xFFC5D3CC),
    outlineVariant = Color(0xFFDFE8E2),
    error = Color(0xFFE57373),
    onError = Color.White,
    errorContainer = Color(0xFFFFE5E5),
    onErrorContainer = Color(0xFF5C2626),
    inverseSurface = Color(0xFF3A4A44),
    inverseOnSurface = Color(0xFFF4F9F6),
    inversePrimary = Color(0xFFF2B5C0),
    scrim = Color(0x662F3A36),
    surfaceTint = Color(0xFFE58A9A),
)

/** 玻璃拟态风：深紫蓝氛围底 + 薰衣草紫强调 + 半透明磨砂层次 */
private val GlassColors = darkColorScheme(
    primary = Color(0xFFB8A6FF),
    onPrimary = Color(0xFF1A1230),
    primaryContainer = Color(0xFF352A5C),
    onPrimaryContainer = Color(0xFFE8E0FF),
    secondary = Color(0xFFC4B5FD),
    onSecondary = Color(0xFF1A1230),
    secondaryContainer = Color(0xFF3B2E66),
    onSecondaryContainer = Color(0xFFEDE7FF),
    tertiary = Color(0xFF4F7CFF),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF24346B),
    onTertiaryContainer = Color(0xFFDCE6FF),
    background = Color(0xFF0A0B16),
    onBackground = Color(0xFFF4F2FF),
    surface = Color(0xFF16152C),
    onSurface = Color(0xFFF4F2FF),
    surfaceVariant = Color(0xFF232142),
    onSurfaceVariant = Color(0xFFA6A6C2),
    surfaceContainerLowest = Color(0xFF0A0B16),
    surfaceContainerLow = Color(0xFF101024),
    surfaceContainer = Color(0xFF171630),
    surfaceContainerHigh = Color(0xFF1F1D3B),
    surfaceContainerHighest = Color(0xFF28254A),
    outline = Color(0xFF4A4378),
    outlineVariant = Color(0xFF35305C),
    error = Color(0xFFFF7A90),
    onError = Color(0xFF3A0816),
    errorContainer = Color(0xFF5C1A2C),
    onErrorContainer = Color(0xFFFFD6DE),
    inverseSurface = Color(0xFFF4F2FF),
    inverseOnSurface = Color(0xFF1A1230),
    inversePrimary = Color(0xFF8C7CFF),
    scrim = Color(0x99050810),
    surfaceTint = Color(0xFFB8A6FF),
)

/** 一套风格所需的全部语义令牌；默认风格采用清爽天蓝色系。 */
data class AppStylePalette(
    val style: AppStyle,
    val dark: Boolean,
    val colorScheme: ColorScheme,
    val statusBarColor: Color,
    val rootGradient: List<Color>,
    val showAmbientGlow: Boolean,
    val bannerGradient: List<Color>,
    val accentGradient: List<Color>,
    val accent: Color,
    val accentDark: Color,
    val accentLight: Color,
    val accentDeep: Color,
    val onAccent: Color,
    val chipSelectedBg: Color,
    val chipSelectedText: Color,
    val navContainer: Color,
    val navSelectedGradient: List<Color>?,
    val navSelectedText: Color,
    val navUnselectedText: Color,
    val miniPlayerColor: Color,
    val miniPlayerBorder: Color?,
    val glassBorder: Color?,
    val searchBarColor: Color,
    val searchBarBorder: Color?,
    val ink: Color,
    val inkSoft: Color,
    val inkMuted: Color,
    val inkSubtle: Color,
    val surfaceMuted: Color,
    val borderMuted: Color,
    val borderSoft: Color,
    val dialogGray: Color,
    val settingsGradient: List<Color>,
    val settingsDivider: Color,
    val logTextMuted: Color,
    val playAllBg: Color,
    val featureColors: List<Color>,
    val rankCardColors: List<Color>,
    val profileStatColors: List<Color>,
    val profileSettingColors: List<Pair<Color, Color>>,
    val profileHeaderAvatar: Color,
    val profileHeaderAvatarIcon: Color,
    val profileHeaderText: Color,
    val profileHeaderSubText: Color,
    val splashGradient: List<Color>,
)

private fun originalPalette(dark: Boolean): AppStylePalette {
    val scheme = if (dark) DarkColors else LightColors
    return AppStylePalette(
        style = AppStyle.ORIGINAL,
        dark = dark,
        colorScheme = scheme,
        statusBarColor = scheme.background,
        rootGradient = listOf(
            scheme.primaryContainer.copy(alpha = 0.28f),
            scheme.background,
            scheme.background,
        ),
        showAmbientGlow = false,
        bannerGradient = listOf(Color(0xFF5C7FB8), Color(0xFF8FA8CC), Color(0xFFC9D6E8)),
        accentGradient = listOf(OriginalBrand, OriginalBrandDark),
        accent = OriginalBrand,
        accentDark = OriginalBrandDark,
        accentLight = OriginalBrandLight,
        accentDeep = OriginalBrandDeep,
        onAccent = Color.White,
        chipSelectedBg = scheme.primaryContainer,
        chipSelectedText = scheme.onPrimaryContainer,
        navContainer = scheme.surfaceContainer,
        navSelectedGradient = null,
        navSelectedText = scheme.primary,
        navUnselectedText = scheme.onSurfaceVariant,
        miniPlayerColor = Color(0xFFF5F8FA).copy(alpha = 0.92f),
        miniPlayerBorder = null,
        glassBorder = null,
        searchBarColor = scheme.surfaceContainerHigh.copy(alpha = 0.9f),
        searchBarBorder = null,
        ink = Color(0xFF1C1E21),
        inkSoft = Color(0xFF1E293B),
        inkMuted = Color(0xFF9AA1AB),
        inkSubtle = Color(0xFF64748B),
        surfaceMuted = Color(0xFFF8FAFC),
        borderMuted = Color(0xFFE2E8F0),
        borderSoft = Color(0xFFD9D9D9),
        dialogGray = Color(0xFFF5F6FA),
        settingsGradient = listOf(Color(0xFFFAF7FF), Color(0xFFF3F0FA), Color(0xFFEFF8FD)),
        settingsDivider = Color(0xFFE8EAED),
        logTextMuted = Color(0xFF9AA1AB),
        playAllBg = Color.Black.copy(alpha = 0.55f),
        featureColors = listOf(
            Color(0xFF2BB55B),
            Color(0xFFF5A623),
            Color(0xFF3F7FE0),
            Color(0xFF9B59B6),
            Color(0xFF12B5A6),
        ),
        rankCardColors = listOf(
            Color(0xFFFF6B6B),
            Color(0xFF6C8EBF),
            Color(0xFF4A4A5A),
            Color(0xFF2E97C8),
            Color(0xFF9B59B6),
        ),
        profileStatColors = listOf(
            Color(0xFFE5484D),
            Color(0xFFE5484D),
            Color(0xFF3F7FE0),
            Color(0xFF9B59B6),
        ),
        profileSettingColors = listOf(
            Color(0xFF5B8FF9) to Color(0xFFE8F0FF),
            Color(0xFF0EA5E9) to Color(0xFFE0F2FE),
            Color(0xFFE0A23C) to Color(0xFFFFF3DE),
            Color(0xFFE57A9B) to Color(0xFFFFE9F0),
        ),
        profileHeaderAvatar = Color.White.copy(alpha = 0.9f),
        profileHeaderAvatarIcon = Color(0xFF5C7FB8),
        profileHeaderText = Color.White,
        profileHeaderSubText = Color.White.copy(alpha = 0.85f),
        splashGradient = listOf(Color(0xFF38BDF8), Color(0xFF647EFF)),
    )
}

private fun vibrantPalette(): AppStylePalette {
    val scheme = VibrantColors
    return AppStylePalette(
        style = AppStyle.VIBRANT,
        dark = false,
        colorScheme = scheme,
        statusBarColor = Color(0xFFFCFDFC),
        rootGradient = listOf(Color(0xFFF1F9F5), Color(0xFFFCFDFC), Color(0xFFFCFDFC)),
        showAmbientGlow = false,
        bannerGradient = listOf(Color(0xFFA8D8C8), Color(0xFFB8D4F2), Color(0xFFF3C6D8)),
        accentGradient = listOf(VibrantBrand, Color(0xFFD9A0C4)),
        accent = VibrantBrand,
        accentDark = Color(0xFFD47587),
        accentLight = Color(0xFFF2B5C0),
        accentDeep = Color(0xFF8C4A5B),
        onAccent = Color.White,
        chipSelectedBg = Color(0xFF5F7A70),
        chipSelectedText = Color.White,
        navContainer = Color.White,
        navSelectedGradient = listOf(Color(0xFFB8E2D2), Color(0xFFF6CFDE)),
        navSelectedText = Color(0xFF2F3A36),
        navUnselectedText = Color(0xFF9BA8A2),
        miniPlayerColor = Color(0xFFF6F6F6).copy(alpha = 0.92f),
        miniPlayerBorder = Color(0xFFE2EBE6).copy(alpha = 0.6f),
        glassBorder = null,
        searchBarColor = Color(0xFFF1F6F3),
        searchBarBorder = Color(0xFFE2EBE6),
        ink = Color(0xFF2F3A36),
        inkSoft = Color(0xFF2F3A36),
        inkMuted = Color(0xFF8B9A94),
        inkSubtle = Color(0xFF8B9A94),
        surfaceMuted = Color(0xFFF1F6F3),
        borderMuted = Color(0xFFE2EBE6),
        borderSoft = Color(0xFFD5E1DB),
        dialogGray = Color(0xFFF6F9F7),
        settingsGradient = listOf(Color(0xFFF2FAF6), Color(0xFFF4F7FD), Color(0xFFFDF4F7)),
        settingsDivider = Color(0xFFE7EEEA),
        logTextMuted = Color(0xFF8B9A94),
        playAllBg = Color(0xFF6B8C80),
        featureColors = listOf(
            Color(0xFF8FCBB4),
            Color(0xFFF0C68C),
            Color(0xFF9BC7EA),
            Color(0xFFD6B4E8),
            Color(0xFF9BD8D4),
        ),
        rankCardColors = listOf(
            Color(0xFF9ED3C0),
            Color(0xFF9FC7EA),
            Color(0xFFF2C6A0),
            Color(0xFFE8B8D0),
            Color(0xFFC9BCE8),
        ),
        profileStatColors = listOf(
            Color(0xFFE58A9A),
            Color(0xFF8FCBB4),
            Color(0xFF9BC7EA),
            Color(0xFFD6B4E8),
        ),
        profileSettingColors = listOf(
            Color(0xFF9BC7EA) to Color(0xFFE9F4FB),
            Color(0xFF8FCBB4) to Color(0xFFE8F6F0),
            Color(0xFFF0C68C) to Color(0xFFFDF3E5),
            Color(0xFFE8B8D0) to Color(0xFFFBEDF4),
        ),
        profileHeaderAvatar = Color.White.copy(alpha = 0.92f),
        profileHeaderAvatarIcon = Color(0xFF7FB8A2),
        profileHeaderText = Color(0xFF2F3A36),
        profileHeaderSubText = Color(0xFF2F3A36).copy(alpha = 0.78f),
        splashGradient = listOf(Color(0xFFA8D8C8), Color(0xFFF3C6D8)),
    )
}

private fun glassPalette(): AppStylePalette {
    val scheme = GlassColors
    val lavender = GlassBrand
    val lavenderSoft = Color(0xFFC4B5FD)
    return AppStylePalette(
        style = AppStyle.GLASS,
        dark = true,
        colorScheme = scheme,
        statusBarColor = Color(0xFF0A0B16),
        rootGradient = listOf(Color(0xFF0A0B16), Color(0xFF121128), Color(0xFF1A1230)),
        showAmbientGlow = true,
        bannerGradient = listOf(Color(0xFF4F7CFF), Color(0xFFA855F7)),
        accentGradient = listOf(Color(0xFFB39DFF), Color(0xFF8C7CFF)),
        accent = lavender,
        accentDark = Color(0xFF8C7CFF),
        accentLight = lavenderSoft,
        accentDeep = Color(0xFF6D5BD0),
        onAccent = Color(0xFF1A1230),
        chipSelectedBg = Color(0xFFB39DFF),
        chipSelectedText = Color(0xFF1A1230),
        navContainer = Color(0xFF0E0D1F).copy(alpha = 0.82f),
        navSelectedGradient = listOf(Color(0xFFB39DFF), Color(0xFF8C7CFF)),
        navSelectedText = Color(0xFF1A1230),
        navUnselectedText = Color(0xFFA6A6C2),
        miniPlayerColor = Color.White.copy(alpha = 0.08f),
        miniPlayerBorder = Color.White.copy(alpha = 0.16f),
        glassBorder = Color.White.copy(alpha = 0.16f),
        searchBarColor = Color.White.copy(alpha = 0.07f),
        searchBarBorder = Color.White.copy(alpha = 0.16f),
        ink = Color(0xFFF4F2FF),
        inkSoft = Color(0xFFF4F2FF),
        inkMuted = Color(0xFFA6A6C2),
        inkSubtle = Color(0xFFA6A6C2),
        surfaceMuted = Color(0xFF1A1833),
        borderMuted = Color(0xFF35305C),
        borderSoft = Color(0xFF3E3768),
        dialogGray = Color(0xFF1A1833),
        settingsGradient = listOf(Color(0xFF0A0B16), Color(0xFF121128), Color(0xFF1A1230)),
        settingsDivider = Color(0xFF2E2A4D),
        logTextMuted = Color(0xFFA6A6C2),
        playAllBg = Color(0xFFB39DFF),
        featureColors = listOf(
            Color(0xFFB8A6FF),
            Color(0xFF4F7CFF),
            Color(0xFFC4B5FD),
            Color(0xFF8C7CFF),
            Color(0xFF4FD1C5),
        ),
        rankCardColors = listOf(
            Color(0xFF4F7CFF),
            Color(0xFFA855F7),
            Color(0xFF8C7CFF),
            Color(0xFFF9428E),
            Color(0xFF2EC4B6),
        ),
        profileStatColors = listOf(
            Color(0xFFC4B5FD),
            Color(0xFFB8A6FF),
            Color(0xFF4F7CFF),
            Color(0xFF8C7CFF),
        ),
        profileSettingColors = listOf(
            Color(0xFFB8A6FF) to Color(0xFF2E2652),
            Color(0xFF4F7CFF) to Color(0xFF202E5A),
            Color(0xFFC4B5FD) to Color(0xFF332A58),
            Color(0xFF8C7CFF) to Color(0xFF2A2350),
        ),
        profileHeaderAvatar = Color.White.copy(alpha = 0.16f),
        profileHeaderAvatarIcon = Color(0xFFE8E0FF),
        profileHeaderText = Color.White,
        profileHeaderSubText = Color.White.copy(alpha = 0.85f),
        splashGradient = listOf(Color(0xFFB8A6FF), Color(0xFF4F7CFF)),
    )
}

val LocalAppStylePalette = compositionLocalOf { originalPalette(false) }

object AppTheme {
    val palette: AppStylePalette
        @Composable get() = LocalAppStylePalette.current

    val style: AppStyle
        @Composable get() = LocalAppStylePalette.current.style

    val dark: Boolean
        @Composable get() = LocalAppStylePalette.current.dark
}

/** 以下语义色保持旧名称，改为随当前风格动态解析，默认风格数值完全不变。 */
val Brand: Color @Composable get() = AppTheme.palette.accent

/** 非 Compose 场景（如桌面歌词悬浮窗服务）读取当前主题主色 ARGB。 */
fun currentBrandArgb(context: Context): Int = when (AppStyleStore.get(context)) {
    AppStyle.ORIGINAL -> OriginalBrand.toArgb()
    AppStyle.VIBRANT -> VibrantBrand.toArgb()
    AppStyle.GLASS -> GlassBrand.toArgb()
}
val BrandDark: Color @Composable get() = AppTheme.palette.accentDark
val BrandLight: Color @Composable get() = AppTheme.palette.accentLight
val BrandDeep: Color @Composable get() = AppTheme.palette.accentDeep

val Ink: Color @Composable get() = AppTheme.palette.ink
val InkSoft: Color @Composable get() = AppTheme.palette.inkSoft
val InkMuted: Color @Composable get() = AppTheme.palette.inkMuted
val InkSubtle: Color @Composable get() = AppTheme.palette.inkSubtle
val SurfaceMuted: Color @Composable get() = AppTheme.palette.surfaceMuted
val BorderMuted: Color @Composable get() = AppTheme.palette.borderMuted
val BorderSoft: Color @Composable get() = AppTheme.palette.borderSoft
val DialogGray: Color @Composable get() = AppTheme.palette.dialogGray
val SettingsGradientTop: Color @Composable get() = AppTheme.palette.settingsGradient[0]
val SettingsGradientMid: Color @Composable get() = AppTheme.palette.settingsGradient[1]
val SettingsGradientBottom: Color @Composable get() = AppTheme.palette.settingsGradient[2]
val SettingsDivider: Color @Composable get() = AppTheme.palette.settingsDivider
val LogTextMuted: Color @Composable get() = AppTheme.palette.logTextMuted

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
    style: AppStyle = AppStyle.ORIGINAL,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = remember(style, darkTheme) {
        when (style) {
            AppStyle.ORIGINAL -> originalPalette(darkTheme)
            AppStyle.VIBRANT -> vibrantPalette()
            AppStyle.GLASS -> glassPalette()
        }
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (view.context as Activity).window
        val insetsController = WindowCompat.getInsetsController(window, view)
        SideEffect {
            insetsController.isAppearanceLightStatusBars = !palette.dark
            insetsController.isAppearanceLightNavigationBars = !palette.dark
            window.statusBarColor = palette.statusBarColor.toArgb()
            window.navigationBarColor = palette.navContainer.toArgb()
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalAppStylePalette provides palette) {
        MaterialTheme(
            colorScheme = palette.colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
