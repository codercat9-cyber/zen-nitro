package com.zen.blaster.core

import android.content.Context
import com.zen.blaster.model.Node

// ============================================================================
//  Конфиг ноды и выбор следующей — БЕЗ экрана.
//
//  Собирать конфиг умело только приложение, поэтому, стоило ему уйти в фон,
//  всё восстановление оставалось на службе — а служба умела только повторять
//  ТУ ЖЕ ноду. Журнал 05–06.11, Xiaomi, Tele2: вход NoV лёг целиком (с
//  компьютера порты молчат тоже), и сторож шесть часов подряд, 3957 раз,
//  поднимал «🇺🇸 Каскад NoV-US», хотя в списке были живые ноды на других
//  входах. Теперь и служба, и приложение собирают конфиг здесь, и служба
//  сама уходит на следующую ноду, когда своя не встаёт.
// ============================================================================
object NodeConfig {

    fun traitKey(n: Node) = "${n.addr}:${n.port}"
    fun keyOf(n: Node) = "${n.addr}:${n.port}|${n.name}"

    // Кто ведёт ноду, когда гонки нет (ядро выбрано руками или Xray нет).
    //
    // Урока «соседей по входу» больше нет (08.12.2026): две ноды на том же
    // адресе, вставшие через Xray, переводили на Xray и Hysteria2 по UDP, и
    // на любой сети. «ОБХОД № 3» так висел на «Проверяю канал (3/3)», а
    // sing-box в этой сети поднимал его сразу. Теперь такие ноды ядра
    // поднимают наперегонки (raceable) — гадать не нужно.
    fun prefersXray(ctx: Context, prefs: Prefs, n: Node): Boolean {
        if (!XrayEngine.available(ctx)) return false
        if (XrayEngine.handles(n)) return true
        // VLESS — ПО УМОЛЧАНИЮ ЧЕРЕЗ XRAY, как у INCY и Happ. Панели
        // настраивают серверы под Xray: 09.11 Пантера отвечала sing-box
        // «reality verification failed», Xray проходил; 04.11 каскады
        // Триллера на sing-box висли, Xray поднимал за секунды; 18.10 так же
        // Sirius. sing-box остаётся вторым ядром — и первым для нод, что
        // встают только на нём (Prefs.singboxNodes).
        if (n.type == "VLESS" && XrayEngine.bothPossible(n) && traitKey(n) !in prefs.singboxNodes()) return true
        return XrayEngine.bothPossible(n) && traitKey(n) in prefs.xrayNodes()
    }

    // ГОНКА ЯДЕР (3.9.9). Ноду умеют оба ядра, ядро — «Авто», Xray есть:
    // поднимают оба сразу, sing-box замеряет канал через каждого и ведёт
    // трафик через того, кто ответил (ZenVpnService.raceCores). Вместо
    // «угадать ядро → 20–45 с ждать → гасить → второе ядро» — секунды.
    fun raceable(ctx: Context, prefs: Prefs, n: Node): Boolean =
        prefs.tunnelEngine == 0 && XrayEngine.available(ctx) &&
            XrayEngine.bothPossible(n) && !XrayEngine.handles(n)

    // Кого в гонке ждать первым: на него смотрит селектор до замера, и ему
    // фора, если второй ответил чуть раньше. Сначала урок ЭТОЙ сети, потом
    // старая память ноды, потом привычка: VLESS — Xray, Hysteria2 — sing-box.
    fun xrayFirst(ctx: Context, prefs: Prefs, n: Node): Boolean =
        when (prefs.coreWin(NetInfo.carrierKey(ctx), traitKey(n))) {
            "xray" -> true
            "box" -> false
            else -> if (n.type == "VLESS") traitKey(n) !in prefs.singboxNodes()
                    else traitKey(n) in prefs.xrayNodes()
        }

