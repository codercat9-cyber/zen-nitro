package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Гонка ядер (3.9.9): sing-box и Xray поднимаются разом, трафик — через
// селектор «proxy», служба ставит в него того, кто ответил.
class CoreRaceTest {

    private val reality = Node("VLESS", "r", "203.0.113.10", 443, uuid = "3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10",
        sni = "www.microsoft.com", pbk = "jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0", sid = "ab12",
        flow = "xtls-rprx-vision", security = "reality", fp = "chrome")
    private val hy = Node("Hysteria2", "ОБХОД № 3", "185.229.9.14", 443, auth = "secret", sni = "hy.example.com",
        obfs = "salamander", obfsPw = "salt")

    private fun cfg(n: Node, race: Boolean, xFirst: Boolean = true) = JSONObject(ConfigBuilder.build(n,
        geoRouting = false, ipv6 = false, vpnEnabled = true, dpiEnabled = false, armor = true,
        viaXray = true, proxyMode = false, race = race, xrayFirst = xFirst).toString())

    private fun outs(c: JSONObject) = c.getJSONArray("outbounds").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test fun raceConfigHasSelectorAndBothCores() {
        val c = cfg(reality, race = true)
        val o = outs(c)
        val sel = o.first { it.getString("tag") == "proxy" }
        assertEquals("selector", sel.getString("type"))
        val members = sel.getJSONArray("outbounds").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals(listOf(ConfigBuilder.RACE_XRAY, ConfigBuilder.RACE_BOX), members)
        assertEquals(ConfigBuilder.RACE_XRAY, sel.getString("default"))
        assertTrue(sel.getBoolean("interrupt_exist_connections"))
        val x = o.first { it.getString("tag") == ConfigBuilder.RACE_XRAY }
        assertEquals("socks", x.getString("type"))
        assertEquals("127.0.0.1", x.getString("server"))
        val b = o.first { it.getString("tag") == ConfigBuilder.RACE_BOX }
        assertEquals("vless", b.getString("type"))
        assertEquals("203.0.113.10", b.getString("server"))
        assertEquals("proxy", c.getJSONObject("route").getString("final"))
    }

    @Test fun boxFirstPutsBoxAsDefault() {
        val sel = outs(cfg(hy, race = true, xFirst = false)).first { it.getString("tag") == "proxy" }
        assertEquals(ConfigBuilder.RACE_BOX, sel.getString("default"))
        val b = outs(cfg(hy, race = true, xFirst = false)).first { it.getString("tag") == ConfigBuilder.RACE_BOX }
        assertEquals("hysteria2", b.getString("type"))
    }

    @Test fun noRaceKeepsPlainSocks() {
        val o = outs(cfg(reality, race = false))
        val p = o.first { it.getString("tag") == "proxy" }
        assertEquals("socks", p.getString("type"))
        assertFalse(o.any { it.getString("tag") == ConfigBuilder.RACE_BOX })
    }

    // Порт и пароль Xray выпадают при старте — retarget вписывает их в proxy-x,
    // а свой выход sing-box не трогает.
    @Test fun retargetPatchesXrayMemberOnly() {
        XrayEngine.preclaim()
        val c = JSONObject(ClashApi.retarget(cfg(reality, race = true).toString()))
        val o = outs(c)
        val x = o.first { it.getString("tag") == ConfigBuilder.RACE_XRAY }
        assertEquals(XrayEngine.port, x.getInt("server_port"))
        assertEquals(XrayEngine.user, x.getString("username"))
        val b = o.first { it.getString("tag") == ConfigBuilder.RACE_BOX }
        assertEquals(443, b.getInt("server_port"))
        assertFalse(b.has("username"))
    }

    // Совместимость со старым ядром не ломает селектор.
    @Test fun upgradeKeepsSelector() {
        val c = JSONObject(SingBoxCompat.upgrade(cfg(hy, race = true).toString()))
        val sel = outs(c).first { it.getString("tag") == "proxy" }
        assertEquals("selector", sel.getString("type"))
        assertEquals(2, sel.getJSONArray("outbounds").length())
    }
}
