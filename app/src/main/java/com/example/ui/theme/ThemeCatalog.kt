package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

enum class ThemeAppearanceMode(val label: String) {
    AUTO("Auto"),
    LIGHT("Light"),
    DARK("Dark");

    companion object {
        fun fromRaw(raw: String?): ThemeAppearanceMode =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

enum class ScholarAppTheme(
    val displayName: String,
    val subtitle: String
) {
    RETRO_AMBER_SLATE(
        displayName = "Retro Amber & Slate",
        subtitle = "Warm paper & charcoal"
    ),
    OCEAN_INDIGO_NAVY(
        displayName = "Ocean / Indigo Navy",
        subtitle = "Crisp sky & midnight navy"
    ),
    FOREST_SAGE(
        displayName = "Forest / Sage",
        subtitle = "Mint linen & evergreen"
    ),
    BERDIC_BERRY_CRIMSON(
        displayName = "Berdic Berry / Crimson",
        subtitle = "Blush rose & deep wine"
    ),
    ROYAL_VIOLET(
        displayName = "Royal Violet",
        subtitle = "Lilac mist & obsidian"
    ),
    TEAL_CYAN_BREEZE(
        displayName = "Teal / Cyan Breeze",
        subtitle = "Aqua paper & abyssal teal"
    ),
    LAVENDER_PLUM(
        displayName = "Lavender & Plum",
        subtitle = "Pastel orchid & aubergine"
    ),
    NORDIC_SKY_BLUE(
        displayName = "Nordic Sky & Blue",
        subtitle = "Frost ice & fjord blue"
    ),
    MATCHA_MOSS(
        displayName = "Matcha & Moss",
        subtitle = "Japanese tea garden"
    ),
    SUNSET_TERRACOTTA(
        displayName = "Sunset Terracotta",
        subtitle = "Warm clay & desert dusk"
    ),
    MIDNIGHT_ELECTRIC_CYBERPUNK(
        displayName = "Midnight Electric",
        subtitle = "Neon & high-contrast tech"
    ),
    SANDSTONE_SAFARI(
        displayName = "Sandstone & Safari",
        subtitle = "Khaki, olive & warm earth"
    );

    companion object {
        fun fromRaw(raw: String?): ScholarAppTheme =
            entries.firstOrNull { it.name == raw } ?: RETRO_AMBER_SLATE
    }
}

fun resolveDarkTheme(
    appearance: ThemeAppearanceMode,
    legacyDarkStudyTheme: Boolean,
    systemDark: Boolean
): Boolean = when (appearance) {
    ThemeAppearanceMode.AUTO -> legacyDarkStudyTheme || systemDark
    ThemeAppearanceMode.LIGHT -> false
    ThemeAppearanceMode.DARK -> true
}

fun ScholarAppTheme.colorScheme(darkTheme: Boolean): ColorScheme = when (this) {
    ScholarAppTheme.RETRO_AMBER_SLATE -> if (darkTheme) WarmCharcoalDarkScheme else WarmPaperLightScheme
    ScholarAppTheme.OCEAN_INDIGO_NAVY -> if (darkTheme) OceanIndigoDarkScheme else OceanIndigoLightScheme
    ScholarAppTheme.FOREST_SAGE -> if (darkTheme) ForestSageDarkScheme else ForestSageLightScheme
    ScholarAppTheme.BERDIC_BERRY_CRIMSON -> if (darkTheme) BerdicBerryDarkScheme else BerdicBerryLightScheme
    ScholarAppTheme.ROYAL_VIOLET -> if (darkTheme) RoyalVioletDarkScheme else RoyalVioletLightScheme
    ScholarAppTheme.TEAL_CYAN_BREEZE -> if (darkTheme) TealBreezeDarkScheme else TealBreezeLightScheme
    ScholarAppTheme.LAVENDER_PLUM -> if (darkTheme) LavenderPlumDarkScheme else LavenderPlumLightScheme
    ScholarAppTheme.NORDIC_SKY_BLUE -> if (darkTheme) NordicSkyDarkScheme else NordicSkyLightScheme
    ScholarAppTheme.MATCHA_MOSS -> if (darkTheme) MatchaMossDarkScheme else MatchaMossLightScheme
    ScholarAppTheme.SUNSET_TERRACOTTA -> if (darkTheme) SunsetTerracottaDarkScheme else SunsetTerracottaLightScheme
    ScholarAppTheme.MIDNIGHT_ELECTRIC_CYBERPUNK -> if (darkTheme) MidnightElectricDarkScheme else MidnightElectricLightScheme
    ScholarAppTheme.SANDSTONE_SAFARI -> if (darkTheme) SandstoneSafariDarkScheme else SandstoneSafariLightScheme
}

// 1. Ocean / Indigo Navy
private val OceanIndigoLightScheme = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF0F766E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF134E4A),
    tertiary = Color(0xFF0284C7),
    onTertiary = Color.White,
    background = Color(0xFFF3F7FD),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFE7EFFA),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD8EC),
    outlineVariant = Color(0xFFCBD8EC),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val OceanIndigoDarkScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF082032),
    primaryContainer = Color(0xFF173558),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = Color(0xFF2DD4BF),
    onSecondary = Color(0xFF062522),
    secondaryContainer = Color(0xFF124440),
    onSecondaryContainer = Color(0xFF99F6E4),
    tertiary = Color(0xFF60A5FA),
    onTertiary = Color(0xFF0B192C),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFE2E8F0),
    surface = Color(0xFF121C2F),
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF19253C),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF293B59),
    outlineVariant = Color(0xFF293B59),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 2. Forest / Sage
