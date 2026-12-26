package com.zen.blaster.ui

import com.zen.blaster.ui.theme.ZEN_THEMES
import com.zen.blaster.ui.theme.contrastRatio
import com.zen.blaster.ui.theme.darkSemanticColors
import com.zen.blaster.ui.theme.lightSemanticColors
import com.zen.blaster.ui.theme.toDarkColorScheme
import com.zen.blaster.ui.theme.toLightColorScheme
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверяет WCAG AA (>= 4.5:1) для всех 8 брендовых тем во всех 3 режимах
 * (Dark graphite, Dark AMOLED, Light), а также для всех статусных ролей
 * журнала и терминала.
 */
class ThemeContrastTest {

    private fun check(theme: String, pair: String, fg: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color, min: Double = 4.5) {
        val ratio = contrastRatio(fg, bg)
        assertTrue("$theme [$pair] contrast ${"%.2f".format(ratio)}:1 < $min:1", ratio >= min)
    }

    @Test
    fun allBrandThemesPassWcagAA() {
        for (p in ZEN_THEMES) {
            val schemes = listOf(
                "${p.id}/dark" to p.toDarkColorScheme(amoled = false),
                "${p.id}/amoled" to p.toDarkColorScheme(amoled = true),
                "${p.id}/light" to p.toLightColorScheme(),
            )
            for ((name, cs) in schemes) {
                check(name, "onPrimary/primary", cs.onPrimary, cs.primary)
                check(name, "onPrimaryContainer/primaryContainer", cs.onPrimaryContainer, cs.primaryContainer)
                check(name, "onSecondary/secondary", cs.onSecondary, cs.secondary)
                check(name, "onSecondaryContainer/secondaryContainer", cs.onSecondaryContainer, cs.secondaryContainer)
                check(name, "onTertiary/tertiary", cs.onTertiary, cs.tertiary)
                check(name, "onTertiaryContainer/tertiaryContainer", cs.onTertiaryContainer, cs.tertiaryContainer)
                check(name, "onError/error", cs.onError, cs.error)
                check(name, "onErrorContainer/errorContainer", cs.onErrorContainer, cs.errorContainer)
                check(name, "onBackground/background", cs.onBackground, cs.background)
                check(name, "onSurface/surface", cs.onSurface, cs.surface)
                check(name, "onSurface/surfaceContainerLow", cs.onSurface, cs.surfaceContainerLow)
                check(name, "onSurface/surfaceContainer", cs.onSurface, cs.surfaceContainer)
                check(name, "onSurface/surfaceContainerHigh", cs.onSurface, cs.surfaceContainerHigh)
                check(name, "onSurface/surfaceContainerHighest", cs.onSurface, cs.surfaceContainerHighest)
                check(name, "onSurfaceVariant/surfaceContainer", cs.onSurfaceVariant, cs.surfaceContainer)
                check(name, "primary/surfaceContainer", cs.primary, cs.surfaceContainer)
                check(name, "secondary/surfaceContainer", cs.secondary, cs.surfaceContainer)
                check(name, "outline/surfaceContainer (non-text 3:1)", cs.outline, cs.surfaceContainer, min = 3.0)
                check(name, "inverseOnSurface/inverseSurface", cs.inverseOnSurface, cs.inverseSurface)
            }

            val darkSem = darkSemanticColors(p.toDarkColorScheme(false).primary, amoled = false)
            check("${p.id}/sem-dark", "logText/logBg", darkSem.logText, darkSem.logBg)
            check("${p.id}/sem-dark", "logLineNumber/logBg", darkSem.logLineNumber, darkSem.logBg)
            check("${p.id}/sem-dark", "terminalText/terminalBg", darkSem.terminalText, darkSem.terminalBg)
            check("${p.id}/sem-dark", "terminalPlaceholder/terminalBg", darkSem.terminalPlaceholder, darkSem.terminalBg)
            check("${p.id}/sem-dark", "terminalError/terminalBg", darkSem.terminalError, darkSem.terminalBg)
            check("${p.id}/sem-dark", "onDangerContainer/dangerContainer", darkSem.onDangerContainer, darkSem.dangerContainer)
            check("${p.id}/sem-dark", "onOkContainer/okContainer", darkSem.onOkContainer, darkSem.okContainer)
            check("${p.id}/sem-dark", "onWarnContainer/warnContainer", darkSem.onWarnContainer, darkSem.warnContainer)

            val lightSem = lightSemanticColors(p.toLightColorScheme().primary)
            check("${p.id}/sem-light", "logText/logBg", lightSem.logText, lightSem.logBg)
            check("${p.id}/sem-light", "logLineNumber/logBg", lightSem.logLineNumber, lightSem.logBg)
            check("${p.id}/sem-light", "terminalText/terminalBg", lightSem.terminalText, lightSem.terminalBg)
            check("${p.id}/sem-light", "terminalPlaceholder/terminalBg", lightSem.terminalPlaceholder, lightSem.terminalBg)
            check("${p.id}/sem-light", "terminalError/terminalBg", lightSem.terminalError, lightSem.terminalBg)
            check("${p.id}/sem-light", "onDangerContainer/dangerContainer", lightSem.onDangerContainer, lightSem.dangerContainer)
            check("${p.id}/sem-light", "onOkContainer/okContainer", lightSem.onOkContainer, lightSem.okContainer)
            check("${p.id}/sem-light", "onWarnContainer/warnContainer", lightSem.onWarnContainer, lightSem.warnContainer)
        }
    }
}
