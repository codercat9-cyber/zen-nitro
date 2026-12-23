package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// ============================================================================
//  ШЕЙПЕР — форма пакетов, которую подбирает маленькая нейросеть, 07.12.2026.
//
//  Пришёл на смену подборщику AutoTune. Тот знал три ручки — отпечаток,
//  нарезка вкл/выкл, mux — и выбирал из 6–12 готовых сочетаний. Оператор:
//  «пользы от робота не ощутил… сделай умным как нейросеть — пусть собирает
//  и пересобирает пакеты, а не робота, который знает только три команды».
//
//  ФОРМА (геном) — то, как туннель выглядит на проводе:
//   • нарезка ClientHello: целым / по кускам / первые три пакета; размер
//     кусков (1–600 байт) и паузы (0–60 мс) — числа, а не «вкл/выкл»;
//   • tcpUserTimeout — как быстро бросать съеденное ТСПУ соединение (перебросом
//     ловим новый «бросок костей» классификатора);
//   • mux (только TLS без Vision) и xmux у XHTTP: как часто менять соединения —
//     против заморозки потока на 16–20 КБ;
//   • прыжки UDP у Hysteria2 — через сколько секунд новый поток;
//   • отпечаток — только лёгкие (Chrome 120 / iOS), и НИКОГДА во время
//     заморозки: смена отпечатка продлевает штраф ТСПУ на весь узел.
//
//  МОДЕЛЬ — ансамбль из четырёх маленьких нейросетей (35→12→1), каждая учится
//  на своей бутстреп-выборке опыта этого телефона. Вход — контекст (оператор,
//  вид ноды, время суток) и форма; выход — ожидаемая награда. Разброс между
//  четырьмя мнениями — мера незнания: где сети спорят, там стоит проверить
//  (UCB, как у AlphaGo с её поиском). Пока опыта мало, к сети подмешаны
//  априорные знания (умолчания Happ/INCY и журналы ноября).
//
//  ПЕРЕСБОРКА — эволюция: лучшие формы этого оператора скрещиваются и
//  мутируют (куски крупнее/мельче, паузы длиннее, переброс быстрее…), сеть
//  оценивает ~70 кандидатов, берётся лучший. На заморозке канала форма
//  меняется НА ЛЕТУ: конфиг Xray пересобирается, Xray перезапускается на том же
//  порту — TUN и нода те же.
//
//  НАГРАДА: рукопожатие не встало — 0; встал и замёрз — 0,3 + сколько байт
//  и минут прожил до заморозки; дожил до конца сеанса без заморозки — от 0,7.
//
//  РАМКИ (жёсткие, как у AutoTune и сторожа):
//   • ноды не трогает — такого действия у него нет;
//   • белосписочные ноды (wlLike) и группы провайдера не трогает вовсе;
//   • пока твоё работает — не лезет; меняет, когда твоё здесь мёрзло или сеть
//     уверенно знает форму лучше;
//   • 6 его форм подряд не помогли — выключается сам (стоп-кран).
//  Режим — Prefs.autoTune: off / advise (только советует) / auto.
// ============================================================================
object Shaper {

    // Нижняя граница смены UDP-потока Hysteria2: и Xray (finalmask/udphop:
    // «interval must be at least 5»), и sing-box (hysteria/hop.go: «hop interval
    // must be at least 5 seconds») меньше 5 с не принимают — у Xray не грузится
    // весь конфиг, у sing-box не звонит ни одно соединение.
    const val HOP_MIN = 5

    // Интервал для udphop — с полом и на случай форм, сохранённых до 4.0.1.
    fun hopRange(s: Shape): String {
        val lo = max(HOP_MIN, s.hLo)
        return "$lo-${max(lo, s.hHi)}"
    }

    // ---------------------------------------------------------------- форма
    data class Shape(
        val fp: String,          // light | ios | user (человек сам выбрал chrome/firefox — не трогаем)
        val frag: Int,           // 0 — целым, 1 — нарезка приветствия, 2 — первые 3 пакета
        val fLo: Int, val fHi: Int,   // куски, байт
        val dLo: Int, val dHi: Int,   // паузы, мс
        val reroll: Int,         // tcpUserTimeout, мс; 0 — выкл
        val mux: Boolean,
        val xmux: Int,           // XHTTP: 0 — без своего xmux, 1 — частая смена, 2 — редкая, 3 — одно соединение
        val hLo: Int, val hHi: Int    // Hysteria2: новый поток каждые hLo–hHi с
    ) {
        val key: String get() = "$fp|f$frag:$fLo-$fHi:$dLo-$dHi|r$reroll|m${if (mux) 1 else 0}|x$xmux|h$hLo-$hHi"

        fun text(sp: Space? = null): String {
            val p = mutableListOf<String>()
            if (sp == null || sp.frag) p += when (frag) {
                0 -> "приветствие целым"
                1 -> "нарезка $fLo–$fHi Б, паузы $dLo–$dHi мс"
                else -> "первые пакеты по $fLo–$fHi Б, паузы $dLo–$dHi мс"
            }
            if (sp == null || sp.reroll) p += if (reroll > 0) "переброс ${reroll / 1000} с" else "без переброса"
            if (sp?.mux == true && mux) p += "mux"
            if (sp?.xmux == true) p += XMUX_NAME[xmux]
            if (sp?.hop == true) p += "UDP-поток каждые $hLo–$hHi с"
            if (sp == null || sp.fp) p += "отпечаток " + when (fp) { "ios" -> "iOS"; "user" -> "твой"; else -> "Chrome 120" }
            return p.joinToString(", ")
        }
    }

