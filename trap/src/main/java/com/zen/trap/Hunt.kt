package com.zen.trap

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress

// ============================================================================
//  Один круг охоты: серия проб, каждая — несколько раз; сравнение с прошлым
//  кругом; аномалии в журнал. Что ищем — «руку» ТСПУ и почерк ИИ:
//   ✋ сброс после приветствия с запрещённым именем при живом нейтральном;
//   🧊 заморозка загрузки с заграничного хостинга на ~16 КБ;
//   🎲 одна и та же проба то проходит, то нет — вероятностное решение
//      (правило так не делает; так ведёт себя классификатор или перегруз);
//   ⚡ правило поменялось с прошлого круга (время суток, «включили» БС);
//   ⚪ режим белых списков: разрешённое живо, заграничное — нет;
//   🪤 два ответа DNS на один запрос — подложенный ответ.
// ============================================================================
object Hunt {

    private const val CF = "1.1.1.1"   // нейтральный заграничный сервер: на любое имя отвечает TLS

    data class Test(val id: String, val title: String, val run: () -> Probes.Res)

    fun netLine(ctx: Context): Pair<String, Boolean> {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val kind = when {
            caps == null -> "нет сети"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "мобильная"
            else -> "сеть"
        }
        val op = try {
            (ctx.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager).networkOperatorName
        } catch (_: Throwable) { "" }
        return (kind + (if (op.isNotEmpty() && kind == "мобильная") " · $op" else "")) to vpn
    }

