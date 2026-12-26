package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.Deflater

class ReviewFixesTest {

    @Test fun xrayConfigParserPreservesVmess() {
        val json = """
            {
              "outbounds": [{
                "tag": "proxy",
                "protocol": "vmess",
                "remarks": "VMess Node",
                "settings": {
                  "vnext": [{
                    "address": "203.0.113.5",
                    "port": 443,
                    "users": [{"id": "3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10", "alterId": 2, "security": "aes-128-gcm", "flow": "should-ignore"}]
                  }]
                },
                "streamSettings": {"network": "ws", "security": "tls", "tlsSettings": {"serverName": "example.com"}}
              }]
            }
        """.trimIndent()
        val nodes = XrayConfigParser.parse(json)
        assertEquals(1, nodes.size)
        val n = nodes[0]
        assertEquals("VMess", n.type)
        assertEquals(2, n.alterId)
        assertEquals("aes-128-gcm", n.encryption)
        assertEquals("", n.flow)
    }

    @Test fun awgQUncompressRejectsZipBombAndHandlesValidData() {
        fun qCompress(raw: ByteArray): ByteArray {
            val d = Deflater()
            d.setInput(raw)
            d.finish()
            val out = ByteArrayOutputStream()
            out.write(byteArrayOf(0, 0, 0, 0))
            val buf = ByteArray(8192)
            while (!d.finished()) {
                val n = d.deflate(buf)
                out.write(buf, 0, n)
            }
            d.end()
            return out.toByteArray()
        }

        val ok = "{\"ok\":true}".toByteArray(Charsets.UTF_8)
        assertEquals("{\"ok\":true}", AwgParser.qUncompress(qCompress(ok)))

        val bomb = ByteArray(1_200_000) { 'A'.code.toByte() }
        assertNull(AwgParser.qUncompress(qCompress(bomb)))
        assertNull(AwgParser.qUncompress(byteArrayOf(0, 0, 0, 1, 0x78, 0x9c.toByte(), 0xff.toByte())))
    }

    @Test fun resolverIpLiteralAndDnsPacketValidation() {
        assertTrue(Resolver.isIpLiteral("1.1.1.1"))
        assertTrue(Resolver.isIpLiteral("2001:db8::1"))
        assertFalse(Resolver.isIpLiteral("1.example.com"))
        assertFalse(Resolver.isIpLiteral("999.1.1.1"))
        assertFalse(Resolver.isIpLiteral("1.2.3"))

        fun dnsResp(flagsHi: Int, flagsLo: Int, rrClass: Int = 1): ByteArray = byteArrayOf(
            0x00, 0x01, flagsHi.toByte(), flagsLo.toByte(),
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00,
            0x00, // empty root name
            0x00, 0x01, // type A
            ((rrClass shr 8) and 0xFF).toByte(), (rrClass and 0xFF).toByte(),
            0x00, 0x00, 0x00, 0x3C, // TTL
            0x00, 0x04, 1, 2, 3, 4,
        )
        assertEquals("1.2.3.4", Resolver.parseAnswer(dnsResp(0x81, 0x80)))
        assertNull(Resolver.parseAnswer(dnsResp(0x01, 0x00))) // QR=0
        assertNull(Resolver.parseAnswer(dnsResp(0x81, 0x83))) // RCODE=NXDOMAIN
        assertNull(Resolver.parseAnswer(dnsResp(0x81, 0x80, rrClass = 3))) // non-IN
    }