    fun shapeOf(key: String): Shape? = try {
        val g = key.split("|")
        val f = g[1].removePrefix("f").split(":")
        val (fl, fh) = f[1].split("-").map { it.toInt() }
        val (dl, dh) = f[2].split("-").map { it.toInt() }
        val (hl, hh) = g[5].removePrefix("h").split("-").map { it.toInt() }
        Shape(g[0], f[0].toInt(), fl, fh, dl, dh, g[2].removePrefix("r").toInt(),
            g[3] == "m1", g[4].removePrefix("x").toInt(), hl, hh)
    } catch (_: Throwable) { null }

    private val XMUX_NAME = listOf("xmux как есть", "xmux: частая смена соединений", "xmux: редкая смена", "xmux: одно соединение")

    // Что у этой ноды вообще можно крутить.
    data class Space(val cls: String, val frag: Boolean, val reroll: Boolean, val mux: Boolean,
                     val xmux: Boolean, val hop: Boolean, val fp: Boolean)

    // null — нода не шейпера: группа провайдера (свой конфиг), белые списки
    // (им нужна похожесть на обычный сайт, а не нарезка), голый TCP, TUIC.
    // Через sing-box (не Xray) у формы остаётся только отпечаток: нарезка,
    // переброс, mux и xmux — ручки конфига Xray.
    fun space(n: Node, antiMl: Boolean, userHeavy: Boolean, viaXray: Boolean): Space? {
        if (n.raw.isNotEmpty() || n.wlLike() || n.wl) return null
        if (n.type == "Hysteria2") return if (viaXray) Space("udp", false, false, false, false, true, false) else null
        if (n.quic() || n.type == "TUIC" || n.security == "none" && n.pbk.isEmpty()) return null
        val tr = n.transport.lowercase()
        val reality = n.pbk.isNotEmpty()
        val cls = when { tr in setOf("xhttp", "splithttp") -> "xhttp"; reality -> "reality"; else -> "tls" }
        val kcp = tr in setOf("kcp", "mkcp", "quic")
        val x = viaXray && !kcp
        return Space(cls,
            // Reality при маскировке от ИИ — целым для лёгкого однопакетного приветствия,
            // но для постквантового (userHeavy) нарезка разрешена; со своей маской fm вторую не кладём.
            frag = x && (!(antiMl && reality) || (reality && userHeavy)) && n.fm.isEmpty(),
            reroll = x,
            mux = x && cls == "tls" && n.flow.isEmpty(),
            xmux = x && cls == "xhttp" && !n.extra.contains("xmux"),
            hop = false,
            fp = !userHeavy)
    }

    // Твои настройки — как форма.
    fun base(fp: String, fragOn: Boolean, muxOn: Boolean, userHeavy: Boolean) = Shape(
        fp = if (userHeavy) "user" else if (fp == "ios") "ios" else "light",
        frag = if (fragOn) 1 else 0, fLo = 100, fHi = 200, dLo = 10, dHi = 20,
        reroll = XrayEngine.REROLL_MS, mux = muxOn, xmux = 0, hLo = 10, hHi = 25)

    // Недоступное этой ноде — как у твоих настроек: иначе формы-близнецы
    // считались бы разными и опыт дробился.
    fun clamp(s: Shape, sp: Space, b: Shape): Shape = s.copy(
        fp = if (sp.fp && s.fp != "user") s.fp else b.fp,
        frag = if (sp.frag) s.frag else b.frag,
        fLo = if (sp.frag) s.fLo else b.fLo, fHi = if (sp.frag) s.fHi else b.fHi,
        dLo = if (sp.frag) s.dLo else b.dLo, dHi = if (sp.frag) s.dHi else b.dHi,
        reroll = if (sp.reroll) s.reroll else b.reroll,
        mux = if (sp.mux) s.mux else false,
        xmux = if (sp.xmux) s.xmux else 0,
        hLo = if (sp.hop) s.hLo else b.hLo, hHi = if (sp.hop) s.hHi else b.hHi)

