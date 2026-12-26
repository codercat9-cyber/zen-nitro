package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolRoundtripTest {

    @Test
    fun anyTlsWithRealityAndEchRoundtrip() {
        val uri = "anytls://secret@example.com:8443?sni=vk.com&pbk=PUBKEY&sid=abcd&fp=chrome&ech=AAAA#AnyReal"
        val n = Subscriptions.parseLine(uri)!!
        assertEquals("AnyTLS", n.type)
        assertEquals("AnyReality", n.badge())
        assertTrue(n.supported())
        assertEquals("PUBKEY", n.pbk)
        assertEquals("AAAA", n.echConfig)
        assertFalse(XrayEngine.bothPossible(n))

        val restored = Node.fromJson(n.toJson())
        assertEquals(n.echConfig, restored.echConfig)
        assertEquals(n.pbk, restored.pbk)

        val cfg = ConfigBuilder.build(restored, false, false, true, false)
        val proxy = cfg.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("anytls", proxy.getString("type"))
        val tls = proxy.getJSONObject("tls")
        assertTrue(tls.getJSONObject("reality").getBoolean("enabled"))
        assertTrue(tls.getJSONObject("ech").getBoolean("enabled"))
        assertEquals("-----BEGIN ECH CONFIGS-----", tls.getJSONObject("ech").getJSONArray("config").getString(0))
    }

    @Test
    fun vlessDynamicEchStaysOnSingBox() {
        val uri = "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls&sni=cf.example&ech_q=cloudflare-ech.com#EchQ"
        val n = Subscriptions.parseLine(uri)!!
        assertEquals("cloudflare-ech.com", n.echQueryServer)
        assertFalse("ECH nodes must not be sent to Xray", XrayEngine.bothPossible(n))

        val cfg = ConfigBuilder.build(n, false, false, true, false)
        val ech = cfg.getJSONArray("outbounds").getJSONObject(0).getJSONObject("tls").getJSONObject("ech")
        assertTrue(ech.getBoolean("enabled"))
        assertEquals("cloudflare-ech.com", ech.getString("query_server_name"))
    }

    @Test
    fun shadowsocksWithShadowTlsPluginBuildsDetour() {
        val uri = "ss://YWVzLTEyOC1nY206cGFzcw==@edge.example:443?plugin=shadow-tls%3Bversion%3D3%3Bhost%3Dvk.com%3Bpassword%3Dstpw#SSST"
        val n = Subscriptions.parseLine(uri)!!
        assertEquals("Shadowsocks", n.type)
        assertEquals(3, n.shadowTlsVersion)
        assertEquals("vk.com", n.shadowTlsHost)
        assertEquals("stpw", n.shadowTlsPassword)
        assertEquals("SS+ShadowTLSv3", n.badge())

        val cfg = ConfigBuilder.build(n, false, false, true, false)
        val outs = cfg.getJSONArray("outbounds")
        val proxy = outs.getJSONObject(0)
        assertEquals("shadowsocks", proxy.getString("type"))
        assertEquals("shadowtls-wrap", proxy.getString("detour"))
        val wrap = outs.getJSONObject(1)
        assertEquals("shadowtls", wrap.getString("type"))
        assertEquals("shadowtls-wrap", wrap.getString("tag"))
        assertEquals(3, wrap.getInt("version"))
        assertEquals("stpw", wrap.getString("password"))
    }

    @Test
    fun socksAndSshRoundtrip() {
        val s = Subscriptions.parseLine("socks5://user:pass@1.2.3.4:1080#MySocks")!!
        assertEquals("SOCKS", s.type)
        assertEquals("SOCKS5", s.badge())
        val sCfg = ConfigBuilder.build(s, false, false, true, false).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("socks", sCfg.getString("type"))
        assertEquals("5", sCfg.getString("version"))
        assertEquals("user", sCfg.getString("username"))

        val ssh = Subscriptions.parseLine("ssh://alice:pw@5.6.7.8:2222#MySsh")!!
        assertEquals("SSH", ssh.type)
        val sshCfg = ConfigBuilder.build(ssh, false, false, true, false).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("ssh", sshCfg.getString("type"))
        assertEquals("alice", sshCfg.getString("user"))
        assertEquals(null, Subscriptions.parseLine("https://sub.example.com/list"))
        assertEquals(null, Subscriptions.parseLine("http://sub.example.com/list"))
    }

    @Test
    fun singBoxParserImportsNewProtocolsAndSkipsLoopback() {
        val cfg = JSONObject().put("outbounds", JSONArray()
            .put(JSONObject().put("type", "socks").put("tag", "local").put("server", "127.0.0.1").put("server_port", 1080))
            .put(JSONObject().put("type", "socks").put("tag", "ext-socks").put("server", "9.9.9.9").put("server_port", 1080))
            .put(JSONObject().put("type", "snell").put("tag", "sn1").put("server", "1.1.1.2").put("server_port", 6160).put("psk", "k").put("version", 4))
            .put(JSONObject().put("type", "naive").put("tag", "nv1").put("server", "n.example").put("server_port", 443).put("username", "u").put("password", "p").put("tls", JSONObject().put("enabled", true).put("server_name", "n.example")))
            .put(JSONObject().put("type", "shadowtls").put("tag", "st-in").put("server", "st.example").put("server_port", 443).put("version", 3).put("password", "sp").put("tls", JSONObject().put("enabled", true).put("server_name", "vk.com")))
            .put(JSONObject().put("type", "shadowsocks").put("tag", "ss-wrapped").put("server", "127.0.0.1").put("server_port", 1234).put("method", "2022-blake3-aes-128-gcm").put("password", "key").put("detour", "st-in"))
            .put(JSONObject().put("type", "tor").put("tag", "tor-out"))
        ).toString()

        val nodes = SingBoxConfigParser.parse(cfg)
        assertEquals(listOf("ext-socks", "sn1", "nv1", "st-in", "ss-wrapped", "tor-out"), nodes.map { it.name })
        val wrapped = nodes.first { it.name == "ss-wrapped" }
        assertEquals(3, wrapped.shadowTlsVersion)
        assertEquals("vk.com", wrapped.shadowTlsHost)
        assertEquals("st.example", wrapped.addr)
        val tor = nodes.first { it.name == "tor-out" }
        val torOut = ConfigBuilder.build(tor, false, false, true, false).getJSONArray("outbounds").getJSONObject(0)
        assertNotNull(torOut)
        assertEquals("tor", torOut.getString("type"))
    }
}
