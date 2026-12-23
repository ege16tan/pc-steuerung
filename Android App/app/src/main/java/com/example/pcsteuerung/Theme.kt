package com.example.pcsteuerung

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Liefert das Farbschema passend zu Palette und Hell/Dunkel. */
fun themeColorScheme(palette: PaletteMode, darkTheme: Boolean): ColorScheme {
    return when (palette) {
        PaletteMode.ONE_UI -> if (darkTheme) OneUiDarkColors else OneUiLightColors
        PaletteMode.POLYGON -> if (darkTheme) PolygonDarkColors else PolygonLightColors
        PaletteMode.MATERIAL_YOU -> if (darkTheme) ExpressiveDarkColors else ExpressiveLightColors
    }
}

/** Typografie je Palette: Material 3 Expressive mit grossen Titeln, One UI kompakt, Polygon weich. */
fun themeTypography(palette: PaletteMode): Typography = when (palette) {
    PaletteMode.ONE_UI -> OneUiTypography
    PaletteMode.POLYGON -> PolygonTypography
    PaletteMode.MATERIAL_YOU -> ExpressiveTypography
}

/** Formen je Palette: Material 3 Expressive und Polygon verwenden grosszuegige Rundungen. */
fun themeShapes(palette: PaletteMode): Shapes = when (palette) {
    PaletteMode.ONE_UI -> OneUiShapes
    PaletteMode.POLYGON -> PolygonShapes
    PaletteMode.MATERIAL_YOU -> ExpressiveShapes
}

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
    // Tertiaere Schrift (11-13sp): mind. 4,5:1 auf #F4F5F7, Karten/Weiss und surfaceVariant.
    outline = Color(0xFF5A6170),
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

// ---------------------------------------------------------------------------
// Polygon: Farben (tiefer Navy-Verlauf, blaue Akzente, feine helle Raender)
// ---------------------------------------------------------------------------

private val PolygonLightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE7FF),
    onPrimaryContainer = Color(0xFF0B2A6B),
    inversePrimary = Color(0xFF9EC1FF),
    secondary = Color(0xFF3B6FE0),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0E9FF),
    onSecondaryContainer = Color(0xFF102A66),
    tertiary = Color(0xFF0E7490),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCFF5FC),
    onTertiaryContainer = Color(0xFF083344),
    background = Color(0xFFEEF3FF),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFF7FAFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
    surfaceTint = Color(0xFF2563EB),
    inverseSurface = Color(0xFF1E293B),
    inverseOnSurface = Color(0xFFF1F5F9),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    // Tertiaere Schrift: mind. 4,5:1 auf Verlauf (#E4EEFF) und weissen Karten.
    outline = Color(0xFF52627A),
    outlineVariant = Color(0xFFC7D2E5),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDCE5F5),
    // Polygon Light: weisse Karten auf hellem Blau.
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFEFF4FF),
    surfaceContainerLow = Color(0xFFF9FBFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
)

private val PolygonDarkColors = darkColorScheme(
    primary = Color(0xFF3B82F6),
    // Dunkles Navy statt Weiss: Weiss auf #3B82F6 erreicht nur 3,7:1.
    onPrimary = Color(0xFF06152E),
    primaryContainer = Color(0xFF1E3A6E),
    onPrimaryContainer = Color(0xFFD6E4FF),
    inversePrimary = Color(0xFF1D4ED8),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF0A1A33),
    secondaryContainer = Color(0xFF16294A),
    onSecondaryContainer = Color(0xFFD6E4FF),
    tertiary = Color(0xFF38BDF8),
    onTertiary = Color(0xFF06263A),
    tertiaryContainer = Color(0xFF0C3A57),
    onTertiaryContainer = Color(0xFFCDEFFF),
    background = Color(0xFF070B14),
    onBackground = Color(0xFFE8EEFB),
    surface = Color(0xFF070B14),
    onSurface = Color(0xFFE8EEFB),
    surfaceVariant = Color(0xFF16233D),
    onSurfaceVariant = Color(0xFFA9B7D6),
    surfaceTint = Color(0xFF3B82F6),
    inverseSurface = Color(0xFFE8EEFB),
    inverseOnSurface = Color(0xFF0B1222),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF5B1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
    // Tertiaere Schrift: mind. 4,5:1 auf Navy-Karten (#121D35) und surfaceContainerHighest.
    outline = Color(0xFF8FA3C8),
    outlineVariant = Color(0xFF2B3A5B),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF182848),
    surfaceDim = Color(0xFF070B14),
    // Polygon Dark: Navy-Karten mit abgestuften Toenen.
    surfaceContainer = Color(0xFF0E1628),
    surfaceContainerHigh = Color(0xFF121D35),
    surfaceContainerHighest = Color(0xFF1A294A),
    surfaceContainerLow = Color(0xFF0A1120),
    surfaceContainerLowest = Color(0xFF05080F),
)