    // Затравка — то, что уже известно по журналам и чужим клиентам.
    private fun seeds(b: Shape) = listOf(
        b.copy(frag = 1, fLo = 100, fHi = 200, dLo = 10, dHi = 20),     // Happ/INCY
        b.copy(frag = 1, fLo = 1, fHi = 5, dLo = 1, dHi = 3),           // крошки
        b.copy(frag = 1, fLo = 20, fHi = 60, dLo = 5, dHi = 15),
        b.copy(frag = 1, fLo = 200, fHi = 400, dLo = 20, dHi = 40),     // крупно и медленно
        b.copy(frag = 2, fLo = 50, fHi = 150, dLo = 5, dHi = 20),       // первые пакеты
        b.copy(frag = 0),
        b.copy(reroll = 8_000), b.copy(reroll = 20_000), b.copy(reroll = 0),
        b.copy(mux = !b.mux),
        b.copy(xmux = 1), b.copy(xmux = 2), b.copy(xmux = 3),
        b.copy(hLo = 5, hHi = 10), b.copy(hLo = 25, hHi = 50),
        b.copy(fp = if (b.fp == "ios") "light" else "ios"))

    // ---------------------------------------------------------------- эволюция
    private fun lnRange(v: Int, r: java.util.Random, s: Double, lo: Int, hi: Int) =
        (max(1, v) * exp(r.nextGaussian() * s)).toInt().coerceIn(lo, hi)

    fun mutate(p: Shape, sp: Space, r: java.util.Random): Shape {
        var s = p
        var changed = false
        while (!changed) {
            if (sp.frag && r.nextDouble() < 0.5) {
                if (r.nextDouble() < 0.25) s = s.copy(frag = r.nextInt(3))
                val lo = lnRange(s.fLo, r, 0.6, 1, 600)
                val span = lnRange(s.fHi - s.fLo + 1, r, 0.5, 1, 400) - 1
                val dl = (s.dLo + r.nextGaussian() * 6).toInt().coerceIn(0, 60)
                val ds = (s.dHi - s.dLo + r.nextGaussian() * 5).toInt().coerceIn(0, 40)
                s = s.copy(fLo = lo, fHi = lo + span, dLo = dl, dHi = dl + ds); changed = true
            }
            if (sp.reroll && r.nextDouble() < 0.3) {
                s = s.copy(reroll = if (r.nextDouble() < 0.15) 0
                    else (max(s.reroll, 6_000) * exp(r.nextGaussian() * 0.35)).toInt().coerceIn(5_000, 30_000) / 500 * 500)
                changed = true
            }
            if (sp.mux && r.nextDouble() < 0.2) { s = s.copy(mux = !s.mux); changed = true }
            if (sp.xmux && r.nextDouble() < 0.35) { s = s.copy(xmux = r.nextInt(4)); changed = true }
            if (sp.hop && r.nextDouble() < 0.7) {
                // Не меньше 5 с: Xray отвергает udphop с интервалом < 5 («interval must
                // be at least 5»), и весь конфиг не грузится. 09.12.2026 шейпер выбрал
                // 3–6 с — и Hysteria2 через Xray не встала до вечера ни разу.
                val lo = lnRange(s.hLo, r, 0.5, HOP_MIN, 90)
                val span = lnRange(s.hHi - s.hLo + 1, r, 0.5, 1, 60) - 1
                s = s.copy(hLo = lo, hHi = lo + span); changed = true
            }
            if (sp.fp && r.nextDouble() < 0.15) { s = s.copy(fp = if (s.fp == "ios") "light" else "ios"); changed = true }
            if (!sp.frag && !sp.reroll && !sp.mux && !sp.xmux && !sp.hop && !sp.fp) break
        }
        return s
    }

    fun cross(a: Shape, b: Shape, r: java.util.Random): Shape = Shape(
        fp = if (r.nextBoolean()) a.fp else b.fp,
        frag = if (r.nextBoolean()) a.frag else b.frag,
        fLo = 0, fHi = 0, dLo = 0, dHi = 0, reroll = if (r.nextBoolean()) a.reroll else b.reroll,
        mux = if (r.nextBoolean()) a.mux else b.mux, xmux = if (r.nextBoolean()) a.xmux else b.xmux,
        hLo = 0, hHi = 0).let { c ->
            val fa = if (r.nextBoolean()) a else b; val ha = if (r.nextBoolean()) a else b
            c.copy(fLo = fa.fLo, fHi = fa.fHi, dLo = fa.dLo, dHi = fa.dHi, hLo = ha.hLo, hHi = ha.hHi)
        }

    // ---------------------------------------------------------------- нейросеть
    // Маленький перцептрон in→hid(tanh)→1(сигмоида). Без библиотек.
    class Mlp(val inN: Int, val hid: Int, seed: Long) {
        val w1 = DoubleArray(hid * inN); val b1 = DoubleArray(hid)
        val w2 = DoubleArray(hid); var b2 = 0.0
        init {
            val r = java.util.Random(seed)
            for (i in w1.indices) w1[i] = (r.nextDouble() * 2 - 1) * sqrt(1.0 / inN)
            for (i in w2.indices) w2[i] = (r.nextDouble() * 2 - 1) * sqrt(1.0 / hid) * 0.5
        }
        private val h = DoubleArray(hid)
        fun predict(x: DoubleArray): Double {
            var s = b2
            for (j in 0 until hid) {
                var a = b1[j]; val row = j * inN
                for (i in 0 until inN) a += w1[row + i] * x[i]
                h[j] = kotlin.math.tanh(a); s += w2[j] * h[j]
            }
            return 1.0 / (1.0 + exp(-s))
        }
        fun train(x: DoubleArray, y: Double, lr: Double) {
            val g = (predict(x) - y).coerceIn(-1.0, 1.0)      // кросс-энтропия по сигмоиде
            for (j in 0 until hid) {
                val dh = g * w2[j] * (1 - h[j] * h[j])
                w2[j] -= lr * g * h[j]
                val row = j * inN
                for (i in 0 until inN) w1[row + i] -= lr * dh * x[i]
                b1[j] -= lr * dh
            }
            b2 -= lr * g
        }
    }

