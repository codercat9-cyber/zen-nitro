package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  Генерация конфига sing-box.
//
//  ⚠️ Ядро в APK — sing-box v1.14. DNS-серверы только нового вида
//     ({"type": "https", "server": …}), без "sniff" во входах и без
//     "domain_strategy" у выходов: всё это ядро 1.14 отвергает при старте.
//     Сохранённые конфиги старого вида переводит SingBoxCompat.upgrade.
//
//  Три режима (единственный TUN держит sing-box, ByeDPI — только SOCKS):
//    • только DPI  : TUN → socks(ByeDPI)          IP не меняется
//    • только VPN  : TUN → VLESS/Hy2/…            IP меняется
//    • параллельно : TUN → VLESS с detour→ByeDPI  IP меняется + маскировка
// ============================================================================
object ConfigBuilder {

    // Участники гонки ядер в селекторе «proxy» (см. build, race).
    const val RACE_XRAY = "proxy-x"
    const val RACE_BOX = "proxy-sb"

    // Яндекс DoH по адресу: сертификат выписан на 77.88.8.8 напрямую
    // (проверено 1 октября 2026), имя резолвера разрешать не нужно.
    private const val RU_DNS = "https://77.88.8.8/dns-query"

    private val RU = listOf(".ru", ".рф", ".su", ".by", "yandex.net", "yandex.ru", "vk.com", "vk.ru",
        "mail.ru", "ok.ru", "gosuslugi.ru", "sberbank.ru", "tinkoff.ru", "avito.ru",
        "wildberries.ru", "ozon.ru", "2gis.com", "rutube.ru")

    // GOOGLE ЧЕРЕЗ IPv6 ВЫХОДА (3.9.9).
    //
    // 08.12.2026, «нода для нейросетей» Триллера: Gemini молчит. Замер с
    // телефона через туннель: Google видит ровно адрес выхода (его же STUN —
    // 45.144.49.115), но в СВОЕЙ базе считает его российским: ipv4.google.com
    // → lang="en-RU", Gemini — «vXmutd":"RU"». Cloudflare и ChatGPT при этом
    // видят Европу. Через выход сидит много людей из России с включённой
    // геолокацией — Google и переписал адрес. А IPv6 того же выхода
    // (2a05:fc1:40:61::5) он видит Польшей: ipv6.google.com → "en-PL".
    // Броня IPv6 режет — и Google видел только «российский» IPv4.
    //
    // Режим ядра GOOGLE6_MODE (clash_mode): имена Google ядро само разрешает
    // в IPv6 и отдаёт ноде адрес, а не имя — сервер выходит к Google по
    // IPv6. Приложениям DNS на эти имена отвечает только AAAA. Включает его
    // служба на лету (ClashApi.setMode), когда замер показал «IPv4 — RU,
    // IPv6 — нет» (LocalProbe.wantGoogle6) — ни переподключения, ни
    // правки конфига. Остальной трафик режим не трогает.
    const val GOOGLE6_MODE = "google6"
    const val RULE_MODE = "Rule"
    val GOOGLE = listOf("google.com", "googleapis.com", "gstatic.com", "googleusercontent.com",
        "ggpht.com", "gvt1.com", "gvt2.com", "gvt3.com", "google", "googlevideo.com",
        "youtube.com", "ytimg.com", "youtu.be", "youtube-nocookie.com", "withgoogle.com")
    // ИИ-ВЫХОД (4.0.1).
    //
    // 09.12.2026: «нейро»-ноды Триллера выходят через WARP (104.28.x) — Google
    // видит их страной ретранслятора, то есть Россией, IPv6 у них нет; выход
    // «Каскад Sweden_hy2» (45.15.129.198) 08.12 в базах переехал в Кипр/RU.
    // Gemini на них молчит, хотя ChatGPT работает. В режиме AI_MODE имена
    // нейросетей Google идут через ДРУГУЮ ноду человека — ту, чей IPv4 Google
    // по замеру (Prefs.googleExit) видит разрешённой страной. Выходы ai-1/ai-2
    // под селектором ai-exit кладутся в конфиг заранее (NodeConfig.aiExits),
    // режим включает служба на лету, когда замер выхода текущей ноды — RU и
    // IPv6 не спасает. Остальной трафик режим не трогает.
    const val AI_MODE = "ai"
    const val AI_EXIT = "ai-exit"
    // Имена нод ai-1, ai-2 последней сборки — служба пишет их в журнал, ключи (addr:port) — для googleExit.
    @Volatile var lastAiExits: List<String> = emptyList(); private set
    @Volatile var lastAiExitKeys: List<String> = emptyList(); private set
    val AI_GOOGLE = listOf("gemini.google.com", "gemini.google", "bard.google.com",
        "aistudio.google.com", "makersuite.google.com", "generativelanguage.googleapis.com",
        "alkalimakersuite-pa.clients6.google.com", "robinfrontend-pa.googleapis.com",
        "aisandbox-pa.googleapis.com", "notebooklm.google.com", "notebooklm.google",
        "labs.google", "ai.google.dev", "deepmind.google",
        "accounts.google.com", "oauth2.googleapis.com", "clients6.google.com",
        "clients4.google.com", "waa-pa.clients6.google.com", "ogads-pa.clients6.google.com",
        "assistant-s3-pa.googleapis.com", "speechs3proto2-pa.googleapis.com",
        "geller-pa.googleapis.com", "proactivebackend-pa.googleapis.com",
        "signaler-pa.googleapis.com", "peoplestack-pa.googleapis.com",
        "content-push.googleapis.com", "footprints-pa.googleapis.com",
        "taskassist-pa.googleapis.com",
        "gemini.gstatic.com", "lh3.googleusercontent.com", "play.googleapis.com")
    // Замерные адреса Google — только IPv4 и только IPv6. Их режим не трогает
    // никогда: по ним служба и меряет, как Google видит каждый из адресов.
    val GOOGLE_PROBE = listOf("ipv4.google.com", "ipv6.google.com")

    // Имя пакета берём у сборки, а НЕ строкой.
    //
    // Строка «com.zen.blaster» пережила переименование в com.zen.nitro, и
    // exclude_package стал указывать на несуществующий пакет. Итог: свой же
    // трафик Xray заворачивался обратно в туннель, который от Xray и зависит.
    // Ядро дозванивалось вечно, ноды через Xray выглядели мёртвыми.
    private val SELF_PKG = com.zen.blaster.BuildConfig.APPLICATION_ID
    // «Охотник» (trap/) меряет сеть оператора как есть — в туннель его не пускаем
    // никогда. Нет такого приложения — Android пропуск просто не применит.
    const val TRAP_PKG = "com.zen.trap"

    // ---------------------------------------------------------------- БРОНЯ
    // Защита от того, что оператор ВИДИТ факт туннеля и душит абонента (PDP).
    // Идея: трафик должен выглядеть как обычный HTTPS-сёрфинг, а не как VPN.
    //
    // Браузерный отпечаток TLS — ОДИН НА УСТРОЙСТВО, а не новый каждую сессию.
    //
    // До 3.4 отпечаток менялся при каждом подключении: chrome, firefox, edge,
    // safari вразнобой — чтобы «нельзя было вести по постоянному профилю».
    // Для ТСПУ это работает наоборот. Живой человек ходит с телефона одним
    // браузером; «один абонент → один сервер → четыре разных браузера за
    // вечер» — это и есть аномалия, по которой отличают программу от
    // человека. А safari бывает только на iPhone: на Android он выдаёт сам
    // себя. Поэтому отпечаток выбирается один раз (чаще всего chrome — самый
    // массовый на Android) и дальше не меняется.
    //
    // 10.11.2026 — ВСЕМ «edge». Замер на Xray 26.10.10 (Reality, своё
    // приветствие на локальный приёмник): chrome — 1818 байт, firefox —
    // 1887, safari — 1535 (все с постквантовым ключом X25519MLKEM768 и не
    // влезают в один TCP-пакет), edge и ios — 517 байт без ключа. В тот же
    // день у всех встали VLESS/Reality: линия чистая, наше проверочное
    // приветствие на 228 байт получает ServerHello за 40–80 мс, а Xray с
    // chrome из 25–48 дозвонов открывал 3. «android» Reality не годится
    // вовсе — с ним Xray до сервера не доходит. Отпечаток по-прежнему один на
    // устройство; просто теперь это edge (Edge на Android — обычное дело).
    private val WEIGHTED = listOf("edge")
    fun freshFingerprint(): String = WEIGHTED.random()

    // Отпечатки с постквантовым ключом: приветствие больше пакета.
    val HEAVY_FP = setOf("chrome", "firefox", "safari", "random", "randomized", "")

