package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 3.9.0, 19.11.2026: свои списки маршрутизации, блок рекламы отдельно от
// обхода РУ, маскировка от ИИ-фильтра (keepalive вразнобой, Reality без нарезки).
class AntiMlRoutingTest {
    private val uuid = "3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10"
    private val pbk = "jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0"
    private val reality = Node("VLESS", "r", "203.0.113.10", 443, uuid = uuid, sni = "www.microsoft.com",
        pbk = pbk, sid = "ab12", flow = "xtls-rprx-vision", security = "reality", fp = "chrome")
    private val tls = Node("VLESS", "ws", "cdn.example.com", 443, uuid = uuid, transport = "ws",
        sni = "cdn.example.com", security = "tls", path = "/ws")

    @After fun reset() {
        ConfigBuilder.userBlock = emptyList(); ConfigBuilder.userProxy = emptyList()
        ConfigBuilder.userDirect = emptyList(); ConfigBuilder.antiMl = true; XrayEngine.antiMl = true
    }

    private fun rules(): List<org.json.JSONObject> {
        val r = org.json.JSONObject(ConfigBuilder.build(reality, geoRouting = false, ipv6 = false,
            vpnEnabled = true, dpiEnabled = false, armor = true, viaXray = false, proxyMode = false).toString())
            .getJSONObject("route").getJSONArray("rules")
        return (0 until r.length()).map { r.getJSONObject(it) }
    }

    @Test fun userListsBecomeRulesInOrder() {
        ConfigBuilder.userBlock = listOf("ads.example.com", "*.tracker.net")
        ConfigBuilder.userProxy = listOf("chatgpt.com", "1.2.3.4")
        ConfigBuilder.userDirect = listOf("sberbank.ru", "10.0.0.0/8", "2001:db8::1")
        val rs = rules()
        val iBlock = rs.indexOfFirst { it.optString("action") == "reject" && it.has("domain_suffix") &&
            it.getJSONArray("domain_suffix").toString().contains("tracker.net") }
        val iProxy = rs.indexOfFirst { it.optString("outbound") == "proxy" && it.has("ip_cidr") }
        val iDirect = rs.indexOfFirst { it.optString("outbound") == "direct" && it.has("domain_suffix") &&
            it.getJSONArray("domain_suffix").toString().contains("sberbank.ru") }
        assertTrue(iBlock in 0 until iProxy && iProxy < iDirect)
        assertEquals("[\"1.2.3.4/32\"]", rs[iProxy].getJSONArray("ip_cidr").toString())
        assertTrue(rs[iDirect].getJSONArray("ip_cidr").toString().contains("2001:db8::1/128"))
        assertTrue(rs[iDirect].getJSONArray("ip_cidr").toString().contains("10.0.0.0/8"))
        java.io.File("build/zen-configs").mkdirs()
        java.io.File("build/zen-configs/user-routes.json").writeText(ConfigBuilder.build(reality, geoRouting = false,
            ipv6 = false, vpnEnabled = true, dpiEnabled = false, armor = true, viaXray = false, proxyMode = false).toString(2))
    }

    @Test fun dnsFollowsUserLists() {
        ConfigBuilder.userBlock = listOf("ads.example.com")
        ConfigBuilder.userProxy = listOf("lenta.ru")
        ConfigBuilder.userDirect = listOf("bank.example.com")
        val d = org.json.JSONObject(ConfigBuilder.build(reality, geoRouting = true, ipv6 = false,
            vpnEnabled = true, dpiEnabled = false, armor = true, viaXray = false, proxyMode = false).toString())
            .getJSONObject("dns").getJSONArray("rules")
        val rs = (0 until d.length()).map { d.getJSONObject(it) }
        val iBlock = rs.indexOfFirst { it.optString("action") == "reject" && it.toString().contains("ads.example.com") }
        val iProxy = rs.indexOfFirst { it.optString("server") == "remote-dns" && it.toString().contains("lenta.ru") }
        val iDirect = rs.indexOfFirst { it.optString("server") == "ru-dns" && it.toString().contains("bank.example.com") }
        assertTrue(iBlock >= 0 && iProxy > iBlock && iDirect > iProxy)
        java.io.File("build/zen-configs").mkdirs()
        java.io.File("build/zen-configs/user-dns.json").writeText(ConfigBuilder.build(reality, geoRouting = true,
            ipv6 = false, vpnEnabled = true, dpiEnabled = false, armor = true, viaXray = false, proxyMode = false).toString(2))
    }

    @Test fun emptyListsAddNothing() {
        assertTrue(rules().none { it.has("domain_suffix") && it.optString("action") == "reject" })
    }

    @Test fun keepAliveJittersOnlyWithAntiMl() {
        ConfigBuilder.antiMl = false
        assertEquals(30 to 15, ConfigBuilder.keepAlive())
        ConfigBuilder.antiMl = true
        val seen = (1..40).map { ConfigBuilder.keepAlive() }.toSet()
        assertTrue(seen.size > 1)
        assertTrue(seen.all { it.first in 25..55 && it.second in 10..25 })
    }

    private fun dialer(n: Node) = XrayEngine.buildConfig(n, armor = true, fp = "chrome").getJSONArray("outbounds")
        .getJSONObject(0).optJSONObject("streamSettings")?.optJSONObject("sockopt")?.optString("dialerProxy").orEmpty()

    @Test fun realityWholeHelloUnderAntiMl() {
        XrayEngine.fragOn = true
        XrayEngine.antiMl = true
        assertEquals("", dialer(reality))
        assertEquals(XrayEngine.FRAG_TAG, dialer(tls))
        XrayEngine.antiMl = false
        assertEquals(XrayEngine.FRAG_TAG, dialer(reality))
        assertFalse(dialer(tls).isEmpty())
    }
}