    private const val CTX_N = 16
    const val FEATURES = CTX_N + 19
    private val CLASSES = listOf("reality", "tls", "xhttp", "udp")

    // Стабильный хэш (FNV-1a) — тот же, что в версии для ПК.
    fun bucket(s: String, n: Int): Int {
        var h = 2166136261L
        for (c in s) { h = h xor c.code.toLong(); h = (h * 16777619L) and 0xffffffffL }
        return (h % n).toInt()
    }

    // Контекст «оператор|вид ноды|четверть суток» → признаки.
    fun features(ctx: String, s: Shape): DoubleArray {
        val x = DoubleArray(FEATURES)
        val g = ctx.split("|")
        x[bucket(g.getOrElse(0) { "" }, 8)] = 1.0
        val ci = CLASSES.indexOf(g.getOrElse(1) { "" }); if (ci >= 0) x[8 + ci] = 1.0
        val q = g.getOrElse(2) { "0" }.toIntOrNull()?.coerceIn(0, 3) ?: 0; x[12 + q] = 1.0
        var k = CTX_N
        x[k++] = if (s.fp == "ios") 1.0 else 0.0
        for (m in 0..2) x[k++] = if (s.frag == m) 1.0 else 0.0
        x[k++] = ln(1.0 + s.fLo) / ln(601.0); x[k++] = ln(1.0 + s.fHi) / ln(1001.0)
        x[k++] = s.dLo / 60.0; x[k++] = s.dHi / 100.0
        x[k++] = if (s.reroll > 0) 1.0 else 0.0; x[k++] = s.reroll / 30_000.0
        x[k++] = if (s.mux) 1.0 else 0.0
        for (m in 0..3) x[k++] = if (s.xmux == m) 1.0 else 0.0
        x[k++] = s.hLo / 90.0; x[k++] = s.hHi / 150.0
        x[k++] = if (s.fp == "user") 1.0 else 0.0
        x[k] = 1.0      // смещение для формы
        return x
    }

    data class Rec(val ctx: String, val key: String, val r: Double)

    // Ансамбль: 4 сети на бутстреп-выборках. Детерминирован по опыту — один
    // и тот же опыт даёт одни и те же оценки (проще разбирать журнал).
    class Ensemble(recs: List<Rec>) {
        val nets = List(4) { m -> Mlp(FEATURES, 12, 7919L * (m + 1) + recs.size) }
        val n = recs.size
        init {
            val data = recs.mapNotNull { rc -> shapeOf(rc.key)?.let { features(rc.ctx, it) to rc.r } }
            if (data.isNotEmpty()) nets.forEachIndexed { m, net ->
                val r = java.util.Random(104729L * (m + 1) + data.size)
                val steps = (data.size * 25).coerceIn(1_500, 7_000)
                for (t in 0 until steps) {
                    val (x, y) = data[r.nextInt(data.size)]
                    net.train(x, y, 0.12 * (1.0 - 0.7 * t / steps))
                }
            }
        }
        fun score(ctx: String, s: Shape): Pair<Double, Double> {
            val x = features(ctx, s)
            val p = nets.map { it.predict(x) }
            val mu = p.average()
            return mu to sqrt(p.sumOf { (it - mu) * (it - mu) } / p.size)
        }
    }

    // Насколько формы различаются на проводе.
    fun dist(s: Shape, b: Shape): Double {
        var d = 0.0
        if (s.frag != b.frag) d += 0.08
        d += abs(ln((1.0 + s.fLo) / (1.0 + b.fLo))) * 0.02 + abs(s.dLo - b.dLo) * 0.002
        if ((s.reroll == 0) != (b.reroll == 0)) d += 0.05
        d += abs(s.reroll - b.reroll) / 30_000.0 * 0.05
        if (s.mux != b.mux) d += 0.06
        if (s.xmux != b.xmux) d += 0.04
        d += abs(s.hLo - b.hLo) / 90.0 * 0.05
        if (s.fp != b.fp) d += 0.06
        return d
    }

