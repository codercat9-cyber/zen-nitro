package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Быстрый DNS (Fake-IP) и переброс потока (tcpUserTimeout), 24.11.2026.
class FakeIpTest {
    private val n = Node("VLESS", "r", "203.0.113.10", 443, uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
        sni = "www.microsoft.com", pbk = "Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw", sid = "ab12",
        security = "reality", flow = "xtls-rprx-vision")

    private fun cfg(proxyMode: Boolean = false): JSONObject = JSONObject(ConfigBuilder.build(n, geoRouting = true,
        ipv6 = false, vpnEnabled = true, dpiEnabled = false, armor = true, viaXray = false, proxyMode = proxyMode).toString())

    @Test fun fakeIpOnlyForTunneledNames() {
        ConfigBuilder.fakeIp = true
        val c = cfg()
        val dns = c.getJSONObject("dns")
        val servers = dns.getJSONArray("servers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val fake = servers.first { it.optString("type") == "fakeip" }
        assertEquals("198.18.0.0/15", fake.getString("inet4_range"))
        assertTrue(servers.any { it.optString("tag") == SingBoxCompat.SYS })
        val rules = dns.getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val iFake = rules.indexOfFirst { it.optString("server") == "fakeip" }
        val iRu = rules.indexOfFirst { it.optString("server") == "ru-dns" }
        assertTrue("российское — раньше подставных адресов", iRu in 0 until iFake)
        assertEquals("A", rules[iFake].getJSONArray("query_type").getString(0))
        assertEquals(1, rules[iFake].getInt("rewrite_ttl"))
        assertTrue(c.getJSONObject("experimental").getJSONObject("cache_file").getBoolean("store_fakeip"))
        // «Только прокси» — без подставных адресов вовсе.
        assertFalse(cfg(proxyMode = true).toString().contains("fakeip"))
        // Выключен — новых подставных не выдаём, но карта и сервер остаются: старые
        // 198.18.x в приложениях должны разрешаться (журнал 25.11).
        ConfigBuilder.fakeIp = false
        val off = cfg()
        val offRules = off.getJSONObject("dns").getJSONArray("rules").toString()
        // Подставные при выключенном — только для имён Google и только в режиме
        // «Google через IPv6» (3.9.9): ядру нужно ИМЯ, чтобы взять IPv6 выхода.
        val offFake = off.getJSONObject("dns").getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .filter { it.optString("server") == "fakeip" }
        assertEquals(1, offFake.size)
        assertEquals(ConfigBuilder.GOOGLE6_MODE, offFake[0].optString("clash_mode"))
        assertTrue(offFake[0].has("domain_suffix"))
        assertTrue(offRules.contains(".local"))
        assertTrue(off.getJSONObject("experimental").getJSONObject("cache_file").getBoolean("store_fakeip"))
    }

    @Test fun rerollSetsUserTimeout() {
        XrayEngine.reroll = true
        val so = XrayEngine.buildConfig(n, armor = true, fp = "chrome").getJSONArray("outbounds").getJSONObject(0)
            .getJSONObject("streamSettings").getJSONObject("sockopt")
        assertEquals(XrayEngine.REROLL_MS, so.getInt("tcpUserTimeout"))
    }

    @Test fun karingStyleDnsAndAiModes() {
        val oldDm = ConfigBuilder.dnsMode
        val oldAr = ConfigBuilder.aiRoute
        val oldFi = ConfigBuilder.fakeIp
        try {
            // 1. dnsMode = direct (без fakeip) -> dns.final = BOOT
            ConfigBuilder.fakeIp = false
            ConfigBuilder.dnsMode = "direct"
            ConfigBuilder.aiRoute = "auto"
            val directCfg = cfg()
            assertEquals(SingBoxCompat.BOOT, directCfg.getJSONObject("dns").getString("final"))

            // 2. dnsMode = fakeip -> dns.final = remote-dns и глобальный fakeip A-правило
            ConfigBuilder.dnsMode = "fakeip"
            val fakeCfg = cfg()
            assertEquals("remote-dns", fakeCfg.getJSONObject("dns").getString("final"))
            val fRules = fakeCfg.getJSONObject("dns").getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            assertTrue(fRules.any { it.optString("server") == "fakeip" && !it.has("domain_suffix") })

            // 3. aiRoute = direct -> AI_GOOGLE идёт напрямую в route.rules и без ai-exit
            ConfigBuilder.dnsMode = "proxy"
            ConfigBuilder.aiRoute = "direct"
            val aiDir = cfg()
            assertFalse(aiDir.toString().contains(ConfigBuilder.AI_EXIT))
            val rDir = aiDir.getJSONObject("route").getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            assertTrue(rDir.any { it.optString("outbound") == "direct" && it.optJSONArray("domain_suffix")?.toString()?.contains("gemini.google.com") == true })

            // 4. aiRoute = fakeip -> AI_GOOGLE получает fakeip в DNS, но ai-exit и google6 выключены
            ConfigBuilder.aiRoute = "fakeip"
            val aiFk = cfg()
            assertFalse(aiFk.toString().contains(ConfigBuilder.AI_EXIT))
            assertFalse(aiFk.toString().contains("\"${ConfigBuilder.GOOGLE6_MODE}\""))
            val dFk = aiFk.getJSONObject("dns").getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            assertTrue(dFk.any { it.optString("server") == "fakeip" && it.optJSONArray("domain_suffix")?.toString()?.contains("gemini.google.com") == true })

            // 5. aiRoute = current -> строго текущий сервер (нет ai-exit, нет google6, нет direct для AI_GOOGLE)
            ConfigBuilder.aiRoute = "current"
            val aiCur = cfg()
            assertFalse(aiCur.toString().contains(ConfigBuilder.AI_EXIT))
            assertFalse(aiCur.toString().contains("\"${ConfigBuilder.GOOGLE6_MODE}\""))
        } finally {
            ConfigBuilder.dnsMode = oldDm
            ConfigBuilder.aiRoute = oldAr
            ConfigBuilder.fakeIp = oldFi
        }
    }
}