private val ForestSageLightScheme = lightColorScheme(
    primary = Color(0xFF1E6F4E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1FAE5),
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = Color(0xFF2E7D5B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8F3DC),
    onSecondaryContainer = Color(0xFF1B4332),
    tertiary = Color(0xFF40916C),
    onTertiary = Color.White,
    background = Color(0xFFF3F7F4),
    onBackground = Color(0xFF14241B),
    surface = Color(0xFFE6EFE8),
    onSurface = Color(0xFF14241B),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF486352),
    outline = Color(0xFFC8DCCD),
    outlineVariant = Color(0xFFC8DCCD),
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val ForestSageDarkScheme = darkColorScheme(
    primary = Color(0xFF52B788),
    onPrimary = Color(0xFF072115),
    primaryContainer = Color(0xFF183D2D),
    onPrimaryContainer = Color(0xFFB7E4C7),
    secondary = Color(0xFF6EE7B7),
    onSecondary = Color(0xFF06251A),
    secondaryContainer = Color(0xFF153B2E),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = Color(0xFF74C69D),
    onTertiary = Color(0xFF082216),
    background = Color(0xFF0C1812),
    onBackground = Color(0xFFE6F2EA),
    surface = Color(0xFF14241C),
    onSurface = Color(0xFFE6F2EA),
    surfaceVariant = Color(0xFF1B2F25),
    onSurfaceVariant = Color(0xFF9DB8A7),
    outline = Color(0xFF2A4537),
    outlineVariant = Color(0xFF2A4537),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 3. Berdic Berry / Crimson Mauve
private val BerdicBerryLightScheme = lightColorScheme(
    primary = Color(0xFF9E1F46),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFADCE4),
    onPrimaryContainer = Color(0xFF590D24),
    secondary = Color(0xFF883C55),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF5E1E7),
    onSecondaryContainer = Color(0xFF4B1628),
    tertiary = Color(0xFFBE185D),
    onTertiary = Color.White,
    background = Color(0xFFFBF4F5),
    onBackground = Color(0xFF2B1219),
    surface = Color(0xFFF4E6E8),
    onSurface = Color(0xFF2B1219),
    surfaceVariant = Color(0xFFFFFBFB),
    onSurfaceVariant = Color(0xFF734B56),
    outline = Color(0xFFE5CBD1),
    outlineVariant = Color(0xFFE5CBD1),
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val BerdicBerryDarkScheme = darkColorScheme(
    primary = Color(0xFFFB7185),
    onPrimary = Color(0xFF330814),
    primaryContainer = Color(0xFF4D1929),
    onPrimaryContainer = Color(0xFFFECDD3),
    secondary = Color(0xFFF472B6),
    onSecondary = Color(0xFF300A1F),
    secondaryContainer = Color(0xFF471A2F),
    onSecondaryContainer = Color(0xFFFBCFE8),
    tertiary = Color(0xFFFDA4AF),
    onTertiary = Color(0xFF330915),
    background = Color(0xFF180B0F),
    onBackground = Color(0xFFF7E8EC),
    surface = Color(0xFF241217),
    onSurface = Color(0xFFF7E8EC),
    surfaceVariant = Color(0xFF2F181F),
    onSurfaceVariant = Color(0xFFC49DA7),
    outline = Color(0xFF4A2530),
    outlineVariant = Color(0xFF4A2530),
    error = Color(0xFFFCA5A5),
    onError = Color(0xFF3B0909),
    errorContainer = Color(0xFF6B1D1D),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 4. Royal Violet
private val RoyalVioletLightScheme = lightColorScheme(
    primary = Color(0xFF6D28D9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE9FE),
    onPrimaryContainer = Color(0xFF3B0764),
    secondary = Color(0xFF7C3AED),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF3E8FF),
    onSecondaryContainer = Color(0xFF4C1D95),
    tertiary = Color(0xFF9333EA),
    onTertiary = Color.White,
    background = Color(0xFFF8F5FD),
    onBackground = Color(0xFF1B112E),
    surface = Color(0xFFEDE7F8),
    onSurface = Color(0xFF1B112E),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF5E4E7A),
    outline = Color(0xFFDAD0EE),
    outlineVariant = Color(0xFFDAD0EE),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val RoyalVioletDarkScheme = darkColorScheme(
    primary = Color(0xFFA855F7),
    onPrimary = Color(0xFF1D0636),
    primaryContainer = Color(0xFF3B1F6E),
    onPrimaryContainer = Color(0xFFE9D5FF),
    secondary = Color(0xFFC084FC),
    onSecondary = Color(0xFF23083D),
    secondaryContainer = Color(0xFF341B5E),
    onSecondaryContainer = Color(0xFFF3E8FF),
    tertiary = Color(0xFFD8B4FE),
    onTertiary = Color(0xFF250B40),
    background = Color(0xFF100B1C),
    onBackground = Color(0xFFEFEAF8),
    surface = Color(0xFF19122B),
    onSurface = Color(0xFFEFEAF8),
    surfaceVariant = Color(0xFF231A3A),
    onSurfaceVariant = Color(0xFFB3A3CF),
    outline = Color(0xFF382B59),
    outlineVariant = Color(0xFF382B59),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 5. Teal / Cyan Breeze
private val TealBreezeLightScheme = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF134E4A),
    secondary = Color(0xFF0D9488),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5F7F3),
    onSecondaryContainer = Color(0xFF0E4742),
    tertiary = Color(0xFF0891B2),
    onTertiary = Color.White,
    background = Color(0xFFF1FAFA),
    onBackground = Color(0xFF0D2426),
    surface = Color(0xFFE2F3F3),
    onSurface = Color(0xFF0D2426),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF3F686B),
    outline = Color(0xFFC2E1E1),
    outlineVariant = Color(0xFFC2E1E1),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val TealBreezeDarkScheme = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF052422),
    primaryContainer = Color(0xFF114446),
    onPrimaryContainer = Color(0xFF99F6E4),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF062624),
    secondaryContainer = Color(0xFF133E3E),
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = Color(0xFF22D3EE),
    onTertiary = Color(0xFF052329),
    background = Color(0xFF08181A),
    onBackground = Color(0xFFE0F4F4),
    surface = Color(0xFF0F2528),
    onSurface = Color(0xFFE0F4F4),
    surfaceVariant = Color(0xFF163337),
    onSurfaceVariant = Color(0xFF91BCBF),
    outline = Color(0xFF234B50),
    outlineVariant = Color(0xFF234B50),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 6. Lavender & Plum