    // Априори. Обычный выбор: твоё — 0,55, остальное тем скромнее, чем дальше
    // от него. На заморозке наоборот: замёрзшая форма и её близнецы, скорее
    // всего, замёрзнут снова — ценим непохожесть, а известные формы чуть выше.
    private fun prior(s: Shape, b: Shape, frozen: Shape?, seedKeys: Set<String>): Double =
        if (frozen != null) 0.25 + min(0.2, dist(s, frozen)) + (if (s.key in seedKeys) 0.05 else 0.0)
        else if (s == b) 0.55 else (0.47 - dist(s, b)).coerceIn(0.2, 0.47)

    data class Pick(val ctx: String, val shape: Shape, val base: Shape, val why: String,
                    val mu: Double, val muBase: Double)

    // Выбор формы. lockFp — отпечаток не менять (заморозка). exclude — эту не
    // брать (пересборка на заморозке: нужна другая). force — выбрать всё равно,
    // даже если твоё тут не мёрзло.
    fun pickFrom(recs: List<Rec>, ctx: String, sp: Space, b0: Shape, current: Shape?, lockFp: Boolean,
                 force: Boolean, rnd: java.util.Random): Pick? {
        val b = clamp(b0, sp, b0)
        val here = recs.filter { it.ctx == ctx }
        val cls = recs.filter { it.ctx.split("|").getOrNull(1) == sp.cls }
        val mean = here.groupBy { it.key }.mapValues { (_, v) -> v.sumOf { it.r } / v.size to v.size }
        val bm = mean[b.key]
        val baseFroze = bm != null && bm.first < 0.5
        val ens = Ensemble(cls.takeLast(300))
        val w = min(1.0, cls.size / 30.0)
        val fixFp = if (lockFp) (current ?: b).fp else null
        fun ok(s: Shape) = clamp(s, sp, b).let { c -> (fixFp == null || c.fp == fixFp) && c.key != current?.key }
        fun fix(s: Shape) = clamp(if (fixFp != null) s.copy(fp = fixFp) else s, sp, b)
        val seedKeys = seeds(b).map { fix(it).key }.toSet()
        val frozen = if (force) current ?: b else null
        fun sc(s: Shape, k: Double): Pair<Double, Double> {
            val (mu, sd) = ens.score(ctx, s)
            val emp = mean[s.key]
            // Своё прямое знание весит больше сети, когда попыток много.
            val m = if (emp != null) { val a = min(0.8, emp.second / 6.0); a * emp.first + (1 - a) * mu } else mu
            val pr = prior(s, b, frozen, seedKeys)
            return (w * (m + k * sd) + (1 - w) * pr) to (w * m + (1 - w) * pr)
        }

        // Родители: лучшее здесь, лучшее для этого вида нод, затравка, твоё.
        val elites = (mean.entries.sortedByDescending { it.value.first }.take(6).mapNotNull { shapeOf(it.key) } +
            cls.groupBy { it.key }.entries.sortedByDescending { e -> e.value.sumOf { it.r } / e.value.size }.take(4)
                .mapNotNull { shapeOf(it.key) } + seeds(b) + listOf(b) + listOfNotNull(current)).map { fix(it) }.distinct()
        val pool = LinkedHashSet<Shape>()
        elites.forEach { pool += it }
        repeat(40) { pool += fix(mutate(elites[rnd.nextInt(elites.size)], sp, rnd)) }
        repeat(12) { pool += fix(cross(elites[rnd.nextInt(elites.size)], elites[rnd.nextInt(elites.size)], rnd)) }
        repeat(6) { pool += fix(mutate(mutate(b, sp, rnd), sp, rnd)) }
        val cands = pool.filter { ok(it) }
        if (cands.isEmpty()) return null
        val k = if (force) 1.0 else 0.6
        val scored = cands.map { it to sc(it, k) }
        val best = scored.maxByOrNull { it.second.first }!!
        val muBase = sc(b, 0.0).second
        val muBest = best.second.second
        // Не лезем, пока твоё здесь живёт: меняем, если оно мёрзло или сеть
        // при достаточном опыте уверенно видит лучше (на 0,12 и больше).
        if (!force && !baseFroze && !(cls.size >= 20 && muBest > muBase + 0.12)) return null
        if (!force && best.first == b) return null
        val why = buildString {
            append(if (force) "канал замёрз — пересобираю пакеты" else if (baseFroze)
                "твоё здесь мёрзло (${"%.2f".format(bm!!.first)} за ${bm.second} сеанс.)" else "сеть видит форму лучше")
            append("; оценка ${"%.2f".format(muBest)} против ${"%.2f".format(muBase)} у твоего")
            append(" · опыт ${cls.size}, кандидатов ${cands.size}")
        }
        return Pick(ctx, best.first, b, why, muBest, muBase)
    }

    // ---------------------------------------------------------------- награда
    fun reward(handshake: Boolean, bytes: Long, ms: Long, froze: Boolean): Double {
        if (!handshake) return 0.0
        val f = 0.3 + 0.35 * min(1.0, sqrt(max(0L, bytes) / 4_194_304.0)) + 0.35 * min(1.0, ms / 1_800_000.0)
        return if (froze) f else max(0.7, f)
    }

