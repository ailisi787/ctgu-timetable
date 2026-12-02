package cn.ctgu.timetable

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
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
    bgPage = Color(0xFFF5F7FA),
    bgSurface = Color(0xFFFFFFFF),
    bgElevated = Color(0xFFEDF2F9),
    borderSubtle = Color(0xFFE2E8F0),
    gridLine = Color(0xFFEAEFF5),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF94A3B8),
    accent = Color(0xFF1A63EB),
    accentSoft = Color(0xFFEBF2FF),
    todayBg = Color(0xFF1A63EB),
    todayText = Color(0xFFFFFFFF),
    danger = Color(0xFFDC2626),
    dangerSoft = Color(0xFFFEE2E2),
    nowLine = Color(0xFFEF4444),
    freeBg = Color(0xFFD1FAE5),
    freeText = Color(0xFF047857),
    occupiedBg = Color(0xFF3B82F6),
    occupiedText = Color(0xFFFFFFFF),
    passBg = Color(0xFFECFDF5),
    passText = Color(0xFF059669),
)

private val DarkPalette = AppPalette(
    isDark = true,
    bgPage = Color(0xFF0B1018),
    bgSurface = Color(0xFF131A26),
    bgElevated = Color(0xFF1C2636),
    borderSubtle = Color(0xFF263246),
    gridLine = Color(0xFF1D2738),
    textPrimary = Color(0xFFF1F5F9),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF64748B),
    accent = Color(0xFF4F8CFF),
    accentSoft = Color(0xFF1A2B4C),
    todayBg = Color(0xFF3B82F6),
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
    CourseColorToken(Color(0xFFEBF3FF), Color(0xFF93C5FD), Color(0xFF1E3A8A), Color(0xFF3B5998)),
    CourseColorToken(Color(0xFFECFDF5), Color(0xFF6EE7B7), Color(0xFF065F46), Color(0xFF047857)),
    CourseColorToken(Color(0xFFFFF7ED), Color(0xFFFDBA74), Color(0xFF9A3412), Color(0xFFC2410C)),
    CourseColorToken(Color(0xFFF5F3FF), Color(0xFFC4B5FD), Color(0xFF4C1D95), Color(0xFF6D28D9)),
    CourseColorToken(Color(0xFFFDF2F8), Color(0xFFF9A8D4), Color(0xFF831843), Color(0xFFBE185D)),
    CourseColorToken(Color(0xFFECFEFF), Color(0xFF67E8F9), Color(0xFF155E75), Color(0xFF0E7490)),
    CourseColorToken(Color(0xFFFEFCE8), Color(0xFFFDE047), Color(0xFF713F12), Color(0xFFA16207)),
    CourseColorToken(Color(0xFFF1F5F9), Color(0xFFCBD5E1), Color(0xFF1E293B), Color(0xFF475569)),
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
    val colorScheme = if (dark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = Color(0xFFBFDBFE),
            background = palette.bgPage,
            onBackground = palette.textPrimary,
            surface = palette.bgSurface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.bgElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderSubtle,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = Color(0xFF1E3A8A),
            background = palette.bgPage,
            onBackground = palette.textPrimary,
            surface = palette.bgSurface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.bgElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderSubtle,
            error = palette.danger,
        )
    }
    CompositionLocalProvider(LocalAppPalette provides palette) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}
