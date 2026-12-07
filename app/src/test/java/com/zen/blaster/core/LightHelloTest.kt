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

    // Сервер REALITY ≥ 26.9 пускает только с X25519MLKEM768 (07.12.2026): ноде с
    // таким требованием — полный Chrome во всех трёх местах, остальным — лёгкое.
    @Test fun pqNodeGetsFullChromeEverywhere() {
        val r = Node("VLESS", "r", "1.2.3.4", 443, uuid = "11111111-2222-3333-4444-555555555555", sni = "www.microsoft.com",
            pbk = "Q3VyZTI1NTE5UHViS2V5MDEyMzQ1Njc4OWFiY2RlZmc", sid = "ab12", security = "reality", flow = "xtls-rprx-vision")
        fun xFp() = XrayEngine.buildConfig(r, armor = true, fp = "edge").getJSONArray("outbounds")
            .let { a -> (0 until a.length()).map { a.getJSONObject(it) }.first { it.optString("tag") == "proxy" } }
            .getJSONObject("streamSettings").getJSONObject("realitySettings").getString("fingerprint")
        fun bFp() = JSONObject(ConfigBuilder.build(r, geoRouting = false, ipv6 = false, vpnEnabled = true,
            dpiEnabled = false, armor = true, viaXray = false, proxyMode = false).toString())
            .getJSONArray("outbounds").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.first { it.optString("tag") == "proxy" } }
            .getJSONObject("tls").getJSONObject("utls").getString("fingerprint")
        try {
            ConfigBuilder.deviceFp = "edge"
            LightHello.pqNow = false
            assertEquals(XrayEngine.LIGHT_FP, xFp())
            assertEquals("edge", bFp())
            assertEquals("edge", fpOf(LightHello.apply(out("chrome", reality = true), allowHeavy = false).first))
            LightHello.pqNow = true
            assertEquals("chrome", xFp())
            assertEquals("chrome", bFp())
            assertEquals("chrome", fpOf(LightHello.apply(out("chrome", reality = true), allowHeavy = false).first))
            // Без Reality требование ни при чём.
            assertEquals("edge", fpOf(LightHello.apply(out("firefox", reality = false), allowHeavy = false).first))
        } finally { LightHello.pqNow = false; ConfigBuilder.deviceFp = "" }
    }

    @Test fun pqRefusalIsRecognized() {
        assertTrue(LightHello.pqRefused("2026/12/07 19:59:56 [Error] [925752871] transport/internet/reality: REALITY: received real certificate (potential MITM or redirection)"))
        assertTrue(LightHello.pqRefused("ERROR connection: open outbound connection: reality verification failed"))
        assertTrue(!LightHello.pqRefused("dial tcp 1.2.3.4:443: i/o timeout"))
    }
}
