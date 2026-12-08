package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val WarmPaperLightScheme = lightColorScheme(
    primary = AmberPrimary,
    onPrimary = Color.White,
    primaryContainer = AmberContainer,
    onPrimaryContainer = OnAmberContainer,
    secondary = SageSynced,
    onSecondary = Color.White,
    secondaryContainer = SageContainer,
    onSecondaryContainer = Color(0xFF0E3B2E),
    tertiary = AmberGold,
    onTertiary = Color.White,
    background = PaperCreamBg,
    onBackground = EspressoInk,
    surface = PaperLinenSurface,
    onSurface = EspressoInk,
    surfaceVariant = PaperCardElevated,
    onSurfaceVariant = UmberSecondary,
    outline = PaperBorder,
    outlineVariant = PaperBorder,
    error = TerracottaError,
    onError = Color.White,
    errorContainer = TerracottaContainer,
    onErrorContainer = Color(0xFF7F1D1D)
)

private val WarmCharcoalDarkScheme = darkColorScheme(
    primary = AmberDarkPrimary,
    onPrimary = CharcoalBg,
    primaryContainer = AmberDarkContainer,
    onPrimaryContainer = Color(0xFFFDE68A),
    secondary = SageDark,
    onSecondary = CharcoalBg,
    secondaryContainer = Color(0xFF143D32),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = AmberGold,
    onTertiary = CharcoalBg,
    background = CharcoalBg,
    onBackground = ParchmentInk,
    surface = CharcoalSurface,
    onSurface = ParchmentInk,
    surfaceVariant = CharcoalCard,
    onSurfaceVariant = WarmTaupeSecondary,
    outline = CharcoalBorder,
    outlineVariant = CharcoalBorder,
    error = Color(0xFFF87171),
    onError = CharcoalBg,
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

val ScholarInkShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun ScholarInkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) WarmCharcoalDarkScheme else WarmPaperLightScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = ScholarInkTypography,
        shapes = ScholarInkShapes,
        content = content
    )
}
