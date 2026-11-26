package com.zen.blaster.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.InetSocketAddress
import java.net.Socket

// ============================================================================
//  ЖИВА ЛИ СЕТЬ — НЕСКОЛЬКИМИ ПУТЯМИ СРАЗУ, 22.11.2026.
//
//  Раньше «сеть мертва» решал один TCP до ya.ru через protect(). Журнал
//  15–22.11, Tele2: из 40 вердиктов «сеть сама не работает» больше половины
//  оживали через 3–60 с, а человек в это время видел 5G и рабочий INCY. С
//  3.9.0 такой вердикт ещё и запрещал встряску («сеть мертва — жду»), и Zen
//  сидел с «нет сети», пока сеть была.
//
//  protect() отправляет сокет «сетью по умолчанию» на момент вызова. При
//  пересадке 5G↔LTE, смене rmnet_dataN, двойном Wi-Fi Xiaomi (wlan0/wlan1)
//  она бывает не той, что возит: сокет уходит с устаревшего адреса в никуда.
//  Поэтому стучимся параллельно:
//   • через protect() — как ходит само ядро;
//   • привязкой к КАЖДОЙ физической сети с интернетом (Network.bindSocket);
//  к ya.ru и vk.com, адреса — и из DNS, и запасные, без DNS.
//  Хоть один путь ответил SYN-ACK — сеть жива. Ответил только привязанный —
//  значит, protect() шёл не той сетью: Bypass запоминает рабочую сеть.
//  Каждая попытка — в журнал: путь, интерфейс, наш адрес, исход и время.
// ============================================================================
object NetCheck {

    // Разрешённые адреса без DNS: на день белых списков DoH заграницы мёртв,
    // а DNS оператора бывает подменён. Видны в журналах как ya.ru.
    private val FALLBACK = mapOf(
        "ya.ru" to listOf("5.255.255.242", "77.88.44.242", "77.88.55.242"),
        "vk.com" to listOf("87.240.132.78", "93.186.225.194"))

    class Try(val path: String, val target: String, val ok: Boolean, val ms: Long, val err: String, val src: String) {
        override fun toString() = "$path→$target " + (if (ok) "SYN-ACK ${ms} мс" else "$err ${ms} мс") +
            (if (src.isNotEmpty()) " (с $src)" else "")
    }

    class Result(val alive: Boolean, val tries: List<Try>) {
        // protect() молчал, а привязка к сети ответила — проверка ходила не той сетью.
        val protectLied get() = alive && tries.none { it.ok && it.path == "protect" } &&
            tries.any { it.path == "protect" }
        fun line(): String = tries.joinToString(" · ")
        fun code(): String = tries.joinToString(",") {
            "${it.path}:${if (it.ok) "ok" else it.err}:${it.ms}"
        }
    }

