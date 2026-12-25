package com.zen.blaster.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZenPalette as FullZenPalette
import com.zen.blaster.ui.theme.ZenShapes
import com.zen.blaster.ui.theme.ZenThemeMode
import com.zen.blaster.ui.theme.ZenTypography
import com.zen.blaster.ui.theme.darkSemanticColors
import com.zen.blaster.ui.theme.findZenPalette
import com.zen.blaster.ui.theme.lightSemanticColors
import com.zen.blaster.ui.theme.resolveZenColorScheme
import com.zen.blaster.ui.theme.toDarkColorScheme
import com.zen.blaster.ui.theme.ZEN_THEMES as FULL_THEMES
import com.zen.blaster.ui.theme.ZEN_TITLE_FONTS as FULL_TITLE_FONTS
import com.zen.blaster.ui.theme.ZenGothic as FULL_GOTHIC
import com.zen.blaster.ui.theme.ZenGothicHeavy as FULL_GOTHIC_HEAVY
import com.zen.blaster.ui.theme.zenTitleFont as fullZenTitleFont

// Реэкспорт для обратной совместимости во время миграции и для существующих ссылок.
typealias ZenPalette = FullZenPalette
val ZEN_THEMES = FULL_THEMES
val ZenGothic = FULL_GOTHIC
val ZenGothicHeavy = FULL_GOTHIC_HEAVY
val ZEN_TITLE_FONTS = FULL_TITLE_FONTS
fun zenTitleFont(i: Int) = fullZenTitleFont(i)

private val paletteState = mutableStateOf(ZEN_THEMES[0])
private val themeModeState = mutableStateOf(ZenThemeMode.DARK)
private val amoledState = mutableStateOf(false)
private val dynamicColorState = mutableStateOf(false)

val zenPalette: ZenPalette get() = paletteState.value
val zenThemeMode: ZenThemeMode get() = themeModeState.value
val zenAmoled: Boolean get() = amoledState.value
val zenDynamicColor: Boolean get() = dynamicColorState.value

fun setZenTheme(id: String) {
    paletteState.value = findZenPalette(id)
}

fun setZenThemeMode(mode: String) {
    themeModeState.value = ZenThemeMode.fromId(mode)
}

fun setZenAmoled(enabled: Boolean) {
    amoledState.value = enabled
}

fun setZenDynamicColor(enabled: Boolean) {
    dynamicColorState.value = enabled
}

@Composable
fun isZenDarkTheme(): Boolean = when (themeModeState.value) {
    ZenThemeMode.DARK -> true
    ZenThemeMode.LIGHT -> false
    ZenThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ZenTheme(content: @Composable () -> Unit) {
    val dark = isZenDarkTheme()
    val scheme = resolveZenColorScheme(
        palette = paletteState.value,
        darkTheme = dark,
        amoled = amoledState.value,
        dynamicColor = dynamicColorState.value,
    )
    val semantics = if (dark) {
        darkSemanticColors(scheme.primary, amoled = amoledState.value)
    } else {
        lightSemanticColors(scheme.primary)
    }
    CompositionLocalProvider(LocalZenSemanticColors provides semantics) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            shapes = ZenShapes,
            typography = ZenTypography,
            content = content,
        )
    }
}
