package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  Подписка, которая отдаёт готовый конфиг SING-BOX.
//
//  Панели держат для каждого известного клиента свой шаблон и отдают то, что
//  тот, по их мнению, умеет. Клиентам на sing-box (Hiddify, Karing, NekoBox)
//  прилетает не список ссылок и не конфиг Xray, а полноценный конфиг sing-box:
//  log, dns, inbounds, outbounds, route.
//
//  Мы такой формат не понимали и молча возвращали ноль нод. Со стороны это
//  выглядело хуже некуда: подписка отвечает, тело приходит, а серверы «есть
//  и вдруг нет». У Lunaire под шаблоном Hiddify приходило девять килобайт и
//  ни одной ноды — двадцать серверов уходили в «нет в подписке» и переставали
//  отвечать, потому что мы их больше и не спрашивали.
//
//  Поймали это 6 сентября 2026, когда журнал научился показывать начало
//  неразобранного тела.
//
//  Читаем ровно обратное тому, что пишет наш ConfigBuilder: outbound с живым
//  протоколом, его TLS и его транспорт. Служебное (direct, block, dns,
//  selector, urltest) пропускаем — это не серверы.
// ============================================================================
object SingBoxConfigParser {

    // Похоже ли тело на конфиг sing-box, а не на конфиг Xray.
    //
    // Отличаем по вещам, которых у Xray нет в принципе: секция route с
    // final/rules, inbounds типа tun, outbound-поля server_port и listen.
    // Одного «outbounds» мало — оно есть у обоих.
    fun looksLike(body: String): Boolean {
        val t = body.trimStart()
        if (!t.startsWith("{")) return false
        if (!t.contains("\"outbounds\"")) return false
        return t.contains("\"server_port\"") || t.contains("\"route\"") ||
               t.contains("\"listen\"") || t.contains("\"inbounds\"") &&
               t.contains("\"tun\"")
    }

    // Служебные выходы — не серверы.
    private val SERVICE = setOf(
        "direct", "block", "dns", "selector", "urltest"
    )

    fun parse(body: String): List<Node> {
        val out = mutableListOf<Node>()
        try {
            val root = JSONObject(body.trimStart())
            val outs = root.optJSONArray("outbounds") ?: return out
            val byTag = mutableMapOf<String, JSONObject>()
            for (i in 0 until outs.length()) {
                val o = outs.optJSONObject(i) ?: continue
                o.optString("tag").takeIf { it.isNotEmpty() }?.let { byTag[it] = o }
            }
            for (i in 0 until outs.length()) {
                val o = outs.optJSONObject(i) ?: continue
                nodeFrom(o, byTag)?.let { out.add(it) }
            }
        } catch (_: Throwable) {}
        return out
    }

    // Резолвер, который назвал сам провайдер: в sing-box он лежит в
    // dns.servers как address.
    fun dnsFrom(body: String): String? = try {
        val servers = JSONObject(body.trimStart())
            .optJSONObject("dns")?.optJSONArray("servers")
        val all = mutableListOf<String>()
        if (servers != null) for (i in 0 until servers.length()) all += XrayConfigParser.dnsAddr(servers.opt(i))
        XrayConfigParser.bestDns(all)
    } catch (_: Throwable) { null }

    private fun readEch(tls: JSONObject?): Pair<String, String> {
        val ech = tls?.optJSONObject("ech") ?: return "" to ""
        if (!ech.optBoolean("enabled", true)) return "" to ""
        val cfg = when (val raw = ech.opt("config")) {
            is JSONArray -> (0 until raw.length()).joinToString("\n") { raw.optString(it) }
            is String -> raw
            else -> ""
        }
        return cfg to ech.optString("query_server_name")
    }