    // ---------------------------------------------------------------- форма → Xray
    const val FRAG_TAG = XrayEngine.FRAG_TAG
    private val XMUX = listOf<JSONObject?>(null,
        JSONObject().put("maxConcurrency", "1-2").put("cMaxReuseTimes", "4-8").put("hMaxRequestTimes", "8-16").put("hMaxReusableSecs", "10-20"),
        JSONObject().put("maxConcurrency", "8-16").put("cMaxReuseTimes", "32-64").put("hMaxRequestTimes", "200-400").put("hMaxReusableSecs", "300-600"),
        JSONObject().put("maxConnections", 1))

    // Наложить форму на собранный конфиг Xray. Идемпотентно: каждая ручка
    // ставится или снимается явно — пересборка на лету кладёт новую форму
    // поверх прошлой. Отпечаток здесь не трогаем: он выбирается при сборке.
    fun applyXray(json: String, s: Shape, sp: Space): String = try {
        val o = JSONObject(json); applyXray(o, s, sp); o.toString()
    } catch (_: Throwable) { json }

    fun applyXray(o: JSONObject, s: Shape, sp: Space) {
        val outs = o.optJSONArray("outbounds") ?: return
        val proxy = (0 until outs.length()).mapNotNull { outs.optJSONObject(it) }.firstOrNull { it.optString("tag") == "proxy" } ?: return
        val st = proxy.optJSONObject("streamSettings") ?: return
        val so = st.optJSONObject("sockopt") ?: JSONObject()
        var frag = (0 until outs.length()).mapNotNull { outs.optJSONObject(it) }
            .firstOrNull { it.optString("tag") == FRAG_TAG && it.optString("protocol") == "freedom" }
        val dp = so.optString("dialerProxy")
        if (sp.frag && (dp.isEmpty() || dp == FRAG_TAG)) {
            if (s.frag == 0) {
                so.remove("dialerProxy")
                if (frag != null) { val keep = JSONArray(); for (i in 0 until outs.length()) if (outs.opt(i) !== frag) keep.put(outs.get(i)); o.put("outbounds", keep); frag = null }
            } else {
                so.put("dialerProxy", FRAG_TAG)
                if (frag == null) {
                    frag = JSONObject().put("tag", FRAG_TAG).put("protocol", "freedom")
                        .put("streamSettings", JSONObject().put("sockopt", JSONObject()
                            .put("tcpKeepAliveIdle", ConfigBuilder.keepAlive().first)
                            .put("tcpKeepAliveInterval", ConfigBuilder.keepAlive().second)))
                    o.getJSONArray("outbounds").put(frag)
                }
                val set = frag!!.optJSONObject("settings") ?: JSONObject().also { frag!!.put("settings", it) }
                set.put("fragment", JSONObject().put("packets", if (s.frag == 2) "1-3" else "tlshello")
                    .put("length", "${s.fLo}-${s.fHi}").put("interval", "${s.dLo}-${s.dHi}"))
            }
        }
        if (sp.reroll) {
            for (x in listOfNotNull(so, frag?.optJSONObject("streamSettings")?.optJSONObject("sockopt")))
                if (s.reroll > 0) x.put("tcpUserTimeout", s.reroll) else x.remove("tcpUserTimeout")
        }
        if (so.length() > 0) st.put("sockopt", so) else st.remove("sockopt")
        if (sp.mux) {
            if (s.mux) proxy.put("mux", JSONObject().put("enabled", true).put("concurrency", 8)
                .put("xudpConcurrency", 8).put("xudpProxyUDP443", "reject"))
            else proxy.remove("mux")
        }
        if (sp.xmux) st.optJSONObject("xhttpSettings")?.let { x ->
            val m = XMUX.getOrNull(s.xmux)
            if (m == null) x.remove("xmux") else x.put("xmux", JSONObject(m.toString()))
        }
        if (sp.hop) st.optJSONObject("finalmask")?.optJSONArray("udp")?.let { u ->
            for (i in 0 until u.length()) u.optJSONObject(i)?.takeIf { it.optString("type") == "udphop" }
                ?.optJSONObject("settings")?.put("interval", hopRange(s))
        }
    }

    // ---------------------------------------------------------------- опыт и сеансы
    fun context(carrier: String, cls: String, hour: Int) = "$carrier|$cls|${hour / 6}"

    // Форма текущего подключения — её кладёт сборка конфига и пересобирает служба.
    data class Live(val ctx: String, val shape: Shape, val space: Space, val base: Shape, val node: String = "")
    @Volatile var live: Live? = null

    fun spaceKey(sp: Space) = listOf(sp.cls, sp.frag, sp.reroll, sp.mux, sp.xmux, sp.hop, sp.fp).joinToString(",")
    fun spaceOf(k: String): Space? = try {
        val g = k.split(","); val b = g.drop(1).map { it == "true" }
        Space(g[0], b[0], b[1], b[2], b[3], b[4], b[5])
    } catch (_: Throwable) { null }