// ---------------------------------------------------------------------------
// Polygon: Formen und Typografie
// ---------------------------------------------------------------------------

private val PolygonShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

private val PolygonTypography = Typography().let { base ->
    base.copy(
        displayLarge = baseStyle(base.displayLarge, 52, FontWeight.Light, 60),
        displayMedium = baseStyle(base.displayMedium, 44, FontWeight.Light, 52),
        displaySmall = baseStyle(base.displaySmall, 36, FontWeight.Normal, 44),
        headlineLarge = baseStyle(base.headlineLarge, 30, FontWeight.Normal, 38),
        headlineMedium = baseStyle(base.headlineMedium, 26, FontWeight.Normal, 34),
        headlineSmall = baseStyle(base.headlineSmall, 24, FontWeight.SemiBold, 32),
        titleLarge = baseStyle(base.titleLarge, 24, FontWeight.SemiBold, 30),
        titleMedium = baseStyle(base.titleMedium, 17, FontWeight.SemiBold, 24),
        titleSmall = baseStyle(base.titleSmall, 15, FontWeight.SemiBold, 20),
        bodyLarge = baseStyle(base.bodyLarge, 16, FontWeight.Normal, 24),
        bodyMedium = baseStyle(base.bodyMedium, 14, FontWeight.Normal, 20),
        bodySmall = baseStyle(base.bodySmall, 12, FontWeight.Normal, 16),
        labelLarge = baseStyle(base.labelLarge, 14, FontWeight.SemiBold, 20),
        labelMedium = baseStyle(base.labelMedium, 12, FontWeight.Medium, 16),
        labelSmall = baseStyle(base.labelSmall, 11, FontWeight.Medium, 16),
    )
}


private val ExpressiveLightColors = lightColorScheme(
    primary = Color(0xFF6750A4), onPrimary = Color.White,
    primaryContainer = Color(0xFFE5D6FF), onPrimaryContainer = Color(0xFF30204E),
    secondary = Color(0xFF625B71), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9DDFF), onSecondaryContainer = Color(0xFF30204E),
    background = Color(0xFFF4F1FB), onBackground = Color(0xFF282438),
    surface = Color(0xFFFFFBFF), onSurface = Color(0xFF282438),
    surfaceVariant = Color(0xFFE4DEED), onSurfaceVariant = Color(0xFF625E72),
    outline = Color(0xFF625E72), outlineVariant = Color(0xFFE4DEED),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8F5FC),
    surfaceContainer = Color(0xFFFFFBFF), surfaceContainerHigh = Color(0xFFFFFBFF),
    surfaceContainerHighest = Color(0xFFE9DDFF),
)

private val ExpressiveDarkColors = darkColorScheme(
    primary = Color(0xFFD2BCFF), onPrimary = Color(0xFF38236C),
    primaryContainer = Color(0xFF443368), onPrimaryContainer = Color(0xFFECE6F5),
    secondary = Color(0xFFCEC2E0), onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF443368), onSecondaryContainer = Color(0xFFECE6F5),
    background = Color(0xFF171421), onBackground = Color(0xFFECE6F5),
    surface = Color(0xFF242030), onSurface = Color(0xFFECE6F5),
    surfaceVariant = Color(0xFF484255), onSurfaceVariant = Color(0xFFC5BED3),
    outline = Color(0xFFC5BED3), outlineVariant = Color(0xFF484255),
    surfaceContainerLowest = Color(0xFF171421), surfaceContainerLow = Color(0xFF201C2B),
    surfaceContainer = Color(0xFF242030), surfaceContainerHigh = Color(0xFF242030),
    surfaceContainerHighest = Color(0xFF443368),
)

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(18.dp),
    medium = RoundedCornerShape(26.dp), large = RoundedCornerShape(32.dp), extraLarge = RoundedCornerShape(36.dp),
)

private val ExpressiveTypography = Typography().let { base ->
    base.copy(
        displaySmall = baseStyle(base.displaySmall, 40, FontWeight.Bold, 46),
        headlineLarge = baseStyle(base.headlineLarge, 36, FontWeight.Bold, 42),
        headlineMedium = baseStyle(base.headlineMedium, 30, FontWeight.Bold, 36),
        headlineSmall = baseStyle(base.headlineSmall, 28, FontWeight.Bold, 34),
        titleLarge = baseStyle(base.titleLarge, 22, FontWeight.Bold, 28),
        titleMedium = baseStyle(base.titleMedium, 17, FontWeight.SemiBold, 23),
    )
}