private val LavenderPlumLightScheme = lightColorScheme(
    primary = Color(0xFF86198F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFAE8FF),
    onPrimaryContainer = Color(0xFF4A044E),
    secondary = Color(0xFFA21CAF),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF5DDFB),
    onSecondaryContainer = Color(0xFF581061),
    tertiary = Color(0xFFC026D3),
    onTertiary = Color.White,
    background = Color(0xFFFBF5FC),
    onBackground = Color(0xFF27112B),
    surface = Color(0xFFF3E8F6),
    onSurface = Color(0xFF27112B),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF6D4A75),
    outline = Color(0xFFE3CBE8),
    outlineVariant = Color(0xFFE3CBE8),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val LavenderPlumDarkScheme = darkColorScheme(
    primary = Color(0xFFE879F9),
    onPrimary = Color(0xFF2F0636),
    primaryContainer = Color(0xFF541663),
    onPrimaryContainer = Color(0xFFF5D0FE),
    secondary = Color(0xFFF0ABFC),
    onSecondary = Color(0xFF33073B),
    secondaryContainer = Color(0xFF491854),
    onSecondaryContainer = Color(0xFFFAE8FF),
    tertiary = Color(0xFFD946EF),
    onTertiary = Color(0xFF2E0536),
    background = Color(0xFF16091A),
    onBackground = Color(0xFFF6EBF8),
    surface = Color(0xFF221028),
    onSurface = Color(0xFFF6EBF8),
    surfaceVariant = Color(0xFF2D1635),
    onSurfaceVariant = Color(0xFFC29EC9),
    outline = Color(0xFF472552),
    outlineVariant = Color(0xFF472552),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 7. Nordic Sky & Blue
private val NordicSkyLightScheme = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFF2563EB),
    onTertiary = Color.White,
    background = Color(0xFFF4F8FD),
    onBackground = Color(0xFF0F1E33),
    surface = Color(0xFFE8F0FA),
    onSurface = Color(0xFF0F1E33),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF4A607D),
    outline = Color(0xFFCFDDF0),
    outlineVariant = Color(0xFFCFDDF0),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val NordicSkyDarkScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF081B33),
    primaryContainer = Color(0xFF163861),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF062033),
    secondaryContainer = Color(0xFF123654),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFF93C5FD),
    onTertiary = Color(0xFF0A1D36),
    background = Color(0xFF0B1522),
    onBackground = Color(0xFFE5EFFA),
    surface = Color(0xFF132133),
    onSurface = Color(0xFFE5EFFA),
    surfaceVariant = Color(0xFF1B2E45),
    onSurfaceVariant = Color(0xFF98B0CC),
    outline = Color(0xFF2B4463),
    outlineVariant = Color(0xFF2B4463),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 8. Matcha & Moss
