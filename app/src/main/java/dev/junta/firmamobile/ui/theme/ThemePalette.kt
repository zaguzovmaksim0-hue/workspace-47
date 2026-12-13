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
    paper = 0xFFEAE7E1,
    paperElevated = 0xFFFFFFFF,
    ink = 0xFF1B1917,
    teal = 0xFFA83C1C,
    tealBright = 0xFFAC3F1F,
    tealDark = 0xFF8A3015,
    mutedInk = 0xFF524E48,
    hairline = 0xFFD6D1C8,
    primaryContainer = 0xFFFBF1EC,
    onPrimaryContainer = 0xFFA83C1C,
    surfaceVariant = 0xFFF4F2EE,
    error = 0xFFB3261E,
    onError = 0xFFFFFFFF,
)

// Graphite night variant: separate the body, plate and elevated Material containers.
// #20231D belongs to bounded v15 cards. Unbounded Material surfaces need a further lift
// for a >= 1.15:1 ramp between the canvas, surfaces, containers and outlines.
internal val JuntaDarkPalette = JuntaPalette(
    paper = 0xFF181A15,
    paperElevated = 0xFF252923,
    ink = 0xFFF4F4F0,
    teal = 0xFFF09D74,
    tealBright = 0xFFF8D5B0,
    tealDark = 0xFFDE7646,
    mutedInk = 0xFFB7BAB1,
    hairline = 0xFF4D5346,
    primaryContainer = 0xFF6E2C11,
    onPrimaryContainer = 0xFFF8D5B0,
    surfaceVariant = 0xFF2B2F27,
    error = 0xFFFFB4AB,
    onError = 0xFF690005,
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
    inversePrimary = 0xFFFFB59A,
    secondaryContainer = 0xFFDCD9D2,
    onSecondaryContainer = 0xFF2B2B2B,
    tertiary = 0xFF1E5F48,
    onTertiary = 0xFFFFFFFF,
    tertiaryContainer = 0xFFE7F3ED,
    onTertiaryContainer = 0xFF1E5F48,
    inverseSurface = 0xFF2E2E2B,
    inverseOnSurface = 0xFFF1EFEA,
    errorContainer = 0xFFF6DCD7,
    onErrorContainer = 0xFF5C1410,
    outline = 0xFF666159,
    surfaceDim = 0xFFD8D5CE,
    surfaceBright = 0xFFF7F6F2,
    surfaceContainerLowest = 0xFFFFFFFF,
    surfaceContainerLow = 0xFFF5F3EF,
    surfaceContainer = 0xFFF4F2EE,
    surfaceContainerHigh = 0xFFF5F3EF,
    surfaceContainerHighest = 0xFFE4E0D8,
)

internal val JuntaDarkExtras = JuntaSchemeExtras(
    inversePrimary = 0xFFA93C13,
    secondaryContainer = 0xFF2F302C,
    onSecondaryContainer = 0xFFECE9E2,
    tertiary = 0xFF6EE7A8,
    onTertiary = 0xFF0B3A12,
    tertiaryContainer = 0xFF192E22,
    onTertiaryContainer = 0xFF6EE7A8,
    inverseSurface = 0xFFE6E3DC,
    inverseOnSurface = 0xFF2B2B2B,
    errorContainer = 0xFF5C1410,
    onErrorContainer = 0xFFFFDAD4,
    outline = 0xFF91968B,
    surfaceDim = JuntaDarkPalette.paper,
    surfaceBright = 0xFF3E3F39,
    surfaceContainerLowest = 0xFF141612,
    surfaceContainerLow = 0xFF20231D,
    surfaceContainer = JuntaDarkPalette.paperElevated,
    surfaceContainerHigh = 0xFF30352D,
    surfaceContainerHighest = 0xFF3C4136,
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
