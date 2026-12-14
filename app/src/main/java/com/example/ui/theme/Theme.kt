package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
  primary = SignalEmerald,
  onPrimary = Color(0xFF032117),
  primaryContainer = SignalEmeraldDark,
  onPrimaryContainer = Color(0xFFA7F3D0),
  secondary = SkyCyan,
  onSecondary = Color(0xFF042438),
  secondaryContainer = SkyCyanDark,
  onSecondaryContainer = Color(0xFFBAE6FD),
  tertiary = AmberAlert,
  error = RoseError,
  background = ObsidianBg,
  onBackground = Color(0xFFF1F5F9),
  surface = SlateSurface,
  onSurface = Color(0xFFF1F5F9),
  surfaceContainerLow = SlateContainerLow,
  surfaceContainer = SlateContainer,
  surfaceContainerHigh = SlateContainerHigh,
  onSurfaceVariant = Color(0xFF94A3B8),
)

private val LightColorScheme = lightColorScheme(
  primary = EmeraldDeep,
  onPrimary = Color.White,
  primaryContainer = Color(0xFFD1FAE5),
  onPrimaryContainer = Color(0xFF064E3B),
  secondary = CyanDeep,
  onSecondary = Color.White,
  secondaryContainer = Color(0xFFE0F2FE),
  onSecondaryContainer = Color(0xFF0C4A6E),
  tertiary = AmberAlert,
  error = RoseError,
  background = LightBg,
  onBackground = Color(0xFF0F172A),
  surface = LightSurface,
  onSurface = Color(0xFF0F172A),
  surfaceContainerLow = Color(0xFFF8FAFC),
  surfaceContainer = LightContainer,
  surfaceContainerHigh = Color(0xFFDCE6F2),
  onSurfaceVariant = Color(0xFF475569),
)

@Composable
fun SmsBrowserTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
  MaterialTheme(
    colorScheme = colorScheme,
    typography = Typography,
    content = content,
  )
}
