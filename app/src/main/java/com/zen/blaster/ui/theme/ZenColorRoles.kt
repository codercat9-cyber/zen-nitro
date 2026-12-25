package com.zen.blaster.ui.theme

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class ZenThemeMode(val id: String, val label: String) {
    DARK("dark", "Тёмная"),
    LIGHT("light", "Светлая"),
    SYSTEM("system", "Системная");

    companion object {
        fun fromId(id: String?): ZenThemeMode =
            entries.firstOrNull { it.id == id } ?: DARK
    }
}

/**
 * Семантическая спецификация одной брендовой темы Zen Nitro.
 * Формирует полную M3-пару схем: тёмную (графитовая база, без OLED smearing),
 * AMOLED (чисто чёрная база для экономии батареи) и светлую.
 */
@Immutable
data class ZenPalette(
    val id: String,
    val name: String,
    val about: String,
    val bg: Color,
    val card: Color,
    val divider: Color,
    val accent: Color,
    val accent2: Color,
    val gray: Color,
    val surfaceLowest: Color,
    val surfaceLow: Color,
    val surfaceContainer: Color,
    val surfaceHigh: Color,
    val surfaceHighest: Color,
    val outline: Color,
    val lightPrimary: Color,
    val lightSecondary: Color,
    val lightPrimaryContainer: Color,
    val lightOnPrimaryContainer: Color,
    val lightSecondaryContainer: Color,
    val lightOnSecondaryContainer: Color,
    val lightBg: Color,
    val lightSurfaceLow: Color,
    val lightSurface: Color,
    val lightSurfaceHigh: Color,
    val lightSurfaceHighest: Color,
    val lightOutline: Color,
    val lightOutlineVariant: Color,
    val darkPrimaryContainer: Color,
    val darkOnPrimaryContainer: Color,
    val darkSecondaryContainer: Color,
    val darkOnSecondaryContainer: Color,
    val darkTertiary: Color,
    val lightTertiary: Color,
)

/**
 * Дополнительные семантические роли для статусов VPN, логов и терминала.
 * Не входят в стандартный ColorScheme, но гарантируют WCAG AA >= 4.5:1.
 */
@Immutable
data class ZenSemanticColors(
    val ok: Color,
    val pingMid: Color,
    val warn: Color,
    val danger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val okContainer: Color,
    val onOkContainer: Color,
    val warnContainer: Color,
    val onWarnContainer: Color,
    val diag: Color,
    val logBg: Color,
    val logText: Color,
    val logLineNumber: Color,
    val logEvent: Color,
    val terminalBg: Color,
    val terminalText: Color,
    val terminalMuted: Color,
    val terminalPlaceholder: Color,
    val terminalError: Color,
    val dragHandle: Color,
    val scrim: Color,
)

val LocalZenSemanticColors = staticCompositionLocalOf { darkSemanticColors(Color(0xFF00E5B8)) }