    // Разгон Hysteria2: сколько заявлять ядру. См. подробности в истории —
    // вслепую заявленный Brutal на сотовой связи топит сам себя.
    fun brutal(ctx: Context, prefs: Prefs): Pair<Int, Int> {
        if (!prefs.hyBoost) return 0 to 0
        val want = prefs.hyDownMbps to prefs.hyUpMbps
        if (NetInfo.slowMobile(ctx)) return 0 to 0
        // Маскировка от ИИ: Brutal держит ровный темп, не отступая на потерях, —
        // поток с постоянной скоростью сам по себе примета туннеля. BBR дышит
        // как обычная загрузка.
        if (prefs.antiMl) return 0 to 0
        val kbps = NetInfo.downKbps(ctx)
        val mobile = NetInfo.snapshot(ctx).mobile
        // Система скорость не знает — на сотовой связи без замера BBR.
        if (kbps <= 0) return if (mobile) 0 to 0 else want
        // Потолок с запасом вниз: переоценить канал в Brutal опаснее, чем
        // недооценить; оценка сотовой сети у Android почти всегда завышена.
        val cap = (kbps * (if (mobile) 3 else 4) / 5 / 1000).coerceAtLeast(1)
        // Узкий потолок на сотовой — не заявляем вовсе. Оценка канала у
        // Android на LTE — константа оператора, а не замер: 10–12.11.2026 на
        // Tele2 22 подъёма Hysteria2 ушли в Brutal 1↓/1↑ Мбит/с, и весь сеанс
        // был зажат в мегабит — Telegram отдавал 4,7 МБ и ждал. BBR сам
        // найдёт настоящий потолок, а Brutal ниже 8 Мбит/с ничего не выигрывает.
        if (mobile && cap < 8) return 0 to 0
        return if (want.first <= cap) want
               else cap to (want.second * cap / want.first).coerceAtLeast(1)
    }

    // Конфиг ноды по текущим настройкам: (sing-box, Xray или "").
    // То же, что собирает плитка и обычное подключение без откатов.
    fun build(ctx: Context, prefs: Prefs, n: Node): Pair<String, String> {
        prefs.applyTuning()
        LightHello.pqNow = (n.pbk.isNotEmpty() || n.raw.isNotEmpty()) &&
            (n.pqv.isNotEmpty() || "${n.addr}:${n.port}" in prefs.pqNodes() || n.sub in prefs.pqSubs())
        val dpiOn = prefs.dpiEnabled
        // Ядро, выбранное руками, действует и здесь (плитка, always-on), как в
        // приложении: sing-box — кроме транспортов, которых он не умеет.
        val pinned = prefs.tunnelEngine
        val race = raceable(ctx, prefs, n)
        val viaXray = when (pinned) {
            1 -> XrayEngine.handles(n) && XrayEngine.available(ctx)
            2 -> (XrayEngine.handles(n) || XrayEngine.bothPossible(n)) && XrayEngine.available(ctx)
            else -> race || prefersXray(ctx, prefs, n)
        }
        val fp = if (prefs.armor) ConfigBuilder.pickFingerprint() else ""
        val front = when {
            n.wlLike() -> ""
            prefs.whitelistMode -> prefs.whitelistDomain.trim()
            else -> ""
        }
        val xray = if (viaXray)
            XrayEngine.buildConfig(n, prefs.armor, fp,
                viaDpi = prefs.chainVpnViaDpi && dpiOn && !n.wlLike(), frontDomain = front,
                bait = AwgBait.fromProfiles(prefs.awgProfiles())).toString()
        else ""
        val (hyDown, hyUp) = brutal(ctx, prefs)
        val aiNodes = aiExits(ctx, prefs, n)
        val box = ConfigBuilder.build(
            n, prefs.geoRouting, prefs.ipv6, true, dpiOn, prefs.geoDir(), prefs.armor, viaXray,
            prefs.proxyMode, front,
            hyDown = hyDown, hyUp = hyUp,
            slowLink = NetInfo.slowMobile(ctx),
            bypassApps = if (prefs.splitMode != "include" && prefs.geoRouting) prefs.splitApps() else emptySet(),
            includeApps = if (prefs.splitMode == "include") prefs.splitApps() else emptySet(),
            lanProxy = prefs.lanProxy, lanUser = prefs.lanUser,
            lanPass = if (prefs.lanProxy) prefs.ensureLanPass() else prefs.lanPass,   // раздача — только с паролем
            localProxy = prefs.tunnelMode == "tun_proxy", localUser = prefs.localUser,
            localPass = if (prefs.localAuth) prefs.localPass else "",
            dohUrl = prefs.dnsUrl(), directDohUrl = prefs.preDnsUrl(),
            chainViaDpi = prefs.chainVpnViaDpi && dpiOn,
            race = race, xrayFirst = race && xrayFirst(ctx, prefs, n),
            aiExits = aiNodes,
            aiPqKeys = aiPqKeys(prefs, aiNodes)
        ).toString()
        return box to xray
    }

    // Следующая нода для службы, когда своя не встаёт.
    //
    //  Тот же порядок, что у каскада в приложении: поднималась на ЭТОМ
    //  операторе — свежие первыми, жила недавно, свежий пинг; три провала на
    //  этом операторе — в конец. Плюс одно правило службы: если своя нода
    //  получала отказ (сброс, пароль), её вход, скорее всего, лёг целиком —
    //  ноды на том же адресе идут после всех остальных.
    fun next(ctx: Context, prefs: Prefs, failed: Set<String>, deadEntry: String?): Node? =
        ranked(ctx, prefs, failed, deadEntry).firstOrNull()