    // Физические сети с интернетом: интерфейс, адреса, проверена ли системой.
    fun physicals(ctx: Context): List<Triple<Network, String, String>> = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        cm.allNetworks.mapNotNull { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
            if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
            val lp = cm.getLinkProperties(n)
            val iface = lp?.interfaceName ?: "?"
            val addrs = lp?.linkAddresses?.mapNotNull { a ->
                a.address.hostAddress?.takeIf { a.address is java.net.Inet4Address } }?.joinToString("/").orEmpty()
            val v = if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "✓" else "·"
            Triple(n, iface, "$iface $addrs$v")
        }
    } catch (_: Throwable) { emptyList() }

    // Вид сетей одной строкой: «rmnet_data2 26.5.41.119✓ · wlan0 192.168.0.5·».
    fun netsLine(ctx: Context): String = physicals(ctx).joinToString(" · ") { it.third }.ifEmpty { "нет физических сетей" }

    private fun src(e: Throwable?): String =
        Regex("from /([0-9a-fA-F.:]+)").find(e?.message.orEmpty())?.groupValues?.get(1).orEmpty()

    private fun knock(path: String, mk: () -> Socket, ip: String, host: String, ms: Int): Try {
        val t0 = System.currentTimeMillis()
        return try {
            mk().use { s ->
                s.connect(InetSocketAddress(ip, 443), ms)
                Try(path, host, true, System.currentTimeMillis() - t0, "", s.localAddress?.hostAddress.orEmpty())
            }
        } catch (e: Throwable) {
            Try(path, host, false, System.currentTimeMillis() - t0, Hex.errno(e), src(e))
        }
    }

    // Адрес цели: из DNS (мимо туннеля), иначе первый запасной.
    private fun ipOf(host: String): String =
        try { Bypass.dns.lookup(host).firstOrNull { it is java.net.Inet4Address }?.hostAddress } catch (_: Throwable) { null }
            ?: FALLBACK[host]!!.first()

    // Все пути параллельно; ждём не дольше timeoutMs + 0,5 с.
    fun check(ctx: Context, timeoutMs: Int = 2500): Result {
        // «protect» — именно protect(), без запомненной сети Bypass: его и проверяем.
        val paths = mutableListOf<Pair<String, () -> Socket>>("protect" to {
            Socket().also { s -> try { s.reuseAddress } catch (_: Throwable) {}; Bypass.protector?.invoke(s) } })
        for ((n, iface, _) in physicals(ctx))
            paths += iface to { Socket().also { s -> try { s.reuseAddress } catch (_: Throwable) {}; n.bindSocket(s) } }
        val jobs = mutableListOf<Pair<String, String>>()   // путь, цель
        val targets = listOf("ya.ru" to ipOf("ya.ru"), "vk.com" to ipOf("vk.com"))
        val results = java.util.concurrent.ConcurrentLinkedQueue<Try>()
        val threads = paths.flatMap { (p, mk) -> targets.map { (h, ip) ->
            jobs += p to h
            Thread({ results += knock(p, mk, ip, h, timeoutMs) }, "zen-netcheck").apply { isDaemon = true; start() }
        } }
        val until = System.currentTimeMillis() + timeoutMs + 500
        for (t in threads) { val left = until - System.currentTimeMillis(); if (left > 0) t.join(left) }
        val got = results.toList()
        // Не успевшие — тишина.
        val missing = jobs.filter { (p, h) -> got.none { it.path == p && it.target == h } }
            .map { (p, h) -> Try(p, h, false, timeoutMs.toLong(), "ETIMEDOUT", "") }
        val all = (got + missing).sortedWith(compareBy({ it.path != "protect" }, { it.path }, { it.target }))
        val r = Result(all.any { it.ok }, all)
        // protect() соврал — дальше выходим мимо туннеля привязкой к той сети, что возит.
        if (r.protectLied) {
            val iface = all.first { it.ok && it.path != "protect" }.path
            physicals(ctx).firstOrNull { it.second == iface }?.let { Bypass.preferFor(it.first, iface) }
        }
        return r
    }

    // СОТОВАЯ ЗАВИСЛА — СКАЗАТЬ ОБ ЭТОМ ANDROID (24.11.2026).
    //
    // Журнал 23.11 15:48: 15,6 мин с единственной сети rmnet_data2 не ходило
    // НИЧЕГО ни одним путём (TCP и QUIC до ya.ru и vk.com), адрес 26.143.190.75 не
    // менялся, оценка канала упала до 68 Кбит/с, оператор «не назвался». Так
    // выглядит зависшая передача данных: значок 5G есть, модем данных не возит,
    // пока сессию не пересоберут («режим полёта» вручную). reportNetworkConnectivity
    // (сеть, false) — штатный способ сказать системе «эта сеть не возит»: Android
    // её перепроверит и при подтверждении запустит своё восстановление зависания
    // данных (сброс сессии, перерегистрация). Только ФИЗИЧЕСКИЕ сотовые сети —
    // первая версия DnsCacheManager жаловалась на «активную», а это был наш же VPN.
    // Не чаще раза в 3 мин на процесс. Возвращает интерфейсы, о которых сказали.
    @Volatile private var stallAt = 0L
    fun reportStall(ctx: Context): String {
        val now = System.currentTimeMillis()
        if (now - stallAt < 180_000L) return ""
        stallAt = now
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val told = mutableListOf<String>()
        for ((n, iface, _) in physicals(ctx)) {
            val c = try { cm.getNetworkCapabilities(n) } catch (_: Throwable) { null } ?: continue
            if (!c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) continue
            try { cm.reportNetworkConnectivity(n, false); told += iface } catch (_: Throwable) {}
        }
        if (told.isNotEmpty()) Blackbox.note("📡 сотовая не возит ни одним путём — сообщил Android про ${told.joinToString()}: " +
            "перепроверит и при зависании пересоберёт передачу данных")
        return told.joinToString()
    }
}
