package com.v2ray.ang.ui.mobile.compose

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.handler.AppNotificationManager
import com.v2ray.ang.handler.MmkvManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private val LightColor = lightColorScheme(
    primary = Color(0xFF1659B7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE9FF),
    onPrimaryContainer = Color(0xFF092F69),
    secondary = Color(0xFF405C85),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0EAFA),
    onSecondaryContainer = Color(0xFF172D4F),
    tertiary = Color(0xFF006D50),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFA9F2D3),
    onTertiaryContainer = Color(0xFF003827),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color.White,
    onBackground = Color(0xFF141C28),
    surface = Color.White,
    onSurface = Color(0xFF141C28),
    surfaceVariant = Color(0xFFE6EBF3),
    onSurfaceVariant = Color(0xFF465365),
    outline = Color(0xFF6C7889),
    outlineVariant = Color(0xFFD7DEE8),
    inverseSurface = Color(0xFF29313E),
    inverseOnSurface = Color(0xFFF3F6FC),
    inversePrimary = Color(0xFFADC8FF),
    surfaceTint = Color(0xFF1659B7),
    surfaceDim = Color(0xFFDCE2EB),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFD),
    surfaceContainer = Color(0xFFF2F5FA),
    surfaceContainerHigh = Color(0xFFEBEFF6),
    surfaceContainerHighest = Color(0xFFE3E9F2),
)

private val DarkColor = darkColorScheme(
    primary = Color(0xFFADC8FF),
    onPrimary = Color(0xFF082F6B),
    primaryContainer = Color(0xFF153D77),
    onPrimaryContainer = Color(0xFFDCE9FF),
    secondary = Color(0xFFB9CBEA),
    onSecondary = Color(0xFF203553),
    secondaryContainer = Color(0xFF304765),
    onSecondaryContainer = Color(0xFFE0EAFA),
    tertiary = Color(0xFF85D8B6),
    onTertiary = Color(0xFF003827),
    tertiaryContainer = Color(0xFF00513A),
    onTertiaryContainer = Color(0xFFA9F2D3),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF10141C),
    onBackground = Color(0xFFE5EBF5),
    surface = Color(0xFF10141C),
    onSurface = Color(0xFFE5EBF5),
    surfaceVariant = Color(0xFF303A49),
    onSurfaceVariant = Color(0xFFBDC9DA),
    outline = Color(0xFF8996A9),
    outlineVariant = Color(0xFF394353),
    inverseSurface = Color(0xFFE5EBF5),
    inverseOnSurface = Color(0xFF29313E),
    inversePrimary = Color(0xFF1659B7),
    surfaceTint = Color(0xFFADC8FF),
    surfaceDim = Color(0xFF10141C),
    surfaceBright = Color(0xFF343C49),
    surfaceContainerLowest = Color(0xFF0B0E14),
    surfaceContainerLow = Color(0xFF171D27),
    surfaceContainer = Color(0xFF1B2230),
    surfaceContainerHigh = Color(0xFF222B39),
    surfaceContainerHighest = Color(0xFF2A3444),
)

// Semantic Colors
val colorPing = Color(0xFF009966) // Green
val colorPingRed = Color(0xFFFFB4AB) // Muted error
val colorConfigType = Color(0xFFADC8FF) // Muted accent
val colorFabActive = Color(0xFFADC8FF) // Muted accent
val colorFabInactiveLight = Color(0xFF9C9C9C) // Gray
val colorFabInactiveDark = Color(0xFF646464) // Dark Gray
val dividerColorLight = Color(0xFFE0E0E0) // Light Gray
val dividerColorDark = Color(0xFF424242) // Dark Gray

object ThemeManager {
    private val _themeMode = MutableStateFlow(
        MmkvManager.decodeSettingsString(AppConfig.PREF_UI_MODE_NIGHT, "0") ?: "0"
    )
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _dynamicColorEnabled = MutableStateFlow(
        MmkvManager.decodeSettingsBool(AppConfig.PREF_DYNAMIC_COLOR, true)
    )
    val dynamicColorEnabled: StateFlow<Boolean> = _dynamicColorEnabled.asStateFlow()

    fun setThemeMode(mode: String) {
        MmkvManager.encodeSettings(AppConfig.PREF_UI_MODE_NIGHT, mode)
        _themeMode.value = mode
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        MmkvManager.encodeSettings(AppConfig.PREF_DYNAMIC_COLOR, enabled)
        _dynamicColorEnabled.value = enabled
    }

    fun refresh() {
        _themeMode.value =
            MmkvManager.decodeSettingsString(AppConfig.PREF_UI_MODE_NIGHT, "0") ?: "0"
        _dynamicColorEnabled.value =
            MmkvManager.decodeSettingsBool(AppConfig.PREF_DYNAMIC_COLOR, true)
    }
}

@Composable
fun resolveDarkTheme(): Boolean {
    val mode by ThemeManager.themeMode.collectAsState()
    return when (mode) {
        "1" -> false
        "2", "3" -> true
        else -> isSystemInDarkTheme()
    }
}

val LocalDarkTheme = compositionLocalOf { false }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppTheme(
    darkTheme: Boolean = resolveDarkTheme(),
    content: @Composable () -> Unit
) {
    val dynamicColor by ThemeManager.dynamicColorEnabled.collectAsState()
    val mode by ThemeManager.themeMode.collectAsState()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val colorScheme = remember(context, configuration, darkTheme, dynamicColor, mode) {
        val baseColorScheme = when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val dynamic = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                val neutral = if (darkTheme) DarkColor else LightColor
                // Keep wallpaper-derived accent roles while giving the entire app a crisp, consistent canvas.
                dynamic.copy(
                    background = neutral.background,
                    onBackground = neutral.onBackground,
                    surface = neutral.surface,
                    onSurface = neutral.onSurface,
                    surfaceVariant = neutral.surfaceVariant,
                    onSurfaceVariant = neutral.onSurfaceVariant,
                    outline = neutral.outline,
                    outlineVariant = neutral.outlineVariant,
                    surfaceDim = neutral.surfaceDim,
                    surfaceBright = neutral.surfaceBright,
                    surfaceContainerLowest = neutral.surfaceContainerLowest,
                    surfaceContainerLow = neutral.surfaceContainerLow,
                    surfaceContainer = neutral.surfaceContainer,
                    surfaceContainerHigh = neutral.surfaceContainerHigh,
                    surfaceContainerHighest = neutral.surfaceContainerHighest,
                )
            }
    
            darkTheme -> DarkColor
            else -> LightColor
        }
        if (mode == "3" && darkTheme) {
            baseColorScheme.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceDim = Color.Black,
                surfaceBright = Color(0xFF252525),
                surfaceVariant = Color(0xFF242424),
                onSurfaceVariant = Color(0xFFC4C4C4),
                outline = Color(0xFF858585),
                outlineVariant = Color(0xFF303030),
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color(0xFF141414),
                surfaceContainer = Color(0xFF1A1A1A),
                surfaceContainerHigh = Color(0xFF1E1E1E),
                surfaceContainerHighest = Color(0xFF262626),
                surfaceTint = Color.Transparent,
            )
        } else baseColorScheme
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val window = activity.window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalDarkTheme provides darkTheme,
        LocalAppNotification provides AppNotificationManager
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            typography = remember { Typography().let { base -> base.copy(
                titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Medium),
                titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Medium),
                headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Medium)
            ) } },
            shapes = Shapes(extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(32.dp))
        ) {
            Box(modifier = Modifier.fillMaxSize().background(colorScheme.background)) {
                AppNotificationBridge()
                content()
            }
        }
    }
}
