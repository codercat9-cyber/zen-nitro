package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONObject

// ============================================================================
//  ПОДБОРЩИК — маленький обучаемый помощник внутри клиента, 19.11.2026.
//
//  Что он делает: помнит, какие сочетания «отпечаток TLS × нарезка × mux»
//  живут на этом операторе, для этого вида ноды и в это время суток, и при
//  подключении выбирает лучшее. Учится на исходах подъёмов (Thompson
//  sampling по Beta-распределениям: у каждого сочетания счёт удач и неудач).
//
//  Чего он НЕ делает — по требованию человека (прошлая маленькая модель
//  словила галлюцинации и сама гоняла ноды):
//   • ноды не трогает никогда — только отпечаток, нарезку и mux;
//   • меняет только в момент подключения, посреди сеанса — никогда;
//   • пока твои настройки работают — не лезет: пробует другое, лишь когда
//     твоё сочетание на этом операторе уже падало;
//   • после 4 промахов подряд своих подборов выключается сам и возвращает
//     твои настройки (стоп-кран), о чём пишет в журнал.
//
//  Режимы (Prefs.autoTune): off — выключен; advise — только советует в
//  журнал; auto — подбирает сам.
// ============================================================================
object AutoTune {

    data class Arm(val fp: String, val frag: Boolean, val mux: Boolean) {
        val key get() = "$fp/${if (frag) "f" else "-"}/${if (mux) "m" else "-"}"
        fun text() = "отпечаток ${fpName(fp)}, нарезка ${if (frag) "вкл" else "выкл"}" +
            (if (mux) ", mux" else "")
    }

    fun armOf(key: String): Arm? = key.split("/").takeIf { it.size == 3 }?.let { Arm(it[0], it[1] == "f", it[2] == "m") }

    // Поставить сочетание в ядра на ЭТО подключение (поверх applyTuning; в
    // настройки человека не пишем).
    fun applyArm(a: Arm) {
        XrayEngine.fragOn = a.frag
        XrayEngine.muxOn = a.mux
        XrayEngine.allowHeavy = a.fp in setOf("chrome", "firefox")
        ConfigBuilder.deviceFp = when (a.fp) { "ios" -> "ios"; "chrome" -> "chrome"; "firefox" -> "firefox"; else -> "edge" }
    }

    // Исход сеанса — из службы: ctx/arm сохранены при подключении.
    fun reportSession(p: Prefs, ok: Boolean): String? {
        val ctx = p.tuneCtx; if (ctx.isEmpty()) return null
        val arm = armOf(p.tuneArm) ?: return null
        if (!ok) p.tuneCtx = ""      // провал засчитываем один раз за сеанс
        return report(p, ctx, arm, ok, p.tuneByTuner)
    }

    fun fpName(fp: String) = when (fp) { "ios" -> "iOS"; "chrome" -> "Chrome (тяжёлый)";
        "firefox" -> "Firefox"; else -> "Chrome 120" }

    // Вид ноды: что вообще можно крутить. Hysteria2/TUIC — UDP, отпечатка и
    // нарезки TLS у них нет — подборщик их не трогает.
    fun nodeClass(n: Node): String? = when {
        n.raw.isNotEmpty() -> null
        n.quic() || n.type == "Hysteria2" || n.type == "TUIC" -> null
        n.pbk.isNotEmpty() -> "reality"
        n.transport.lowercase() in setOf("xhttp", "splithttp") -> "xhttp"
        n.security != "none" -> "tls"
        else -> null
    }

    private fun arms(cls: String): List<Arm> {
        val fps = listOf("light", "ios", "chrome")
        val muxOk = cls == "tls"            // Vision и XHTTP mux не любят
        return fps.flatMap { fp -> listOf(true, false).flatMap { fr ->
            (if (muxOk) listOf(false, true) else listOf(false)).map { m -> Arm(fp, fr, m) } } }
    }

    fun context(carrier: String, cls: String, hour: Int) = "$carrier|$cls|${hour / 6}"

    private fun stats(p: Prefs): JSONObject = try { JSONObject(p.tuneStats) } catch (_: Throwable) { JSONObject() }

    private fun count(st: JSONObject, ctx: String, arm: Arm): Pair<Int, Int> {
        val a = st.optJSONObject(ctx)?.optJSONArray(arm.key) ?: return 0 to 0
        return a.optInt(0) to a.optInt(1)
    }

