package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 4.0.1: ИИ-выход (Gemini через ноду, которую Google пускает) и пол прыжка
// UDP в конфиге Xray (код 23 на Tele2 09.12.2026).
class AiExitTest {

    private val uuid = "3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10"
    private val vless = Node("VLESS", "Каскад Germany (нейросети)", "203.0.113.10", 443, uuid = uuid,
        sni = "cdek.ru", pbk = "jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0", sid = "ab12",
        flow = "xtls-rprx-vision", security = "reality", fp = "chrome")
    private val hy2 = Node("Hysteria2", "Bypass-hy2-LV", "hy2.example.com", 443, auth = "secret",
        sni = "hy2.example.com", alpn = "h3")
    private val vless2 = Node("VLESS", "USA LA", "198.51.100.7", 443, uuid = uuid,
        sni = "www.microsoft.com", pbk = "jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0", sid = "cd34",
        flow = "xtls-rprx-vision", security = "reality", fp = "chrome")

    private fun outs(cfg: JSONObject): List<JSONObject> {
        val a = cfg.getJSONArray("outbounds")
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    private fun rules(cfg: JSONObject): List<JSONObject> {
        val a = cfg.getJSONObject("route").getJSONArray("rules")
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    @Test fun noExitsNoTrace() {
        val cfg = ConfigBuilder.build(vless, geoRouting = true, ipv6 = false, vpnEnabled = true,
            dpiEnabled = false, armor = true, viaXray = true, race = true)
        assertFalse(cfg.toString().contains(ConfigBuilder.AI_EXIT))
        assertFalse(rules(cfg).any { it.optString("clash_mode") == ConfigBuilder.AI_MODE })
        assertTrue(ConfigBuilder.lastAiExits.isEmpty())
    }

    @Test fun exitsAndRule() {
        ConfigBuilder.blockQuic = true
        val vless3 = vless.copy(name = "DE Extra", addr = "203.0.113.20")
        val oldPq = LightHello.pqNow
        LightHello.pqNow = false
        try {
            val cfg = ConfigBuilder.build(vless, geoRouting = true, ipv6 = false, vpnEnabled = true,
                dpiEnabled = false, armor = true, viaXray = true, race = true,
                aiExits = listOf(hy2, vless2, vless3, vless),
                aiPqKeys = setOf("${vless2.addr}:${vless2.port}"))
            val o = outs(cfg)
            // Не больше трёх, свои теги, селектор над ними.
            val a1 = o.first { it.optString("tag") == "ai-1" }
            val a2 = o.first { it.optString("tag") == "ai-2" }
            val a3 = o.first { it.optString("tag") == "ai-3" }
            assertFalse(o.any { it.optString("tag") == "ai-4" })
            assertEquals("hysteria2", a1.optString("type"))
            assertEquals("hy2.example.com", a1.optString("server"))
            // ИИ-выход Hysteria2 на одном порту не получает server_ports/hop_interval.
            assertEquals(443, a1.optInt("server_port"))
            assertFalse(a1.has("server_ports"))
            assertFalse(a1.has("hop_interval"))
            // Имя сервера ядро разрешит само, когда выход понадобится.
            assertTrue(a1.has("domain_resolver"))
            assertEquals("vless", a2.optString("type"))
            assertEquals("chrome", a2.getJSONObject("tls").getJSONObject("utls").getString("fingerprint"))
            assertFalse("ai-выход не через щит", a2.has("detour"))
            assertEquals("vless", a3.optString("type"))
            // LightHello не откатывает chrome на PQ-выходе ai-2, даже когда основная нода не PQ.
            val (afterLight, _) = LightHello.apply(cfg.toString(), allowHeavy = false)
            val a2After = outs(JSONObject(afterLight)).first { it.optString("tag") == "ai-2" }
            assertEquals("chrome", a2After.getJSONObject("tls").getJSONObject("utls").getString("fingerprint"))
            val sel = o.first { it.optString("tag") == ConfigBuilder.AI_EXIT }
            assertEquals("selector", sel.optString("type"))
            assertEquals("[\"ai-1\",\"ai-2\",\"ai-3\"]", sel.getJSONArray("outbounds").toString())
            assertEquals(listOf("Bypass-hy2-LV", "USA LA", "DE Extra"), ConfigBuilder.lastAiExits)
            // Строка, по которой служба узнаёт, что выходы есть.
            assertTrue(cfg.toString().contains("\"tag\":\"${ConfigBuilder.AI_EXIT}\""))

            val r = rules(cfg)
            val ai = r.indexOfFirst { it.optString("clash_mode") == ConfigBuilder.AI_MODE }
            assertTrue(ai >= 0)
            assertEquals(ConfigBuilder.AI_EXIT, r[ai].optString("outbound"))
            val sfx = r[ai].getJSONArray("domain_suffix").toString()
            assertTrue(sfx.contains("gemini.google.com"))
            assertTrue(sfx.contains("aistudio.google.com"))
            assertTrue(sfx.contains("generativelanguage.googleapis.com"))
            // Среди выходов есть TCP-нода, QUIC режем — правило только для TCP.
            assertEquals("tcp", r[ai].optString("network"))
            // После отказа IPv6 (выходы — по IPv4) и до остальных правил человека.
            val v6 = r.indexOfFirst { it.optInt("ip_version") == 6 }
            assertTrue(v6 in 0 until ai)
            // Режим google6 стоит раньше и ИИ-режим не перекрывает (режимы взаимоисключающие).
            val g6 = r.indexOfFirst { it.optString("clash_mode") == ConfigBuilder.GOOGLE6_MODE }
            assertTrue(g6 in 0 until ai)
        } finally {
            LightHello.pqNow = oldPq
            LightHello.pqTags = emptySet()
        }
    }

    @Test fun proxyModeNoExits() {
        val cfg = ConfigBuilder.build(vless, geoRouting = false, ipv6 = false, vpnEnabled = true,
            dpiEnabled = false, armor = true, viaXray = true, proxyMode = true, aiExits = listOf(hy2))
        assertFalse(cfg.toString().contains(ConfigBuilder.AI_EXIT))
    }

    @Test fun geminiNamesMatch() {
        val s = ConfigBuilder.AI_GOOGLE
        assertTrue(ClashApi.matchesSuffix("gemini.google.com", s))
        assertTrue(ClashApi.matchesSuffix("gemini.google", s))
        assertTrue(ClashApi.matchesSuffix("alkalimakersuite-pa.clients6.google.com", s))
        // Остальной Google — мимо ИИ-выхода.
        assertFalse(ClashApi.matchesSuffix("www.google.com", s))
        assertFalse(ClashApi.matchesSuffix("youtube.com", s))
        assertFalse(ClashApi.matchesSuffix("ipv4.google.com", s))
    }

    private fun hopOf(json: String): String = JSONObject(json).getJSONArray("outbounds").getJSONObject(0)
        .getJSONObject("streamSettings").getJSONObject("finalmask").getJSONArray("udp")
        .let { a -> (0 until a.length()).map { a.getJSONObject(it) }.first { it.optString("type") == "udphop" } }
        .getJSONObject("settings").get("interval").toString()

    private fun xray(interval: Any) = JSONObject().put("outbounds", org.json.JSONArray().put(JSONObject()
        .put("tag", "proxy").put("protocol", "hysteria")
        .put("streamSettings", JSONObject().put("finalmask", JSONObject().put("udp", org.json.JSONArray()
            .put(JSONObject().put("type", "salamander"))
            .put(JSONObject().put("type", "udphop").put("settings", JSONObject()
                .put("mode", "intervalLocal").put("interval", interval)))))))).toString()

    @Test fun hopFloorFixesOldShapes() {
        // Форма шейпера 09.12 12:44 — «3–6 с», Xray: interval must be at least 5.
        assertEquals("5-6", hopOf(XrayEngine.hopFloor(xray("3-6"))))
        assertEquals("5-5", hopOf(XrayEngine.hopFloor(xray("2-4"))))
        assertEquals("5-5", hopOf(XrayEngine.hopFloor(xray("3"))))
        // Годное не трогаем — байт в байт.
        val ok = xray("10-25")
        assertEquals(ok, XrayEngine.hopFloor(ok))
        assertEquals("5-9", hopOf(XrayEngine.hopFloor(xray("5-9"))))
        // Не JSON / без масок — как есть.
        assertEquals("{", XrayEngine.hopFloor("{"))
        val plain = JSONObject().put("outbounds", org.json.JSONArray()).toString()
        assertEquals(plain, XrayEngine.hopFloor(plain))
    }

    @Test fun shaperHopRangeFloor() {
        val s = Shaper.base("chrome", fragOn = true, muxOn = false, userHeavy = false).copy(hLo = 3, hHi = 4)
        assertEquals("5-5", Shaper.hopRange(s))
        assertEquals("10-25", Shaper.hopRange(s.copy(hLo = 10, hHi = 25)))
        assertEquals("7-7", Shaper.hopRange(s.copy(hLo = 7, hHi = 2)))
    }
}
