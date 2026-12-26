package com.zen.blaster.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.zen.blaster.R

// Заголовок приложения: Pirata One (по умолчанию), UnifrakturCook, Roboto (SansSerif), Serif, Mono.
// ВАЖНО: порядок списка завязан на номер в Prefs.titleFont — новые шрифты добавлять ТОЛЬКО в конец.
val ZenGothic = FontFamily(Font(R.font.pirata_one))
val ZenGothicHeavy = FontFamily(Font(R.font.unifraktur_cook))

val ZEN_TITLE_FONTS: List<Pair<String, FontFamily>> = listOf(
    "Готика" to ZenGothic,
    "Готика тяжёлая" to ZenGothicHeavy,
    "Roboto (обычный)" to FontFamily.SansSerif,
    "С засечками" to FontFamily.Serif,
    "Печатная машинка" to FontFamily.Monospace,
)

fun zenTitleFont(i: Int): FontFamily =
    ZEN_TITLE_FONTS.getOrElse(i) { ZEN_THE_DEFAULT_FONT }.second

private val ZEN_THE_DEFAULT_FONT = ZEN_TITLE_FONTS[0]

// Полная 15-ролевая шкала Material 3 (пол шрифта поднят до 12.sp для читаемости при системном масштабе < 1.0).
val ZenTypography = Typography(
    displayLarge = TextStyle(fontSize = 57.sp, lineHeight = 64.sp, letterSpacing = (-0.25).sp, fontWeight = FontWeight.Normal),
    displayMedium = TextStyle(fontSize = 45.sp, lineHeight = 52.sp, fontWeight = FontWeight.Normal),
    displaySmall = TextStyle(fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Normal),
    headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Normal),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Normal),
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Normal),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.25.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp, fontWeight = FontWeight.Medium),
)

/** Стиль для динамических чисел (скорость, пинг, квоты, счётчики) без джиттера ширины. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")