    // Выборка из Beta(a, b) через два Gamma — без внешних библиотек.
    internal fun beta(a: Double, b: Double, r: java.util.Random): Double {
        val x = gamma(a, r); val y = gamma(b, r); return x / (x + y)
    }
    private fun gamma(k: Double, r: java.util.Random): Double {
        if (k < 1) return gamma(k + 1, r) * Math.pow(r.nextDouble(), 1 / k)
        val d = k - 1.0 / 3; val c = 1 / Math.sqrt(9 * d)
        while (true) {
            var x: Double; var v: Double
            do { x = r.nextGaussian(); v = 1 + c * x } while (v <= 0)
            v = v * v * v; val u = r.nextDouble()
            if (u < 1 - 0.0331 * x * x * x * x || Math.log(u) < 0.5 * x * x + d * (1 - v + Math.log(v))) return d * v
        }
    }

    data class Pick(val ctx: String, val arm: Arm, val base: Arm, val why: String)

    // Что ставить на это подключение. null — оставить как есть (подборщик
    // выключен, нода не его, или твоё сочетание тут не падало).
    fun choose(p: Prefs, n: Node, carrier: String, hour: Int, base: Arm, rnd: java.util.Random = java.util.Random()): Pick? {
        if (p.autoTune == "off") return null
        val cls = nodeClass(n) ?: return null
        return pickFrom(stats(p), cls, context(carrier, cls, hour), base, rnd)
    }

    // Сама логика выбора — над счётом в JSON (без Android, для тестов).
    fun pickFrom(st: JSONObject, cls: String, ctx: String, base: Arm, rnd: java.util.Random): Pick? {
        val (bs, bf) = count(st, ctx, base)
        // Твоё работает (или о нём ещё ничего не известно) — не лезем.
        if (bf < 2 || bs >= bf) return null
        // Сначала — проверенное на этом операторе (≥2 удач и удач больше, чем
        // неудач): лучшее по доле удач. Неизвестное пробуем, только когда
        // проверенного нет, — по Томпсону, с тем же счётом. Так подборщик не
        // прыгает на авось, пока есть то, что уже работало.
        val others = arms(cls).filter { it != base }
        val proven = others.filter { val (s, f) = count(st, ctx, it); s >= 2 && s > f }
        val best = if (proven.isNotEmpty())
            proven.maxByOrNull { val (s, f) = count(st, ctx, it); (s + 1.0) / (s + f + 2.0) }!!
        else others.maxByOrNull { val (s, f) = count(st, ctx, it); beta(1.0 + s, 1.0 + f, rnd) } ?: return null
        if (best == base) return null
        val (s, f) = count(st, ctx, best)
        return Pick(ctx, best, base, "твоё ($bs уд./$bf неуд.) здесь не держится; " +
            "у этого — $s уд./$f неуд.")
    }

    // Исход подъёма с этим сочетанием в этом контексте.
    fun record(st: JSONObject, ctx: String, arm: Arm, ok: Boolean) {
        val c = st.optJSONObject(ctx) ?: JSONObject().also { st.put(ctx, it) }
        val a = c.optJSONArray(arm.key) ?: org.json.JSONArray().put(0).put(0).also { c.put(arm.key, it) }
        a.put(if (ok) 0 else 1, a.optInt(if (ok) 0 else 1) + 1)
    }

    fun report(p: Prefs, ctx: String, arm: Arm, ok: Boolean, chosenByTuner: Boolean): String? {
        val st = stats(p)
        record(st, ctx, arm, ok)
        p.tuneStats = st.toString()
        if (!chosenByTuner) return null
        // Стоп-кран: подборы подряд не помогают — выключаемся.
        p.tuneMisses = if (ok) 0 else p.tuneMisses + 1
        if (p.tuneMisses >= 4) {
            p.autoTune = "off"; p.tuneMisses = 0
            return "🤖 Подборщик выключился сам: 4 его подбора подряд не помогли — вернул твои настройки"
        }
        return null
    }

    // Что подборщик знает — для терминала и настроек.
    fun summary(p: Prefs): List<String> {
        val st = stats(p); val out = mutableListOf<String>()
        for (ctx in st.keys()) {
            val c = st.getJSONObject(ctx)
            val parts = c.keys().asSequence().map { k -> val a = c.getJSONArray(k); Triple(k, a.optInt(0), a.optInt(1)) }
                .sortedByDescending { (_, s, f) -> (s + 1.0) / (s + f + 2.0) }.take(3)
                .joinToString(" · ") { (k, s, f) -> "$k $s/$f" }
            val (car, cls, h) = ctx.split("|").let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "0" }) }
            out += "$car · $cls · ${h.toInt() * 6}–${h.toInt() * 6 + 6} ч: $parts"
        }
        return out
    }
}
