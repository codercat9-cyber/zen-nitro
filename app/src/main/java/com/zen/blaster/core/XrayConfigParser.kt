package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  Подписка, которая отдаёт не ссылки, а ГОТОВЫЕ КОНФИГИ.
//
//  Так делает, например, Capybara: на запрос прилетает не список vless://…,
//  а массив полных конфигов Xray в JSON. Наш парсер искал в теле «://», не
//  находил и честно докладывал «ни одного сервера» — притом что серверы там
//  были, просто в другой упаковке.
//
//  Здесь мы разбираем такой конфиг обратно в ноду: берём исходящее соединение
//  с настоящим протоколом (vless/trojan/shadowsocks), вытаскиваем адрес,
//  ключи и параметры транспорта — ровно то же, что несёт обычная ссылка.
//
//  Заодно ловим заглушку. Панель, не узнавшая клиента, отвечает одним
//  конфигом с именем вроде «Данное приложение не поддерживается» — это не
//  сервер, и подсовывать его человеку как ноду нельзя.
// ============================================================================
object XrayConfigParser {

    // Похоже ли тело на конфиг(и) Xray, а не на список ссылок.
    fun looksLikeConfig(body: String): Boolean {
        val t = body.trimStart()
        if (!t.startsWith("{") && !t.startsWith("[")) return false
        return t.contains("\"outbounds\"")
    }

    // Имена, которыми панели отвечают «я тебя не знаю».
    private val STUB = listOf(
        "не поддерживается", "not supported", "unsupported",
        "обнови", "update your", "подписка не найдена", "not found"
    )

    fun isStub(name: String): Boolean =
        STUB.any { name.lowercase().contains(it) }

    // Разбирает тело подписки. Возвращает пустой список, если это не конфиг
    // или внутри одна заглушка.
    fun parse(body: String): List<Node> {
        val out = mutableListOf<Node>()
        try {
            val t = body.trimStart()
            val arr = if (t.startsWith("[")) JSONArray(t)
            else JSONArray().put(JSONObject(t))

            for (i in 0 until arr.length()) {
                val cfg = arr.optJSONObject(i) ?: continue
                val name = cfg.optString("remarks").ifEmpty { "config-${i + 1}" }
                if (isStub(name)) continue          // заглушка — не нода
                // Группа (несколько серверов, балансировщик) — запомнить конфиг
                // целиком: Xray поднимет его как есть, со всеми запасными.
                nodeFrom(cfg, name)?.let { out.add(if (isGroup(cfg)) it.copy(raw = cfg.toString()) else it) }
            }
        } catch (_: Throwable) {}
        return out
    }

