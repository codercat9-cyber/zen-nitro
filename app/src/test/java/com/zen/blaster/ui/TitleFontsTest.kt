package com.zen.blaster.ui

import androidx.compose.ui.text.font.FontFamily
import com.zen.blaster.core.titleInput
import com.zen.blaster.ui.theme.*
import org.junit.Assert.*
import org.junit.Test
import java.awt.Font
import java.io.File

class TitleFontsTest {
    @Test fun savedIdsDoNotDependOnDisplayOrder() {
        assertEquals(titleFaces.size, titleFaces.map { it.id }.distinct().size)
        assertSame(titleFace(0), titleFace(-1))
        assertSame(titleFace(0), titleFace(999))
        assertEquals(TitleGroup.Gothic, titleFace(0).group)
        assertEquals(TitleGroup.Gothic, titleFace(1).group)
        assertEquals(FontFamily.SansSerif, titleFace(2).family)
        assertEquals(FontFamily.Serif, titleFace(3).family)
        assertEquals(FontFamily.Monospace, titleFace(4).family)
        assertTrue(TitleGroup.entries.all { group -> titleFaces.any { it.group == group } })
    }

    @Test fun gothicChoosesCoherentCyrillicFaceAndKeepsLatinLogo() {
        for (id in 0..1) {
            val face = titleFace(id)
            assertNotNull(face.cyrillic)
            assertEquals(face.family, face.forText("ZEN NITRO"))
            assertNotEquals(face.family, face.forText("Ёж"))
            assertEquals(face.cyrillic, face.forText("Zen · интернет дай слыш"))
        }
        assertEquals(titleFaces.size, titleFaces.map { it.forText("интернет дай слыш") }.distinct().size)
    }

    @Test fun fontsCoverBothAlphabets() {
        val dir = File("src/main/res/font")
        val fonts = dir.listFiles()?.filter { it.extension == "ttf" }.orEmpty()
        assertTrue(fonts.size >= 17)
        val russian = ('А'..'я').joinToString("") + "Ёё"
        for (file in fonts) {
            val font = Font.createFont(Font.TRUETYPE_FONT, file)
            assertEquals(file.name, -1, font.canDisplayUpTo("ZEN Nitro 0123456789"))
            if (file.nameWithoutExtension !in setOf("pirata_one", "unifraktur_cook")) {
                assertEquals(file.name, -1, font.canDisplayUpTo(russian))
            }
        }
    }

    @Test fun titleLimitKeepsCompleteUnicodeCharacters() {
        val input = "я".repeat(23) + "🚀"
        assertEquals(input, titleInput(input + "x"))
        assertEquals("тест Zen", titleInput("тест\nZen"))
    }
}