fun relativeLuminance(color: Color): Double {
    fun chan(v: Float): Double {
        val d = v.toDouble()
        return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * chan(color.red) + 0.7152 * chan(color.green) + 0.0722 * chan(color.blue)
}

fun contrastRatio(fg: Color, bg: Color): Double {
    val l1 = relativeLuminance(fg)
    val l2 = relativeLuminance(bg)
    return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
}

fun bestOnColor(
    background: Color,
    darkCandidate: Color = Color(0xFF141218),
    lightCandidate: Color = Color(0xFFF5F2F7),
): Color {
    val darkC = contrastRatio(darkCandidate, background)
    val lightC = contrastRatio(lightCandidate, background)
    return if (darkC >= lightC) darkCandidate else lightCandidate
}

val ZEN_THEMES: List<ZenPalette> = listOf(
    // Дефолт «Неон» переведён на графитовый #141218 (M3 dark baseline) —
    // защищает от OLED-шлейфов и зрительного гало; чистый #000000 вынесен в AMOLED.
    ZenPalette(
        id = "neon", name = "Неон", about = "графит, бирюза и коралл",
        bg = Color(0xFF141218), card = Color(0xFF211F26), divider = Color(0xFF33303A),
        accent = Color(0xFF4BE8C8), accent2 = Color(0xFFFF6B7D), gray = Color(0xFFA8A3B0),
        surfaceLowest = Color(0xFF0F0D13), surfaceLow = Color(0xFF1D1B20),
        surfaceContainer = Color(0xFF211F26), surfaceHigh = Color(0xFF2B2930),
        surfaceHighest = Color(0xFF36343B), outline = Color(0xFF8B8694),
        lightPrimary = Color(0xFF006B59), lightSecondary = Color(0xFFB3263E),
        lightPrimaryContainer = Color(0xFF7AF7DA), lightOnPrimaryContainer = Color(0xFF002019),
        lightSecondaryContainer = Color(0xFFFFD9DC), lightOnSecondaryContainer = Color(0xFF3F0010),
        lightBg = Color(0xFFF8FAF9), lightSurfaceLow = Color(0xFFF1F4F3),
        lightSurface = Color(0xFFEBEEED), lightSurfaceHigh = Color(0xFFE5E9E7),
        lightSurfaceHighest = Color(0xFFDFE3E1), lightOutline = Color(0xFF6A7370),
        lightOutlineVariant = Color(0xFFBFC8C4),
        darkPrimaryContainer = Color(0xFF005143), darkOnPrimaryContainer = Color(0xFF8CFCE0),
        darkSecondaryContainer = Color(0xFF661A28), darkOnSecondaryContainer = Color(0xFFFFD9DD),
        darkTertiary = Color(0xFFC5B4FF), lightTertiary = Color(0xFF5A42A6),
    ),
    ZenPalette(
        id = "forest", name = "Лес", about = "тёмная хвоя и мятный",
        bg = Color(0xFF0F1613), card = Color(0xFF18221D), divider = Color(0xFF2A3831),
        accent = Color(0xFF8FE3B0), accent2 = Color(0xFFFF8A7A), gray = Color(0xFF9DB2A9),
        surfaceLowest = Color(0xFF0A100E), surfaceLow = Color(0xFF141D19),
        surfaceContainer = Color(0xFF18221D), surfaceHigh = Color(0xFF222E28),
        surfaceHighest = Color(0xFF2C3A33), outline = Color(0xFF7F948B),
        lightPrimary = Color(0xFF1E6B45), lightSecondary = Color(0xFFA63A2E),
        lightPrimaryContainer = Color(0xFFB1F1C8), lightOnPrimaryContainer = Color(0xFF002111),
        lightSecondaryContainer = Color(0xFFFFDAD4), lightOnSecondaryContainer = Color(0xFF3B0904),
        lightBg = Color(0xFFF5FAF6), lightSurfaceLow = Color(0xFFEEF4F0),
        lightSurface = Color(0xFFE8EEEA), lightSurfaceHigh = Color(0xFFE2E8E4),
        lightSurfaceHighest = Color(0xFFDCE2DE), lightOutline = Color(0xFF66756D),
        lightOutlineVariant = Color(0xFFBCC9C1),
        darkPrimaryContainer = Color(0xFF0E4D2F), darkOnPrimaryContainer = Color(0xFFC0F8D4),
        darkSecondaryContainer = Color(0xFF61231C), darkOnSecondaryContainer = Color(0xFFFFDAD5),
        darkTertiary = Color(0xFF8ED6E6), lightTertiary = Color(0xFF1D6270),
    ),
    ZenPalette(
        id = "lavender", name = "Лаванда", about = "сумеречный и пудра",
        bg = Color(0xFF14121B), card = Color(0xFF201D2A), divider = Color(0xFF332E42),
        accent = Color(0xFFC2B2FF), accent2 = Color(0xFFFFA3C7), gray = Color(0xFFABA4BE),
        surfaceLowest = Color(0xFF0F0D15), surfaceLow = Color(0xFF1B1823),
        surfaceContainer = Color(0xFF201D2A), surfaceHigh = Color(0xFF2B2736),
        surfaceHighest = Color(0xFF363242), outline = Color(0xFF8C85A0),
        lightPrimary = Color(0xFF5B42B0), lightSecondary = Color(0xFF9C305F),
        lightPrimaryContainer = Color(0xFFE6DEFF), lightOnPrimaryContainer = Color(0xFF1A0063),
        lightSecondaryContainer = Color(0xFFFFD9E6), lightOnSecondaryContainer = Color(0xFF3D0020),
        lightBg = Color(0xFFF9F7FC), lightSurfaceLow = Color(0xFFF3F0F7),
        lightSurface = Color(0xFFEDEAF1), lightSurfaceHigh = Color(0xFFE7E4EC),
        lightSurfaceHighest = Color(0xFFE1DEE6), lightOutline = Color(0xFF726B80),
        lightOutlineVariant = Color(0xFFC7C0D4),
        darkPrimaryContainer = Color(0xFF3E2980), darkOnPrimaryContainer = Color(0xFFE8E0FF),
        darkSecondaryContainer = Color(0xFF631E3C), darkOnSecondaryContainer = Color(0xFFFFD9E7),
        darkTertiary = Color(0xFF96DBCF), lightTertiary = Color(0xFF1E675C),
    ),
    ZenPalette(
        id = "ocean", name = "Океан", about = "глубокий синий и небесный",
        bg = Color(0xFF0E141E), card = Color(0xFF161F2D), divider = Color(0xFF283549),
        accent = Color(0xFF82CCFF), accent2 = Color(0xFFFF9696), gray = Color(0xFF9BAAC0),
        surfaceLowest = Color(0xFF090F17), surfaceLow = Color(0xFF131B26),
        surfaceContainer = Color(0xFF161F2D), surfaceHigh = Color(0xFF202B3B),
        surfaceHighest = Color(0xFF2B3749), outline = Color(0xFF7D8DA4),
        lightPrimary = Color(0xFF005F94), lightSecondary = Color(0xFFA83236),
        lightPrimaryContainer = Color(0xFFCBE6FF), lightOnPrimaryContainer = Color(0xFF001D32),
        lightSecondaryContainer = Color(0xFFFFDAD9), lightOnSecondaryContainer = Color(0xFF40000A),
        lightBg = Color(0xFFF6F9FC), lightSurfaceLow = Color(0xFFEEF2F7),
        lightSurface = Color(0xFFE8EDF2), lightSurfaceHigh = Color(0xFFE2E7EC),
        lightSurfaceHighest = Color(0xFFDCE1E7), lightOutline = Color(0xFF667382),
        lightOutlineVariant = Color(0xFFBDC7D3),
        darkPrimaryContainer = Color(0xFF004770), darkOnPrimaryContainer = Color(0xFFCDE7FF),
        darkSecondaryContainer = Color(0xFF632125), darkOnSecondaryContainer = Color(0xFFFFDAD9),
        darkTertiary = Color(0xFF9BE6B8), lightTertiary = Color(0xFF1E6B42),
    ),
    ZenPalette(
        id = "peach", name = "Персик", about = "тёплый графит и персик",
        bg = Color(0xFF171311), card = Color(0xFF231D19), divider = Color(0xFF382F29),
        accent = Color(0xFFFFBE92), accent2 = Color(0xFFFF8896), gray = Color(0xFFB5A89D),
        surfaceLowest = Color(0xFF110D0C), surfaceLow = Color(0xFF1E1916),
        surfaceContainer = Color(0xFF231D19), surfaceHigh = Color(0xFF2E2722),
        surfaceHighest = Color(0xFF39312C), outline = Color(0xFF95877D),
        lightPrimary = Color(0xFF8F4718), lightSecondary = Color(0xFFA23347),
        lightPrimaryContainer = Color(0xFFFFDCC7), lightOnPrimaryContainer = Color(0xFF311300),
        lightSecondaryContainer = Color(0xFFFFD9DF), lightOnSecondaryContainer = Color(0xFF3F0012),
        lightBg = Color(0xFFFCF8F5), lightSurfaceLow = Color(0xFFF6F1ED),
        lightSurface = Color(0xFFF0EBE7), lightSurfaceHigh = Color(0xFFEAE5E1),
        lightSurfaceHighest = Color(0xFFE4DFDB), lightOutline = Color(0xFF7B6F67),
        lightOutlineVariant = Color(0xFFCEC2B9),
        darkPrimaryContainer = Color(0xFF66310E), darkOnPrimaryContainer = Color(0xFFFFDCC6),
        darkSecondaryContainer = Color(0xFF63202E), darkOnSecondaryContainer = Color(0xFFFFD9DF),
        darkTertiary = Color(0xFFB7D69F), lightTertiary = Color(0xFF43632D),
    ),
    ZenPalette(
        id = "sakura", name = "Сакура", about = "вишнёвая ночь и розовый",
        bg = Color(0xFF171115), card = Color(0xFF231B20), divider = Color(0xFF382A33),
        accent = Color(0xFFF7B0CD), accent2 = Color(0xFFFFD6A1), gray = Color(0xFFB7A2AE),
        surfaceLowest = Color(0xFF110C0F), surfaceLow = Color(0xFF1E171C),
        surfaceContainer = Color(0xFF231B20), surfaceHigh = Color(0xFF2E252B),
        surfaceHighest = Color(0xFF3A3036), outline = Color(0xFF97828E),
        lightPrimary = Color(0xFF943563), lightSecondary = Color(0xFF834F00),
        lightPrimaryContainer = Color(0xFFFFD8E7), lightOnPrimaryContainer = Color(0xFF3A001E),
        lightSecondaryContainer = Color(0xFFFFDDB2), lightOnSecondaryContainer = Color(0xFF2B1700),
        lightBg = Color(0xFFFCF7F9), lightSurfaceLow = Color(0xFFF6F0F3),
        lightSurface = Color(0xFFF0EAED), lightSurfaceHigh = Color(0xFFEAE4E7),
        lightSurfaceHighest = Color(0xFFE4DEE1), lightOutline = Color(0xFF7C6C75),
        lightOutlineVariant = Color(0xFFD0BFC8),
        darkPrimaryContainer = Color(0xFF662244), darkOnPrimaryContainer = Color(0xFFFFD9E8),
        darkSecondaryContainer = Color(0xFF5D3800), darkOnSecondaryContainer = Color(0xFFFFDEBA),
        darkTertiary = Color(0xFFA9CFE5), lightTertiary = Color(0xFF2E5C73),
    ),
    ZenPalette(
        id = "moss", name = "Мох", about = "лесной камень и шалфей",
        bg = Color(0xFF121513), card = Color(0xFF1D211E), divider = Color(0xFF2E3530),
        accent = Color(0xFFC5DDA8), accent2 = Color(0xFFECAF84), gray = Color(0xFFA4ACA4),
        surfaceLowest = Color(0xFF0C0F0D), surfaceLow = Color(0xFF181C19),
        surfaceContainer = Color(0xFF1D211E), surfaceHigh = Color(0xFF272C28),
        surfaceHighest = Color(0xFF323833), outline = Color(0xFF858E85),
        lightPrimary = Color(0xFF47632E), lightSecondary = Color(0xFF8D4E22),
        lightPrimaryContainer = Color(0xFFD5EDB8), lightOnPrimaryContainer = Color(0xFF102002),
        lightSecondaryContainer = Color(0xFFFFDCC6), lightOnSecondaryContainer = Color(0xFF311300),
        lightBg = Color(0xFFF7F9F5), lightSurfaceLow = Color(0xFFF1F4EE),
        lightSurface = Color(0xFFEBEEE8), lightSurfaceHigh = Color(0xFFE5E8E2),
        lightSurfaceHighest = Color(0xFFDFE2DC), lightOutline = Color(0xFF6B736B),
        lightOutlineVariant = Color(0xFFC2C9C1),
        darkPrimaryContainer = Color(0xFF32471F), darkOnPrimaryContainer = Color(0xFFD8F0BB),
        darkSecondaryContainer = Color(0xFF5F3416), darkOnSecondaryContainer = Color(0xFFFFDCC7),
        darkTertiary = Color(0xFF9AC9D9), lightTertiary = Color(0xFF265C6B),
    ),
    ZenPalette(
        id = "graphite", name = "Графит", about = "спокойный серый и волна",
        bg = Color(0xFF121316), card = Color(0xFF1D1F24), divider = Color(0xFF2E323A),
        accent = Color(0xFFACD8CB), accent2 = Color(0xFFEBAAAA), gray = Color(0xFF9EA5AF),
        surfaceLowest = Color(0xFF0C0D10), surfaceLow = Color(0xFF18191D),
        surfaceContainer = Color(0xFF1D1F24), surfaceHigh = Color(0xFF272A30),
        surfaceHighest = Color(0xFF32353D), outline = Color(0xFF828994),
        lightPrimary = Color(0xFF2D6557), lightSecondary = Color(0xFF8F3E40),
        lightPrimaryContainer = Color(0xFFC4ECE0), lightOnPrimaryContainer = Color(0xFF002019),
        lightSecondaryContainer = Color(0xFFFFDAD9), lightOnSecondaryContainer = Color(0xFF3B080C),
        lightBg = Color(0xFFF7F8FA), lightSurfaceLow = Color(0xFFF0F2F5),
        lightSurface = Color(0xFFEAECF0), lightSurfaceHigh = Color(0xFFE4E6EA),
        lightSurfaceHighest = Color(0xFFDEE0E4), lightOutline = Color(0xFF6B7078),
        lightOutlineVariant = Color(0xFFC2C6CE),
        darkPrimaryContainer = Color(0xFF1D463D), darkOnPrimaryContainer = Color(0xFFC5ECE0),
        darkSecondaryContainer = Color(0xFF5E292B), darkOnSecondaryContainer = Color(0xFFFFDAD9),
        darkTertiary = Color(0xFFB5C4EC), lightTertiary = Color(0xFF3D507A),
    ),
)

fun findZenPalette(id: String): ZenPalette =
    ZEN_THEMES.firstOrNull { it.id == id } ?: ZEN_THEMES[0]

fun ZenPalette.toDarkColorScheme(amoled: Boolean = false): ColorScheme {
    val bgColor = if (amoled) Color.Black else bg
    val lowest = if (amoled) Color.Black else surfaceLowest
    val low = if (amoled) Color(0xFF0C0C0E) else surfaceLow
    val container = if (amoled) Color(0xFF141418) else surfaceContainer
    val high = if (amoled) Color(0xFF1E1E24) else surfaceHigh
    val highest = if (amoled) Color(0xFF282830) else surfaceHighest
    val onDark = Color(0xFFEAE6EE)

    return darkColorScheme(
        primary = accent,
        onPrimary = bestOnColor(accent, darkCandidate = Color(0xFF0C0E10)),
        primaryContainer = darkPrimaryContainer,
        onPrimaryContainer = darkOnPrimaryContainer,
        secondary = accent2,
        onSecondary = bestOnColor(accent2, darkCandidate = Color(0xFF141218)),
        secondaryContainer = darkSecondaryContainer,
        onSecondaryContainer = darkOnSecondaryContainer,
        tertiary = darkTertiary,
        onTertiary = bestOnColor(darkTertiary, darkCandidate = Color(0xFF141218)),
        tertiaryContainer = Color(0xFF313548),
        onTertiaryContainer = Color(0xFFE3E7FF),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = bgColor,
        onBackground = onDark,
        surface = bgColor,
        onSurface = onDark,
        surfaceVariant = highest,
        onSurfaceVariant = gray,
        surfaceDim = bgColor,
        surfaceBright = highest,
        surfaceContainerLowest = lowest,
        surfaceContainerLow = low,
        surfaceContainer = container,
        surfaceContainerHigh = high,
        surfaceContainerHighest = highest,
        outline = outline,
        outlineVariant = divider,
        inverseSurface = Color(0xFFEAE6EE),
        inverseOnSurface = Color(0xFF201E24),
        inversePrimary = lightPrimary,
        scrim = Color.Black,
    )
}

fun ZenPalette.toLightColorScheme(): ColorScheme {
    val onLight = Color(0xFF1C1B1F)
    val onLightMuted = Color(0xFF49454F)
    return lightColorScheme(
        primary = lightPrimary,
        onPrimary = Color.White,
        primaryContainer = lightPrimaryContainer,
        onPrimaryContainer = lightOnPrimaryContainer,
        secondary = lightSecondary,
        onSecondary = Color.White,
        secondaryContainer = lightSecondaryContainer,
        onSecondaryContainer = lightOnSecondaryContainer,
        tertiary = lightTertiary,
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFE3E0F9),
        onTertiaryContainer = Color(0xFF1E1A35),
        error = Color(0xFFBA1A1A),
        onError = Color.White,
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = lightBg,
        onBackground = onLight,
        surface = lightBg,
        onSurface = onLight,
        surfaceVariant = lightSurfaceHigh,
        onSurfaceVariant = onLightMuted,
        surfaceDim = lightSurfaceHighest,
        surfaceBright = lightBg,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = lightSurfaceLow,
        surfaceContainer = lightSurface,
        surfaceContainerHigh = lightSurfaceHigh,
        surfaceContainerHighest = lightSurfaceHighest,
        outline = lightOutline,
        outlineVariant = lightOutlineVariant,
        inverseSurface = Color(0xFF313033),
        inverseOnSurface = Color(0xFFF4EFF4),
        inversePrimary = accent,
        scrim = Color.Black,
    )
}