private val MatchaMossLightScheme = lightColorScheme(
    primary = Color(0xFF4D6B2A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2EDC9),
    onPrimaryContainer = Color(0xFF273912),
    secondary = Color(0xFF3F6212),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAF3D4),
    onSecondaryContainer = Color(0xFF23380A),
    tertiary = Color(0xFF658238),
    onTertiary = Color.White,
    background = Color(0xFFF6F8F0),
    onBackground = Color(0xFF1D2414),
    surface = Color(0xFFEAF0DC),
    onSurface = Color(0xFF1D2414),
    surfaceVariant = Color(0xFFFCFDF8),
    onSurfaceVariant = Color(0xFF556341),
    outline = Color(0xFFD2DEC0),
    outlineVariant = Color(0xFFD2DEC0),
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val MatchaMossDarkScheme = darkColorScheme(
    primary = Color(0xFFA3C962),
    onPrimary = Color(0xFF1A260B),
    primaryContainer = Color(0xFF2E4218),
    onPrimaryContainer = Color(0xFFDDF0B4),
    secondary = Color(0xFFBEF264),
    onSecondary = Color(0xFF1B2908),
    secondaryContainer = Color(0xFF2A3E14),
    onSecondaryContainer = Color(0xFFECFCCB),
    tertiary = Color(0xFF94BD5B),
    onTertiary = Color(0xFF172409),
    background = Color(0xFF12170C),
    onBackground = Color(0xFFEBF1E0),
    surface = Color(0xFF1B2313),
    onSurface = Color(0xFFEBF1E0),
    surfaceVariant = Color(0xFF242F19),
    onSurfaceVariant = Color(0xFFA7B890),
    outline = Color(0xFF384828),
    outlineVariant = Color(0xFF384828),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 9. Sunset Terracotta
private val SunsetTerracottaLightScheme = lightColorScheme(
    primary = Color(0xFFC2410C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFEDD5),
    onPrimaryContainer = Color(0xFF6B2206),
    secondary = Color(0xFFB45309),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFCE6D5),
    onSecondaryContainer = Color(0xFF5E2607),
    tertiary = Color(0xFFEA580C),
    onTertiary = Color.White,
    background = Color(0xFFFDF5F0),
    onBackground = Color(0xFF2A1710),
    surface = Color(0xFFF7E8DF),
    onSurface = Color(0xFF2A1710),
    surfaceVariant = Color(0xFFFFFBF8),
    onSurfaceVariant = Color(0xFF785041),
    outline = Color(0xFFE8CFC2),
    outlineVariant = Color(0xFFE8CFC2),
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val SunsetTerracottaDarkScheme = darkColorScheme(
    primary = Color(0xFFFB923C),
    onPrimary = Color(0xFF331405),
    primaryContainer = Color(0xFF592513),
    onPrimaryContainer = Color(0xFFFED7AA),
    secondary = Color(0xFFFDBA74),
    onSecondary = Color(0xFF331705),
    secondaryContainer = Color(0xFF4F2212),
    onSecondaryContainer = Color(0xFFFFEDD5),
    tertiary = Color(0xFFF97316),
    onTertiary = Color(0xFF2E1004),
    background = Color(0xFF1A0F0B),
    onBackground = Color(0xFFF8ECE6),
    surface = Color(0xFF261712),
    onSurface = Color(0xFFF8ECE6),
    surfaceVariant = Color(0xFF321F18),
    onSurfaceVariant = Color(0xFFC9A495),
    outline = Color(0xFF4D3025),
    outlineVariant = Color(0xFF4D3025),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)

// 10. Midnight Electric / Cyberpunk
private val MidnightElectricLightScheme = lightColorScheme(
    primary = Color(0xFF4338CA),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E7FF),
    onPrimaryContainer = Color(0xFF1E1B4B),
    secondary = Color(0xFF0891B2),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFFAFE),
    onSecondaryContainer = Color(0xFF164E63),
    tertiary = Color(0xFF7C3AED),
    onTertiary = Color.White,
    background = Color(0xFFF4F6FF),
    onBackground = Color(0xFF0D1024),
    surface = Color(0xFFE8ECFF),
    onSurface = Color(0xFF0D1024),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF4A527A),
    outline = Color(0xFFCBD4FA),
    outlineVariant = Color(0xFFCBD4FA),
    error = Color(0xFFE11D48),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF881337)
)

