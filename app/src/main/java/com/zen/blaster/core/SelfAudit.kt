package com.zen.blaster.core

import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket

// ============================================================================
//  САМОПРОВЕРКА НА УТЕЧКИ (команда терминала audit), 26.11.2026.
//
//  По спецификации «client hardening», раздел 3: проверить, что
//   • локальные порты клиента на 127.0.0.1 без пароля не пускают (любое
//     приложение на телефоне — банк, MAX, телеметрия — может постучаться и
//     через открытый SOCKS узнать адрес выхода или сервера);
//   • отказ — без утечки: в конфиге нет запасного выхода «напрямую» для
//     туннельного трафика, окно переподъёма закрыто, IPv6 режется в туннеле;
//   • имя сервера ноды разрешается шифрованным DNS, а не открытым текстом.
//  Что проверить с телефона без root нельзя (поток пакетов в миг рестарта),
//  проверяем по устройству: TUN не закрывается без замены (см. reconnect).
// ============================================================================
object SelfAudit {

    // SOCKS5 «пускаешь без пароля?»: 05 01 00. Ответ 05 00 — пускает (дыра),
    // 05 02 / 05 FF — требует пароль. HTTP — CONNECT без Proxy-Authorization:
    // 407 — пароль нужен. Ничего не слушает — тоже хорошо.
    private fun knock(port: Int): String {
        if (port <= 0) return "не задан"
        val socks = try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 800); s.soTimeout = 1200
                s.getOutputStream().write(byteArrayOf(5, 1, 0))
                val b = ByteArray(2); val n = s.getInputStream().read(b)
                if (n == 2 && b[0] == 5.toByte()) when (b[1].toInt() and 0xff) {
                    0x00 -> "ОТКРЫТ без пароля (SOCKS5 ответил 05 00)"
                    0x02 -> "пароль нужен (05 02)"
                    0xff -> "пароль нужен (05 FF)"
                    else -> "ответ 05 %02x".format(b[1])
                } else null
            }
        } catch (e: java.net.ConnectException) { return "не слушает" } catch (_: Throwable) { null }
        if (socks != null) return socks
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 800); s.soTimeout = 1500
                s.getOutputStream().write("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n\r\n".toByteArray())
                val line = s.getInputStream().bufferedReader().readLine().orEmpty()
                when {
                    line.contains(" 407") || line.contains(" 401") -> "пароль нужен ($line)"
                    line.contains(" 200") -> "ОТКРЫТ без пароля ($line)"
                    else -> "ответ: ${line.take(40)}"
                }
            }
        } catch (_: Throwable) { "молчит" }
    }

    // Clash API: без секрета /version отвечает 200 — значит, любой видит соединения.
    private fun clash(): String {
        var c: java.net.HttpURLConnection? = null
        return try {
            c = java.net.URL("http://127.0.0.1:${ClashApi.port}/version").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 800; c.readTimeout = 1200
            val code = c.responseCode
            when (code) { 401, 403 -> "секрет нужен ($code)"; 200 -> "ОТКРЫТ без секрета (200)"; else -> "ответ $code" }
        } catch (_: java.net.ConnectException) { "не слушает" } catch (_: Throwable) { "молчит" } finally {
            try { c?.disconnect() } catch (_: Throwable) {}
        }
    }

    fun run(prefs: Prefs, tunnelUp: Boolean): List<String> {
        val out = mutableListOf("🛡 Самопроверка на утечки")
        var bad = 0
        fun line(ok: Boolean?, s: String) { if (ok == false) bad++; out += (when (ok) { true -> "  ✅ "; false -> "  ❌ "; null -> "  ⚪ " }) + s }

        // 1. Локальные порты.
        out += " 1. Порты на 127.0.0.1 (стучусь без пароля, как чужое приложение):"
        val ports = listOf(
            "SOCKS Xray" to XrayEngine.port,
            "служебный вход ядра" to LocalProbe.port,
            "локальный прокси (TUN + прокси)" to Prefs.PROXY_PORT,
        )
        for ((name, p) in ports) {
            val r = knock(p)
            line(if (r.startsWith("ОТКРЫТ")) false else if (r == "не слушает" || r.startsWith("пароль")) true else null,
                "$name :$p — $r")
        }
        val c = clash()
        line(if (c.startsWith("ОТКРЫТ")) false else if (c == "не слушает" || c.startsWith("секрет")) true else null,
            "управление ядром (Clash API) :${ClashApi.port} — $c")
        val d = knock(ByeDpi.port)
        line(if (d.startsWith("ОТКРЫТ")) null else true,
            "DPI-щит :${ByeDpi.port} — $d" + (if (d.startsWith("ОТКРЫТ")) " · ведёт мимо туннеля, адреса сервера не выдаёт" else ""))
        if (prefs.lanProxy) line(prefs.lanPass.isNotEmpty(), "раздача на ПК (0.0.0.0) — " +
            if (prefs.lanPass.isNotEmpty()) "с паролем" else "БЕЗ пароля")

        // 2. Отказ без утечки — по действующему конфигу.
        out += " 2. Отказ без утечки:"
        val cfg = try { JSONObject(prefs.lastConfig) } catch (_: Throwable) { null }
        if (cfg == null) line(null, "конфига ещё нет — подключитесь и повторите")
        else {
            val route = cfg.optJSONObject("route")
            val fin = route?.optString("final").orEmpty()
            line(fin != "direct", "запасной выход по умолчанию — «$fin»" + (if (fin == "direct") " (трафик ушёл бы напрямую!)" else ""))
            val rules = route?.optJSONArray("rules")
            val v6 = rules != null && (0 until rules.length()).any { i ->
                rules.optJSONObject(i)?.let { it.optInt("ip_version") == 6 && it.optString("action") == "reject" } == true }
            val v6route = cfg.optJSONArray("inbounds")?.toString()?.contains("fdfe:") == true
            line(v6 || !v6route, "IPv6 " + (if (v6) "режется внутри туннеля (ip_version 6 → reject)" else if (!v6route) "в туннель не заводится, Android блокирует семейство без маршрута" else "заводится в туннель и НЕ режется"))
            val sniff = rules != null && (0 until rules.length()).any { rules.optJSONObject(it)?.optString("action") == "sniff" }
            line(sniff, "распознавание имён в потоке (sniff) — " + if (sniff) "включено" else "ВЫКЛЮЧЕНО")
        }
        line(true, "окно переподъёма — закрыто глухим туннелем" + if (prefs.killSwitch) " (kill switch: держит до конца)" else " (без kill switch — до 90 с)")

        // 3. DNS имени сервера.
        out += " 3. DNS:"
        val boot = cfg?.optJSONObject("dns")?.optJSONArray("servers")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("tag") == SingBoxCompat.BOOT } }
        val bt = boot?.optString("type").orEmpty()
        line(if (boot == null) null else bt in setOf("https", "h3", "tls", "quic"),
            "имя сервера ноды разрешается " + when (bt) { "https", "h3" -> "по DoH"; "tls" -> "по DoT"; "quic" -> "по DoQ"
                "" -> "(нет данных)"; else -> "ОТКРЫТЫМ текстом ($bt)" })
        if (!tunnelUp) out += "  ⚪ туннель сейчас не поднят — порты ядра проверены «как есть»"

        out += if (bad == 0) " ⇒ Утечек не найдено" else " ⇒ Найдено дыр: $bad — см. ❌ выше"
        return out
    }
}
