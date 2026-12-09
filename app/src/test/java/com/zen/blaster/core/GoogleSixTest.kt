package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Google, YouTube и Gemini через IPv6 выхода (3.9.9): разбор ответов Google,
// решение «включать или нет» и место правил в конфиге sing-box.
class GoogleSixTest {

    @Test fun countryFromGoogleHome() {
        // Сняты с телефона 08.12.2026 через «нейро»-ноду: ipv4 и ipv6.google.com.
        assertEquals("RU", LocalProbe.langCountry("<!doctype html><html lang=\"en-RU\"><head><meta charset=\"UTF-8\">"))
        assertEquals("PL", LocalProbe.langCountry(
            "<!doctype html><html itemscope=\"\" itemtype=\"http://schema.org/WebPage\" lang=\"en-PL\"><head>"))
        assertEquals("AT", LocalProbe.langCountry("<html lang=\"de-AT\">"))
        // Без региона (страна не определилась) — не знаем.
        assertNull(LocalProbe.langCountry("<!doctype html><html lang=\"en\"><head>"))
        assertNull(LocalProbe.langCountry(""))
        // "en-RU" вне тега html (скрипт ниже) — не страна страницы.
        assertNull(LocalProbe.langCountry("<html><body>\"GWsdKe\":\"en-RU\""))
    }

    @Test fun countryFromGeminiPage() {
        // Кусок страницы gemini.google.com как он есть в HTML (с обратными косыми).
        val ru = "\"uS02ke\":\"bmoYa7\",\"v7udBe\":\"\",\"vXmutd\":\"%.@.\\\"RU\\\",\\\"ZZ\\\",\\\"WX1dqQ\\\\u003d\\\\u003d\\\"]\",\"wM456e\":false"
        assertEquals("RU", LocalProbe.geminiCountry(ru))
        val gb = "\"vXmutd\":\"%.@.\\\"GB\\\",\\\"ZZ\\\",\\\"KhJZQFOcAAAAAAAAAAAAAg\\\\u003d\\\\u003d\\\"]\""
        assertEquals("GB", LocalProbe.geminiCountry(gb))
        assertNull(LocalProbe.geminiCountry("\"vXmutd\":\"\""))
    }

    @Test fun whenGoogleGoesV6() {
        // Тот самый случай: IPv4 — Россия, IPv6 — Польша.
        assertTrue(LocalProbe.wantGoogle6("RU", "PL"))
        // IPv4 не ответил, а IPv6 честный — тоже через IPv6.
        assertTrue(LocalProbe.wantGoogle6(null, "SE"))
        // IPv4 честный — ничего не трогаем.
        assertFalse(LocalProbe.wantGoogle6("DE", "PL"))
        // У выхода нет IPv6 — не через что.
        assertFalse(LocalProbe.wantGoogle6("RU", null))
        assertFalse(LocalProbe.wantGoogle6("RU", ""))
        // И по IPv6 Россия (или другая запретная) — смысла нет.
        assertFalse(LocalProbe.wantGoogle6("RU", "RU"))
        assertFalse(LocalProbe.wantGoogle6("BY", "CN"))
    }

    @Test fun aiLineNamesGemini() {
        val a = LocalProbe.AiAccess(true, true, "DE", gemini = false, gcc = "RU")
        assertEquals("ChatGPT ✓ · Claude ✓ · Gemini ✗ регион · страна для них: DE · для Google: RU", a.line())
        assertFalse(a.good)
        val b = LocalProbe.AiAccess(true, true, "PL", gemini = true, gcc = "PL")
        assertEquals("ChatGPT ✓ · Claude ✓ · Gemini ✓ · страна для них: PL", b.line())
        assertTrue(b.good)
        // Gemini не узнали — строка как раньше, вердикт не портим.
        val c = LocalProbe.AiAccess(true, true, "LV")
        assertEquals("ChatGPT ✓ · Claude ✓ · страна для них: LV", c.line())
        assertTrue(c.good)
    }

    @Test fun suffixMatchLikeSingBox() {
        val g = ConfigBuilder.GOOGLE
        assertTrue(ClashApi.matchesSuffix("gemini.google.com", g))
        assertTrue(ClashApi.matchesSuffix("google.com", g))
        assertTrue(ClashApi.matchesSuffix("assistant-s3-pa.googleapis.com", g))
        assertTrue(ClashApi.matchesSuffix("gemini.google", g))
        assertTrue(ClashApi.matchesSuffix("rr3---sn-abc.googlevideo.com", g))
        assertFalse(ClashApi.matchesSuffix("notgoogle.com", g))
        assertFalse(ClashApi.matchesSuffix("google.com.evil.ru", g))
        assertFalse(ClashApi.matchesSuffix("chatgpt.com", g))
    }

    private val uuid = "3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10"
    private val vless = Node("VLESS", "Каскад Sweden", "203.0.113.10", 443, uuid = uuid,
        sni = "cdek.ru", pbk = "jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0", sid = "ab12",
        flow = "xtls-rprx-vision", security = "reality", fp = "chrome")
    private val hy2 = Node("Hysteria2", "Bypass-hy2-AT", "203.0.113.14", 443, auth = "secret",
        sni = "hy.example.com", alpn = "h3")