    // Быстрая проверка кандидата мимо туннеля: имя разрешается, у TCP-ноды
    // порт отвечает. На эмуляторе 06.11 сторож перебрал три мёртвые ноды
    // («lookup fr.example.com: empty result») по 30 с каждая, прежде чем
    // дошёл до живой. UDP-порт QUIC-ноды снаружи не проверить — ей хватает
    // того, что адрес нашёлся.
    fun reachable(n: Node, timeoutMs: Int = 2000): Boolean {
        val ip = Resolver.resolve(n.addr) ?: return false
        if (n.quic()) return true
        return try {
            Bypass.socket().use {
                it.connect(java.net.InetSocketAddress(ip, n.port), timeoutMs)
            }
            true
        } catch (_: Exception) { false }
    }

    fun ranked(ctx: Context, prefs: Prefs, failed: Set<String>, deadEntry: String?): List<Node> {
        val carrier = NetInfo.carrierKey(ctx)
        val wins = prefs.carrierWins(carrier)
        val losses = prefs.carrierLosses(carrier)
        val pdp = PdpGuard.lastVerdict.isNotEmpty()
        val now = System.currentTimeMillis()
        val cand = prefs.cachedNodes().filter { n ->
            n.supported() && traitKey(n) !in failed &&
                // Выпавшая из выдачи и ни разу не отвечавшая — не кандидат.
                (!n.gone || n.ping in 1..899 || n.lastOkAt > 0L) &&
                // В режиме белых списков — только аварийные (как у каскада).
                (!prefs.whitelistMode || n.wlCapable())
        }
        return cand.sortedWith(
            // Аварийные (белый список) — последними, если режим белых списков
            // не включён: 09.11 сторож ушёл с «Каскад USA» на «Обход-6/3»
            // (XHTTP через CDN) — на обычной сети они хуже любой обычной ноды.
            compareBy<Node> { if (!prefs.whitelistMode && it.wl) 1 else 0 }
                .thenBy { if (deadEntry != null && it.addr == deadEntry) 1 else 0 }
                .thenBy { if (pdp && it.quic()) 1 else 0 }
                .thenBy { if ((losses[traitKey(it)] ?: 0) >= 3) 1 else 0 }
                .thenByDescending { wins[traitKey(it)] ?: 0L }
                .thenByDescending { if (now - it.lastOkAt < 24 * 3600_000L) it.lastOkAt else 0L }
                .thenBy { if (it.ping > 0) it.ping else Int.MAX_VALUE }
        )
    }

    // ИИ-ВЫХОД (4.0.6) — см. ConfigBuilder.AI_GOOGLE. До трёх нод, через
    // которые Google пускает Gemini: сначала проверенные по замеру (не старше
    // недели, IPv4 разрешён), а если замеренных мало — добираем европейские /
    // американские ноды без блокирующих признаков, чтобы Gemini работал на
    // любой ноде сразу из коробки, даже до ручного обхода всех серверов.
    private val AI_CAND_GOOD = Regex(
        "(\\b(us|usa|nl|de|fi|fr|at|pl|se|ch|gb|uk|ca|es|it|cz|lv|lt|ee|no|dk|ie|be|pt|ro|bg|hu|sk|si|hr|jp|sg|kr)\\b|" +
        "сша|нидерланд|герман|финлянд|франц|австри|польш|швеци|швейцар|британ|канад|испан|итали|латви|литв|эстон|норвег|япони|сингапур|" +
        "usa|united states|netherlands|germany|finland|france|austria|poland|sweden|switzerland|canada|spain|italy|latvia|estonia|" +
        "🇺🇸|🇳🇱|🇩🇪|🇫🇮|🇫🇷|🇦🇹|🇵🇱|🇸🇪|🇨🇭|🇬🇧|🇨🇦|🇪🇸|🇮🇹|🇱🇻|🇱🇹|🇪🇪|🇳🇴|🇯🇵|🇸🇬)",
        RegexOption.IGNORE_CASE
    )
    private val AI_CAND_SKIP = Regex("(росси|москв|питер|спб|нск|казах|беларус|китай|гонконг|🇷🇺|🇧🇾|🇨🇳|🇭🇰|🇰🇿|обход|бел(ые|ый)\\s*спис|\\bбс\\b|\\bwl\\b)", RegexOption.IGNORE_CASE)