private val MidnightElectricDarkScheme = darkColorScheme(
    primary = Color(0xFF22D3EE),
    onPrimary = Color(0xFF051C24),
    primaryContainer = Color(0xFF11374A),
    onPrimaryContainer = Color(0xFFA5F3FC),
    secondary = Color(0xFFA855F7),
    onSecondary = Color(0xFF1E0636),
    secondaryContainer = Color(0xFF2B194D),
    onSecondaryContainer = Color(0xFFE9D5FF),
    tertiary = Color(0xFF818CF8),
    onTertiary = Color(0xFF0C1036),
    background = Color(0xFF090B12),
    onBackground = Color(0xFFEEF2FF),
    surface = Color(0xFF111522),
    onSurface = Color(0xFFEEF2FF),
    surfaceVariant = Color(0xFF181D2F),
    onSurfaceVariant = Color(0xFF9AA4CC),
    outline = Color(0xFF293252),
    outlineVariant = Color(0xFF293252),
    error = Color(0xFFFB7185),
    onError = Color(0xFF2E0711),
    errorContainer = Color(0xFF5C1526),
    onErrorContainer = Color(0xFFFFE4E6)
)

// 11. Sandstone & Safari
private val SandstoneSafariLightScheme = lightColorScheme(
    primary = Color(0xFF6B5B2B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE4C2),
    onPrimaryContainer = Color(0xFF332A10),
    secondary = Color(0xFF5F6B3A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4E9D1),
    onSecondaryContainer = Color(0xFF2B3317),
    tertiary = Color(0xFF8C7335),
    onTertiary = Color.White,
    background = Color(0xFFF7F3E8),
    onBackground = Color(0xFF262216),
    surface = Color(0xFFEDE5D2),
    onSurface = Color(0xFF262216),
    surfaceVariant = Color(0xFFFCF9F1),
    onSurfaceVariant = Color(0xFF665E46),
    outline = Color(0xFFDAD0B8),
    outlineVariant = Color(0xFFDAD0B8),
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val SandstoneSafariDarkScheme = darkColorScheme(
    primary = Color(0xFFD4B85A),
    onPrimary = Color(0xFF241E0A),
    primaryContainer = Color(0xFF463C1A),
    onPrimaryContainer = Color(0xFFF4E6B0),
    secondary = Color(0xFFAAB879),
    onSecondary = Color(0xFF1E2210),
    secondaryContainer = Color(0xFF363D21),
    onSecondaryContainer = Color(0xFFDDE6BE),
    tertiary = Color(0xFFE0C56E),
    onTertiary = Color(0xFF26200B),
    background = Color(0xFF17150F),
    onBackground = Color(0xFFF2ECE0),
    surface = Color(0xFF221F16),
    onSurface = Color(0xFFF2ECE0),
    surfaceVariant = Color(0xFF2C281D),
    onSurfaceVariant = Color(0xFFB8AF96),
    outline = Color(0xFF443E2D),
    outlineVariant = Color(0xFF443E2D),
    error = Color(0xFFF87171),
    onError = Color(0xFF2D0A0A),
    errorContainer = Color(0xFF5C1919),
    onErrorContainer = Color(0xFFFEE2E2)
)
