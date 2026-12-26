package com.ridelink.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// V-Strom SX inspired fallback palette (Champion Yellow / Amber + Slate) when dynamic color is unavailable.
private val LightColors = lightColorScheme(
    primary = Color(0xFFB36B00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDDB0),
    onPrimaryContainer = Color(0xFF3A2000),
    secondary = Color(0xFF546270),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD7E4F2),
    onSecondaryContainer = Color(0xFF121D27),
    tertiary = Color(0xFF2E6B4F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFB2F1D0),
    onTertiaryContainer = Color(0xFF062115),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFBF9F5),
    onBackground = Color(0xFF1E1B16),
    surface = Color(0xFFFBF9F5),
    onSurface = Color(0xFF1E1B16),
    surfaceVariant = Color(0xFFECE2D4),
    onSurfaceVariant = Color(0xFF4E463A),
    outline = Color(0xFF7F7668),
    outlineVariant = Color(0xFFD0C5B4),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F1EB),
    surfaceContainer = Color(0xFFEFEAE2),
    surfaceContainerHigh = Color(0xFFE9E3D9),
    surfaceContainerHighest = Color(0xFFE3DCD0),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFBA49),
    onPrimary = Color(0xFF452600),
    primaryContainer = Color(0xFF643B00),
    onPrimaryContainer = Color(0xFFFFDDB0),
    secondary = Color(0xFFBCC8D6),
    onSecondary = Color(0xFF27323F),
    secondaryContainer = Color(0xFF3D4957),
    onSecondaryContainer = Color(0xFFD7E4F2),
    tertiary = Color(0xFF96D4B5),
    onTertiary = Color(0xFF003824),
    tertiaryContainer = Color(0xFF145138),
    onTertiaryContainer = Color(0xFFB2F1D0),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF14120F),
    onBackground = Color(0xFFE9E2D9),
    surface = Color(0xFF14120F),
    onSurface = Color(0xFFE9E2D9),
    surfaceVariant = Color(0xFF4E463A),
    onSurfaceVariant = Color(0xFFD0C5B4),
    outline = Color(0xFF999080),
    outlineVariant = Color(0xFF4E463A),
    surfaceContainerLowest = Color(0xFF0E0D0A),
    surfaceContainerLow = Color(0xFF1C1915),
    surfaceContainer = Color(0xFF211E19),
    surfaceContainerHigh = Color(0xFF2B2822),
    surfaceContainerHighest = Color(0xFF36322C),
)

private val RideLinkTypography = Typography(
    displayLarge = TextStyle(fontSize = 56.sp, lineHeight = 60.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.5).sp),
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

private val RideLinkShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun RideLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = RideLinkTypography,
        shapes = RideLinkShapes,
        content = content,
    )
}
