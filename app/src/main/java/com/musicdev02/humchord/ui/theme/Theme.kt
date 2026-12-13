package com.musicdev02.humchord.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Dark-mode-first "studio" palette: near-black slate, warm amber accent. */
private val StudioColors = darkColorScheme(
    primary = Color(0xFFFFB86B),
    onPrimary = Color(0xFF2A1700),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF00332B),
    tertiary = Color(0xFFFF6B81),
    background = Color(0xFF0B0D12),
    onBackground = Color(0xFFE8ECF3),
    surface = Color(0xFF151923),
    onSurface = Color(0xFFE8ECF3),
    surfaceVariant = Color(0xFF1E2433),
    onSurfaceVariant = Color(0xFF9AA5B8),
    outline = Color(0xFF2E374B),
    error = Color(0xFFFF6B81)
)

private val StudioTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 20.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp
    ),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 14.sp
    )
)

@Composable
fun HumChordTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = StudioColors, typography = StudioTypography, content = content)
}
