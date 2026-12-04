package cn.ctgu.timetable

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import kotlin.math.abs

data class AppPalette(
    val isDark: Boolean,
    val bgPage: Color,
    val bgSurface: Color,
    val bgElevated: Color,
    val borderSubtle: Color,
    val gridLine: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentSoft: Color,
    val todayBg: Color,
    val todayText: Color,
    val danger: Color,
    val dangerSoft: Color,
    val nowLine: Color,
    val freeBg: Color,
    val freeText: Color,
    val occupiedBg: Color,
    val occupiedText: Color,
    val passBg: Color,
    val passText: Color,
)

data class CourseColorToken(
    val bg: Color,
    val border: Color,
    val title: Color,
    val meta: Color,
)

private val LightPalette = AppPalette(
    isDark = false,
    // 纸张与墨色：暖白纸面 + 近黑墨色 + 陶土色强调
    bgPage = Color(0xFFFAF9F5),
    bgSurface = Color(0xFFFDFCF8),
    bgElevated = Color(0xFFF4F1EA),
    borderSubtle = Color(0xFFE4DED2),
    gridLine = Color(0xFFECE8DF),
    textPrimary = Color(0xFF141413),
    textSecondary = Color(0xFF4B4842),
    textMuted = Color(0xFF6F6A60),
    accent = Color(0xFFCC785C),
    accentSoft = Color(0xFFF6EAE3),
    todayBg = Color(0xFFCC785C),
    todayText = Color(0xFFFFFFFF),
    danger = Color(0xFFB4433A),
    dangerSoft = Color(0xFFF7E6E2),
    nowLine = Color(0xFFCC785C),
    freeBg = Color(0xFFEFECE4),
    freeText = Color(0xFF6F6A60),
    occupiedBg = Color(0xFFE0A458),
    occupiedText = Color(0xFF4A3A22),
    passBg = Color(0xFFF0EBE3),
    passText = Color(0xFF7A6A52),
)

private val DarkPalette = AppPalette(
    isDark = true,
    bgPage = Color(0xFF141311),
    bgSurface = Color(0xFF1D1B18),
    bgElevated = Color(0xFF272420),
    borderSubtle = Color(0xFF34302A),
    gridLine = Color(0xFF2A2722),
    textPrimary = Color(0xFFF3F0EA),
    textSecondary = Color(0xFFC9C3B8),
    textMuted = Color(0xFF8F887C),
    accent = Color(0xFFD98A6E),
    accentSoft = Color(0xFF3A2A23),
    todayBg = Color(0xFFD98A6E),
    todayText = Color(0xFFFFFFFF),
    danger = Color(0xFFF87171),
    dangerSoft = Color(0xFF3B1820),
    nowLine = Color(0xFFFB7185),
    freeBg = Color(0xFF0F2E23),
    freeText = Color(0xFF6EE7B7),
    occupiedBg = Color(0xFF334155),
    occupiedText = Color(0xFFFFFFFF),
    passBg = Color(0xFF0F2E23),
    passText = Color(0xFF34D399),
)

private val LightCourseColors = listOf(
    CourseColorToken(Color(0xFFEAF0F6), Color(0xFFA9BCCF), Color(0xFF1E2A36), Color(0xFF54636F)),
    CourseColorToken(Color(0xFFEDF2EA), Color(0xFFAFC2A3), Color(0xFF24301C), Color(0xFF56644D)),
    CourseColorToken(Color(0xFFF7EEE6), Color(0xFFDDBBA2), Color(0xFF4A3226), Color(0xFF7A5C49)),
    CourseColorToken(Color(0xFFF1EDF4), Color(0xFFC3B4CE), Color(0xFF2F2437), Color(0xFF63556E)),
    CourseColorToken(Color(0xFFF7ECEF), Color(0xFFD9B3BF), Color(0xFF452831), Color(0xFF74505C)),
    CourseColorToken(Color(0xFFEAF2F1), Color(0xFFA8C6C3), Color(0xFF1F322F), Color(0xFF4E6663)),
    CourseColorToken(Color(0xFFF7F1E3), Color(0xFFDCC79B), Color(0xFF453A1F), Color(0xFF6F6040)),
    CourseColorToken(Color(0xFFF0EFEB), Color(0xFFC7C2B7), Color(0xFF2E2C28), Color(0xFF5C584F)),
)

private val DarkCourseColors = listOf(
    CourseColorToken(Color(0xFF172540), Color(0xFF2D4B82), Color(0xFFBFDBFE), Color(0xFF93C5FD)),
    CourseColorToken(Color(0xFF112D24), Color(0xFF1E5A46), Color(0xFFA7F3D0), Color(0xFF6EE7B7)),
    CourseColorToken(Color(0xFF331E12), Color(0xFF6E3E1E), Color(0xFFFED7AA), Color(0xFFFDBA74)),
    CourseColorToken(Color(0xFF251C3D), Color(0xFF4D3882), Color(0xFFDDD6FE), Color(0xFFC4B5FD)),
    CourseColorToken(Color(0xFF351728), Color(0xFF6D2851), Color(0xFFFBCFE8), Color(0xFFF9A8D4)),
    CourseColorToken(Color(0xFF102D35), Color(0xFF1D5B6B), Color(0xFFA5F3FC), Color(0xFF67E8F9)),
    CourseColorToken(Color(0xFF302A12), Color(0xFF69591D), Color(0xFFFEF08A), Color(0xFFFDE047)),
    CourseColorToken(Color(0xFF1E2736), Color(0xFF3A4A63), Color(0xFFE2E8F0), Color(0xFF94A3B8)),
)

