package com.zen.blaster.core

import com.zen.blaster.model.AwgProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Amnezia в 3.9.9: маскировка от ИИ для ядра AWG 3 (только наша сторона) и
// настройки Zen, которые едут в процесс :awg вместе с профилем.
class AwgMaskTest {

    private fun profile(junk: Map<String, String> = mapOf("jc" to "4", "jmin" to "40", "jmax" to "70",
                            "s1" to "15", "s2" to "20", "h1" to "1234"), keepalive: Int = 25, range: String = "") =
        AwgProfile(name = "awg", privateKey = "", addresses = listOf("10.8.1.2/32"),
            junk = junk, endpoint = "203.0.113.5:51820", keepalive = keepalive, keepaliveRange = range)

    @Test fun antiMlAddsClientSideJitter() {
        val u = AmneziaCore.buildUapi(profile(), "203.0.113.5", legacyCore = false, antiMl = true)
        val lines = u.lines()
        assertTrue(u.contains("rekey_after_time=100-150\n"))
        assertTrue(u.contains("keepalive_timeout=8-14\n"))
        assertTrue(u.contains("content_padding_addition=0-48\n"))
        assertTrue(u.contains("persistent_keepalive_interval=20-30\n"))
        // Ключи устройства — до перечня пиров.
        val peers = lines.indexOf("replace_peers=true")
        assertTrue(lines.indexOf("rekey_after_time=100-150") in 0 until peers)
        assertTrue(lines.indexOf("persistent_keepalive_interval=20-30") > peers)
        assertTrue(AmneziaCore.lastMask.contains("content_padding_addition"))
    }

    @Test fun withoutAntiMlNothingAdded() {
        val u = AmneziaCore.buildUapi(profile(), "203.0.113.5", legacyCore = false, antiMl = false)
        assertFalse(u.contains("rekey_after_time"))
        assertFalse(u.contains("content_padding_addition"))
        assertTrue(u.contains("persistent_keepalive_interval=25\n"))
        assertEquals("", AmneziaCore.lastMask)
    }

    @Test fun legacyCoreGetsNothingNew() {
        val u = AmneziaCore.buildUapi(profile(), "203.0.113.5", legacyCore = true, antiMl = true)
        assertFalse(u.contains("rekey_after_time"))
        assertFalse(u.contains("keepalive_timeout"))
        assertFalse(u.contains("content_padding_addition"))
        assertTrue(u.contains("persistent_keepalive_interval=25\n"))
    }

    // Что задал провайдер — его.
    @Test fun providerValuesWin() {
        val j = profile().junk + mapOf("rekeyaftertime" to "90", "contentpaddingaddition" to "8-16")
        val u = AmneziaCore.buildUapi(profile(junk = j, range = "15-20"), "203.0.113.5", legacyCore = false, antiMl = true)
        assertTrue(u.contains("rekey_after_time=90\n"))
        assertFalse(u.contains("rekey_after_time=100-150"))
        assertTrue(u.contains("content_padding_addition=8-16\n"))
        assertFalse(u.contains("content_padding_addition=0-48"))
        assertTrue(u.contains("persistent_keepalive_interval=15-20\n"))
    }

    @Test fun keepaliveOffStaysOff() {
        val u = AmneziaCore.buildUapi(profile(keepalive = 0), "203.0.113.5", legacyCore = false, antiMl = true)
        assertFalse(u.contains("persistent_keepalive_interval"))
    }

    @Test fun optsRoundTrip() {
        val o = AwgOpts(holdAwake = true, killSwitch = true, autoReconnect = false, antiMl = true,
            bypassApps = setOf("ru.sberbankmobile", "com.vkontakte.android"))
        assertEquals(o, AwgOpts.fromJson(o.toJson()))
        assertEquals(null, AwgOpts.fromJson("не json"))
        assertTrue(AwgOpts.fromJson("{}")!!.autoReconnect)
    }
}