    // Сколько байт прошло через приложение (и ядро Xray — оно наш процесс).
    fun bytesNow(): Long = try {
        val u = android.os.Process.myUid()
        max(0L, android.net.TrafficStats.getUidRxBytes(u)) + max(0L, android.net.TrafficStats.getUidTxBytes(u))
    } catch (_: Throwable) { 0L }

    // Адрес ноды в конфиге Xray (выход proxy) — «адрес:порт».
    fun proxyAddr(json: String): String = try {
        val outs = JSONObject(json).optJSONArray("outbounds")
        val px = (0 until (outs?.length() ?: 0)).mapNotNull { outs?.optJSONObject(it) }.first { it.optString("tag") == "proxy" }
        val s = px.optJSONObject("settings") ?: JSONObject()
        val v = s.optJSONArray("vnext")?.optJSONObject(0) ?: s.optJSONArray("servers")?.optJSONObject(0) ?: s
        "${v.optString("address")}:${v.optInt("port")}"
    } catch (_: Throwable) { "" }

    // Живая форма после перезапуска процесса — из сохранённого сеанса.
    fun restore(p: Prefs): Live? = live ?: pending(p)?.let { pd ->
        val s = shapeOf(pd.optString("key")) ?: return null
        val sp = spaceOf(pd.optString("sp")) ?: return null
        Live(pd.optString("ctx"), s, sp, shapeOf(pd.optString("base")) ?: s, pd.optString("node")).also { live = it }
    }

    fun load(p: Prefs): MutableList<Rec> = try {
        val a = JSONArray(p.shapeLog)
        (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { Rec(it.getString(0), it.getString(1), it.getDouble(2)) } }.toMutableList()
    } catch (_: Throwable) { mutableListOf() }

    private fun save(p: Prefs, recs: List<Rec>) {
        val a = JSONArray()
        recs.takeLast(400).forEach { a.put(JSONArray().put(it.ctx).put(it.key).put(Math.round(it.r * 1000) / 1000.0)) }
        p.shapeLog = a.toString()
    }

    // Текущий сеанс: какая форма, с какого момента и сколько байт было.
    // В Prefs — переживает перезапуск процесса.
    private fun pending(p: Prefs): JSONObject? = try { JSONObject(p.shapePending).takeIf { it.has("key") } } catch (_: Throwable) { null }

    // Подключение с этой формой (при сборке конфига). Прошлый сеанс, если
    // висел, закрываем как «дожил до конца».
    fun begin(p: Prefs, ctx: String, s: Shape, byShaper: Boolean, bytes: Long, sp: Space? = null,
              base: Shape? = null, handshook: Boolean = false, node: String = "",
              now: Long = System.currentTimeMillis()): String? {
        val said = end(p, bytes, now)
        p.shapePending = JSONObject().put("ctx", ctx).put("key", s.key).put("by", byShaper)
            .put("t0", now).put("b0", bytes).put("hs", handshook)
            .put("sp", sp?.let { spaceKey(it) } ?: "").put("base", base?.key ?: "").put("node", node).toString()
        return said
    }

    // ПЕРЕСБОРКА НА ЛЕТУ — канал замёрз. Награда замёрзшей форме, выбор новой
    // (отпечаток прежний — смена во время заморозки продлевает штраф), новая
    // форма кладётся на конфиг Xray. Возвращает новый конфиг и строку для
    // журнала; null — пересобирать нечего (не наша нода, выключен, не Xray).
    class Reshape(val config: String?, val shape: Shape?, val say: List<String>)   // config == null — только слова (стоп-кран)

    // froze = false — по просьбе человека (терминал «shaper now»): прошлую форму не
    // судим как замёрзшую, сеанс закрываем как обычный конец, спасением не считаем.
    fun reshape(p: Prefs, xrayConfig: String?, bytes: Long, rnd: java.util.Random = java.util.Random(),
                froze: Boolean = true): Reshape? {
        val lv = restore(p) ?: return null
        val say = mutableListOf<String>()
        val fr = if (froze) freeze(p, bytes) else null
        fr?.second?.let { say += it }
        val onlyWords = if (say.isEmpty()) null else Reshape(null, null, say)
        if (p.autoTune != "auto" || xrayConfig == null) return onlyWords
        // Конфиг уже другой ноды (её поднял не человек, а «сам переходить») — не наш.
        if (lv.node.isNotEmpty() && proxyAddr(xrayConfig) != lv.node) return onlyWords
        val sp = lv.space
        if (!sp.frag && !sp.reroll && !sp.mux && !sp.xmux && !sp.hop) return onlyWords   // крутить на лету нечего
        val pick = try { pickFrom(load(p), lv.ctx, sp, lv.base, lv.shape, lockFp = true, force = true, rnd = rnd) }
            catch (_: Throwable) { null } ?: return onlyWords
        val cfg = applyXray(xrayConfig, pick.shape, sp)
        begin(p, lv.ctx, pick.shape, byShaper = true, bytes = bytes, sp = sp, base = lv.base, handshook = true, node = lv.node)
            ?.let { say += it }
        live = lv.copy(shape = pick.shape)
        say += "🧬 Шейпер пересобирает пакеты ${if (froze) "на лету" else "по твоей просьбе"}: ${pick.shape.text(sp)}" +
            (fr?.let { " · прошлая форма прожила на ${"%.2f".format(it.first)}" } ?: "") +
            " — ${if (froze) pick.why else pick.why.replace("канал замёрз — пересобираю пакеты", "новая форма")}. " +
            "Нода та же, отпечаток тот же"
        return Reshape(cfg, pick.shape, say)
    }

