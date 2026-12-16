package dev.junta.firmamobile.ui.theme

/** Opaque sRGB tokens, independent of Android so fallback contrast is JVM-testable. */
internal data class JuntaPalette(
    val paper: Long,
    val paperElevated: Long,
    val ink: Long,
    val teal: Long,
    val tealBright: Long,
    val tealDark: Long,
    val mutedInk: Long,
    val hairline: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val surfaceVariant: Long,
    val error: Long,
    val onError: Long,
)

// "F" device palette: warm grey body, graphite ink and a deep orange that stays legible as text.
internal val JuntaLightPalette = JuntaPalette(
    paper = 0xFFF8F6F2,
    paperElevated = 0xFFFFFEFA,
    ink = 0xFF221F23,
    teal = 0xFFAC390E,
    tealBright = 0xFFB53F0E,
    tealDark = 0xFF883006,
    mutedInk = 0xFF665F63,
    hairline = 0xFFDED9D5,
    primaryContainer = 0xFFFFE5D2,
    onPrimaryContainer = 0xFF993009,
    surfaceVariant = 0xFFEFEDEA,
    error = 0xFFB22437,
    onError = 0xFFFFFFFF,
)

// Graphite night variant: separate the body, plate and elevated Material containers.
// #20231D belongs to bounded v15 cards. Unbounded Material surfaces need a further lift
// for a >= 1.15:1 ramp between the canvas, surfaces, containers and outlines.
internal val JuntaDarkPalette = JuntaPalette(
    paper = 0xFF111117,
    paperElevated = 0xFF22222C,
    ink = 0xFFFFF9F1,
    teal = 0xFFFF9E66,
    tealBright = 0xFFFFBD81,
    tealDark = 0xFFFA8948,
    mutedInk = 0xFFC1BECA,
    hairline = 0xFF44434D,
    primaryContainer = 0xFF45271E,
    onPrimaryContainer = 0xFFFFBD81,
    surfaceVariant = 0xFF2B2B35,
    error = 0xFFFF99A2,
    onError = 0xFF5C001F,
)

/** Remaining Material roles, derived from the brand palette for dialogs, menus and fields. */
internal data class JuntaSchemeExtras(
    val inversePrimary: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val tertiary: Long,
    val onTertiary: Long,
    val tertiaryContainer: Long,
    val onTertiaryContainer: Long,
    val inverseSurface: Long,
    val inverseOnSurface: Long,
    val errorContainer: Long,
    val onErrorContainer: Long,
    val outline: Long,
    val surfaceDim: Long,
    val surfaceBright: Long,
    val surfaceContainerLowest: Long,
    val surfaceContainerLow: Long,
    val surfaceContainer: Long,
    val surfaceContainerHigh: Long,
    val surfaceContainerHighest: Long,
)

internal val JuntaLightExtras = JuntaSchemeExtras(
    inversePrimary = 0xFFFF9E66,
    secondaryContainer = 0xFFEAE9FC,
    onSecondaryContainer = 0xFF343161,
    tertiary = 0xFF08675D,
    onTertiary = 0xFFFFFFFF,
    tertiaryContainer = 0xFFE4F3EE,
    onTertiaryContainer = 0xFF08675D,
    inverseSurface = 0xFF25242D,
    inverseOnSurface = 0xFFF8F6F2,
    errorContainer = 0xFFF6DCD7,
    onErrorContainer = 0xFF5C1410,
    outline = 0xFF70686A,
    surfaceDim = 0xFFE4DFDB,
    surfaceBright = 0xFFFFFAF5,
    surfaceContainerLowest = 0xFFFFFFFF,
    surfaceContainerLow = 0xFFFBF9F5,
    surfaceContainer = 0xFFF3F1EE,
    surfaceContainerHigh = 0xFFF8F6F2,
    surfaceContainerHighest = 0xFFEFEDEA,
)

internal val JuntaDarkExtras = JuntaSchemeExtras(
    inversePrimary = 0xFFAC390E,
    secondaryContainer = 0xFF373449,
    onSecondaryContainer = 0xFFE2E1FF,
    tertiary = 0xFF83DFCC,
    onTertiary = 0xFF113630,
    tertiaryContainer = 0xFF183636,
    onTertiaryContainer = 0xFF83DFCC,
    inverseSurface = 0xFFF8F6F2,
    inverseOnSurface = 0xFF221F23,
    errorContainer = 0xFF5C1410,
    onErrorContainer = 0xFFFFDAD4,
    outline = 0xFFAEABBA,
    surfaceDim = JuntaDarkPalette.paper,
    surfaceBright = 0xFF454550,
    surfaceContainerLowest = 0xFF101016,
    surfaceContainerLow = 0xFF1C1C25,
    surfaceContainer = JuntaDarkPalette.paperElevated,
    surfaceContainerHigh = 0xFF2B2B35,
    surfaceContainerHighest = 0xFF33333F,
)

internal enum class JuntaThemeVariant(val dynamic: Boolean) {
    LIGHT(false),
    DARK(false),
    DYNAMIC_LIGHT(true),
    DYNAMIC_DARK(true),
}

private const val DYNAMIC_COLOR_MIN_SDK = 31

internal fun selectJuntaTheme(
    darkTheme: Boolean,
    dynamicColor: Boolean,
    sdkInt: Int,
): JuntaThemeVariant = when {
    dynamicColor && sdkInt >= DYNAMIC_COLOR_MIN_SDK -> {
        if (darkTheme) JuntaThemeVariant.DYNAMIC_DARK else JuntaThemeVariant.DYNAMIC_LIGHT
    }
    darkTheme -> JuntaThemeVariant.DARK
    else -> JuntaThemeVariant.LIGHT
}