    // РЕЗОЛВЕР, КОТОРЫЙ НАЗВАЛ САМ ПРОВАЙДЕР.
    //
    //  Подписка в формате конфига несёт секцию dns со своими серверами. Это
    //  не пустяк: провайдер знает, какой резолвер дружит с ЕГО нодами и не
    //  отдаёт для них подменённые адреса. Наш собственный выбор — догадка,
    //  а это — сведения от того, кто держит серверы.
    //
    //  Берём первый DoH-адрес. Голые IP и «localhost» пропускаем: нам нужен
    //  именно шифрованный резолвер, обычный UDP-порт 53 оператор читает и
    //  подменяет.
    fun dnsFrom(body: String): String? = try {
        val t = body.trimStart()
        val arr = if (t.startsWith("[")) JSONArray(t) else JSONArray().put(JSONObject(t))
        val all = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val servers = arr.optJSONObject(i)?.optJSONObject("dns")
                ?.optJSONArray("servers") ?: continue
            for (j in 0 until servers.length()) all += dnsAddr(servers.opt(j))
        }
        bestDns(all)
    } catch (_: Throwable) { null }

    // Адрес резолвера из записи dns.servers: строка, объект Xray/sing-box
    // старого вида (address) или нового sing-box (type + server [+ path]).
    fun dnsAddr(one: Any?): String = when (one) {
        is String -> one
        is JSONObject -> one.optString("address").ifEmpty {
            val type = one.optString("type"); val server = one.optString("server")
            if (server.isEmpty() || type.isEmpty()) ""
            else {
                val port = one.optInt("server_port", 0).let { if (it > 0) ":$it" else "" }
                val path = if (type in setOf("https", "h3")) one.optString("path").ifEmpty { "/dns-query" } else ""
                val scheme = if (type == "udp") "" else "$type://"
                "$scheme$server$port$path"
            }
        }
        else -> ""
    }

    // Лучший резолвер из того, что назвала подписка: сначала DoH (https, h3),
    // потом DoT/DoQ (tls, quic), потом обычный адрес — он идёт только ВНУТРЬ
    // туннеля (remote-dns), где и так зашифрован; до туннеля Zen ходит своим
    // DoH из списка. localhost, fakedns, dhcp и «как система» — мимо.
    fun bestDns(addrs: List<String>): String? {
        fun scheme(a: String) = if (a.contains("://")) a.substringBefore("://").lowercase() else "udp"
        val ok = addrs.map { it.trim() }.filter { a ->
            val s = scheme(a)
            when (s) {
                "https", "h3", "tls", "quic", "tcp" -> true
                "udp" -> Resolver.isIpLiteral(a.removePrefix("udp://").substringBefore(':').trim('[', ']'))
                else -> false
            }
        }
        return ok.minByOrNull { when (scheme(it)) { "https", "h3" -> 0; "tls", "quic" -> 1; else -> 2 } }
    }

    // Есть ли в теле ТОЛЬКО заглушка — чтобы сказать человеку прямо, что
    // подписка жива, но нас за своего не приняли.
    fun stubName(body: String): String? = try {
        val t = body.trimStart()
        val arr = if (t.startsWith("[")) JSONArray(t) else JSONArray().put(JSONObject(t))
        val names = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("remarks") }
        names.firstOrNull { isStub(it) }
    } catch (_: Throwable) { null }

    // ГРУППЫ ВНУТРИ ГОТОВОГО КОНФИГА — честно в журнал.
    //
    // «АВТО ВЫБОР ( ЛУЧШИЙ )» у Пантеры в клиентах на Xray/sing-box может
    // быть не одним сервером, а балансировщиком (routing.balancers +
    // observatory у Xray, urltest у sing-box) на несколько серверов: клиент
    // сам уходит с того, что завис. Мы из такого конфига берём один выход —
    // и запасных нет. Пока это так, журнал должен прямо говорить, что в
    // подписке была группа и сколько в ней серверов.
    // Типы выходов, которые считаем прокси-группой (для журнала groups()).
    private val PROXY = setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria", "hysteria2", "tuic", "wireguard")
    // Поддерживаемые nodeFrom() для импорта отдельной ноды.
    private val PARSED_PROXY = setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria", "hysteria2")

    // Группа ли это: два и больше настоящих выхода или балансировщик.
    fun isGroup(cfg: JSONObject): Boolean {
        val outs = cfg.optJSONArray("outbounds") ?: return false
        val proxies = (0 until outs.length()).count { outs.optJSONObject(it)?.optString("protocol") in PROXY }
        return proxies >= 2 || (cfg.optJSONObject("routing")?.optJSONArray("balancers")?.length() ?: 0) > 0
    }

    fun groups(body: String): List<String> = try {
        val t = body.trimStart()
        val arr = if (t.startsWith("[")) JSONArray(t) else JSONArray().put(JSONObject(t))
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val cfg = arr.optJSONObject(i) ?: continue
            val outs = cfg.optJSONArray("outbounds") ?: continue
            val name = cfg.optString("remarks").ifEmpty { "конфиг ${i + 1}" }
            // sing-box: urltest/selector со списком выходов.
            for (j in 0 until outs.length()) {
                val o = outs.optJSONObject(j) ?: continue
                val type = o.optString("type")
                if (type == "urltest" || type == "selector") {
                    val n = o.optJSONArray("outbounds")?.length() ?: 0
                    if (n >= 2) out += "«${o.optString("tag")}»: группа $type на $n выходов — берём их по одному, автовыбора нет"
                }
            }
            // Xray: несколько настоящих выходов и/или балансировщик.
            val proxies = (0 until outs.length()).mapNotNull { outs.optJSONObject(it) }
                .filter { it.optString("protocol") in PROXY }
            val bal = cfg.optJSONObject("routing")?.optJSONArray("balancers")
            if (proxies.size >= 2 || (bal?.length() ?: 0) > 0) {
                val addrs = proxies.take(4).joinToString(", ") { p ->
                    val s = p.optJSONObject("settings")
                    val v = s?.optJSONArray("vnext")?.optJSONObject(0) ?: s?.optJSONArray("servers")?.optJSONObject(0) ?: s
                    "${v?.optString("address")}:${v?.optInt("port")}"
                } + if (proxies.size > 4) " …" else ""
                val strategy = bal?.optJSONObject(0)?.optJSONObject("strategy")?.optString("type").orEmpty()
                out += "«$name»: ${proxies.size} серверов ($addrs)" +
                    (if ((bal?.length() ?: 0) > 0) ", балансировщик ${strategy.ifEmpty { "random" }}" else "") +
                    " — мы берём только первый, запасных у этой ноды нет"
            }
        }
        out
    } catch (_: Throwable) { emptyList() }

    private fun nodeFrom(cfg: JSONObject, name: String): Node? {
        val outs = cfg.optJSONArray("outbounds") ?: return null
        for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            // freedom/blackhole — служебные, нода не в них.
            val proto = o.optString("protocol")
            val st = o.optJSONObject("streamSettings") ?: JSONObject()
            val net = st.optString("network", "tcp").lowercase()
            val sec = st.optString("security", "none").lowercase()

            val tls = st.optJSONObject("tlsSettings")
            val reality = st.optJSONObject("realitySettings")
            val fp = (reality ?: tls)?.optString("fingerprint") ?: ""
            val sni = (reality ?: tls)?.optString("serverName") ?: ""
            val alpn = tls?.optJSONArray("alpn")?.let { a ->
                (0 until a.length()).joinToString(",") { a.optString(it) }
            } ?: ""

            // Транспорт и его параметры.
            var path = ""; var host = ""; var svc = ""; var mode = ""; var extra = ""
            when (net) {
                "ws" -> st.optJSONObject("wsSettings")?.let {
                    path = it.optString("path")
                    host = it.optJSONObject("headers")?.optString("Host") ?: it.optString("host")
                }
                "grpc" -> st.optJSONObject("grpcSettings")?.let {
                    svc = it.optString("serviceName")
                }
                "xhttp", "splithttp" -> Unit // разбор ниже для обоих имён сразу
                "httpupgrade" -> st.optJSONObject("httpupgradeSettings")?.let {
                    path = it.optString("path"); host = it.optString("host")
                }
            }
            (st.optJSONObject("xhttpSettings") ?: st.optJSONObject("splithttpSettings"))?.let {
                path = it.optString("path"); host = it.optString("host")
                mode = it.optString("mode")
                extra = it.toString()
            }

            when (proto) {
                "vless", "vmess" -> {
                    // Current Xray exports can put address, port and id directly
                    // in settings. Keep the legacy vnext/users variant as well.
                    val settings = o.optJSONObject("settings") ?: continue
                    val v = settings.optJSONArray("vnext")?.optJSONObject(0) ?: settings
                    val user = v.optJSONArray("users")?.optJSONObject(0) ?: v
                    val address = v.optString("address")
                    val port = v.optInt("port", 443)
                    val id = user.optString("id")
                    if (address.isBlank() || id.isBlank() || port !in 1..65535) continue
                    return Node(
                        type = if (proto == "vmess") "VMess" else "VLESS",
                        name = name,
                        addr = address,
                        port = port,
                        uuid = id,
                        alterId = if (proto == "vmess") user.optInt("alterId", 0) else 0,
                        encryption = if (proto == "vmess") user.optString("security").ifEmpty { user.optString("encryption").ifEmpty { "auto" } }
                            else user.optString("encryption").takeIf { it != "none" } ?: "",
                        flow = if (proto == "vmess") "" else user.optString("flow"),
                        sni = sni,
                        pbk = reality?.optString("publicKey") ?: "",
                        sid = reality?.optString("shortId") ?: "",
                        spx = reality?.optString("spiderX") ?: "",
                        pqv = reality?.optString("mldsa65Verify") ?: "",
                        transport = if (net == "splithttp") "xhttp" else net,
                        path = path, host = host, serviceName = svc,
                        alpn = alpn,
                        security = if (reality != null) "reality" else sec,
                        fp = fp, mode = mode, extra = extra,
                        insecure = tls?.optBoolean("allowInsecure") ?: false
                    )
                }
                "trojan" -> {
                    val s = o.optJSONObject("settings")?.optJSONArray("servers")
                        ?.optJSONObject(0) ?: continue
                    return Node(
                        type = "Trojan", name = name,
                        addr = s.optString("address"), port = s.optInt("port", 443),
                        password = s.optString("password"),
                        sni = sni, transport = net, path = path, host = host,
                        alpn = alpn, security = sec, fp = fp,
                        insecure = tls?.optBoolean("allowInsecure") ?: false
                    )
                }
                "shadowsocks" -> {
                    val s = o.optJSONObject("settings")?.optJSONArray("servers")
                        ?.optJSONObject(0) ?: continue
                    return Node(
                        type = "Shadowsocks", name = name,
                        addr = s.optString("address"), port = s.optInt("port", 443),
                        password = s.optString("password"),
                        method = s.optString("method")
                    )
                }
                "hysteria", "hysteria2" -> {
                    val s = o.optJSONObject("settings") ?: continue
                    val hy = st.optJSONObject("hysteriaSettings")
                    val auth = hy?.optString("auth").orEmpty().ifEmpty { s.optString("auth") }.ifEmpty { s.optString("password") }
                    val addr = s.optString("address")
                    if (addr.isEmpty()) continue
                    var obfs = ""; var obfsPw = ""; var hop = ""
                    st.optJSONObject("finalmask")?.optJSONArray("udp")?.let { arr ->
                        for (j in 0 until arr.length()) {
                            val m = arr.optJSONObject(j) ?: continue
                            when (m.optString("type")) {
                                "salamander" -> { obfs = "salamander"; obfsPw = m.optJSONObject("settings")?.optString("password").orEmpty() }
                                "udphop" -> hop = m.optJSONObject("settings")?.optString("remotePorts").orEmpty()
                            }
                        }
                    }
                    return Node(
                        type = "Hysteria2", name = name,
                        addr = addr, port = s.optInt("port", 443),
                        auth = auth, sni = sni, alpn = alpn,
                        obfs = obfs, obfsPw = obfsPw, hopPorts = hop,
                        insecure = tls?.optBoolean("allowInsecure") ?: false
                    )
                }
            }
        }
        return null
    }
}