    // Пересобранная форма вернула канал за 2,5 мин — засчитываем спасение.
    @Volatile var reshapedAt = 0L

    fun recovered(p: Prefs, now: Long = System.currentTimeMillis()): String? {
        val t = reshapedAt
        if (t == 0L) return null
        reshapedAt = 0L
        if (now - t > 150_000L) return null
        p.shapeSaves = p.shapeSaves + 1
        return "🧬 Новая форма вернула канал за ${(now - t) / 1000} с — шейпер спас канал (всего ${p.shapeSaves})"
    }

    // Рукопожатие: встал канал или нет.
    fun handshake(p: Prefs, ok: Boolean, bytes: Long, now: Long = System.currentTimeMillis()): String? {
        val pd = pending(p) ?: return null
        if (pd.optBoolean("hs")) return null
        if (!ok) { p.shapePending = ""; return settle(p, pd, 0.0) }
        pd.put("hs", true).put("t0", now).put("b0", bytes); p.shapePending = pd.toString()
        return null
    }

    // Канал замёрз: награда форме — сколько прожила.
    fun freeze(p: Prefs, bytes: Long, now: Long = System.currentTimeMillis()): Pair<Double, String?>? {
        val pd = pending(p) ?: return null
        if (!pd.optBoolean("hs")) return null
        p.shapePending = ""
        val r = reward(true, bytes - pd.optLong("b0"), now - pd.optLong("t0"), froze = true)
        return r to settle(p, pd, r)
    }

    // Сеанс кончился без заморозки (отключили, сменили ноду, переподъём).
    fun end(p: Prefs, bytes: Long, now: Long = System.currentTimeMillis()): String? {
        live = null
        val pd = pending(p) ?: return null
        p.shapePending = ""
        if (!pd.optBoolean("hs")) return null
        val ms = now - pd.optLong("t0"); val b = bytes - pd.optLong("b0")
        if (ms < 20_000 && b < 65_536) return null    // слишком коротко — не о чем судить
        return settle(p, pd, reward(true, b, ms, froze = false))
    }

    private fun settle(p: Prefs, pd: JSONObject, r: Double): String? {
        val recs = load(p); recs += Rec(pd.getString("ctx"), pd.getString("key"), r); save(p, recs)
        if (!pd.optBoolean("by")) return null
        // Промах — не встала или замёрзла почти сразу (меньше ~0,45: пара минут и сотни КБ).
        p.tuneMisses = if (r >= 0.45) 0 else p.tuneMisses + 1
        if (p.tuneMisses >= 6) {
            p.autoTune = "off"; p.tuneMisses = 0
            return "🧬 Шейпер выключился сам: 6 его форм подряд не помогли — вернул твои настройки"
        }
        return null
    }

    fun forget(p: Prefs) { p.shapeLog = "[]"; p.shapePending = ""; p.tuneMisses = 0 }

    // Сеанс снять БЕЗ награды: трафик пошёл не через то ядро, под которое
    // собирали форму (гонка ядер, горячая пересадка) — судить её нечем.
    fun drop(p: Prefs) { live = null; p.shapePending = "" }

    // Что шейпер знает — для терминала.
    // Что показывать в сводке для класса ноды: у UDP (Hysteria2) крутятся только
    // прыжки, у TCP — всё, кроме них. Без этого сводка про Hysteria2 говорила
    // «нарезка, паузы, отпечаток Chrome 120» — того, чего у неё нет.
    fun viewOf(cls: String) = if (cls == "udp") Space(cls, false, false, false, false, hop = true, fp = false)
        else Space(cls, frag = true, reroll = true, mux = cls == "tls", xmux = cls == "xhttp", hop = false, fp = true)

    fun summary(p: Prefs): List<String> {
        val recs = load(p)
        if (recs.isEmpty()) return emptyList()
        val out = mutableListOf("опыт: ${recs.size} сеанс(ов) · спасений канала на лету: ${p.shapeSaves}")
        for ((ctx, v) in recs.groupBy { it.ctx }) {
            val (car, cls, h) = ctx.split("|").let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "0" }.toIntOrNull() ?: 0) }
            out += "$car · $cls · ${h * 6}–${h * 6 + 6} ч (${v.size}):"
            v.groupBy { it.key }.map { (k, r) -> Triple(k, r.sumOf { it.r } / r.size, r.size) }
                .sortedByDescending { it.second }.take(3).forEach { (k, m, n) ->
                    out += "   ${"%.2f".format(m)} ×$n  " + (shapeOf(k)?.text(viewOf(cls)) ?: k)
                }
        }
        return out
    }
}
