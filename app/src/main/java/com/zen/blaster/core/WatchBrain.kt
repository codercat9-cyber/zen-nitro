package com.zen.blaster.core

import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  МОЗГ СТОРОЖА — маленькое машинное обучение вместо жёсткого правила,
//  22.11.2026.
//
//  Раньше на «канал молчит 2–3 минуты» сторож делал всегда одно и то же:
//  мягкая встряска, а раз в 10 минут — полный переподъём. Журнал 15–22.11
//  (Xiaomi, Tele2) показал, как это работает на деле, — вернулся ли канал
//  за 90 с после действия:
//    • полный переподъём            —  0 из 96   (рвёт все соединения впустую);
//    • встряска, адрес ноды режут   —  1 из 119  (IP: трясти бесполезно);
//    • встряска, «сеть мертва» (NET) — 8 из 23   (34 %! ждать молча — ошибка);
//    • встряска, UDP к ноде режут   —  3 из 17;
//    • встряска без разбора         —  2 из 50.
//  Одно правило на все случаи заведомо не годится.
//
//  Что это: контекстный бандит (сэмплирование Томпсона, Beta-распределения),
//  как у подборщика AutoTune. Ситуация — то, что сторож и так меряет: вердикт
//  разбора линии (NET/IP/UDP/FLOW…), Wi-Fi или сотовая, UDP- или TCP-нода.
//  Действие — одно из четырёх: ждать, сбросить соединения ядра, перезапустить
//  Xray (встряска), переподнять туннель. Награда — канал вернулся за 90 с.
//  Стартовые знания — цифры выше; дальше учится на этом телефоне и операторе.
//  Не LLM: та медленная, жрёт батарею и галлюцинирует (прошлая маленькая
//  модель сама дёргала ноды). Здесь — счёт удач и неудач, всё объяснимо.
//
//  РАМКИ (жёсткие, мозг их не обходит):
//   • ноды не трогает — такого действия у него нет вовсе;
//   • туннель не роняет — переподъём, а не выключение, и не чаще раза в 10 мин;
//   • ждать — не больше двух раз подряд: потом хоть что-то делаем;
//   • 12 промахов подряд — выключается до первого живого канала, работает
//     обычный сторож; выключить насовсем — Настройки или `set brain off`.
// ============================================================================
object WatchBrain {

    enum class Act(val word: String, val cost: Double) {
        WAIT("жду", 1.0),               // ничего не рвём
        RESET("сброс соединений ядра", 1.0),
        RESPAWN("встряска: сброс + перезапуск Xray", 0.95),
        REBUILD("переподъём туннеля", 0.6)  // рвёт ВСЕ соединения — дорого
    }

    // Стартовые знания (успехи, попытки) из журнала 15–22.11 по вердикту.
    // Ждать — данных мало (4 случая «сеть мертва»), слабая догадка. Сброс
    // соединений сторож и так делает на 2-м и 5-м промахе — раз дошло до
    // решения, он уже не помог: 1 из 8.
    private val PRIOR: Map<String, Map<Act, Pair<Int, Int>>> = mapOf(
        "IP" to mapOf(Act.WAIT to (1 to 4), Act.RESET to (1 to 8), Act.RESPAWN to (1 to 119), Act.REBUILD to (0 to 20)),
        "NET" to mapOf(Act.WAIT to (1 to 4), Act.RESET to (1 to 8), Act.RESPAWN to (8 to 23), Act.REBUILD to (0 to 4)),
        "UDP" to mapOf(Act.WAIT to (1 to 5), Act.RESET to (1 to 8), Act.RESPAWN to (3 to 17), Act.REBUILD to (0 to 10)),
        "-" to mapOf(Act.WAIT to (1 to 6), Act.RESET to (1 to 8), Act.RESPAWN to (2 to 50), Act.REBUILD to (0 to 90)),
    )
    private const val PRIOR_WEIGHT = 20.0   // априори весит не больше 20 попыток — дальше решает опыт

    data class Pick(val ctx: String, val act: Act, val why: String)

    @Volatile private var pending: Pair<Pick, Long>? = null
    // Есть что зачесть или кого будить — сторож зовёт recovered() на живом канале.
    val hasPending get() = pending != null || asleep
    @Volatile private var waits = 0
    @Volatile private var misses = 0
    @Volatile var asleep = false; private set

    fun ctx(kind: String, mobile: Boolean, udp: Boolean): String =
        "${kind.ifEmpty { "-" }}|${if (mobile) "моб" else "wifi"}|${if (udp) "udp" else "tcp"}"