fun darkSemanticColors(primary: Color, amoled: Boolean = false): ZenSemanticColors {
    val termBg = if (amoled) Color(0xFF000000) else Color(0xFF0A0B0F)
    val lgBg = if (amoled) Color(0xFF000000) else Color(0xFF0D0E13)
    return ZenSemanticColors(
        ok = primary,
        pingMid = Color(0xFFF0BE4A),
        warn = Color(0xFFFFA552),
        danger = Color(0xFFFF7A85),
        dangerContainer = Color(0xFF5D1D24),
        onDangerContainer = Color(0xFFFFDADE),
        okContainer = Color(0xFF123F2D),
        onOkContainer = Color(0xFFA8F5CE),
        warnContainer = Color(0xFF4E3410),
        onWarnContainer = Color(0xFFFFDFB0),
        diag = Color(0xFFC4B3FF),
        logBg = lgBg,
        logText = Color(0xFFE6F0EE),
        logLineNumber = Color(0xFF8C92A0), // >= 6:1 на #0D0E13 (было #3A3D44 = 1.84:1!)
        logEvent = Color(0xFFCFE9E4),
        terminalBg = termBg,
        terminalText = Color(0xFFA4F7E2),
        terminalMuted = Color(0xFF9EB5B0),
        terminalPlaceholder = Color(0xFF8E95A3), // >= 6.5:1 на #0A0B0F (было #4A4D55 = 2.41:1!)
        terminalError = Color(0xFFFF7A85),
        dragHandle = Color(0xFF8B8694),
        scrim = Color.Black.copy(alpha = 0.32f),
    )
}

