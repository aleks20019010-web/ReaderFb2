package com.nightread.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = AccentDark,
    onPrimary = Color(0xFF12141A),
    background = BgMainDark,
    onBackground = TextPrimaryDark,
    surface = BgCardDark,
    onSurface = TextPrimaryDark,
    secondary = TextSecondaryDark,
    onSecondary = BgMainDark,
    tertiary = SilverHighlight,
    onTertiary = BgMainDark,
    surfaceVariant = BgPanelDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = SilverBorder,
    outlineVariant = SilverGlow,
    primaryContainer = BgCardDark,
    onPrimaryContainer = TextPrimaryDark
)

private val LightColorScheme = DarkColorScheme

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  // Disable dynamic color by default to guarantee warm beige theme design
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when {
      dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      }

      darkTheme -> DarkColorScheme
      else -> LightColorScheme
    }

  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