    private fun nodeFrom(o: JSONObject, byTag: Map<String, JSONObject>): Node? {
        val proto = o.optString("type").lowercase()
        if (proto.isEmpty() || proto in SERVICE) return null
        val addr = o.optString("server")
        val port = o.optInt("server_port", 0)
        if (proto != "tor") {
            if (addr.isEmpty() || port == 0) return null
            if (proto in setOf("socks", "http") && addr in setOf("127.0.0.1", "localhost", "::1")) return null
        }
        val name = o.optString("tag").ifEmpty { addr.ifEmpty { proto } }

        // ---- TLS ----
        val tls = o.optJSONObject("tls")
        val sni = tls?.optString("server_name").orEmpty()
        val alpn = tls?.optJSONArray("alpn")?.let { a ->
            (0 until a.length()).joinToString(",") { a.optString(it) }
        }.orEmpty()
        val reality = tls?.optJSONObject("reality")
        val pbk = reality?.optString("public_key").orEmpty()
        val sid = reality?.optString("short_id").orEmpty()
        val fp = tls?.optJSONObject("utls")?.optString("fingerprint").orEmpty()
        val insecure = tls?.optBoolean("insecure") == true
        val hasTls = tls?.optBoolean("enabled") == true
        val (echCfg, echQ) = readEch(tls)

        // ---- транспорт ----
        val tr = o.optJSONObject("transport")
        val transport = tr?.optString("type").orEmpty().ifEmpty { "tcp" }
        val path = tr?.optString("path").orEmpty()
        val host = tr?.optJSONObject("headers")?.optString("Host").orEmpty()
            .ifEmpty {
                tr?.optJSONArray("host")?.let { if (it.length() > 0) it.optString(0) else "" }.orEmpty()
            }
        val service = tr?.optString("service_name").orEmpty()

        // ---- порт-хоппинг Hysteria2 ----
        val hop = o.optJSONArray("server_ports")?.let { a ->
            (0 until a.length()).joinToString(",") { a.optString(it).replace(':', '-') }
        }.orEmpty()

        return when (proto) {
            "vless" -> Node("VLESS", name, addr, port,
                uuid = o.optString("uuid"), flow = o.optString("flow"),
                sni = sni, pbk = pbk, sid = sid, fp = fp, alpn = alpn,
                transport = transport, path = path, host = host, serviceName = service,
                security = if (hasTls) "tls" else "none", insecure = insecure,
                echConfig = echCfg, echQueryServer = echQ)

            "vmess" -> Node("VMess", name, addr, port,
                uuid = o.optString("uuid"),
                alterId = o.optInt("alter_id", 0),
                encryption = o.optString("security").ifEmpty { "auto" },
                sni = sni, fp = fp, alpn = alpn,
                transport = transport, path = path, host = host, serviceName = service,
                security = if (hasTls) "tls" else "none", insecure = insecure,
                echConfig = echCfg, echQueryServer = echQ)

            "trojan" -> Node("Trojan", name, addr, port,
                password = o.optString("password"),
                sni = sni, fp = fp, alpn = alpn,
                transport = transport, path = path, host = host, serviceName = service,
                security = "tls", insecure = insecure,
                echConfig = echCfg, echQueryServer = echQ)

            "anytls" -> Node("AnyTLS", name, addr, port,
                password = o.optString("password"),
                sni = sni, pbk = pbk, sid = sid, fp = fp, alpn = alpn,
                security = "tls", insecure = insecure,
                echConfig = echCfg, echQueryServer = echQ)

            "shadowtls" -> Node("ShadowTLS", name, addr, port,
                password = o.optString("password"),
                sni = sni, fp = fp, alpn = alpn,
                version = o.optInt("version", 3).coerceIn(1, 3),
                security = "tls", insecure = insecure)

            "hysteria2" -> Node("Hysteria2", name, addr, port,
                auth = o.optString("password"),
                sni = sni, alpn = alpn,
                obfs = o.optJSONObject("obfs")?.optString("type").orEmpty(),
                obfsPw = o.optJSONObject("obfs")?.optString("password").orEmpty(),
                hopPorts = hop, insecure = insecure)

            "hysteria" -> Node("Hysteria", name, addr, port,
                auth = o.optString("auth_str").ifEmpty { o.optString("auth") },
                sni = sni, alpn = alpn,
                obfsPw = o.optString("obfs"),
                insecure = insecure)

            "tuic" -> Node("TUIC", name, addr, port,
                uuid = o.optString("uuid"), password = o.optString("password"),
                cc = o.optString("congestion_control").ifEmpty { "bbr" },
                sni = sni, alpn = alpn, insecure = insecure)

            "shadowsocks" -> {
                val det = o.optString("detour").let { byTag[it] }
                val isSt = det?.optString("type")?.lowercase() == "shadowtls"
                val stTls = det?.optJSONObject("tls")
                Node("Shadowsocks", name,
                    addr = if (isSt) det.optString("server").ifEmpty { addr } else addr,
                    port = if (isSt) det.optInt("server_port", port) else port,
                    method = o.optString("method"), password = o.optString("password"),
                    security = if (isSt) "tls" else "none",
                    shadowTlsVersion = if (isSt) det.optInt("version", 3).coerceIn(1, 3) else 0,
                    shadowTlsHost = if (isSt) stTls?.optString("server_name").orEmpty() else "",
                    shadowTlsPassword = if (isSt) det.optString("password") else "")
            }

            "socks" -> Node("SOCKS", name, addr, port,
                username = o.optString("username"), password = o.optString("password"),
                version = o.optString("version", "5").filter { it.isDigit() }.toIntOrNull() ?: 5,
                mode = if (o.optString("version") == "4a") "4a" else "",
                security = "none")

            "http" -> Node("HTTP", name, addr, port,
                username = o.optString("username"), password = o.optString("password"),
                path = o.optString("path"),
                sni = sni, fp = fp, alpn = alpn,
                security = if (hasTls) "tls" else "none", insecure = insecure,
                echConfig = echCfg, echQueryServer = echQ)

            "ssh" -> Node("SSH", name, addr, port,
                username = o.optString("user"), password = o.optString("password"),
                sshPrivateKey = o.optString("private_key"),
                sshPassphrase = o.optString("private_key_passphrase"),
                security = "none")

            "snell" -> Node("Snell", name, addr, port,
                password = o.optString("psk"),
                version = o.optInt("version", 4).coerceIn(1, 6),
                security = "none")

            "naive" -> Node("Naive", name, addr, port,
                username = o.optString("username"), password = o.optString("password"),
                sni = sni, alpn = alpn, security = "tls", insecure = insecure,
                echConfig = echCfg, echQueryServer = echQ)

            "tor" -> Node("Tor", name, addr.ifEmpty { "tor" }, if (port == 0) 9050 else port,
                path = o.optString("executable_path"), security = "none")

            "wireguard" -> Node("WireGuard", name, addr, port,
                wgPrivateKey = o.optString("private_key"),
                wgPeerPublicKey = o.optString("peer_public_key"),
                wgPsk = o.optString("pre_shared_key"),
                wgAddresses = o.optJSONArray("local_address")?.let { a ->
                    (0 until a.length()).joinToString(",") { a.optString(it) }
                }.orEmpty(),
                wgMtu = o.optInt("mtu", 0),
                security = "none")

            else -> null
        }
    }
}