    private fun rules(cfg: JSONObject): List<JSONObject> {
        val a = cfg.getJSONObject("route").getJSONArray("rules")
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    private fun isGoogle6(r: JSONObject) = r.optString("clash_mode") == ConfigBuilder.GOOGLE6_MODE

    @Test fun routeOrder() {
        ConfigBuilder.blockQuic = true
        ConfigBuilder.userBlock = listOf("ads.example.com")
        try {
            val cfg = ConfigBuilder.build(vless, geoRouting = true, ipv6 = false, vpnEnabled = true,
                dpiEnabled = false, armor = true, viaXray = true, race = true)
            val r = rules(cfg)
            val resolve = r.indexOfFirst { isGoogle6(it) && it.optString("action") == "resolve" }
            val route = r.indexOfFirst { isGoogle6(it) && it.optString("outbound") == "proxy" }
            val v6reject = r.indexOfFirst { it.optInt("ip_version") == 6 }
            val block = r.indexOfFirst { it.optString("action") == "reject" && it.has("domain_suffix") &&
                it.getJSONArray("domain_suffix").toString().contains("ads.example.com") }
            val probe = r.indexOfFirst { it.optJSONArray("domain")?.toString()?.contains("ipv6.google.com") == true }
            assertTrue("resolve есть", resolve >= 0)
            assertTrue("resolve до маршрута", resolve < route)
            // Приложение с одними AAAA идёт по IPv6 — отказ IPv6 не должен его отбить.
            assertTrue("Google раньше отказа IPv6", route < v6reject)
            // Блок человека — главнее любого режима.
            assertTrue("блок раньше Google", block in 0 until resolve)
            // Замерные адреса — до режима: им нельзя подменять семейство.
            assertTrue("замерные раньше режима", probe in 0 until resolve)
            assertEquals("proxy", r[probe].optString("outbound"))
            val res = r[resolve]
            assertEquals("prefer_ipv6", res.optString("strategy"))
            assertEquals("remote-dns", res.optString("server"))
            // TCP-нода с отказом QUIC: правило только для TCP — QUIC отобьётся ниже.
            assertEquals("tcp", res.optString("network"))
            assertEquals("tcp", r[route].optString("network"))
            // DNS: на имена Google в этом режиме — подставной IPv4 (Fake-IP даже
            // при выключенном выборе человека): ядро вернёт себе ИМЯ, и resolve
            // возьмёт IPv6 выхода, а у имён без IPv6 (gemini.google) — IPv4.
            val dns = cfg.getJSONObject("dns").getJSONArray("rules")
            val d = (0 until dns.length()).map { dns.getJSONObject(it) }
            val g6 = d.indexOfFirst { isGoogle6(it) }
            assertTrue(g6 >= 0)
            assertEquals("fakeip", d[g6].optString("server"))
            assertEquals("[\"A\"]", d[g6].getJSONArray("query_type").toString())
            assertFalse("без ipv6_only: имя без AAAA осталось бы без адреса", d[g6].has("strategy"))
            assertFalse("человеку Fake-IP не включали", ConfigBuilder.fakeIp)
            val servers = cfg.getJSONObject("dns").getJSONArray("servers").toString()
            assertTrue("сервер подставных есть", servers.contains("\"type\":\"fakeip\""))
            assertTrue("и его карта в cache_file", cfg.getJSONObject("experimental").has("cache_file"))
            // Режим по умолчанию в конфиг не пишем: иначе в списке режимов не
            // было бы «Rule», и выключить Google через IPv6 стало бы нельзя.
            assertFalse(cfg.getJSONObject("experimental").getJSONObject("clash_api").has("default_mode"))
        } finally {
            ConfigBuilder.userBlock = emptyList()
        }
    }

    @Test fun quicNodeKeepsUdp() {
        ConfigBuilder.blockQuic = true
        val cfg = ConfigBuilder.build(hy2, geoRouting = false, ipv6 = false, vpnEnabled = true,
            dpiEnabled = false, armor = true)
        val res = rules(cfg).first { isGoogle6(it) && it.optString("action") == "resolve" }
        // Hysteria2 везёт QUIC сам — HTTP/3 Google тоже уходит по IPv6.
        assertFalse(res.has("network"))
    }

    @Test fun noTunnelNoGoogleMode() {
        val cfg = ConfigBuilder.build(null, geoRouting = false, ipv6 = false, vpnEnabled = false,
            dpiEnabled = true, armor = true)
        assertFalse(cfg.toString().contains(ConfigBuilder.GOOGLE6_MODE))
    }

    @Test fun ipv6SwitchWorksUnderArmor() {
        // 08.12.2026: «куда делись переключатели IPv4/IPv6» — под бронёй
        // переключатель молча не действовал.
        val on = ConfigBuilder.build(vless, geoRouting = false, ipv6 = true, vpnEnabled = true,
            dpiEnabled = false, armor = true)
        assertEquals("prefer_ipv4", on.getJSONObject("dns").optString("strategy"))
        assertFalse(rules(on).any { it.optInt("ip_version") == 6 })
        val off = ConfigBuilder.build(vless, geoRouting = false, ipv6 = false, vpnEnabled = true,
            dpiEnabled = false, armor = true)
        assertEquals("ipv4_only", off.getJSONObject("dns").optString("strategy"))
        assertTrue(rules(off).any { it.optInt("ip_version") == 6 && it.optString("action") == "reject" })
    }

    @Test fun googleListIsSane() {
        // Ни одного российского домена — их обход РУ ведёт мимо туннеля.
        assertFalse(ConfigBuilder.GOOGLE.any { it.endsWith(".ru") || it.endsWith(".by") })
        assertTrue(ConfigBuilder.GOOGLE.containsAll(listOf("google.com", "googleapis.com", "google")))
        assertEquals(JSONArray(ConfigBuilder.GOOGLE).length(), ConfigBuilder.GOOGLE.toSet().size)
    }
}