    private fun load(p: Prefs): JSONObject = try { JSONObject(p.brainStats) } catch (_: Throwable) { JSONObject() }

    // (успехи, попытки) этого действия в этой ситуации — из опыта.
    private fun seen(st: JSONObject, ctx: String, a: Act): Pair<Int, Int> {
        val arr = st.optJSONObject(ctx)?.optJSONArray(a.name) ?: return 0 to 0
        return arr.optInt(0) to arr.optInt(1)
    }

    private fun prior(ctx: String, a: Act): Pair<Double, Double> {
        val kind = ctx.substringBefore('|')
        val (s, n) = (PRIOR[kind] ?: PRIOR["-"]!!)[a] ?: (1 to 5)
        val w = if (n > 0) minOf(1.0, PRIOR_WEIGHT / n) else 1.0
        return (1 + s * w) to (1 + (n - s) * w)
    }

    // Что делать сейчас. rebuildOk — прошло ли 10 мин с прошлого переподъёма.
    fun choose(p: Prefs, ctx: String, rebuildOk: Boolean, rnd: java.util.Random = java.util.Random()): Pick? {
        if (!p.smartWatch || asleep) return null
        val pick = pickFrom(load(p), ctx, rebuildOk, waits, rnd)
        waits = if (pick.act == Act.WAIT) waits + 1 else 0
        settle(p, false)               // прошлое действие канал не вернуло
        pending = pick to System.currentTimeMillis()
        return pick
    }

    // Сам выбор — без состояния, по счёту st (для тестов и для choose).
    fun pickFrom(st: JSONObject, ctx: String, rebuildOk: Boolean, waitsSoFar: Int, rnd: java.util.Random): Pick {
        val acts = Act.values().filter { (it != Act.REBUILD || rebuildOk) && (it != Act.WAIT || waitsSoFar < 2) }
        val scored = acts.map { a ->
            val (pa, pb) = prior(ctx, a); val (s, n) = seen(st, ctx, a)
            val draw = AutoTune.beta(pa + s, pb + (n - s), rnd)
            Triple(a, draw * a.cost, (pa + s) / (pa + pb + n))
        }
        val best = scored.maxByOrNull { it.second }!!
        val why = "ситуация $ctx · " + scored.sortedByDescending { it.third }.joinToString(", ") {
            "${it.first.name.lowercase()} ${(it.third * 100).toInt()}%" }
        return Pick(ctx, best.first, why)
    }

    // Канал вернулся — награда последнему действию, если уложилось в 90 с.
    fun recovered(p: Prefs) {
        pending?.let { pd -> settle(p, System.currentTimeMillis() - pd.second <= 90_000L) }
        waits = 0; misses = 0
        if (asleep) { asleep = false; Blackbox.note("🧠 канал ожил — мозг сторожа снова в деле") }
    }

    @Synchronized
    private fun settle(p: Prefs, ok: Boolean) {
        val (pick, _) = pending ?: return
        pending = null
        record(p, pick.ctx, pick.act, ok)
        if (ok) misses = 0 else if (++misses >= 12 && !asleep) {
            asleep = true
            Blackbox.note("🧠 мозг сторожа: 12 промахов подряд — отключаюсь до живого канала, дальше обычный сторож")
        }
    }

    @Synchronized
    fun record(p: Prefs, ctx: String, a: Act, ok: Boolean) {
        val st = load(p); record(st, ctx, a, ok); p.brainStats = st.toString()
    }
    fun record(st: JSONObject, ctx: String, a: Act, ok: Boolean) {
        val o = st.optJSONObject(ctx) ?: JSONObject().also { st.put(ctx, it) }
        val (s, n) = seen(st, ctx, a)
        o.put(a.name, JSONArray().put(s + (if (ok) 1 else 0)).put(n + 1))
    }

    @Synchronized
    fun forget(p: Prefs) { p.brainStats = "{}"; pending = null; waits = 0; misses = 0; asleep = false }

    // Для терминала и настроек: что мозг знает.
    fun summary(p: Prefs): List<String> {
        val st = load(p)
        val out = mutableListOf("🧠 мозг сторожа: ${if (!p.smartWatch) "выключен" else if (asleep) "спит (12 промахов)" else "работает"}")
        val keys = st.keys().asSequence().toList().sorted()
        if (keys.isEmpty()) out += "   опыта пока нет — решаю по журналу 15–22.11"
        for (k in keys) out += "   $k: " + Act.values().mapNotNull { a ->
            val (s, n) = seen(st, k, a); if (n == 0) null else "${a.name.lowercase()} $s/$n" }.joinToString(" · ")
        return out
    }
}