    private fun sysDns(ctx: Context): InetAddress? = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.getLinkProperties(cm.activeNetwork)?.dnsServers?.firstOrNull { it is java.net.Inet4Address }
    } catch (_: Throwable) { null }

    private fun tests(ctx: Context): List<Test> {
        val cf = InetAddress.getByName(CF)
        val ya = Probes.resolve("ya.ru")
        val list = mutableListOf<Test>()
        ya?.let { list += Test("ru", "ya.ru (разрешённое)") { Probes.tlsHello(it, "ya.ru") } }
        list += Test("neutral", "example.com через 1.1.1.1") { Probes.tlsHello(cf, "example.com") }
        for (n in listOf("youtube.com", "discord.com", "x.com", "instagram.com", "rutracker.org", "linkedin.com"))
            list += Test("sni:$n", "$n через 1.1.1.1") { Probes.tlsHello(cf, n) }
        list += Test("quic:cf", "QUIC 1.1.1.1") { Probes.quic(cf) }
        Probes.resolve("www.youtube.com")?.let { y -> list += Test("quic:yt", "QUIC YouTube") { Probes.quic(y) } }
        return list
    }

    fun journal(ctx: Context) = File(ctx.filesDir, "hunt.jsonl")
    fun events(ctx: Context) = File(ctx.filesDir, "events.txt")

    private fun stamp() = java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.US).format(java.util.Date())

    private const val MAX_JOURNAL_BYTES = 1_500_000L
    private const val KEEP_JOURNAL_LINES = 500
    private val fileLock = Any()

    internal fun tailLines(f: File, maxLines: Int, maxBytes: Long = 256 * 1024): List<String> {
        if (!f.isFile || f.length() == 0L) return emptyList()
        return java.io.RandomAccessFile(f, "r").use { raf ->
            val len = raf.length()
            val start = (len - maxBytes).coerceAtLeast(0L)
            raf.seek(start)
            val bytes = ByteArray((len - start).toInt())
            raf.readFully(bytes)
            val text = String(bytes, Charsets.UTF_8)
            val lines = text.lines()
            val clean = if (start > 0L && lines.isNotEmpty()) lines.drop(1) else lines
            clean.filter { it.isNotEmpty() }.takeLast(maxLines)
        }
    }

    private fun trimAtomic(f: File, maxBytes: Long, keepLines: Int) {
        if (!f.isFile || f.length() <= maxBytes) return
        val kept = tailLines(f, keepLines, maxBytes)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(kept.joinToString("\n") + if (kept.isNotEmpty()) "\n" else "", Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun event(ctx: Context, s: String) = synchronized(fileLock) {
        val f = events(ctx)
        f.appendText("${stamp()} $s\n")
        trimAtomic(f, 400_000L, 1500)
    }

    // Один круг. Возвращает строки для экрана.
    fun round(ctx: Context, repeats: Int = 3): List<String> {
        val (net, inVpn) = netLine(ctx)
        val out = mutableListOf<String>()
        val r = JSONObject().put("t", System.currentTimeMillis()).put("net", net).put("vpn", inVpn)
        if (inVpn) {
            out += "⚠️ Охотник внутри VPN — видит туннель, а не ТСПУ. Обнови Zen (3.9+) или добавь «Zen Охотник» в «мимо туннеля»."
            event(ctx, "⚠️ внутри VPN — круг не считается")
        }
        val res = JSONObject()
        for (t in tests(ctx)) {
            val tries = (1..repeats).map { t.run() }
            val outs = tries.map { it.out }
            val major = outs.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
            val flaky = outs.toSet().size > 1
            val o = JSONObject().put("out", major.name).put("flaky", flaky)
                .put("all", JSONArray(outs.map { it.name })).put("ms", tries.map { it.ms }.average().toLong())
                .put("note", tries.first { it.out == major }.note)
            res.put(t.id, o)
            out += "${icon(major)} ${t.title}: ${tries.first { it.out == major }.note}" +
                (if (flaky) "  🎲 " + outs.joinToString("/") { it.name } else "")
        }
        // DNS: системный против 8.8.8.8 — и нет ли второго (подложенного) ответа.
        sysDns(ctx)?.let { sd ->
            for (name in listOf("youtube.com", "rutracker.org")) {
                val (a, ipa) = Probes.dnsA(sd, name)
                val (b, ipb) = Probes.dnsA(InetAddress.getByName("8.8.8.8"), name)
                res.put("dns:$name", JSONObject().put("sys", JSONArray(ipa)).put("g", JSONArray(ipb))
                    .put("twice", a.note.isNotEmpty() || b.note.isNotEmpty()).put("gOut", b.out.name))
                out += "🔎 DNS $name: оператор ${ipa.firstOrNull() ?: a.out.name} · 8.8.8.8 ${ipb.firstOrNull() ?: b.out.name}" +
                    (if (a.note.isNotEmpty() || b.note.isNotEmpty()) "  🪤 два ответа" else "")
            }
        }
        // Заморозка: заграничный хостинг (Hetzner) против Cloudflare.
        for ((id, title, url) in listOf(
            Triple("dl:hetzner", "Hetzner (хостинг)", "https://nbg1-speed.hetzner.com/100MB.bin"),
            Triple("dl:cf", "Cloudflare", "https://speed.cloudflare.com/__down?bytes=262144"))) {
            val (d, per) = Probes.download(url, 256 * 1024, 12)
            res.put(id, JSONObject().put("out", d.out.name).put("note", d.note).put("per", JSONArray(per.toList())))
            out += "${icon(d.out)} загрузка $title: ${d.note}"
        }
        r.put("res", res)
        diff(ctx, r, out)
        synchronized(fileLock) {
            val jf = journal(ctx)
            jf.appendText(r.toString() + "\n")
            trimAtomic(jf, MAX_JOURNAL_BYTES, KEEP_JOURNAL_LINES)
        }
        return out
    }

    private fun icon(o: Probes.Out) = when (o) {
        Probes.Out.OK -> "✅"; Probes.Out.RST -> "✋"; Probes.Out.SILENT -> "🔇"
        Probes.Out.FREEZE -> "🧊"; Probes.Out.FAIL -> "❔" }

    // Аномалии и перемены относительно прошлого круга.
    private fun diff(ctx: Context, r: JSONObject, out: MutableList<String>) {
        if (r.optBoolean("vpn")) return
        val res = r.getJSONObject("res")
        fun o(id: String) = res.optJSONObject(id)?.optString("out").orEmpty()
        val neutral = o("neutral") == "OK"
        if (o("ru") == "OK" && !neutral && o("quic:cf") != "OK")
            event(ctx, "⚪ режим белых списков: разрешённое живо, заграничное — нет · ${r.optString("net")}")
        for (k in res.keys()) {
            val x = res.getJSONObject(k)
            if (x.optBoolean("flaky")) event(ctx, "🎲 $k то проходит, то нет: ${x.optJSONArray("all")} · ${r.optString("net")}")
            if (k.startsWith("sni:") && neutral && x.optString("out") == "RST")
                event(ctx, "✋ рука ТСПУ: сброс по имени ${k.removePrefix("sni:")} (${x.optString("note")})")
            if (k.startsWith("sni:") && neutral && x.optString("out") == "SILENT")
                event(ctx, "🔇 имя ${k.removePrefix("sni:")} глушат молча (${x.optString("note")})")
            if (x.optString("out") == "FREEZE") event(ctx, "🧊 заморозка: $k ${x.optString("note")}")
            if (x.optBoolean("twice")) event(ctx, "🪤 два ответа DNS: $k — подложенный ответ")
        }
        val prev = try {
            synchronized(fileLock) { tailLines(journal(ctx), 1, 64 * 1024).lastOrNull() }
                ?.let { JSONObject(it) }
        } catch (_: Throwable) { null }
        val pr = prev?.optJSONObject("res") ?: return
        if (prev.optBoolean("vpn")) return
        for (k in res.keys()) {
            val now = res.getJSONObject(k).optString("out"); val was = pr.optJSONObject(k)?.optString("out") ?: continue
            if (now.isNotEmpty() && was.isNotEmpty() && now != was) {
                val s = "⚡ $k: $was → $now · ${r.optString("net")}" +
                    (if (prev.optString("net") != r.optString("net")) " (сеть сменилась: ${prev.optString("net")})" else "")
                event(ctx, s); out += s
            }
        }
    }
}
