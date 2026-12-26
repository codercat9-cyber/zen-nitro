package com.zen.blaster.core

import org.json.JSONObject

/** The external module parses the entire group, even outbounds not selected yet.
 * Keep legacy groups intact on bundled Xray if zen_settings.go cannot adapt them. */
internal object XrayCompatibility {
    private val endpointKeys = setOf("address", "port", "users")
    private val vlessKeys = setOf("id", "flow", "encryption", "seed", "reverse", "testpre", "testseed", "email", "level")
    private val socksKeys = setOf("user", "pass", "email", "level")

    fun builtinReason(config: String): String? {
        val out = try { JSONObject(config).optJSONArray("outbounds") }
            catch (_: org.json.JSONException) { null } ?: return null
        for (i in 0 until out.length()) {
            val node = out.optJSONObject(i) ?: continue
            val key = when (node.optString("protocol")) {
                "vless" -> "vnext"
                "socks" -> "servers"
                else -> continue
            }
            val settings = node.optJSONObject("settings") ?: continue
            val legacy = settings.has(key)
            if (legacy && !canAdapt(settings, key)) {
                return "Формат выхода №${i + 1} несовместим с модулем Xray"
            }
            // Existing compatibility rule for unencrypted legacy VLESS.
            if (key == "vnext" && legacy) {
                val security = node.optJSONObject("streamSettings")?.optString("security").orEmpty()
                val user = settings.getJSONArray(key).getJSONObject(0).getJSONArray("users").getJSONObject(0)
                val enc = user.optString("encryption")
                if ((security.isEmpty() || security == "none") && (enc.isEmpty() || enc == "none"))
                    return "VLESS без TLS на выходе №${i + 1}"
            }
        }
        return null
    }

    private fun canAdapt(settings: JSONObject, key: String): Boolean {
        if (settings.length() != 1) return false
        val endpoints = settings.optJSONArray(key) ?: return false
        if (endpoints.length() != 1) return false
        val ep = endpoints.optJSONObject(0) ?: return false
        if (ep.keys().asSequence().any { it !in endpointKeys }) return false
        if ((ep.opt("address") as? String).isNullOrEmpty()) return false
        val port = ep.opt("port")
        if (port !is Int && port !is Long || (port as Number).toLong() !in 1L..65535L) return false
        val users = ep.optJSONArray("users") ?: return key == "servers" && ep.isNull("users")
        if (users.length() == 0) return key == "servers"
        if (users.length() != 1) return false
        val user = users.optJSONObject(0) ?: return false
        val allowed = if (key == "vnext") vlessKeys else socksKeys
        return user.keys().asSequence().all { it in allowed }
    }
}
