package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64

// ============================================================================
//  Экспорт Node обратно в ссылку для шаринга / QR и в JSON sing-box outbound.
// ============================================================================
object ShareLink {

    private fun enc(s: String): String = try {
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    } catch (_: Throwable) {
        s
    }

    private fun hostPart(addr: String): String = if (addr.contains(':') && !addr.startsWith("[")) "[$addr]" else addr

    private fun appendQuery(pairs: List<Pair<String, String>>): String {
        val clean = pairs.filter { it.second.isNotEmpty() }
        return if (clean.isEmpty()) "" else "?" + clean.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
    }

    fun toUri(n: Node): String {
        val frag = if (n.name.isNotEmpty()) "#${enc(n.name)}" else ""
        val hp = "${hostPart(n.addr)}:${n.port}"
        return when (n.type) {
            "VLESS" -> "vless://${enc(n.uuid)}@$hp" + appendQuery(listOf(
                "encryption" to n.encryption.ifEmpty { "none" },
                "security" to n.security,
                "sni" to n.sni,
                "fp" to n.fp,
                "pbk" to n.pbk,
                "sid" to n.sid,
                "spx" to n.spx,
                "pqv" to n.pqv,
                "flow" to n.flow,
                "type" to n.transport,
                "path" to n.path,
                "host" to n.host,
                "serviceName" to n.serviceName,
                "alpn" to n.alpn,
                "mode" to n.mode,
                "extra" to n.extra,
                "ech" to n.echConfig,
                "ech_q" to n.echQueryServer,
                "allowInsecure" to if (n.insecure) "1" else "",
            )) + frag

            "VMess" -> {
                val o = JSONObject()
                    .put("v", "2").put("ps", n.name).put("add", n.addr).put("port", n.port.toString())
                    .put("id", n.uuid).put("aid", n.alterId.toString())
                    .put("scy", n.encryption.ifEmpty { "auto" })
                    .put("net", n.transport.ifEmpty { "tcp" })
                    .put("type", n.headerType.ifEmpty { "none" })
                    .put("host", n.host).put("path", n.path).put("sni", n.sni)
                    .put("tls", if (n.security == "none") "" else "tls")
                    .put("alpn", n.alpn).put("fp", n.fp)
                "vmess://" + Base64.getEncoder().encodeToString(o.toString().toByteArray(Charsets.UTF_8))
            }

            "Trojan" -> "trojan://${enc(n.password)}@$hp" + appendQuery(listOf(
                "security" to n.security,
                "sni" to n.sni,
                "fp" to n.fp,
                "alpn" to n.alpn,
                "type" to n.transport,
                "path" to n.path,
                "host" to n.host,
                "serviceName" to n.serviceName,
                "ech" to n.echConfig,
                "ech_q" to n.echQueryServer,
                "allowInsecure" to if (n.insecure) "1" else "",
            )) + frag

            "Hysteria2" -> "hysteria2://${enc(n.auth)}@$hp" + appendQuery(listOf(
                "sni" to n.sni,
                "alpn" to n.alpn,
                "obfs" to n.obfs,
                "obfs-password" to n.obfsPw,
                "mport" to n.hopPorts,
                "insecure" to if (n.insecure) "1" else "",
            )) + frag

            "TUIC" -> "tuic://${enc(n.uuid)}:${enc(n.password)}@$hp" + appendQuery(listOf(
                "sni" to n.sni,
                "alpn" to n.alpn,
                "congestion_control" to n.cc,
                "allow_insecure" to if (n.insecure) "1" else "",
            )) + frag

            "Shadowsocks" -> {
                val creds = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString("${n.method}:${n.password}".toByteArray(Charsets.UTF_8))
                val plugin = if (n.shadowTlsVersion in 1..3 && n.shadowTlsHost.isNotEmpty()) {
                    "shadow-tls;version=${n.shadowTlsVersion};host=${n.shadowTlsHost}" +
                        if (n.shadowTlsPassword.isNotEmpty()) ";password=${n.shadowTlsPassword}" else ""
                } else ""
                "ss://$creds@$hp" + appendQuery(listOf("plugin" to plugin)) + frag
            }

            "AnyTLS" -> "anytls://${enc(n.password)}@$hp" + appendQuery(listOf(
                "sni" to n.sni,
                "pbk" to n.pbk,
                "sid" to n.sid,
                "fp" to n.fp,
                "alpn" to n.alpn,
                "ech" to n.echConfig,
                "ech_q" to n.echQueryServer,
                "insecure" to if (n.insecure) "1" else "",
            )) + frag

            "ShadowTLS" -> "shadowtls://${enc(n.password)}@$hp" + appendQuery(listOf(
                "version" to n.version.coerceIn(1, 3).toString(),
                "sni" to n.sni,
                "fp" to n.fp,
                "alpn" to n.alpn,
                "insecure" to if (n.insecure) "1" else "",
            )) + frag

            "SOCKS" -> {
                val scheme = if (n.version == 4) { if (n.mode == "4a") "socks4a" else "socks4" } else "socks5"
                val creds = if (n.username.isNotEmpty()) "${enc(n.username)}:${enc(n.password)}@" else ""
                "$scheme://$creds$hp$frag"
            }

            "SSH" -> {
                val creds = "${enc(n.username.ifEmpty { "root" })}:${enc(n.password)}@"
                "ssh://$creds$hp" + appendQuery(listOf(
                    "pk" to n.sshPrivateKey,
                    "passphrase" to n.sshPassphrase,
                )) + frag
            }

            else -> toSingBoxJson(n)
        }
    }

    fun toSingBoxJson(n: Node): String {
        val out = ConfigBuilder.buildOutboundPublic(n, "ipv4_only", false, armor = false, fp = n.fp)
        out.put("tag", n.name.ifEmpty { n.type })
        return JSONObject().put("outbounds", JSONArray().put(out)).toString(2)
    }
}