    // Отпечаток этого устройства. Ставит приложение/служба из Prefs при старте.
    @Volatile var deviceFp: String = ""
    // Тонкая настройка из Prefs.applyTuning(): отказ QUIC на TCP-нодах и стек TUN.
    @Volatile var blockQuic: Boolean = true
    @Volatile var tunStack: String = "auto"

    // Маскировка от ИИ-фильтра, блок рекламы и свои списки маршрутизации —
    // из Prefs.applyTuning (см. там).
    @Volatile var antiMl = true
    @Volatile var adBlock = true
    @Volatile var fakeIp = false
    // Режим DNS как в Karing: direct (мимо туннеля) | proxy (через текущий сервер) | fakeip (домен на сервер).
    @Volatile var dnsMode: String = "proxy"
    // Режим ИИ/Gemini: auto | current | direct | fakeip.
    @Volatile var aiRoute: String = "auto"
    @Volatile var userBlock: List<String> = emptyList()
    @Volatile var userProxy: List<String> = emptyList()
    @Volatile var userDirect: List<String> = emptyList()
    @Volatile var structuredRules: List<RouteRule> = emptyList()

    // Строка списка — домен (по суффиксу) или адрес/подсеть.
    private val CIDR = Regex("^[0-9a-fA-F:.]+(/[0-9]{1,3})?$")
    private fun isCidr(s: String) = CIDR.matches(s) && (s.count { it == '.' } == 3 || s.contains(':'))
    private fun userRule(items: List<String>): JSONObject? {
        val ips = items.filter { isCidr(it) }
            .map { if (it.contains('/')) it else if (it.contains(':')) "$it/128" else "$it/32" }
        val doms = items.filter { !isCidr(it) }.map { it.removePrefix("*.").removePrefix(".").lowercase() }
        if (ips.isEmpty() && doms.isEmpty()) return null
        val r = JSONObject()
        if (doms.isNotEmpty()) r.put("domain_suffix", JSONArray(doms))
        if (ips.isNotEmpty()) r.put("ip_cidr", JSONArray(ips))
        return r
    }

    // Keepalive до сервера: ровно 30/15 с — это метроном, который видно в
    // потоке. С маскировкой — у каждого подъёма свой ритм, как у браузеров.
    fun keepAlive(): Pair<Int, Int> = if (antiMl) (25..55).random() to (10..25).random() else 30 to 15
    fun pickFingerprint(): String = deviceFp.ifEmpty { "edge" }

    // Последний использованный отпечаток — показываем в UI/логе.
    @Volatile var lastFingerprint: String = ""; private set

