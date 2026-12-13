package fr.sakemaer.relais.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import fr.sakemaer.relais.shared.ui.theme.LocalSharedLanguageTag
import fr.sakemaer.relais.shared.ui.theme.RelaisDarkColors
import fr.sakemaer.relais.shared.ui.theme.RelaisLightColors
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedShapes
import java.util.Locale

enum class ThemeMode(val code: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromCode(code: String?): ThemeMode = entries.firstOrNull { it.code == code } ?: SYSTEM
    }
}

internal fun resolveUseDarkTheme(themeMode: ThemeMode, systemDark: Boolean): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

internal fun resolveLightSystemBars(themeMode: ThemeMode, systemDark: Boolean): Boolean =
    !resolveUseDarkTheme(themeMode, systemDark)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val LightColors = RelaisLightColors
private val DarkColors = RelaisDarkColors
private val RelaisShapes: Shapes = RelaisSharedShapes

@Composable
fun RelaisTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = resolveUseDarkTheme(themeMode, systemDark)
    val lightBars = resolveLightSystemBars(themeMode, systemDark)
    val context = LocalContext.current
    val view = LocalView.current

    if (!view.isInEditMode) {
        LaunchedEffect(useDark) {
            val activity = view.context.findActivity() as? ComponentActivity ?: return@LaunchedEffect
            val barStyle = if (useDark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            }
            activity.enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        }
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = lightBars
            controller.isAppearanceLightNavigationBars = lightBars
        }
    }

    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDark -> DarkColors
        else -> LightColors
    }

    val languageTag = context.resources.configuration.locales.let { locales ->
        if (!locales.isEmpty) locales[0]?.language else null
    } ?: Locale.getDefault().language

    CompositionLocalProvider(LocalSharedLanguageTag provides languageTag) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = RelaisShapes,
            content = content,
        )
    }
}
