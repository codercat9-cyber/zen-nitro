package com.zen.blaster.core

// ============================================================================
//  «ПРИВЕТ, ИИ» — опыт, который показывает, есть ли в ТСПУ поведенческий
//  классификатор, 19.11.2026 (команда терминала hello).
//
//  Пассивные журналы его не видят: провалы там — в основном сеть целиком
//  (не отвечает даже ya.ru) и UDP, а «ступеньки 16 КБ» (правило по счётчику)
//  нет. Классификатор на машинном обучении выдаёт себя иначе: смотрит на
//  ПОВЕДЕНИЕ потока некоторое время и потом душит или рвёт — одинаковые
//  адрес и имя, разная судьба у разного рисунка трафика.
//
//  Поэтому два прогона через туннель к одному и тому же адресу:
//   A «как браузер» — пачки по 64–512 КБ с паузами 0,5–4 с вразнобой;
//   B «как туннель» — одна ровная непрерывная загрузка.
//  По каждой секунде пишем скорость. Признаки классификатора:
//   • B после «окна наблюдения» (10–60 с) падает в разы и не встаёт, а A живёт;
//   • B рвётся (обрыв посреди загрузки), A — нет;
//  Одинаковая судьба A и B — значит режут адрес/сеть, а не поведение.
//  Один прогон — не доказательство: гонять в разное время и на разных нодах.
// ============================================================================
object AiProbe {

    private const val URL = "https://speed.cloudflare.com/__down?bytes="

    // bad — опыт не получился не из-за ТСПУ (сервер замера ответил ошибкой).
    data class Run(val name: String, val perSec: List<Long>, val broke: String?, val bad: String? = null)

    // Ровная загрузка на durSec секунд: запросы по 99 МБ подряд (больше одного
    // запроса Cloudflare не отдаёт — 403), без пауз, читаем, сколько дают.
    private fun steady(durSec: Int, stop: () -> Boolean): Run {
        val per = LongArray(durSec)
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun sec() = ((android.os.SystemClock.elapsedRealtime() - t0) / 1000).toInt()
        var broke: String? = null
        var bad: String? = null
        val c = LocalProbe.through().newBuilder()
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
        val buf = ByteArray(32 * 1024)
        try {
            outer@ while (!stop() && sec() < durSec) {
                c.newCall(okhttp3.Request.Builder().url(URL + 99_000_000L).build()).execute().use { r ->
                    if (r.code != 200) { bad = "сервер замера ответил ${r.code}"; return@use }
                    val ins = r.body?.byteStream() ?: return@use
                    while (!stop()) {
                        val s = sec(); if (s >= durSec) return@use
                        val n = ins.read(buf); if (n < 0) return@use
                        per[s] += n.toLong()
                    }
                }
                if (bad != null) break@outer
            }
        } catch (t: Throwable) {
            broke = "обрыв на ${sec()} с: ${t.javaClass.simpleName}"
        }
        return Run("B", per.toList(), broke, bad)
    }