fun lightSemanticColors(primary: Color): ZenSemanticColors = ZenSemanticColors(
    ok = primary,
    pingMid = Color(0xFF8A5A00),
    warn = Color(0xFF9E4200),
    danger = Color(0xFFB31B25),
    dangerContainer = Color(0xFFFFDAD8),
    onDangerContainer = Color(0xFF410004),
    okContainer = Color(0xFFC3F0D4),
    onOkContainer = Color(0xFF002112),
    warnContainer = Color(0xFFFFE0BE),
    onWarnContainer = Color(0xFF331800),
    diag = Color(0xFF5A3DB0),
    logBg = Color(0xFFF3F5F7),
    logText = Color(0xFF1A1F24),
    logLineNumber = Color(0xFF5C636E),
    logEvent = Color(0xFF15473D),
    terminalBg = Color(0xFF121619),
    terminalText = Color(0xFF9EF7E0),
    terminalMuted = Color(0xFF9FB5B0),
    terminalPlaceholder = Color(0xFF9097A6),
    terminalError = Color(0xFFFF8A95),
    dragHandle = Color(0xFF79747E),
    scrim = Color.Black.copy(alpha = 0.32f),
)

@Composable
fun resolveZenColorScheme(
    palette: ZenPalette,
    darkTheme: Boolean,
    amoled: Boolean,
    dynamicColor: Boolean,
): ColorScheme {
    val ctx = LocalContext.current
    if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val base = if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        return if (darkTheme && amoled) {
            base.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceDim = Color.Black,
                surfaceContainerLowest = Color.Black,
            )
        } else base
    }
    return if (darkTheme) palette.toDarkColorScheme(amoled = amoled) else palette.toLightColorScheme()
}
