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
    primary = Color(0xFF0B67D5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE3EEFC),
    onPrimaryContainer = Color(0xFF0A3A6B),
    inversePrimary = Color(0xFF9CC7FF),
    secondary = Color(0xFF4A6A8F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE8FA),
    onSecondaryContainer = Color(0xFF12406E),
    tertiary = Color(0xFF3F6B8A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDCECF7),
    onTertiaryContainer = Color(0xFF001E30),
    background = Color(0xFFF4F5F7),
    onBackground = Color(0xFF141518),
    surface = Color(0xFFF4F5F7),
    onSurface = Color(0xFF141518),
    surfaceVariant = Color(0xFFE9EBEF),
    onSurfaceVariant = Color(0xFF5F636B),
    surfaceTint = Color(0xFF0B67D5),
    inverseSurface = Color(0xFF2C2D31),
    inverseOnSurface = Color(0xFFF2F2F6),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE7E4),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF7C818A),
    outlineVariant = Color(0xFFD5D8DE),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE6E7EA),
    // One UI: weisse Karten auf hellem Grau - nicht graue Karten auf Grau.
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFB),
    surfaceContainerLowest = Color(0xFFFFFFFF),
)

private val OneUiDarkColors = darkColorScheme(
    primary = Color(0xFF6DB1FF),
    onPrimary = Color(0xFF002E51),
    primaryContainer = Color(0xFF1B3A5C),
    onPrimaryContainer = Color(0xFFCFE2FF),
    inversePrimary = Color(0xFF0B67D5),
    secondary = Color(0xFFB4C4DA),
    onSecondary = Color(0xFF1F3248),
    secondaryContainer = Color(0xFF243A52),
    onSecondaryContainer = Color(0xFFD6E4F7),
    tertiary = Color(0xFF9CC9E8),
    onTertiary = Color(0xFF0A354F),
    tertiaryContainer = Color(0xFF23425A),
    onTertiaryContainer = Color(0xFFD3E7F7),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F5),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF2F2F5),
    surfaceVariant = Color(0xFF2C2D31),
    onSurfaceVariant = Color(0xFFB6B9C0),
    surfaceTint = Color(0xFF6DB1FF),
    inverseSurface = Color(0xFFE9E9EC),
    inverseOnSurface = Color(0xFF2C2D31),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5B1515),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8A8E96),
    outlineVariant = Color(0xFF3B3D42),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF2A2B2F),
    surfaceDim = Color(0xFF000000),
    // One UI Dark: reines Schwarz als Flaeche, Karten in dunklem Grau.
    surfaceContainer = Color(0xFF171719),
    surfaceContainerHigh = Color(0xFF1C1C1E),
    surfaceContainerHighest = Color(0xFF252528),
    surfaceContainerLow = Color(0xFF0E0E10),
    surfaceContainerLowest = Color(0xFF000000),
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
