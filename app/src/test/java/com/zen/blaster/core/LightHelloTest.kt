package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Отпечатки, потяжелевшие в sing-box 1.14.6, — на лёгкий edge, 28.11.2026.
class LightHelloTest {
    private fun out(tlsFp: String, reality: Boolean): String {
        val tls = JSONObject().put("enabled", true).put("server_name", "www.microsoft.com")
            .put("utls", JSONObject().put("enabled", true).put("fingerprint", tlsFp))
        if (reality) tls.put("reality", JSONObject().put("enabled", true).put("public_key", "k").put("short_id", "ab12"))
        return JSONObject().put("outbounds", org.json.JSONArray()
            .put(JSONObject().put("type", "vless").put("tag", "proxy").put("tls", tls))
            .put(JSONObject().put("type", "direct").put("tag", "direct"))).toString()
    }

    private fun fpOf(cfg: String) = JSONObject(cfg).getJSONArray("outbounds").getJSONObject(0)
        .getJSONObject("tls").getJSONObject("utls").getString("fingerprint")

    @Test fun realityHeavyBecomesEdge() {
        for (fp in listOf("chrome", "firefox", "safari", "random", "randomized", "")) {
            val (c, done) = LightHello.apply(out(fp, reality = true), allowHeavy = false)
            assertEquals("Reality $fp", "edge", fpOf(c))
            assertEquals(1, done.size)
        }
    }

    @Test fun lightStaysAsIs() {
        for (fp in listOf("edge", "ios")) for (r in listOf(true, false)) {
            val src = out(fp, r)
            val (c, done) = LightHello.apply(src, allowHeavy = false)
            assertEquals(src, c)
            assertTrue(done.isEmpty())
        }
        val (c, _) = LightHello.apply(out("android", reality = false), allowHeavy = false)
        assertEquals("android", fpOf(c))
    }

    // chrome без Reality был тяжёлым и на 1.14.4 — его ставит закалка белого списка.
    @Test fun tlsChromeUntouched() {
        val (c, done) = LightHello.apply(out("chrome", reality = false), allowHeavy = false)
        assertEquals("chrome", fpOf(c))
        assertTrue(done.isEmpty())
        val (c2, _) = LightHello.apply(out("firefox", reality = false), allowHeavy = false)
        assertEquals("edge", fpOf(c2))
    }

    @Test fun explicitChoiceRespected() {
        val (c, done) = LightHello.apply(out("chrome", reality = true), allowHeavy = true)
        assertEquals("chrome", fpOf(c))
        assertTrue(done.isEmpty())
        val (c2, _) = LightHello.apply(out("safari", reality = true), allowHeavy = true)
        assertEquals("edge", fpOf(c2))
    }

    // Нода из подписки с fp=chrome и без брони: на 1.14.6 ушло бы 1759 байт.
    @Test fun subscriptionChromeWithoutArmor() {
        val n = Node("VLESS", "r", "203.0.113.10", 443, uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
            sni = "www.microsoft.com", pbk = "Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw", sid = "ab12",
            security = "reality", fp = "chrome")
        val cfg = ConfigBuilder.build(n, geoRouting = false, ipv6 = false, vpnEnabled = true, dpiEnabled = false,
            armor = false, viaXray = false).toString()
        val (c, done) = LightHello.apply(cfg, allowHeavy = false)
        val proxy = JSONObject(c).getJSONArray("outbounds").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.first { it.optString("tag") == "proxy" } }
        assertEquals("edge", proxy.getJSONObject("tls").getJSONObject("utls").getString("fingerprint"))
        assertEquals(listOf("proxy: chrome → edge"), done)
    }
}
