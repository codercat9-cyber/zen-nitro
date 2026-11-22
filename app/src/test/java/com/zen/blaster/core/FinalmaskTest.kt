package com.zen.blaster.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Нарезка приветствия для модуля Xray — в finalmask.tcp, без выхода freedom (22.11.2026).
class FinalmaskTest {
    private val cfg = """
        {"outbounds":[
          {"tag":"proxy","protocol":"vless","streamSettings":{"network":"tcp","security":"reality",
            "sockopt":{"dialerProxy":"frag"}}},
          {"tag":"direct","protocol":"freedom"},
          {"tag":"frag","protocol":"freedom","settings":{
            "fragment":{"packets":"tlshello","length":"100-200","interval":"10-20"},
            "noises":[{"type":"rand","packet":"10-20","delay":"10-16"}]},
            "streamSettings":{"sockopt":{"tcpKeepAliveIdle":40,"tcpKeepAliveInterval":17}}}]}
    """.trimIndent()

    @Test fun fragmentMovesToFinalmask() {
        val o = JSONObject(XrayEngine.toFinalmask(cfg))
        val outs = o.getJSONArray("outbounds")
        assertEquals(2, outs.length())
        assertFalse((0 until outs.length()).any { outs.getJSONObject(it).optString("tag") == "frag" })
        val st = outs.getJSONObject(0).getJSONObject("streamSettings")
        val so = st.getJSONObject("sockopt")
        assertFalse(so.has("dialerProxy"))
        assertEquals(40, so.getInt("tcpKeepAliveIdle"))
        val m = st.getJSONObject("finalmask").getJSONArray("tcp").getJSONObject(0)
        assertEquals("fragment", m.getString("type"))
        assertEquals("tlshello", m.getJSONObject("settings").getString("packets"))
        assertEquals("100-200", m.getJSONObject("settings").getString("length"))
        assertEquals("10-20", m.getJSONObject("settings").getString("delay"))
        assertFalse(o.toString().contains("noises"))
    }

    @Test fun keepsProviderMaskAndUntouchedConfig() {
        val withFm = cfg.replace("\"security\":\"reality\",",
            "\"security\":\"reality\",\"finalmask\":{\"udp\":[{\"type\":\"noise\"}]},")
        val st = JSONObject(XrayEngine.toFinalmask(withFm)).getJSONArray("outbounds")
            .getJSONObject(0).getJSONObject("streamSettings").getJSONObject("finalmask")
        assertEquals(1, st.getJSONArray("udp").length())
        assertEquals(1, st.getJSONArray("tcp").length())
        val plain = """{"outbounds":[{"tag":"proxy","protocol":"vless"}]}"""
        assertEquals(plain, XrayEngine.toFinalmask(plain))
        assertTrue(XrayEngine.toFinalmask("не json") == "не json")
    }
}

// Hysteria2 через Xray: udphop — ПОСЛЕДНЕЙ маской (Xray переворачивает список), 22.11.2026.
class Hy2MaskOrderTest {
    @Test fun udphopLast() {
        val n = com.zen.blaster.model.Node("Hysteria2", "hy2", "203.0.113.27", 443, auth = "s", sni = "hy.example.com",
            obfs = "salamander", obfsPw = "pw", hopPorts = "20000-30000", alpn = "h3")
        for (armor in listOf(false, true)) {
            val udp = XrayEngine.buildConfig(n, armor = armor, fp = "chrome").getJSONArray("outbounds").getJSONObject(0)
                .getJSONObject("streamSettings").getJSONObject("finalmask").getJSONArray("udp")
            val types = (0 until udp.length()).map { udp.getJSONObject(it).getString("type") }
            assertEquals("udphop", types.last())
            assertEquals("salamander", types.first())
        }
    }
}