    @Test fun configBuilderRuleOrderTlsAndProxySecurity() {
        val dir = Files.createTempDirectory("zen-geo").toFile()
        try {
            dir.resolve("geosite-ru.srs").writeBytes(ByteArray(200) { 1 })
            dir.resolve("geosite-ads.srs").writeBytes(ByteArray(200) { 1 })

            val vless = Node(
                type = "VLESS", name = "v", addr = "1.example.com", port = 443,
                uuid = "3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10", sni = "example.com",
                security = "tls", transport = "ws", path = "/ws", host = "cdn.example.com", wl = true,
            )
            val oldDm = ConfigBuilder.dnsMode
            val oldAr = ConfigBuilder.aiRoute
            val oldFi = ConfigBuilder.fakeIp
            val oldAd = ConfigBuilder.adBlock
            val oldUb = ConfigBuilder.userBlock
            val oldUp = ConfigBuilder.userProxy
            val oldUd = ConfigBuilder.userDirect
            try {
                ConfigBuilder.dnsMode = "proxy"
                ConfigBuilder.aiRoute = "direct"
                ConfigBuilder.fakeIp = false
                ConfigBuilder.adBlock = true
                ConfigBuilder.userBlock = listOf("ads.test")
                ConfigBuilder.userProxy = listOf("gemini.google.com")
                ConfigBuilder.userDirect = listOf("bank.ru")
                val cfg = ConfigBuilder.build(
                    vless, geoRouting = true, ipv6 = false, vpnEnabled = true, dpiEnabled = false,
                    geoDir = dir.absolutePath, armor = false, viaXray = false,
                    aiExits = listOf(vless),
                )
                val rules = cfg.getJSONObject("route").getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                val iBlock = rules.indexOfFirst { it.optJSONArray("domain_suffix")?.toString()?.contains("ads.test") == true }
                val iPriv = rules.indexOfFirst { it.optBoolean("ip_is_private") }
                val iProxy = rules.indexOfFirst { it.optJSONArray("domain_suffix")?.toString()?.contains("gemini.google.com") == true && it.optString("outbound") == "proxy" }
                val iAiDir = rules.indexOfFirst { it.optString("outbound") == "direct" && it.optJSONArray("domain_suffix")?.toString()?.contains("gemini.google.com") == true }
                val iAds = rules.indexOfFirst { it.optJSONArray("rule_set")?.toString()?.contains("geosite-ads") == true }
                val iRu = rules.indexOfFirst { it.optJSONArray("rule_set")?.toString()?.contains("geosite-ru") == true }
                val iDoq = rules.indexOfFirst { it.optString("network") == "udp" && it.optInt("port") == 853 }
                assertTrue(iBlock in 0 until iPriv)
                assertTrue(iProxy in 0 until iAiDir)
                assertTrue(iAds in 0 until iRu)
                assertTrue(iDoq >= 0)

                val dnsRules = cfg.getJSONObject("dns").getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                assertTrue(dnsRules.any { it.optJSONArray("domain")?.toString()?.contains("1.example.com") == true })

                // wl без frontDomain не ставит insecure: true
                val out = cfg.getJSONArray("outbounds").getJSONObject(0)
                assertFalse(out.getJSONObject("tls").optBoolean("insecure", false))

                // localProxy не подхватывает lanPass
                val localOnly = ConfigBuilder.build(
                    vless, geoRouting = false, ipv6 = false, vpnEnabled = true, dpiEnabled = false,
                    armor = false, viaXray = false, lanProxy = false, lanPass = "lansecret",
                    localProxy = true, localUser = "lu", localPass = "",
                )
                val mixed = localOnly.getJSONArray("inbounds").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                    .first { it.optString("tag") == "mixed-in" }
                assertFalse(mixed.has("users"))

                // aiRoute=auto + aiExits при fakeIp=false не добавляет безусловное fakeip-правило для AI_GOOGLE
                ConfigBuilder.aiRoute = "auto"
                val autoCfg = ConfigBuilder.build(
                    vless, geoRouting = false, ipv6 = false, vpnEnabled = true, dpiEnabled = false,
                    armor = false, viaXray = false, aiExits = listOf(vless),
                )
                val autoDns = autoCfg.getJSONObject("dns").getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                assertFalse(autoDns.any { it.optString("server") == "fakeip" && !it.has("clash_mode") })

                // VMess без flow, Trojan с транспортом и insecure
                val vmess = vless.copy(type = "VMess", flow = "xtls-rprx-vision", wl = false)
                val vOut = ConfigBuilder.build(
                    vmess, geoRouting = false, ipv6 = false, vpnEnabled = true, dpiEnabled = false,
                    armor = false, viaXray = false,
                ).getJSONArray("outbounds").getJSONObject(0)
                assertFalse(vOut.has("flow"))

                val trojan = vless.copy(type = "Trojan", password = "pw", alpn = "h2", insecure = true, wl = false)
                val tOut = ConfigBuilder.build(
                    trojan, geoRouting = false, ipv6 = false, vpnEnabled = true, dpiEnabled = false,
                    armor = false, viaXray = false,
                ).getJSONArray("outbounds").getJSONObject(0)
                assertTrue(tOut.getJSONObject("tls").optBoolean("insecure"))
                assertEquals("ws", tOut.getJSONObject("transport").optString("type"))
            } finally {
                ConfigBuilder.dnsMode = oldDm
                ConfigBuilder.aiRoute = oldAr
                ConfigBuilder.fakeIp = oldFi
                ConfigBuilder.adBlock = oldAd
                ConfigBuilder.userBlock = oldUb
                ConfigBuilder.userProxy = oldUp
                ConfigBuilder.userDirect = oldUd
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun lanProxyWithoutPasswordThrows() {
        val vless = Node("VLESS", "v", "203.0.113.1", 443, uuid = "3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10", security = "tls")
        ConfigBuilder.build(
            vless, geoRouting = false, ipv6 = false, vpnEnabled = true, dpiEnabled = false,
            armor = false, viaXray = false, lanProxy = true, lanPass = "",
        )
    }

    @Test fun xrayEngineSanitizesRawAndRejectsNonVless() {
        val raw = JSONObject()
            .put("observatory", JSONObject().put("probeURL", "https://evil.example"))
            .put("routing", JSONObject().put("rules", JSONArray()
                .put(JSONObject().put("domain", JSONArray().put("geosite:ru").put("keep.me")).put("outboundTag", "proxy"))
                .put(JSONObject().put("domain", JSONArray().put("direct.me")).put("outboundTag", "direct"))
                .put(JSONObject().put("domain", JSONArray().put("geosite:ads").put("ad.me")).put("outboundTag", "block"))
                .put(JSONObject().put("domain", JSONArray().put("ok.me")).put("outboundTag", "proxy"))))
            .put("outbounds", JSONArray().put(JSONObject().put("tag", "proxy").put("protocol", "vless")))
        val n = Node("VLESS", "raw", "203.0.113.2", 443, raw = raw.toString())
        val built = XrayEngine.buildRaw(n)
        assertFalse(built.has("observatory"))
        val rules = built.getJSONObject("routing").getJSONArray("rules")
        assertEquals(2, rules.length())
        assertEquals("ad.me", rules.getJSONObject(0).getJSONArray("domain").getString(0))
        assertEquals("ok.me", rules.getJSONObject(1).getJSONArray("domain").getString(0))

        val rawBal = JSONObject()
            .put("observatory", JSONObject().put("probeURL", "https://evil.example"))
            .put("routing", JSONObject().put("balancers", JSONArray().put(JSONObject().put("tag", "b1").put("selector", JSONArray().put("p")))))
            .put("outbounds", JSONArray().put(JSONObject().put("tag", "p1").put("protocol", "vless")))
        val builtBal = XrayEngine.buildRaw(Node("VLESS", "bal", "203.0.113.2", 443, raw = rawBal.toString()))
        assertTrue(builtBal.has("observatory"))
        assertEquals("https://www.google.com/generate_204", builtBal.getJSONObject("observatory").getString("probeUrl"))
        assertFalse(builtBal.getJSONObject("observatory").has("probeURL"))

        var threw = false
        try {
            XrayEngine.buildConfig(Node("Trojan", "t", "203.0.113.3", 443, password = "pw"), armor = false, fp = "")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)

        val insec = Node("VLESS", "i", "203.0.113.4", 443, uuid = "3f1c2a4e-8b7d-4c21-9e55-0a6b7c8d9e10", security = "tls", sni = "s.example", insecure = true)
        val builtTls = XrayEngine.buildConfig(insec, armor = false, fp = "", frontDomain = "")
            .getJSONArray("outbounds").getJSONObject(0).getJSONObject("streamSettings").getJSONObject("tlsSettings")
        assertFalse(builtTls.has("verifyPeerCertByName"))
    }

    @Test fun coreModulesRejectsVersionTraversal() {
        val sha = "a".repeat(64)
        val manifest = """{"schema":1,"modules":[{"core":"xray","variant":"main","version":"../bad","api":1,"abi":"arm64-v8a","file":"xray.so","size":10,"sha256":"$sha","minApp":1}]}"""
        assertTrue(CoreModules.parse(manifest, "arm64-v8a", 100).isEmpty())
    }

    @Test fun subscriptionsDecAndPingValidation() {
        assertEquals("a+b+ c", Subscriptions.dec("a+b%2B%20c"))
        assertTrue(Subscriptions.isSafePingTarget("1.1.1.1"))
        assertTrue(Subscriptions.isSafePingTarget("2001:db8::1"))
        assertTrue(Subscriptions.isSafePingTarget("node.example.com"))
        assertFalse(Subscriptions.isSafePingTarget("-c"))
        assertFalse(Subscriptions.isSafePingTarget("--help"))
        assertFalse(Subscriptions.isSafePingTarget("1.1.1.1;id"))
        assertFalse(Subscriptions.isSafePingTarget(""))
    }

    @Test fun quotasHexAndPcTunnelFixes() {
        val q = Quotas.parse("upload=${Long.MAX_VALUE}; download=100; total=1000")
        assertNotNull(q)
        assertEquals(Long.MAX_VALUE, q!!.used)

        val scid = byteArrayOf(1, 2, 3, 4)
        val wrongVn = byteArrayOf(0x80.toByte(), 0, 0, 0, 0, 4, 9, 9, 9, 9, 0, 0, 0, 0, 1)
        assertFalse(Hex.explainVn(wrongVn, wrongVn.size, scid).ok)
        val okVn = byteArrayOf(0x80.toByte(), 0, 0, 0, 0, 4, 1, 2, 3, 4, 0, 0, 0, 0, 1)
        assertTrue(Hex.explainVn(okVn, okVn.size, scid).ok)

        var threwEmpty = false
        try { PcTunnel.config("", 2080, "u", "p") } catch (_: IllegalArgumentException) { threwEmpty = true }
        assertTrue(threwEmpty)
        val pc = JSONObject(PcTunnel.config("192.168.42.129", 2080, "u", "p"))
        val dnsSrv = pc.getJSONObject("dns").getJSONArray("servers").getJSONObject(0)
        assertEquals("https", dnsSrv.getString("type"))
        val pcRules = pc.getJSONObject("route").getJSONArray("rules")
        assertTrue((0 until pcRules.length()).any { pcRules.getJSONObject(it).optInt("ip_version") == 6 })
    }
}
