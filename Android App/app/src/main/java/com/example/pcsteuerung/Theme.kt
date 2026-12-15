package com.example.pcsteuerung

import android.content.Context
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Liefert das Farbschema passend zu Palette und Hell/Dunkel. */
fun themeColorScheme(context: Context, palette: PaletteMode, darkTheme: Boolean): ColorScheme {
    if (palette == PaletteMode.ONE_UI) {
        return if (darkTheme) OneUiDarkColors else OneUiLightColors
    }
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (darkTheme) darkColorScheme() else lightColorScheme()
    }
}

/** Typografie je Palette: Material You bleibt beim M3-Standard, One UI etwas kompakter. */
fun themeTypography(palette: PaletteMode): Typography =
    if (palette == PaletteMode.ONE_UI) OneUiTypography else Typography()

/** Formen je Palette: One UI mit grosszuegigeren Rundungen. */
fun themeShapes(palette: PaletteMode): Shapes =
    if (palette == PaletteMode.ONE_UI) OneUiShapes else Shapes()

// ---------------------------------------------------------------------------
// One UI: Farben
// ---------------------------------------------------------------------------

private val OneUiLightColors = lightColorScheme(
    primary = Color(0xFF0066CC),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E7FF),
    onPrimaryContainer = Color(0xFF001B3D),
    inversePrimary = Color(0xFF9CC7FF),
    secondary = Color(0xFF5A6472),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDE5F0),
    onSecondaryContainer = Color(0xFF171E28),
    tertiary = Color(0xFF3A6B8C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCDE5F7),
    onTertiaryContainer = Color(0xFF001E30),
    background = Color(0xFFF7F7F9),
    onBackground = Color(0xFF1B1B1F),
    surface = Color(0xFFF7F7F9),
    onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFE7E9EE),
    onSurfaceVariant = Color(0xFF5A5F68),
    surfaceTint = Color(0xFF0066CC),
    inverseSurface = Color(0xFF303034),
    inverseOnSurface = Color(0xFFF2F2F6),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF8A8F98),
    outlineVariant = Color(0xFFC3C7CF),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD9D9DE),
    surfaceContainer = Color(0xFFECEDF1),
    surfaceContainerHigh = Color(0xFFE6E8EC),
    surfaceContainerHighest = Color(0xFFE0E2E7),
    surfaceContainerLow = Color(0xFFF2F2F6),
    surfaceContainerLowest = Color(0xFFFFFFFF),
)

private val OneUiDarkColors = darkColorScheme(
    primary = Color(0xFF9CC7FF),
    onPrimary = Color(0xFF00325E),
    primaryContainer = Color(0xFF004A88),
    onPrimaryContainer = Color(0xFFD6E7FF),
    inversePrimary = Color(0xFF0066CC),
    secondary = Color(0xFFBEC7D6),
    onSecondary = Color(0xFF28313D),
    secondaryContainer = Color(0xFF3F4855),
    onSecondaryContainer = Color(0xFFDDE5F0),
    tertiary = Color(0xFFA6CDEE),
    onTertiary = Color(0xFF083450),
    tertiaryContainer = Color(0xFF214B66),
    onTertiaryContainer = Color(0xFFCDE5F7),
    background = Color(0xFF101114),
    onBackground = Color(0xFFE4E5E9),
    surface = Color(0xFF101114),
    onSurface = Color(0xFFE4E5E9),
    surfaceVariant = Color(0xFF2C2F35),
    onSurfaceVariant = Color(0xFFC3C7CF),
    surfaceTint = Color(0xFF9CC7FF),
    inverseSurface = Color(0xFFE4E5E9),
    inverseOnSurface = Color(0xFF2D2E32),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8E929B),
    outlineVariant = Color(0xFF44474E),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF36373B),
    surfaceDim = Color(0xFF101114),
    surfaceContainer = Color(0xFF1E2024),
    surfaceContainerHigh = Color(0xFF282A2F),
    surfaceContainerHighest = Color(0xFF33353A),
    surfaceContainerLow = Color(0xFF191A1D),
    surfaceContainerLowest = Color(0xFF0C0D0F),
)

// ---------------------------------------------------------------------------
// One UI: Formen und Typografie
// ---------------------------------------------------------------------------

private val OneUiShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

private fun baseStyle(style: TextStyle, size: Int, weight: FontWeight, lineHeight: Int): TextStyle =
    style.copy(
        fontSize = size.sp,
        fontWeight = weight,
        lineHeight = lineHeight.sp,
    )

private val OneUiTypography = Typography().let { base ->
    base.copy(
        displayLarge = baseStyle(base.displayLarge, 52, FontWeight.Light, 60),
        displayMedium = baseStyle(base.displayMedium, 44, FontWeight.Light, 52),
        displaySmall = baseStyle(base.displaySmall, 36, FontWeight.Normal, 44),
        headlineLarge = baseStyle(base.headlineLarge, 30, FontWeight.Normal, 38),
        headlineMedium = baseStyle(base.headlineMedium, 26, FontWeight.Normal, 34),
        headlineSmall = baseStyle(base.headlineSmall, 24, FontWeight.SemiBold, 32),
        titleLarge = baseStyle(base.titleLarge, 22, FontWeight.SemiBold, 28),
        titleMedium = baseStyle(base.titleMedium, 16, FontWeight.SemiBold, 22),
        titleSmall = baseStyle(base.titleSmall, 15, FontWeight.SemiBold, 20),
        bodyLarge = baseStyle(base.bodyLarge, 16, FontWeight.Normal, 24),
        bodyMedium = baseStyle(base.bodyMedium, 14, FontWeight.Normal, 20),
        bodySmall = baseStyle(base.bodySmall, 12, FontWeight.Normal, 16),
        labelLarge = baseStyle(base.labelLarge, 14, FontWeight.SemiBold, 20),
        labelMedium = baseStyle(base.labelMedium, 12, FontWeight.Medium, 16),
        labelSmall = baseStyle(base.labelSmall, 11, FontWeight.Medium, 16),
    )
}