    fun build(
        n: Node?,
        geoRouting: Boolean,
        ipv6: Boolean,
        vpnEnabled: Boolean,
        dpiEnabled: Boolean,
        geoDir: String? = null,     // каталог с распакованными .srs (из assets)
        armor: Boolean = true,      // «Броня» от детекта туннеля оператором
        viaXray: Boolean = false,   // нода идёт через Xray (XHTTP и пр.)
        proxyMode: Boolean = false, // вместо TUN — локальный SOCKS/HTTP
        frontDomain: String = "",   // режим белых списков: чем прикрываться
        hyDown: Int = 0,            // Hysteria2: заявленная скорость приёма, Мбит/с
        hyUp: Int = 0,              // Hysteria2: заявленная скорость отдачи
        slowLink: Boolean = false,  // узкий мобильный канал: E / H / H+
        bypassApps: Set<String> = emptySet(), // приложения мимо туннеля
        includeApps: Set<String> = emptySet(), // режим белого списка (взаимоисключающ с exclude_package)
        lanProxy: Boolean = false,  // пускать в прокси из локальной сети (раздача на ПК)
        lanUser: String = "",       // имя для входа в этот прокси
        lanPass: String = "",       // пароль; пусто = вход без пароля
        localProxy: Boolean = false, // «TUN + прокси»: рядом с VPN SOCKS5/HTTP на 127.0.0.1
        localUser: String = "",     // логин локального прокси
        localPass: String = "",     // пароль; пусто = без пароля
        dohUrl: String = "https://1.1.1.1/dns-query", // резолвер ВНУТРИ туннеля
        // Резолвер для всего, что идёт МИМО туннеля. Отдельный, потому что
        // требования противоположные: внутри туннеля запрос зашифрован до
        // сервера и годится любой, а снаружи его видит ТСПУ, и тот же
        // Cloudflare там просто рвут.
        directDohUrl: String = "https://9.9.9.9/dns-query",
        // Пускать ли трафик ноды ЧЕРЕЗ ByeDPI. Раньше это включалось само
        // вместе с щитом и делало VPN зависимым от него. Теперь — осознанный
        // выбор человека, по умолчанию выключено.
        chainViaDpi: Boolean = false,
        // ГОНКА ЯДЕР: ноду ведут оба ядра (viaXray обязан быть true), трафик —
        // через селектор «proxy», служба переключает его на того, кто ответил.
        race: Boolean = false,
        xrayFirst: Boolean = true,  // кого ждать первым (селектор до замера)
        // ИИ-выход: ноды, которые Google пускает (см. AI_GOOGLE). Пусто — нет.
        aiExits: List<Node> = emptyList(),
        // Ключи addr:port среди aiExits, которым нужен полный Chrome (PQ Reality).
        aiPqKeys: Set<String> = emptySet()
    ): JSONObject {
        // Включённый IPv6 — это «можно и IPv6», а не «только IPv6». Здесь
        // стояло ipv6_only: DNS отдавал одни AAAA-записи, и каждый сайт без
        // IPv6-адреса (а таких большинство) просто не открывался.
        //
        // Раньше под бронёй IPv6 выключался ПРИНУДИТЕЛЬНО — и переключатель
        // молча ничего не делал (08.12.2026: «куда делись переключатели IPv4/
        // IPv6»). По умолчанию он и так выключен; включил человек — значит,
        // IPv6 ему нужен, и броня это уважает.
        val ds = if (ipv6) "prefer_ipv4" else "ipv4_only"
        val fp = if (armor) pickFingerprint() else ""
        if (armor) lastFingerprint = fp
        val useVpn = vpnEnabled && n != null

        val outbounds = JSONArray()
        if (useVpn && viaXray && race) {
            // ГОНКА ЯДЕР (3.9.9). Оба выхода сразу: свой sing-box (proxy-sb) и
            // SOCKS до Xray (proxy-x). «proxy» — селектор: всё, что шло на
            // «proxy» (маршруты, DNS, замеры), идёт через выбранный. Служба
            // меряет канал через каждого и ставит победителя
            // (ZenVpnService.raceCores). Порт и пароль SOCKS подставит
            // ClashApi.retarget — они выпадают при старте Xray.
            val order = if (xrayFirst) listOf(RACE_XRAY, RACE_BOX) else listOf(RACE_BOX, RACE_XRAY)
            outbounds.put(JSONObject()
                .put("type", "selector").put("tag", "proxy")
                .put("outbounds", JSONArray(order)).put("default", order[0])
                // Смена на победителя рвёт то, что успело открыться через
                // проигравшего: оно висит, а приложение переоткроет его уже
                // через живое ядро.
                .put("interrupt_exist_connections", true))
            outbounds.put(JSONObject()
                .put("type", "socks").put("tag", RACE_XRAY)
                .put("server", "127.0.0.1").put("server_port", 10809)
                .put("inet4_bind_address", "127.0.0.1"))
            outbounds.put(buildOutbound(n!!, ds, chainViaDpi = chainViaDpi, armor = armor, fp = fp,
                frontDomain = frontDomain, hyDown = hyDown, hyUp = hyUp,
                slowLink = slowLink).put("tag", RACE_BOX))
        } else if (useVpn && viaXray) {
            // Ноду поднимает Xray, sing-box просто отдаёт ему трафик через SOCKS.
            outbounds.put(JSONObject()
                .put("type", "socks").put("tag", "proxy")
                .put("server", "127.0.0.1").put("server_port", 10809)
                .put("inet4_bind_address", "127.0.0.1"))
        } else if (useVpn) {
            val built = buildOutbound(n!!, ds, chainViaDpi = chainViaDpi, armor = armor, fp = fp,
                frontDomain = frontDomain, hyDown = hyDown, hyUp = hyUp,
                slowLink = slowLink)
            if (n.type == "Shadowsocks" && n.shadowTlsVersion in 1..3 && n.shadowTlsHost.isNotEmpty()) {
                val stTag = "shadowtls-wrap"
                built.put("detour", stTag)
                built.remove("server"); built.remove("server_port")
                outbounds.put(built)
                outbounds.put(buildShadowTlsWrap(n, stTag, ds, chainViaDpi, armor, fp))
            } else {
                outbounds.put(built)
            }
        }
        // ИИ-выход: свои выходы ai-1..ai-3 и селектор над ними. Только в режиме
        // aiRoute == "auto". Без режима AI_MODE в них не идёт ничего.
        val ai = if (useVpn && !proxyMode && aiRoute == "auto") aiExits.take(3) else emptyList()
        lastAiExits = ai.map { it.name }
        lastAiExitKeys = ai.map { NodeConfig.traitKey(it) }
        val aiPqSet = mutableSetOf<String>()
        ai.forEachIndexed { i, a ->
            val tag = "ai-${i + 1}"
            val needPq = a.pqv.isNotEmpty() || NodeConfig.traitKey(a) in aiPqKeys
            if (needPq) aiPqSet += tag
            outbounds.put(buildOutbound(a, ds, chainViaDpi = false, armor = armor, fp = fp,
                slowLink = slowLink, aiExit = true, forcePq = needPq).put("tag", tag))
        }
        LightHello.pqTags = aiPqSet
        if (ai.isNotEmpty()) outbounds.put(JSONObject()
            .put("type", "selector").put("tag", AI_EXIT)
            .put("outbounds", JSONArray(ai.indices.map { "ai-${it + 1}" }))
            .put("default", "ai-1").put("interrupt_exist_connections", true))
        if (dpiEnabled) {
            // SOCKS до локального ByeDPI.
            outbounds.put(JSONObject()
                .put("type", "socks").put("tag", "dpi-socks")
                .put("server", "127.0.0.1").put("server_port", ByeDpi.PORT)
                .put("inet4_bind_address", "127.0.0.1"))
        }
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))

        // Куда идёт весь трафик по умолчанию.
        val finalTag = when {
            useVpn -> "proxy"
            dpiEnabled -> "dpi-socks"
            else -> "direct"
        }

        // ---- маршрутизация ----
        val rules = JSONArray()
            .put(JSONObject().put("action", "sniff"))
            .put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
        // Свой список «Блокировать» — первым, даже раньше ip_is_private и Google/IPv6.
        val hasStructured = structuredRules.isNotEmpty()
        if (!hasStructured) {
            userRule(userBlock)?.let { rules.put(it.put("action", "reject")) }
        } else {
            structuredRules.filter { it.action == "reject" }.mapNotNull { it.toSingBoxRule() }.forEach { rules.put(it) }
        }
        // Фрагментацию TLS обеспечивает ByeDPI (DPI-щит), поэтому
        // здесь её не дублируем.
        rules.put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))
        // Через туннель — раньше aiRoute=direct и обхода РУ: человек сказал явно.
        if (useVpn && !hasStructured) userRule(userProxy)?.let { rules.put(it.put("outbound", finalTag)) }
        if (hasStructured) {
            structuredRules.filter { it.action != "reject" }.mapNotNull { it.toSingBoxRule() }.forEach { rules.put(it) }
        }
        // Явный выбор маршрута ИИ/Gemini (как в Karing): напрямую мимо туннеля.
        if (useVpn && !proxyMode && aiRoute == "direct")
            rules.put(JSONObject().put("domain_suffix", JSONArray(AI_GOOGLE)).put("outbound", "direct"))
        // GOOGLE ЧЕРЕЗ IPv6 ВЫХОДА — только в режиме ядра GOOGLE6_MODE (см.
        // GOOGLE). Стоит ДО отказа IPv6: приложение, получившее от нашего DNS
        // одни AAAA, идёт по IPv6, и его нельзя отбить. Имя (Fake-IP, прокси)
        // ядро разрешает само в IPv6 (resolve, prefer_ipv6: имени без AAAA
        // хватит и IPv4) и отдаёт ноде адрес. QUIC, который на TCP-ноде
        // отбивается ниже, сюда не берём: Google тут же идёт по TCP — уже
        // через IPv6.
        if (useVpn) {
            rules.put(JSONObject().put("domain", JSONArray().put("ipv4.google.com"))
                .put("action", "resolve").put("server", "remote-dns").put("strategy", "ipv4_only"))
            rules.put(JSONObject().put("domain", JSONArray(GOOGLE_PROBE)).put("outbound", finalTag))
            if (aiRoute == "auto") {
                fun google6() = JSONObject().put("clash_mode", GOOGLE6_MODE)
                    .put("domain_suffix", JSONArray(GOOGLE))
                    .also { if (blockQuic && n != null && !n.quic()) it.put("network", "tcp") }
                rules.put(google6().put("action", "resolve").put("server", "remote-dns")
                    .put("strategy", "prefer_ipv6"))
                rules.put(google6().put("outbound", finalTag))
            }
        }
        // IPv6 ВЫКЛЮЧЕН — ЗНАЧИТ ОТКАЗ СРАЗУ, А НЕ ЧЕРЕЗ НОДУ.
        //
        // Маршрут ::/0 туннель забирает себе намеренно, иначе IPv6 ушёл бы
        // мимо него. Но дальше такие соединения ехали на ноду, у сервера
        // IPv6 нет, и приложение узнавало об этом только по таймауту: в
        // журнале 3.6 — 485 строк «dial tcp6 [2a00:…]: network is
        // unreachable» и «i/o timeout» до адресов Google. Адреса IPv6
        // приложения берут мимо нашего DNS (свой DoH, частный DNS системы).
        // Отказ сразу (RST / ICMP unreachable) — и они без паузы идут по IPv4.
        if (ds == "ipv4_only")
            rules.put(JSONObject().put("ip_version", 6).put("action", "reject"))
        // ИИ-выход (режим AI_MODE): нейросети Google — через ноду, которую Google
        // пускает. После отказа IPv6: выходы ai-* — по IPv4. QUIC на TCP-ноду не
        // берём — он отобьётся ниже, и браузер тут же придёт по TCP.
        if (ai.isNotEmpty()) rules.put(JSONObject().put("clash_mode", AI_MODE)
            .put("domain_suffix", JSONArray(AI_GOOGLE)).put("outbound", AI_EXIT)
            .also { if (blockQuic && ai.any { !it.quic() }) it.put("network", "tcp") })
        if (!hasStructured) userRule(userDirect)?.let { rules.put(it.put("outbound", "direct")) }
        // Защищаем DoT (TCP/853) и DoQ (UDP/853) через туннель, не перебивая userDirect.
        if (useVpn && !proxyMode) {
            rules.put(JSONObject().put("network", "tcp").put("port", 853).put("outbound", finalTag))
            rules.put(JSONObject().put("network", "udp").put("port", 853).put("outbound", finalTag))
        }
        // Гео-правила — ТОЛЬКО из локальных файлов (лежат в assets, распакованы в filesDir).
        // Удалённая загрузка на старте вешала ядро: DNS query loopback / context canceled,
        // потому что чтобы скачать через прокси, нужен DNS, а DNS идёт через прокси.
        val ruleSet = JSONArray()
        var ruRuleSet = emptyList<String>()
        if ((geoRouting || adBlock) && geoDir != null) {
            val have = mutableListOf<String>()
            for (tag in listOf("geosite-ru", "geoip-ru", "geosite-ads")) {
                val f = java.io.File(geoDir, "$tag.srs")
                if (!f.exists() || f.length() < 100) continue
                have.add(tag)
                ruleSet.put(JSONObject().put("type", "local").put("tag", tag)
                    .put("format", "binary").put("path", f.absolutePath))
            }
            ruRuleSet = have.filter { it == "geosite-ru" || it == "geoip-ru" }
            // Блок рекламы ставим раньше RU-обхода, иначе реклама на РУ-сайтах не режется.
            if (adBlock && have.contains("geosite-ads"))
                rules.put(JSONObject().put("rule_set", JSONArray().put("geosite-ads")).put("action", "reject"))
        }
        // РАНЬШЕ РУ-домены уходили мимо туннеля ВСЕГДА, даже с выключенной
        // гео-маршрутизацией — из-за этого сайты видели настоящий IP и страну.
        // Теперь это делается только по явному согласию (переключатель в
        // настройках), иначе весь трафик идёт в туннель без исключений.
        if (geoRouting)
            rules.put(JSONObject().put("domain_suffix", JSONArray(RU)).put("outbound", "direct"))
        if (geoRouting && ruRuleSet.isNotEmpty())
            rules.put(JSONObject().put("rule_set", JSONArray(ruRuleSet)).put("outbound", "direct"))

        // QUIC — ОТКАЗ СРАЗУ, ЕСЛИ НОДА НА TCP.
        //
        // 10.11.2026, Tele2, XHTTP «AI🤖», разбор соединений: «udp
        // 142.250.130.138:443 · ↑44,3 КБ ↓0 Б» 63 секунды. YouTube и всё от
        // Google сначала стучатся по QUIC (UDP/443); через VLESS поверх TCP
        // ответа нет, и приложение ждёт, вместо того чтобы уйти на обычный
        // HTTPS. Отсюда «через VLESS и Reality не грузит, выручает только
        // Hysteria» — у неё сам транспорт QUIC. Отказ (ICMP «недоступно») — и
        // приложение без паузы идёт по TCP. Так же делают Happ и v2rayNG
        // («блокировать QUIC»). Российское напрямую — выше, его не трогает.
        if (blockQuic && useVpn && n != null && !n.quic())
            rules.put(JSONObject().put("network", "udp").put("port", 443).put("action", "reject"))

        val route = JSONObject()
            .put("rules", rules)
            .put("final", finalTag)
            .put("auto_detect_interface", true)
            // Чем ядро разрешает имена для прямых выходов. В 1.14 без этого
            // поля конфиг с несколькими DNS-серверами не стартует.
            .put("default_domain_resolver", JSONObject()
                .put("server", SingBoxCompat.BOOT).put("strategy", ds))
        if (ruleSet.length() > 0) route.put("rule_set", ruleSet)

        // ---- DNS ----
        // DNS НИКОГДА не гоним через ByeDPI: он десинхронизирует TLS и ломает
        // само DoH-соединение → getaddrinfo падает, ничего не грузится.
        // В режиме «только DPI» резолвим напрямую.
        //
        // Адрес резолвера приходит снаружи: он выбирается человеком. Зашивать
        // один было ошибкой — в день, когда оператор прикрыл Cloudflare,
        // приложение осталось вообще без DNS.
        val dnsDetour = if (useVpn) "proxy" else "direct"
        // Без VPN (режим «только DPI-щит») основной резолвер тоже идёт мимо
        // туннеля — туннеля просто нет. Здесь стоял тот же адрес, что и для
        // туннеля, и при «Авто» это был 1.1.1.1 напрямую: ровно то, что ТСПУ
        // режет первым. В режиме щита без VPN имена не разрешались вовсе.
        val mainDns = if (useVpn) {
            if (DnsChoice.isUnsafeForeignDnsUrl(dohUrl)) DnsChoice.LIST[DnsChoice.PREFERRED].url else dohUrl
        } else directDohUrl
        val dnsRules = JSONArray()
        // Домен самого VPN-сервера резолвим МИМО прокси — иначе замкнутый круг:
        // чтобы поднять прокси, нужен DNS, а DNS ходит через этот же прокси.
        // (Обычно сюда даже не доходит: адрес сервера подставляется уже
        // разрешённым — см. ZenVpnService.preresolve.)
        if (n != null && n.addr.isNotEmpty() && !isIpLiteral(n.addr))
            dnsRules.put(JSONObject().put("domain", JSONArray().put(n.addr)).put("server", "boot-dns"))
        // РОССИЙСКИЕ ДОМЕНЫ ПРИ ОБХОДЕ РУ — ЧЕРЕЗ ЯНДЕКС.
        //
        // Трафик к ним идёт мимо туннеля, с настоящим адресом, — человек сам
        // так захотел, чтобы банк и госуслуги видели обычное подключение. Для
        // таких адресов нужен резолвер, который отдаёт РОССИЙСКИЕ узлы CDN:
        // заграничный (Quad9, Cloudflare) честно отвечает адресом ближайшего
        // к себе узла — в Европе, и VK с Яндексом грузятся через полмира.
        // Яндекс внутри России, его DoH не режут, а сертификат у него выписан
        // прямо на адрес 77.88.8.8 — петли с разрешением имени нет.
        //
        // Видит он при этом ровно то, что и так видно: эти сайты открываются
        // напрямую, без туннеля.
        // Свой «Блокировать» — отбиваем уже на DNS: приложение не ждёт соединения.
        if (hasStructured) {
            structuredRules.mapNotNull { it.toSingBoxDnsRule() }.forEach { dnsRules.put(it) }
        } else {
            userRule(userBlock)?.optJSONArray("domain_suffix")?.let {
                dnsRules.put(JSONObject().put("domain_suffix", it).put("action", "reject")) }
            if (useVpn) userRule(userProxy)?.optJSONArray("domain_suffix")?.let {
                dnsRules.put(JSONObject().put("domain_suffix", it).put("server", "remote-dns")) }
        }
        // Что идёт МИМО туннеля, то и разрешаем мимо него — Яндексом напрямую.
        // Иначе имя разрешал DNS за туннелем (выход за границей) и отдавал
        // заграничный узел CDN, а соединение потом шло к нему из России
        // напрямую — медленно (19.11.2026: userapi.com, mycdn.me у VK).
        val directDoms = (userRule(userDirect)?.optJSONArray("domain_suffix")?.let { a ->
            (0 until a.length()).map { a.getString(it) } } ?: emptyList()) +
            (if (geoRouting) RU else emptyList())
        if (directDoms.isNotEmpty())
            dnsRules.put(JSONObject().put("domain_suffix", JSONArray(directDoms.distinct())).put("server", "ru-dns"))
        if (geoRouting && ruleSet.toString().contains("\"geosite-ru\""))
            dnsRules.put(JSONObject().put("rule_set", JSONArray().put("geosite-ru")).put("server", "ru-dns"))

        val servers = JSONArray()
            .put(SingBoxCompat.dnsServer("remote-dns", mainDns, dnsDetour))
            // Раньше здесь стоял обычный UDP-резолвер (77.88.8.8) мимо
            // туннеля: оператор читал ВСЕ такие запросы открытым текстом,
            // включая имя VPN-сервера, а резолвер видел настоящий IP и
            // страну. Теперь даже прямой резолв идёт по DoH.
            // Мимо туннеля — только живучий резолвер. Здесь тоже стоял
            // адрес для туннеля, и при «Авто» имя самого VPN-сервера
            // разрешалось прямым DoH к Cloudflare.
            .put(SingBoxCompat.dnsServer(SingBoxCompat.BOOT, directDohUrl, null))
            // Если человек выбрал системный резолвер — значит у него в этот
            // день режут DoH, и Яндекс по DoH тоже может не пройти. Тогда
            // и российские имена спрашиваем у оператора: свои сайты он не
            // блокирует, а ответит быстро и с российскими узлами CDN.
            .put(SingBoxCompat.dnsServer("ru-dns",
                if (directDohUrl == "local") "local" else RU_DNS, null))
        // БЫСТРЫЙ DNS — FAKE-IP (24.11.2026), по выбору человека (по умолчанию выкл.:
        // на замере с популярными сайтами выигрыша не дал — см. Prefs.fakeIp).
        //
        // Замер на телефоне: каждое новое имя ждало DNS через туннель ~180 мс
        // (123–263), и только потом начиналось соединение — до первого байта
        // в среднем 690 мс. Страница — это десятки имён. Fake-IP отвечает
        // приложению сразу подставным адресом из 198.18.0.0/15, ядро помнит,
        // какому имени он выдан, и отдаёт серверу ИМЯ — тот разрешает его у
        // себя, на выходе (и CDN выбирается по стране выхода, а не по
        // резолверу). Так делают Clash/mihomo в режиме fake-ip.
        //   • Только то, что идёт ЧЕРЕЗ туннель: российское, «напрямую»,
        //     блок и имя самого сервера — правила выше, с настоящими адресами.
        //   • Только A-записи: подставной IPv6 (fc00::/18) попал бы в «частные»
        //     адреса и ушёл бы напрямую.
        //   • TTL 1 с: после выключения VPN подставной адрес в кешах не живёт.
        //   • Локальные имена (.local, .lan…) — системному резолверу.
        //   • Карта «адрес → имя» хранится в cache_file: переподключение её не
        //     теряет, и долгие соединения приложений не рвутся «не знаю адреса».
        // 26.11: локальные имена — системному резолверу ВСЕГДА (split-DNS, п. 2.4
        // спецификации): раньше .local/.lan уходили в туннель и не разрешались.
        // Сервер подставных адресов и их карта (cache_file) — тоже всегда, а
        // выдаём новые подставные только при включённом Fake-IP: 25.11, через сутки
        // после выключения, Telegram и Facebook ещё стучались на запомненные
        // 198.18.x, и ядро без карты рвало их («missing fakeip record»).
        val useFakeIp = fakeIp || dnsMode == "fakeip"
        val tunDns = useVpn && !proxyMode
        if (tunDns) {
            // Google через IPv6 выхода (режим GOOGLE6_MODE): на имена Google
            // приложению — подставной IPv4 (Fake-IP, при любом выборе человека).
            // Ядро по нему узнаёт ИМЯ, и правило resolve в маршруте берёт IPv6
            // выхода, а у кого его нет — IPv4. 09.12.2026 вариант «только
            // AAAA» оставил бы без адреса имена без IPv6: gemini.google,
            // ipv4.google.com (эмулятор: «no such host»). А приложение,
            // получившее настоящий IPv4, ушло бы мимо режима — resolve
            // работает только с именем.
            if (aiRoute == "auto") dnsRules.put(JSONObject().put("clash_mode", GOOGLE6_MODE)
                .put("domain_suffix", JSONArray(GOOGLE)).put("query_type", JSONArray().put("A"))
                .put("server", "fakeip").put("rewrite_ttl", 1))
            if ((ai.isNotEmpty() && useFakeIp) || aiRoute == "fakeip") dnsRules.put(JSONObject().put("domain_suffix", JSONArray(AI_GOOGLE))
                .put("query_type", JSONArray().put("A"))
                .put("server", "fakeip").put("rewrite_ttl", 1))
            if (aiRoute == "direct") dnsRules.put(JSONObject().put("domain_suffix", JSONArray(AI_GOOGLE))
                .put("server", if (directDohUrl == "local") "local" else SingBoxCompat.BOOT))
            if (ds == "ipv4_only")
                dnsRules.put(JSONObject().put("query_type", JSONArray().put("AAAA"))
                    .put("action", "predefined").put("rcode", "NOERROR"))
            dnsRules.put(JSONObject().put("domain_suffix",
                JSONArray(listOf(".local", ".lan", ".home.arpa", ".internal", ".localdomain", ".ts.net")))
                .put("server", SingBoxCompat.SYS))
            if (useFakeIp) dnsRules.put(JSONObject().put("query_type", JSONArray().put("A"))
                .put("server", "fakeip").put("rewrite_ttl", 1))
            servers.put(JSONObject().put("tag", "fakeip").put("type", "fakeip")
                .put("inet4_range", "198.18.0.0/15").put("inet6_range", "fc00::/18"))
            if (!servers.toString().contains("\"${SingBoxCompat.SYS}\""))
                servers.put(JSONObject().put("tag", SingBoxCompat.SYS).put("type", "local"))
        } else if (ds == "ipv4_only") {
            dnsRules.put(JSONObject().put("query_type", JSONArray().put("AAAA"))
                .put("action", "predefined").put("rcode", "NOERROR"))
        }
        if (SingBoxCompat.needsSys(servers) && !servers.toString().contains("\"tag\":\"${SingBoxCompat.SYS}\""))
            servers.put(JSONObject().put("tag", SingBoxCompat.SYS).put("type", "local"))
        val dns = JSONObject()
            .put("servers", servers)
            .put("rules", dnsRules)
            .put("final", if (dnsMode == "direct" && !useFakeIp) SingBoxCompat.BOOT else "remote-dns")
            .put("strategy", ds)

        // ---- TUN ----
        val tun = JSONObject()
            .put("type", "tun")
            .put("tag", "tun-in")
            .put("address", JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
            .put("auto_route", true)
            .put("strict_route", true)
            .put("stack", "system")
            // MTU 9000 при физическом канале 1500 (LTE) = крупные пакеты дропаются:
            // соединение устанавливается, а данные встают. 1420 безопасно для мобильных.
            //
            // НО ДЛЯ QUIC-НОД 1420 ВРЕДЕН. У Hysteria2 и TUIC внутренний UDP
            // едет внутри QUIC-датаграммы, полезная часть которой около 1150
            // байт. Всё, что длиннее, ядро режет своим фрагментатором — а
            // датаграммы QUIC не переспрашиваются: потеря одного куска убивает
            // весь пакет целиком. При обычных для сотовой связи потерях это
            // выносит внутренний HTTP/3, и получается знакомая по журналу
            // картина «канал есть, а YouTube не отвечает»: TCP-сайты живы,
            // видео мертво. Даём такому туннелю меньше — но не меньше 1280.
            //
            // 1280 — это НЕ круглое число из головы, а жёсткий минимум IPv6.
            // Ниже него интерфейс с адресом fdfe:… настроить нельзя в
            // принципе: проверено живым тестом 6 сентября 2026 — при 1200
            // ядро падало сразу на «configure tun interface: Cannot set
            // address», туннель не поднимался вовсе.
            .put("mtu", if (n != null && (n.type == "Hysteria2" || n.type == "TUIC")) 1280 else 1420)
        // Себя исключаем из туннеля ТОЛЬКО когда рядом крутится свой прокси:
        // сокеты ByeDPI и процесса Xray никем не защищены, и без исключения
        // получится петля (ByeDPI → TUN → ByeDPI).
        //
        // Когда таких прокси нет, исключение вредно: собственный трафик
        // приложения (подписки, DoH, пинги нод) уходил бы мимо туннеля с
        // настоящим IP. Ядро sing-box своим сокетам делает protect() само,
        // так что петли не будет.
        //
        // РАЗДЕЛЬНОЕ ТУННЕЛИРОВАНИЕ живёт здесь же. Приложения из bypassApps
        // в туннель не заходят вовсе: банк или госуслуги видят настоящий адрес
        // и настоящую активную сеть, будто клиент выключен. Список и SELF_PKG
        // ОБЪЕДИНЯЕМ — раньше здесь стояла перезапись, и включённый DPI-щит
        // молча выкинул бы весь пользовательский выбор.
        val allowList = includeApps.filter { it != SELF_PKG && it != TRAP_PKG }.toSet()
        val exclude = LinkedHashSet<String>()
        if (allowList.isNotEmpty()) {
            val arr = JSONArray()
            allowList.forEach { arr.put(it) }
            tun.put("include_package", arr)
        } else {
            if (dpiEnabled || viaXray) exclude.add(SELF_PKG)
            exclude.addAll(bypassApps)
            exclude.add(TRAP_PKG)
            if (exclude.isNotEmpty()) {
                val arr = JSONArray()
                exclude.forEach { arr.put(it) }
                tun.put("exclude_package", arr)
            }
        }
        val selfExcluded = (allowList.isNotEmpty()) || (SELF_PKG in exclude)
        when (tunStack) {
            // system и mixed принимают TCP нашим сокетом — когда мы вне туннеля
            // (Xray, ByeDPI), так TCP не идёт вовсе (см. выше). Там — всегда gvisor.
            "gvisor" -> tun.put("stack", "gvisor")
            "system", "mixed" -> tun.put("stack", if (selfExcluded) "gvisor" else tunStack)
            else -> if (selfExcluded) tun.put("stack", "gvisor")
        }

        // ---- входы ----
        //
        // РАЗДАЧА НА КОМПЬЮТЕР. Android не пускает трафик раздачи (USB-модем,
        // точка доступа) в туннель: пакеты чужих устройств пересылает ядро
        // системы, а VPN-правила применяются по владельцу сокета, которого у
        // такого трафика нет. Без root это не обойти — и это ровно та причина,
        // по которой «раздача через VPN» криво работает у всех.
        //
        // Работающий путь — не маршрут, а ПРОКСИ: поднимаем тот же смешанный
        // вход (SOCKS5 + HTTP) на 0.0.0.0 РЯДОМ с туннелем. Компьютер
        // прописывает адрес телефона, его трафик попадает прямо в ядро и
        // уходит в туннель. Телефон при этом продолжает работать через TUN,
        // а компьютер сам решает, идти через туннель или напрямую, — «с VPN
        // или без» без единой перенастройки телефона.
        val inbounds = JSONArray()
        val mixed = JSONObject()
            .put("type", "mixed").put("tag", "mixed-in")
            .put("listen", if (lanProxy) "0.0.0.0" else "127.0.0.1")
            .put("listen_port", Prefs.PROXY_PORT)
        // Открытый прокси на 0.0.0.0 — это открытый ретранслятор: в общей
        // сети им воспользуется кто угодно, и наружу это будет выглядеть как
        // наш трафик. Поэтому пароль, а не «ну ладно».
        // На 127.0.0.1 — свой логин (Prefs.localAuth): локальный прокси видят
        // все приложения телефона, и без пароля любое узнает через него адрес
        // выхода. Один вход на порт — раздача на ПК покрывает и локальный.
        // Без своего пароля — как раньше: пароль раздачи, если он есть.
        val (pu, pp) = if (lanProxy) lanUser.ifEmpty { "zen" } to lanPass
                       else localUser to localPass
        if (lanProxy && pp.isEmpty()) {
            // Запрещаем открытый ретранслятор 0.0.0.0 без пароля.
            throw IllegalArgumentException("Раздача на компьютер требует непустой пароль (lanPass)")
        }
        if (pp.isNotEmpty())
            mixed.put("users", JSONArray().put(JSONObject().put("username", pu).put("password", pp)))

        if (proxyMode) inbounds.put(mixed)
        else {
            inbounds.put(tun)
            if (lanProxy || localProxy) inbounds.put(mixed)
        }

        // СЛУЖЕБНЫЙ ВХОД ДЛЯ САМОГО ПРИЛОЖЕНИЯ.
        //
        // Приложение исключено из туннеля (иначе ядро заворачивало бы свой же
        // трафик в туннель, который от него зависит). Из-за этого любой его
        // запрос уходит мимо VPN и показывает домашний адрес — узнать, где мы
        // на самом деле вышли, было нечем. Через этот вход приложение ходит
        // тем же путём, что и весь телефон, и получает честный ответ.
        //
        // Только 127.0.0.1: снаружи и даже из локальной сети он недоступен.
        inbounds.put(JSONObject()
            .put("type", "mixed").put("tag", "probe-in")
            .put("listen", "127.0.0.1")
            .put("listen_port", LocalProbe.port))

        return JSONObject()
            .put("log", JSONObject().put("level", "info").put("timestamp", true))
            .put("dns", dns)
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put("route", route)
            // Порт управляющего интерфейса ядра здесь только «по умолчанию»:
            // перед самым стартом он заменяется на свободный (см. ClashApi).
            // Конфиг живёт долго — сохраняется для переподключений, — а номер
            // порта верен лишь на момент подъёма.
            .put("experimental", JSONObject().put("clash_api",
                JSONObject().put("external_controller", "127.0.0.1:${ClashApi.port}"))
                .also { e -> if (useVpn && !proxyMode) e.put("cache_file", JSONObject()
                    .put("enabled", true).put("path", "fakeip.db").put("store_fakeip", true)) })
    }

    private fun isIpLiteral(s: String): Boolean = Resolver.isIpLiteral(s)

    // ---------------------------------------------------- БЕЛЫЕ СПИСКИ
    //
    //  Когда провайдер рубит всё, кроме перечня разрешённых сайтов, наружу
    //  проходит только то, что ВЫГЛЯДИТ походом на разрешённый домен. Имя
    //  сайта DPI берёт из поля SNI в открытой части TLS-приветствия — его и
    //  подменяем, продолжая соединяться с настоящим IP сервера.
    //
    //  Работает не со всем и врать тут нельзя:
    //   • Reality — НЕ подменяем. Там SNI жёстко связан с настройкой сервера,
    //     подмена ломает рукопожатие. Reality и без того маскируется под чужой
    //     сайт, так что смысла нет.
    //   • Обычный TLS — сервер предъявит сертификат на своё имя, оно не сойдётся
    //     с подставленным. Поэтому вместе с подменой включаем insecure:
    //     шифрование остаётся, проверка имени отключается.
    //   • WS/XHTTP через CDN — самый рабочий случай: подменяются и SNI, и Host.
    private fun frontable(n: Node, frontDomain: String) =
        frontDomain.isNotEmpty() && n.frontable()

    // ------------------------------------------- АВАРИЙНЫЙ ПРОФИЛЬ
    //
    //  Для нод из белосписочного арсенала всё выкручено в надёжность, а не в
    //  скорость и не в изящество. Логика простая: под белым списком у нас один
    //  выстрел, и соединение обязано выглядеть максимально скучно.
    //
    //   • отпечаток ВСЕГДА chrome — под пристальным разбором редкий отпечаток
    //     это минус, а не плюс; «Броня» со случайным отпечатком тут вредна;
    //   • ALPN принудительно h2: в аварийном режиме QUIC/h3 режут первым делом,
    //     а обычный TLS на 443 живёт дольше всех;
    //   • только IPv4 — по IPv6 такие сети обычно вообще не пускают;
    //   • никакой цепочки через ByeDPI: он корёжит то самое приветствие,
    //     которое мы старательно делаем похожим на обычный сайт;
    //   • проверка имени в сертификате снята — иначе подменённое имя не пройдёт.
    private fun hardenTls(tls: JSONObject, allowInsecure: Boolean) {
        tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", "chrome"))
        tls.put("alpn", JSONArray().put("h2").put("http/1.1"))
        if (allowInsecure) tls.put("insecure", true)
    }

    private fun applyEch(tls: JSONObject, n: Node) {
        val cfg = n.echConfig.trim()
        val q = n.echQueryServer.trim()
        if (cfg.isEmpty() && q.isEmpty()) return
        val ech = JSONObject().put("enabled", true)
        if (cfg.isNotEmpty()) {
            val lines = if (cfg.contains("BEGIN ECH CONFIGS")) cfg.lines()
                else listOf("-----BEGIN ECH CONFIGS-----", cfg, "-----END ECH CONFIGS-----")
            ech.put("config", JSONArray(lines))
        } else {
            ech.put("query_server_name", q)
        }
        tls.put("ech", ech)
    }

    private fun buildShadowTlsWrap(
        n: Node,
        tag: String,
        ds: String,
        chainViaDpi: Boolean,
        armor: Boolean,
        fp: String,
    ): JSONObject {
        val ver = n.shadowTlsVersion.coerceIn(1, 3)
        val useFp = if (armor && fp.isNotEmpty()) fp else n.fp.ifEmpty { "edge" }
        val o = JSONObject()
            .put("type", "shadowtls")
            .put("tag", tag)
            .put("server", n.addr)
            .put("server_port", n.port)
            .put("version", ver)
            .put("domain_resolver", JSONObject().put("server", SingBoxCompat.BOOT).put("strategy", ds))
            .put("tls", JSONObject()
                .put("enabled", true)
                .put("server_name", n.shadowTlsHost)
                .put("utls", JSONObject().put("enabled", true).put("fingerprint", useFp)))
        if (ver >= 2 && n.shadowTlsPassword.isNotEmpty()) o.put("password", n.shadowTlsPassword)
        if (chainViaDpi && !n.wl) o.put("detour", "dpi-socks")
        return o
    }

    internal fun buildOutboundPublic(
        n: Node,
        ds: String,
        chainViaDpi: Boolean,
        armor: Boolean,
        fp: String,
    ): JSONObject = buildOutbound(n, ds, chainViaDpi, armor, fp)

    fun buildChain(
        chain: ChainProfile,
        nodesByKey: Map<String, Node>,
        geoRouting: Boolean,
        ipv6: Boolean,
        geoDir: String? = null,
        armor: Boolean = true,
        dpiEnabled: Boolean = false,
        chainViaDpi: Boolean = false,
        dohUrl: String = "https://1.1.1.1/dns-query",
        directDohUrl: String = "https://9.9.9.9/dns-query",
    ): JSONObject {
        val check = Chains.validate(chain, nodesByKey)
        require(check.ok) { check.error }
        val base = build(check.hops.last(), geoRouting, ipv6, true, dpiEnabled, geoDir, armor,
            dohUrl = dohUrl, directDohUrl = directDohUrl, chainViaDpi = false)
        val ds = if (ipv6) "prefer_ipv4" else "ipv4_only"
        val fp = if (armor) pickFingerprint() else ""
        val chainOuts = Chains.buildOutbounds(check.hops, ds, chainViaDpi && dpiEnabled, armor, fp) { n, d, dpi, a, f ->
            buildOutbound(n, d, dpi, a, f)
        }
        val oldOuts = base.getJSONArray("outbounds")
        for (i in 0 until oldOuts.length()) {
            val o = oldOuts.getJSONObject(i)
            if (o.optString("tag") != "proxy") chainOuts.put(o)
        }
        base.put("outbounds", chainOuts)
        return base
    }

    fun buildAutoSelector(
        profile: AutoSelectorProfile,
        members: List<Node>,
        geoRouting: Boolean,
        ipv6: Boolean,
        geoDir: String? = null,
        armor: Boolean = true,
        dohUrl: String = "https://1.1.1.1/dns-query",
        directDohUrl: String = "https://9.9.9.9/dns-query",
    ): JSONObject {
        require(members.isNotEmpty()) { "AutoSelector «${profile.name}»: нет подходящих узлов" }
        val base = build(members.first(), geoRouting, ipv6, true, false, geoDir, armor,
            dohUrl = dohUrl, directDohUrl = directDohUrl)
        val ds = if (ipv6) "prefer_ipv4" else "ipv4_only"
        val fp = if (armor) pickFingerprint() else ""
        val selOuts = AutoSelector.buildOutbounds(profile, members, ds, armor, fp) { n, d, dpi, a, f ->
            buildOutbound(n, d, dpi, a, f)
        }
        val oldOuts = base.getJSONArray("outbounds")
        for (i in 0 until oldOuts.length()) {
            val o = oldOuts.getJSONObject(i)
            if (o.optString("tag") != "proxy") selOuts.put(o)
        }
        base.put("outbounds", selOuts)
        return base
    }

    private fun buildOutbound(n: Node, ds: String, chainViaDpi: Boolean,
                              armor: Boolean = false, fp: String = "",
                              frontDomain: String = "",
                              hyDown: Int = 0, hyUp: Int = 0,
                              slowLink: Boolean = false,
                              aiExit: Boolean = false,
                              forcePq: Boolean = false): JSONObject {
        val out = JSONObject().put("tag", "proxy").put("server", n.addr).put("server_port", n.port)
        // KEEPALIVE ДО СЕРВЕРА: 30 с простоя, дальше каждые 15 с. У sing-box
        // по умолчанию 5 минут — а NAT оператора забывает простаивающее
        // TCP-соединение раньше, и оно умирает молча: мессенджер не получает
        // пуш, замер «молчит», туннель рвут. Так держат клиенты вроде INCY.
        if (n.type != "Hysteria2" && n.type != "TUIC")
            keepAlive().let { (i, v) -> out.put("tcp_keep_alive", "${i}s").put("tcp_keep_alive_interval", "${v}s") }
        // Цепочка через DPI — только для TCP-протоколов (Hy2/TUIC — QUIC/UDP, им TCP-SOCKS ломает связь).
        // Аварийные ноды через ByeDPI не пускаем НИКОГДА: он корёжит приветствие,
        // которое мы как раз делаем похожим на обычный поход на сайт.
        val isUdp = n.type == "Hysteria2" || n.type == "Hysteria" || n.type == "TUIC" || n.type == "WireGuard"
        if (chainViaDpi && !isUdp && !n.wl) out.put("detour", "dpi-socks")
        // В аварийном режиме только IPv4: по IPv6 такие сети обычно не пускают.
        // Имя сервера обычно приходит уже адресом (ZenVpnService.preresolve),
        // резолвер — на случай, когда заранее разрешить не вышло.
        out.put("domain_resolver", JSONObject().put("server", SingBoxCompat.BOOT)
            .put("strategy", if (n.wl) "ipv4_only" else ds))

        when (n.type) {
            // VLESS и VMess разбираются ОДНОЙ веткой намеренно: у них общий
            // TLS, общие транспорты и общая маскировка — расходятся они
            // только в двух строках ниже. Дублировать ради этого полсотни
            // строк значит завести второй экземпляр всех будущих правок.
            "VLESS", "VMess" -> {
                if (n.type == "VMess")
                    out.put("type", "vmess").put("uuid", n.uuid)
                        .put("alter_id", n.alterId)
                        // Способ шифрования полезной нагрузки. «auto» ядро
                        // выбирает само и это верно почти всегда.
                        .put("security", n.encryption.ifEmpty { "auto" })
                else
                    out.put("type", "vless").put("uuid", n.uuid)
                if (n.security != "none") {
                    // Под бронёй отпечаток случайный (меняется каждую сессию),
                    // иначе — из подписки или chrome по умолчанию.
                    val useFp = (if (armor && fp.isNotEmpty()) fp else n.fp.ifEmpty { "edge" })
                        // «android» (OkHttp, Android 11) не умеет TLS 1.3 — Reality с ним не встанет.
                        .let { if (n.pbk.isNotEmpty() && it == "android") "edge" else it }
                        // Сервер REALITY ≥ 26.9 пускает только с постквантовым ключом (LightHello.pqNow, mldsa65Verify или forcePq для ai-*).
                        .let { if (n.pbk.isNotEmpty() && (LightHello.pqNow || n.pqv.isNotEmpty() || forcePq)) "chrome" else it }
                    val front = frontable(n, frontDomain)
                    val sni = if (front) frontDomain
                              else n.sni.ifEmpty { if (n.host.isNotEmpty()) n.host else n.addr }
                    val tls = JSONObject().put("enabled", true)
                        .put("server_name", sni)
                        .put("utls", JSONObject().put("enabled", true).put("fingerprint", useFp))
                    if (n.pbk.isNotEmpty())
                        tls.put("reality", JSONObject().put("enabled", true)
                            .put("public_key", n.pbk).put("short_id", n.sid))
                    if (n.alpn.isNotEmpty()) tls.put("alpn", JSONArray(n.alpn.split(",")))
                    applyEch(tls, n)
                    // Имя в сертификате теперь заведомо не совпадёт с подставленным.
                    if (front || n.insecure) tls.put("insecure", true)
                    // Аварийная нода — поверх всего кладём консервативный профиль.
                    if (n.wl) hardenTls(tls, allowInsecure = front || n.insecure)
                    out.put("tls", tls)
                }
                if (n.type == "VLESS" && n.flow.isNotEmpty()) out.put("flow", n.flow)
                if (n.transport.isNotEmpty() && n.transport != "tcp") {
                    // XHTTP/mKCP сюда не доходят — их забирает Xray (см. XrayEngine).
                    // Имена транспортов в sing-box: http, ws, grpc, httpupgrade, quic.
                    val kind = when (n.transport.lowercase()) {
                        "h2", "http" -> "http"
                        else -> n.transport.lowercase()
                    }
                    val t = JSONObject().put("type", kind)
                    // В режиме белых списков заголовок Host тоже должен называть
                    // разрешённый домен — DPI смотрит и туда.
                    val hostHdr = if (frontable(n, frontDomain)) frontDomain else n.host
                    when (kind) {
                        "ws", "httpupgrade" -> {
                            t.put("path", n.path.ifEmpty { "/" })
                            if (hostHdr.isNotEmpty()) t.put("headers", JSONObject().put("Host", hostHdr))
                        }
                        "http" -> {
                            t.put("path", n.path.ifEmpty { "/" })
                            if (hostHdr.isNotEmpty()) t.put("host", JSONArray().put(hostHdr))
                        }
                        "grpc" -> t.put("service_name", n.serviceName.ifEmpty { n.path })
                    }
                    out.put("transport", t)
                }
                // Мультиплекс здесь включать НЕЛЬЗЯ: он работает, только если его
                // включили и на сервере. Подписки об этом ничего не сообщают, а
                // большинство VLESS+Reality серверов mux не держат — соединение
                // устанавливалось и тут же рвалось. Именно так «глючила» часть нод.
                // xudp маскирует UDP внутри соединения (иначе UDP-паттерн палится).
                if (armor) out.put("packet_encoding", "xudp")
            }
            "Hysteria2" -> {
                out.put("type", "hysteria2").put("password", n.auth)
                out.put("tls", JSONObject().put("enabled", true)
                    .put("server_name", n.sni.ifEmpty { n.addr })
                    .apply {
                        if (n.insecure) put("insecure", true)
                        // ALPN у Hysteria2 обычно h3; если панель прислала своё —
                        // ставим ровно его, сервер сверяет.
                        if (n.alpn.isNotEmpty()) put("alpn", JSONArray(n.alpn.split(",")))
                    })
                if (n.obfs.isNotEmpty())
                    out.put("obfs", JSONObject().put("type", n.obfs).put("password", n.obfsPw))
                // КОЛЬЧУГА ПРОТИВ РЕЗКИ UDP (06.12.2026) — смена потока ВСЕГДА,
                // даже если у ноды один порт.
                //
                // ТСПУ режет UDP не «вообще», а поток: заблокированная
                // четвёрка «наш IP:порт → сервер IP:порт» молчит 420 с, на любых
                // портах (FOCI 2026, net4people #654), а свежий поток к тому же
                // серверу проходит. Журнал 01–06.12: «UDP до Bypass-hy2-AT
                // режут» 17 раз, и через секунду-другую канал оживал сам.
                //
                // sing-box на каждом прыжке открывает НОВЫЙ сокет (sing-quic
                // hysteria/hop.go: dialFunc → новый исходный порт), старый
                // дослушивает хвост — разрыва пути нет. Раньше прыгали только
                // ноды с диапазоном портов от провайдера; теперь одиночный порт
                // идёт как диапазон «p:p» — сервер тот же, исходный порт новый,
                // для ТСПУ это новая четвёрка. Проверено 06.12 на ПК: сервер
                // sing-box 1.14.6 и оригинальный hysteria 2.10, прыжок каждые
                // 5 с, 6 МБ за 20 с — файл цел, пять исходных портов.
                //
                // Интервал случайный (10–25 с): ровный шаг — тоже примета. На
                // медленной сети первые пакеты после прыжка дороже — реже.
                // Для вспомогательного ИИ-выхода (ai-*) на одиночном порту оставляем
                // чистый server_port: часть серверов Hysteria2 (напр. #Обход-hysteria-AT)
                // в sing-box молчит при server_ports ["443:443"] + hop_interval.
                if (aiExit && n.hopPorts.isBlank()) {
                    out.put("server_port", n.port)
                } else {
                    val ranges = n.hopPorts.split(",").mapNotNull { r ->
                        val t = r.trim()
                        when {
                            t.contains('-') -> {
                                val a = t.substringBefore('-').trim().toIntOrNull()
                                val b = t.substringAfter('-').trim().toIntOrNull()
                                if (a != null && b != null) "$a:$b" else null
                            }
                            t.toIntOrNull() != null -> "$t:$t"
                            else -> null
                        }
                    }.ifEmpty { listOf("${n.port}:${n.port}") }
                    // server_port и server_ports вместе ядро не принимает.
                    out.remove("server_port")
                    out.put("server_ports", JSONArray(ranges))
                    out.put("hop_interval", if (slowLink) "40s" else "10s")
                    out.put("hop_interval_max", if (slowLink) "90s" else "25s")
                }
                // Заявленные скорости переключают Hysteria2 с BBR на Brutal:
                // ядро держит темп, а не сбрасывает его на каждой потере пакета.
                // На мобильной сети, где потери постоянны, это и есть разница
                // между «еле ползёт» и нормальной скоростью.
                if (hyDown > 0 && hyUp > 0) {
                    out.put("down_mbps", hyDown)
                    out.put("up_mbps", hyUp)
                }
            }
            "TUIC" -> {
                out.put("type", "tuic").put("uuid", n.uuid).put("password", n.password)
                    .put("congestion_control", n.cc)
                out.put("tls", JSONObject().put("enabled", true)
                    .put("server_name", n.sni.ifEmpty { n.addr })
                    .put("alpn", JSONArray(n.alpn.ifEmpty { "h3" }.split(",")))
                    .apply { if (n.insecure) put("insecure", true) })
            }
            "Trojan" -> {
                val front = frontable(n, frontDomain)
                val sni = if (front) frontDomain
                          else n.sni.ifEmpty { if (n.host.isNotEmpty()) n.host else n.addr }
                val useFp = if (armor && fp.isNotEmpty()) fp else n.fp.ifEmpty { "edge" }
                val tls = JSONObject().put("enabled", true)
                    .put("server_name", sni)
                    .put("utls", JSONObject().put("enabled", true).put("fingerprint", useFp))
                if (n.alpn.isNotEmpty()) tls.put("alpn", JSONArray(n.alpn.split(",")))
                applyEch(tls, n)
                if (front || n.insecure) tls.put("insecure", true)
                if (n.wl) hardenTls(tls, allowInsecure = front || n.insecure)
                out.put("type", "trojan").put("password", n.password).put("tls", tls)
                if (n.transport.isNotEmpty() && n.transport != "tcp") {
                    val kind = when (n.transport.lowercase()) {
                        "h2", "http" -> "http"
                        else -> n.transport.lowercase()
                    }
                    val t = JSONObject().put("type", kind)
                    val hostHdr = if (front) frontDomain else n.host
                    when (kind) {
                        "ws", "httpupgrade" -> {
                            t.put("path", n.path.ifEmpty { "/" })
                            if (hostHdr.isNotEmpty()) t.put("headers", JSONObject().put("Host", hostHdr))
                        }
                        "http" -> {
                            t.put("path", n.path.ifEmpty { "/" })
                            if (hostHdr.isNotEmpty()) t.put("host", JSONArray().put(hostHdr))
                        }
                        "grpc" -> t.put("service_name", n.serviceName.ifEmpty { n.path })
                    }
                    out.put("transport", t)
                }
            }
            "Shadowsocks" -> out.put("type", "shadowsocks").put("method", n.method).put("password", n.password)
            "AnyTLS" -> {
                val useFp = (if (armor && fp.isNotEmpty()) fp else n.fp.ifEmpty { "edge" })
                    .let { if (n.pbk.isNotEmpty() && it == "android") "edge" else it }
                    .let { if (n.pbk.isNotEmpty() && (LightHello.pqNow || n.pqv.isNotEmpty() || forcePq)) "chrome" else it }
                val sni = n.sni.ifEmpty { n.host.ifEmpty { n.addr } }
                val tls = JSONObject().put("enabled", true)
                    .put("server_name", sni)
                    .put("utls", JSONObject().put("enabled", true).put("fingerprint", useFp))
                if (n.pbk.isNotEmpty())
                    tls.put("reality", JSONObject().put("enabled", true)
                        .put("public_key", n.pbk).put("short_id", n.sid))
                if (n.alpn.isNotEmpty()) tls.put("alpn", JSONArray(n.alpn.split(",")))
                if (n.insecure) tls.put("insecure", true)
                applyEch(tls, n)
                out.put("type", "anytls").put("password", n.password).put("tls", tls)
            }
            "ShadowTLS" -> {
                val ver = n.version.coerceIn(1, 3)
                val useFp = if (armor && fp.isNotEmpty()) fp else n.fp.ifEmpty { "edge" }
                val tls = JSONObject().put("enabled", true)
                    .put("server_name", n.sni.ifEmpty { n.addr })
                    .put("utls", JSONObject().put("enabled", true).put("fingerprint", useFp))
                if (n.alpn.isNotEmpty()) tls.put("alpn", JSONArray(n.alpn.split(",")))
                if (n.insecure) tls.put("insecure", true)
                out.put("type", "shadowtls").put("version", ver).put("tls", tls)
                if (ver >= 2 && n.password.isNotEmpty()) out.put("password", n.password)
            }
            "SOCKS" -> {
                out.put("type", "socks")
                    .put("version", if (n.version == 4) { if (n.mode == "4a") "4a" else "4" } else "5")
                if (n.username.isNotEmpty()) out.put("username", n.username)
                if (n.password.isNotEmpty()) out.put("password", n.password)
            }
            "HTTP" -> {
                out.put("type", "http")
                if (n.username.isNotEmpty()) out.put("username", n.username)
                if (n.password.isNotEmpty()) out.put("password", n.password)
                if (n.path.isNotEmpty()) out.put("path", n.path)
                if (n.security == "tls") {
                    val tls = JSONObject().put("enabled", true).put("server_name", n.sni.ifEmpty { n.addr })
                    if (n.insecure) tls.put("insecure", true)
                    applyEch(tls, n)
                    out.put("tls", tls)
                }
            }
            "SSH" -> {
                out.put("type", "ssh").put("user", n.username.ifEmpty { "root" })
                if (n.password.isNotEmpty()) out.put("password", n.password)
                if (n.sshPrivateKey.isNotEmpty()) out.put("private_key", n.sshPrivateKey)
                if (n.sshPassphrase.isNotEmpty()) out.put("private_key_passphrase", n.sshPassphrase)
            }
            "Snell" -> {
                out.put("type", "snell").put("psk", n.password).put("version", n.version.coerceIn(1, 6))
            }
            "Naive" -> {
                val tls = JSONObject().put("enabled", true).put("server_name", n.sni.ifEmpty { n.addr })
                if (n.alpn.isNotEmpty()) tls.put("alpn", JSONArray(n.alpn.split(",")))
                if (n.insecure) tls.put("insecure", true)
                applyEch(tls, n)
                out.put("type", "naive").put("username", n.username).put("password", n.password).put("tls", tls)
            }
            "Hysteria" -> {
                out.put("type", "hysteria").put("auth_str", n.auth)
                    .put("up_mbps", if (hyUp > 0) hyUp else 20)
                    .put("down_mbps", if (hyDown > 0) hyDown else 100)
                if (n.obfsPw.isNotEmpty()) out.put("obfs", n.obfsPw)
                out.put("tls", JSONObject().put("enabled", true)
                    .put("server_name", n.sni.ifEmpty { n.addr })
                    .apply {
                        if (n.insecure) put("insecure", true)
                        if (n.alpn.isNotEmpty()) put("alpn", JSONArray(n.alpn.split(",")))
                    })
            }
            "Tor" -> {
                out.remove("server"); out.remove("server_port"); out.remove("tcp_keep_alive"); out.remove("tcp_keep_alive_interval")
                out.put("type", "tor")
                if (n.path.isNotEmpty()) out.put("executable_path", n.path)
            }
            "WireGuard" -> {
                out.remove("tcp_keep_alive"); out.remove("tcp_keep_alive_interval")
                val addrs = n.wgAddresses.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                out.put("type", "wireguard")
                    .put("local_address", JSONArray(addrs.ifEmpty { listOf("10.0.0.2/32") }))
                    .put("private_key", n.wgPrivateKey)
                    .put("peer_public_key", n.wgPeerPublicKey)
                if (n.wgPsk.isNotEmpty()) out.put("pre_shared_key", n.wgPsk)
                if (n.wgMtu > 0) out.put("mtu", n.wgMtu)
            }
        }
        return out
    }
}