val LocalAppPalette = staticCompositionLocalOf { LightPalette }

/** 编辑部风格的小标签：字距拉开、墨色偏淡，放在大标题上方。 */
@Composable
internal fun EditorialEyebrow(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.Medium,
        color = LocalAppPalette.current.textMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 参考「Paper, ink & clay」的大号衬线标题。 */
@Composable
internal fun EditorialTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        fontFamily = FontFamily.Serif,
        fontSize = 30.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.4).sp,
        fontWeight = FontWeight.Normal,
        color = LocalAppPalette.current.textPrimary,
    )
}

fun courseColorFor(courseName: String, isDark: Boolean): CourseColorToken {
    var hash = 0
    for (ch in courseName) {
        hash = ((hash shl 5) - hash) + ch.code
    }
    val list = if (isDark) DarkCourseColors else LightCourseColors
    val idx = abs(hash) % list.size
    return list[idx]
}

@Composable
internal fun TimetableTheme(mode: String = "system", content: @Composable () -> Unit) {
    val dark = mode == "dark" || (mode == "system" && isSystemInDarkTheme())
    val palette = if (dark) DarkPalette else LightPalette
    val activity = LocalActivity.current as? ComponentActivity
    SideEffect {
        activity?.enableEdgeToEdge(
            statusBarStyle = if (dark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            },
            navigationBarStyle = if (dark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            },
        )
    }
    // Material3 默认的 surfaceContainer 是偏紫的灰，会在弹窗、按钮上出现
    // 「淡紫色塑料感」；这里全部改成纸色/墨色，surfaceTint 也置空。
    val colorScheme = if (dark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.textPrimary,
            secondary = palette.textSecondary,
            onSecondary = Color.White,
            secondaryContainer = palette.bgElevated,
            onSecondaryContainer = palette.textPrimary,
            tertiary = palette.accent,
            onTertiary = Color.White,
            tertiaryContainer = palette.accentSoft,
            onTertiaryContainer = palette.textPrimary,
            background = palette.bgPage,
            onBackground = palette.textPrimary,
            surface = palette.bgSurface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.bgElevated,
            onSurfaceVariant = palette.textSecondary,
            surfaceTint = Color.Transparent,
            surfaceContainerLowest = palette.bgPage,
            surfaceContainerLow = palette.bgSurface,
            surfaceContainer = palette.bgSurface,
            surfaceContainerHigh = palette.bgSurface,
            surfaceContainerHighest = palette.bgElevated,
            outline = palette.borderSubtle,
            outlineVariant = palette.gridLine,
            error = palette.danger,
            onError = Color.White,
            errorContainer = palette.dangerSoft,
            onErrorContainer = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.textPrimary,
            secondary = palette.textSecondary,
            onSecondary = Color.White,
            secondaryContainer = palette.bgElevated,
            onSecondaryContainer = palette.textPrimary,
            tertiary = palette.accent,
            onTertiary = Color.White,
            tertiaryContainer = palette.accentSoft,
            onTertiaryContainer = palette.textPrimary,
            background = palette.bgPage,
            onBackground = palette.textPrimary,
            surface = palette.bgSurface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.bgElevated,
            onSurfaceVariant = palette.textSecondary,
            surfaceTint = Color.Transparent,
            surfaceContainerLowest = palette.bgPage,
            surfaceContainerLow = palette.bgSurface,
            surfaceContainer = palette.bgSurface,
            surfaceContainerHigh = palette.bgSurface,
            surfaceContainerHighest = palette.bgElevated,
            outline = palette.borderSubtle,
            outlineVariant = palette.gridLine,
            error = palette.danger,
            onError = Color.White,
            errorContainer = palette.dangerSoft,
            onErrorContainer = palette.danger,
        )
    }
    val base = Typography()
    val serif = FontFamily.Serif
    val typography = base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = serif),
        displayMedium = base.displayMedium.copy(fontFamily = serif),
        displaySmall = base.displaySmall.copy(fontFamily = serif),
        headlineLarge = base.headlineLarge.copy(fontFamily = serif),
        headlineMedium = base.headlineMedium.copy(fontFamily = serif),
        headlineSmall = base.headlineSmall.copy(fontFamily = serif),
        titleLarge = base.titleLarge.copy(fontFamily = serif),
    )
    CompositionLocalProvider(LocalAppPalette provides palette) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, content = content)
    }
}