    // Ключи (addr:port) среди ИИ-выходов, которым нужен полный Chrome (PQ Reality).
    fun aiPqKeys(prefs: Prefs, nodes: List<Node>): Set<String> {
        val pqNodes = prefs.pqNodes()
        val pqSubs = prefs.pqSubs()
        return nodes.mapNotNull { n ->
            val k = traitKey(n)
            if (n.pqv.isNotEmpty() || k in pqNodes || (n.sub.isNotEmpty() && n.sub in pqSubs)) k else null
        }.toHashSet()
    }

    fun aiExits(ctx: Context, prefs: Prefs, cur: Node?): List<Node> {
        if (cur == null || !prefs.aiExitAuto || prefs.aiRoute != "auto" || prefs.proxyMode) return emptyList()
        val blocked = LocalProbe.GOOGLE_BLOCKED
        prefs.googleExit(traitKey(cur))?.let { g ->
            if (g.v4.isNotEmpty() && g.v4 !in blocked) return emptyList()
            // НЕ выкидываем ai-1..ai-3 при wantGoogle6: на части нод (напр. Messengers)
            // ipv6.google.com отвечает NL, а сам gemini.google.com всё равно видит RU.
            // В режимах Rule/google6 выходы ai-* спят и ничего не замедляют, но готовы
            // мгновенно спасти Gemini через AI_MODE.
        }
        val carrier = NetInfo.carrierKey(ctx)
        val wins = prefs.carrierWins(carrier)
        val losses = prefs.carrierLosses(carrier)
        val xrayOnly = prefs.xrayNodes()
        val aiBad = prefs.aiBoxBad()
        val now = System.currentTimeMillis()
        val pool = prefs.cachedNodes().filter { n ->
            n.supported() && traitKey(n) != traitKey(cur) && !n.wl && !n.wlLike() && !XrayEngine.handles(n) && !n.gone
        }
        // ai-* работают внутри sing-box: отдаём приоритет TCP/VLESS и нодам,
        // где в этой сети побеждал sing-box (а не только Xray / Hysteria2).
        // Уводим в хвост aiBad — тех, кто уже провалился в sing-box pickAi().
        fun boxPenalty(n: Node): Int {
            val k = traitKey(n)
            val base = when (prefs.coreWin(carrier, k)) {
                "box" -> 0
                "xray" -> if (n.quic()) 3 else 2
                else -> if (k in xrayOnly) 2 else if (n.quic()) 1 else 0
            }
            return if (k in aiBad) base + 10 else base
        }
        val proven = pool.filter { n ->
            prefs.googleExit(traitKey(n))?.let {
                it.v4.isNotEmpty() && it.v4 !in blocked && now - it.at < 7 * 86_400_000L
            } == true
        }.sortedWith(
            compareBy<Node> { if (traitKey(it) in aiBad) 1 else 0 }
                .thenBy { if ((losses[traitKey(it)] ?: 0) >= 3) 1 else 0 }
                .thenBy { val v6 = prefs.googleExit(traitKey(it))?.v6.orEmpty(); if (v6 in blocked) 1 else 0 }
                .thenBy { boxPenalty(it) }
                .thenByDescending { wins[traitKey(it)] ?: 0L }
                .thenBy { if (it.ping > 0) it.ping else Int.MAX_VALUE }
        ).distinctBy { traitKey(it) }
        val provenGood = proven.filter { traitKey(it) !in aiBad }
        if (provenGood.size >= 3) return provenGood.take(3)
        val provenKeys = proven.map { traitKey(it) }.toHashSet()
        val fallback = pool.filter { n ->
            traitKey(n) !in provenKeys &&
                prefs.googleExit(traitKey(n))?.let {
                    it.v4 in blocked || (it.v4.isEmpty() && it.v6 in blocked)
                } != true &&
                !AI_CAND_SKIP.containsMatchIn(n.name) &&
                AI_CAND_GOOD.containsMatchIn(n.name)
        }.sortedWith(
            compareBy<Node> { if (traitKey(it) in aiBad) 1 else 0 }
                .thenBy { if ((losses[traitKey(it)] ?: 0) >= 3) 1 else 0 }
                .thenBy { boxPenalty(it) }
                .thenByDescending { wins[traitKey(it)] ?: 0L }
                .thenByDescending { it.lastOkAt }
                .thenBy { if (it.ping > 0) it.ping else Int.MAX_VALUE }
        ).distinctBy { traitKey(it) }
        return (provenGood + fallback + proven.filter { traitKey(it) in aiBad }).distinctBy { traitKey(it) }.take(3)
    }
}
