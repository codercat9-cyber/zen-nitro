package com.zen.blaster.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class XrayCompatibilityTest {
    private fun vless() = JSONObject("""{
      "protocol":"vless", "streamSettings":{"security":"tls"},
      "settings":{"vnext":[{"address":"example.org","port":443,"users":[{"id":"test","encryption":"none"}]}]}
    }""")
    private fun reason(node: JSONObject): String? {
        val members = JSONArray()
        repeat(18) { members.put(vless()) }
        members.put(node)
        return XrayCompatibility.builtinReason(JSONObject().put("outbounds", members).toString())
    }

    @Test fun checksLastMemberOfProviderGroup() {
        val last = vless()
        assertNull(reason(last))
        last.getJSONObject("settings").put("address", "example.org")
        assertTrue(reason(last).orEmpty().contains("№19"))
        last.getJSONObject("settings").remove("address")
        last.getJSONObject("settings").getJSONArray("vnext").put(JSONObject())
        assertNotNull(reason(last))
    }

    @Test fun rejectsUnsupportedLegacyFieldsAndCounts() {
        val last = vless()
        val ep = last.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
        ep.put("port", "443")
        assertNotNull(reason(last))
        ep.put("port", 443).put("extra", true)
        assertNotNull(reason(last))
        ep.remove("extra")
        val users = ep.getJSONArray("users")
        users.getJSONObject(0).put("unsupported", "value")
        assertNotNull(reason(last))
        users.put(0, JSONObject().put("id","test")).put(JSONObject())
        assertNotNull(reason(last))
    }

    @Test fun flatAndSocksSettings() {
        assertNull(reason(vless().put("settings", JSONObject("""{"address":"example.org","port":443,"id":"test"}"""))))
        val socks = JSONObject("""{"protocol":"socks","settings":{"servers":[{"address":"localhost","port":1080}]}}""")
        assertNull(reason(socks))
        val server = socks.getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        server.put("users", JSONArray("""[{"user":"a","pass":"b"}]"""))
        assertNull(reason(socks))
        server.getJSONArray("users").getJSONObject(0).put("flow", "")
        assertNotNull(reason(socks))
    }

    @Test fun detectsLegacyBareVlessOutsideFirstSlot() {
        val node = vless()
        node.remove("streamSettings")
        assertTrue(reason(node).orEmpty().contains("без TLS"))
    }
}
