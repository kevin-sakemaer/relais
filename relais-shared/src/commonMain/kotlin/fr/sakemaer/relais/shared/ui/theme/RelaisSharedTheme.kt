package fr.sakemaer.relais.shared.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog
import java.util.Locale

enum class SharedThemeMode(val code: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromCode(code: String?): SharedThemeMode = entries.firstOrNull { it.code == code } ?: SYSTEM
    }
}

fun resolveSharedDarkTheme(mode: SharedThemeMode, systemDark: Boolean): Boolean = when (mode) {
    SharedThemeMode.SYSTEM -> systemDark
    SharedThemeMode.LIGHT -> false
    SharedThemeMode.DARK -> true
}

val LocalSharedLanguageTag = compositionLocalOf { Locale.getDefault().language }

@Composable
fun tr(key: String, vararg args: Any): String {
    val lang = LocalSharedLanguageTag.current
    return SharedStringsCatalog.format(key, *args, languageTag = lang)
}

val RelaisLightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF0E6565),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA7F0EF),
    onPrimaryContainer = Color(0xFF002020),
    secondary = Color(0xFF3E6373),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC2E8FA),
    onSecondaryContainer = Color(0xFF001F29),
    tertiary = Color(0xFF525E7D),
    background = Color(0xFFF7FAFA),
    surface = Color(0xFFF7FAFA),
    surfaceVariant = Color(0xFFE1ECEC),
    onBackground = Color(0xFF171D1D),
    onSurface = Color(0xFF171D1D),
    onSurfaceVariant = Color(0xFF3F4949),
    error = Color(0xFFBA1A1A),
)

val RelaisDarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF7AD4D3),
    onPrimary = Color(0xFF003737),
    primaryContainer = Color(0xFF004F4F),
    onPrimaryContainer = Color(0xFFA7F0EF),
    secondary = Color(0xFFA6CCDE),
    onSecondary = Color(0xFF093543),
    secondaryContainer = Color(0xFF254B5B),
    onSecondaryContainer = Color(0xFFC2E8FA),
    tertiary = Color(0xFFBAC6EA),
    background = Color(0xFF0F1415),
    surface = Color(0xFF0F1415),
    surfaceVariant = Color(0xFF222B2C),
    onBackground = Color(0xFFE0E3E3),
    onSurface = Color(0xFFE0E3E3),
    onSurfaceVariant = Color(0xFFBEC8C8),
    error = Color(0xFFFFB4AB),
)

val RelaisSharedShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun RelaisSharedTheme(
    themeMode: SharedThemeMode = SharedThemeMode.SYSTEM,
    languageTag: String = Locale.getDefault().language,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = resolveSharedDarkTheme(themeMode, systemDark)
    CompositionLocalProvider(LocalSharedLanguageTag provides languageTag) {
        MaterialTheme(
            colorScheme = if (useDark) RelaisDarkColors else RelaisLightColors,
            shapes = RelaisSharedShapes,
            content = content,
        )
    }
}
