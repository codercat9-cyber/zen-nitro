package com.zen.blaster.ui.theme

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.zen.blaster.R

internal val TitleSideInset = 88.dp
internal enum class TitleGroup(val label: String) {
    Gothic("Готика"), Tech("Киберпанк"), Script("Каллиграфия"),
    Type("Машинопись"), Book("Книжные"), Basic("Базовые"),
}

internal data class TitleFace(
    val id: Int,
    val name: String,
    val group: TitleGroup,
    val family: FontFamily,
    val cyrillic: FontFamily? = null,
) {
    // Use one coherent face across mixed headings, including punctuation and digits.
    fun forText(text: String): FontFamily =
        if (cyrillic != null && text.any { it in '\u0400'..'\u052f' }) cyrillic else family
}

private fun bundled(res: Int) = FontFamily(Font(res))

// IDs 0–4 are stored by previous versions. Keep IDs independent of display order.
internal val titleFaces = listOf(
    TitleFace(0, "Готика", TitleGroup.Gothic, bundled(R.font.pirata_one), bundled(R.font.germanica)),
    TitleFace(1, "Готика тяжёлая", TitleGroup.Gothic, bundled(R.font.unifraktur_cook), bundled(R.font.ruslandisplay)),
    TitleFace(5, "Киберпанк · Tektur", TitleGroup.Tech, bundled(R.font.tektur)),
    TitleFace(6, "Глитч · Rubik", TitleGroup.Tech, bundled(R.font.rubikglitch)),
    TitleFace(7, "Russo One", TitleGroup.Tech, bundled(R.font.russoone)),
    TitleFace(8, "Jura", TitleGroup.Tech, bundled(R.font.jura)),
    TitleFace(9, "Каллиграфия · Marck Script", TitleGroup.Script, bundled(R.font.marckscript)),
    TitleFace(10, "Перо · Bad Script", TitleGroup.Script, bundled(R.font.badscript)),
    TitleFace(11, "Кисть · Lobster", TitleGroup.Script, bundled(R.font.lobster)),
    TitleFace(12, "Карандаш · Caveat", TitleGroup.Script, bundled(R.font.caveat)),
    TitleFace(13, "Печатный · Anonymous Pro", TitleGroup.Type, bundled(R.font.anonymouspro)),
    TitleFace(14, "Курсив · IBM Plex Mono", TitleGroup.Type, bundled(R.font.ibmplexmono)),
    TitleFace(4, "Печатная машинка", TitleGroup.Type, FontFamily.Monospace),
    TitleFace(15, "В стиле Claude · Lora", TitleGroup.Book, bundled(R.font.lora)),
    TitleFace(16, "Yeseva One", TitleGroup.Book, bundled(R.font.yeseva)),
    TitleFace(3, "С засечками", TitleGroup.Book, FontFamily.Serif),
    TitleFace(17, "Comfortaa", TitleGroup.Basic, bundled(R.font.comfortaa)),
    TitleFace(2, "Roboto", TitleGroup.Basic, FontFamily.SansSerif),
)

internal fun titleFace(id: Int) = titleFaces.firstOrNull { it.id == id } ?: titleFaces.first()

/** Shared by the toolbar, live preview and font samples. Fit before drawing the first frame. */
@Composable
internal fun ZenTitle(
    text: String,
    face: TitleFace,
    sizeSp: Int,
    color: Color,
    align: TextAlign = TextAlign.Center,
) {
    val measurer = rememberTextMeasurer()
    val family = face.forText(text)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth
        val style = remember(measurer, text, family, sizeSp, widthPx, align) {
            val base = TextStyle(
                fontFamily = family,
                fontSynthesis = FontSynthesis.None,
                platformStyle = PlatformTextStyle(includeFontPadding = true),
                lineHeight = 1.3.em,
                letterSpacing = 0.sp,
                textAlign = align,
            )
            var low = minOf(14, sizeSp)
            var high = sizeSp
            while (low < high) {
                val mid = (low + high + 1) / 2
                val width = measurer.measure(
                    text, style = base.copy(fontSize = mid.sp), softWrap = false, maxLines = 1,
                ).size.width
                if (width <= widthPx) low = mid else high = mid - 1
            }
            base.copy(fontSize = low.sp)
        }
        // If even the smallest size cannot fit, wrap rather than clip the heading.
        Text(text, modifier = Modifier.fillMaxWidth(), style = style, color = color)
    }
}