    // Пачки с паузами вразнобой — как человек листает сайты.
    private fun bursty(durSec: Int, stop: () -> Boolean): Run {
        val per = LongArray(durSec)
        val t0 = android.os.SystemClock.elapsedRealtime()
        var broke: String? = null
        var bad: String? = null
        val c = LocalProbe.through()
        val rnd = java.util.Random()
        while (!stop()) {
            val s0 = ((android.os.SystemClock.elapsedRealtime() - t0) / 1000).toInt(); if (s0 >= durSec) break
            try {
                val size = 65_536L + rnd.nextInt(448 * 1024)
                c.newCall(okhttp3.Request.Builder().url(URL + size).build()).execute().use { r ->
                    if (r.code != 200) { bad = "сервер замера ответил ${r.code}"; return@use }
                    val ins = r.body?.byteStream() ?: return@use
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        val s = ((android.os.SystemClock.elapsedRealtime() - t0) / 1000).toInt()
                        if (s < durSec) per[s] += n.toLong()
                    }
                }
            } catch (t: Throwable) {
                broke = "обрыв на ${(android.os.SystemClock.elapsedRealtime() - t0) / 1000} с: ${t.javaClass.simpleName}"; break
            }
            if (bad != null) break
            Thread.sleep(500L + rnd.nextInt(3500))
        }
        return Run("A", per.toList(), broke, bad)
    }

    // Скорость окнами по 5 с, КБ/с — для журнала: «▁▃█▇▂ …».
    private fun spark(per: List<Long>): String {
        val w = per.chunked(5).map { it.sum() / it.size / 1024 }
        val max = (w.maxOrNull() ?: 1L).coerceAtLeast(1L)
        val bars = "▁▂▃▄▅▆▇█"
        return w.joinToString("") { bars[((it * 7) / max).toInt().coerceIn(0, 7)].toString() } +
            "  (пик ${max} КБ/с)"
    }

    // Средняя скорость, КБ/с, на отрезке [a, b) секунд.
    private fun avg(per: List<Long>, a: Int, b: Int): Long {
        if (per.isEmpty()) return 0
        val lo = a.coerceIn(0, per.size)
        val hi = b.coerceIn(lo, per.size)
        val s = per.subList(lo, hi)
        return if (s.isEmpty()) 0 else s.sum() / s.size / 1024
    }

    fun run(durSec: Int = 60, stop: () -> Boolean = { false }, say: (String) -> Unit) {
        say("🤖 Привет, ИИ: два прогона по $durSec с через туннель к одному адресу — «как браузер» и «как туннель»")
        val a = bursty(durSec, stop)
        say("   A как браузер: ${spark(a.perSec)}" + (a.broke?.let { " · $it" } ?: ""))
        val b = steady(durSec, stop)
        say("   B как туннель: ${spark(b.perSec)}" + (b.broke?.let { " · $it" } ?: ""))
        val bStart = avg(b.perSec, 0, 10); val bEnd = avg(b.perSec, durSec - 15, durSec)
        // Поток умер, не разогнавшись (меньше 64 КБ), — соединение не открылось,
        // это не «решение после окна наблюдения».
        val bWarm = b.perSec.sum() >= 65_536
        val verdict = when {
            a.bad != null || b.bad != null ->
                "Опыт не получился: ${a.bad ?: b.bad} — это не ТСПУ, повтори позже"
            b.broke != null && !bWarm ->
                "Ровный поток не разогнался (${b.perSec.sum() / 1024} КБ) — соединение не открылось, вывода нет"
            b.broke != null && a.broke == null && bWarm ->
                "Ровный поток оборвали, а пачки жили — похоже на поведенческий фильтр (лицо ИИ)"
            bStart > 0 && bEnd * 4 < bStart && a.broke == null ->
                "Ровный поток через ${firstDrop(b.perSec, bStart)} с задушили в ${bStart / bEnd.coerceAtLeast(1)} раз, " +
                    "пачки — нет: похоже на решение классификатора после окна наблюдения"
            a.broke != null && b.broke != null ->
                "Оборвалось и то и другое — режут адрес или сеть, не поведение"
            else -> "Следов поведенческого фильтра на этом прогоне нет: оба рисунка прошли одинаково"
        }
        say("   ⇒ $verdict")
        Blackbox.note("#AI dur=$durSec a=${a.perSec.sum()} b=${b.perSec.sum()} bStart=$bStart bEnd=$bEnd " +
            "aBroke=${a.broke != null} bBroke=${b.broke != null} · " + verdict.take(60))
    }

    // С какой секунды ровный поток упал ниже трети начальной скорости.
    private fun firstDrop(per: List<Long>, start: Long): Int {
        for (i in 10 until per.size) if (per[i] / 1024 * 3 < start) return i
        return per.size
    }
}
