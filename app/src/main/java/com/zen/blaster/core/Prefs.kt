package com.zen.blaster.core

import android.content.Context
import com.zen.blaster.model.Subscription
import org.json.JSONArray
import org.json.JSONObject

// Простое хранилище (SharedPreferences) для подписок и настроек.
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("zen", Context.MODE_PRIVATE)
    private val ctx = context.applicationContext

    // Распаковывает гео-правила из assets в файлы (ядро читает их с диска).
    // Возвращает путь к каталогу или null, если ничего нет.
    fun geoDir(): String? = try {
        val dir = java.io.File(ctx.filesDir, "geo").apply { mkdirs() }
        for (name in listOf("geosite-ru.srs", "geoip-ru.srs", "geosite-ads.srs")) {
            val out = java.io.File(dir, name)
            if (out.exists() && out.length() > 100) continue
            ctx.assets.open("geo/$name").use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
        }
        dir.absolutePath
    } catch (e: Exception) { null }

    var selectedServer: Int
        get() = sp.getInt("selected", 0)
        set(v) = sp.edit().putInt("selected", v).apply()

    // ПРИМЕТА ВЫБРАННОЙ НОДЫ, а не её номер в списке.
    //
    // Номер — плохая память о выборе. Список пересобирается при каждом
    // обновлении подписок: одна промолчала и её ноды спаслись, другая отдала
    // больше, третья меньше, порядок сортировки поехал — и под тем же номером
    // оказывается совсем другой сервер. Человек жмёт «подключиться» и попадает
    // не туда, куда выбирал.
    //
    // Именно из-за этого плитка в шторке когда-то поднимала «вообще другой
    // сервер», и из-за этого же 14.08.2026 мы полчаса чинили обходную ноду,
    // а на деле подключались к Hysteria2 по UDP.
    //
    // Храним адрес, порт и имя: адрес один и тот же у разных нод одного
    // сервера, имя различает их между собой.
    var selectedKey: String
        get() = sp.getString("selKey", "") ?: ""
        set(v) = sp.edit().putString("selKey", v).apply()

    // Какая нода СЕЙЧАС в туннеле («адрес:порт|имя»). Пишут подключение и
    // переход сторожа, стирает отключение. Пока туннель жив, экран выбора
    // держится за неё, а не за selectedKey (см. MainActivity.restoreSelection).
    var connectedKey: String
        get() = sp.getString("connKey", "") ?: ""
        set(v) = sp.edit().putString("connKey", v).apply()

    // Пускать РУ-сайты мимо туннеля. Удобно (банки, госуслуги), но такие сайты
    // видят настоящий IP и страну — поэтому по умолчанию ВЫКЛЮЧЕНО.
    var geoRouting: Boolean
        get() = sp.getBoolean("geo", false)
        set(v) = sp.edit().putBoolean("geo", v).apply()

    var ipv6: Boolean
        get() = sp.getBoolean("ipv6", false)
        set(v) = sp.edit().putBoolean("ipv6", v).apply()

    var autoReconnect: Boolean
        get() = sp.getBoolean("autoRe", true)
        set(v) = sp.edit().putBoolean("autoRe", v).apply()

    // САМ НА ДРУГУЮ НОДУ — только если человек так решил. 09.11: Zen ушёл с
    // «Каскад USA» на Обход-6 и Обход-3 и час их крутил; INCY рядом держал
    // ровно ту ноду, что выбрали. «Куда просили» — по умолчанию.
    var autoSwitchNode: Boolean
        get() = sp.getBoolean("autoSwitchNode", false)
        set(v) = sp.edit().putBoolean("autoSwitchNode", v).apply()

    // ------------------------------------- тонкая настройка соединения (10.11.2026)
    //
    // Умолчания — по замерам на Xiaomi (Tele2) и по INCY/Karing:
    //  - mux выкл.: восемь потоков в одном TCP — придушат одно соединение,
    //    встанет всё (у INCY — «как задал провайдер», у Karing — выкл.);
    //  - нарезка приветствия вкл. (100–200 Б, 10–20 мс — как у Happ/INCY);
    //  - QUIC на TCP-нодах — отказ сразу: YouTube и Google не висят на UDP;
    //  - стек TUN «авто»: gvisor, когда мы сами вне туннеля (Xray, ByeDPI),
    //    иначе system;
    //  - отпечаток «лёгкий»: Chrome 120 (517–596 Б) вместо chrome с
    //    постквантовым ключом (1,8 КБ).
    var muxOn: Boolean
        get() = sp.getBoolean("muxOn", false)
        set(v) = sp.edit().putBoolean("muxOn", v).apply()
    var fragOn: Boolean
        get() = sp.getBoolean("fragOn", true)
        set(v) = sp.edit().putBoolean("fragOn", v).apply()
    var blockQuic: Boolean
        get() = sp.getBoolean("blockQuic", true)
        set(v) = sp.edit().putBoolean("blockQuic", v).apply()
    // Google, YouTube и Gemini — через IPv6 выхода, когда по IPv4 Google
    // считает выход российским, а по IPv6 — нет (см. ConfigBuilder.GOOGLE).
    var googleV6Auto: Boolean
        get() = sp.getBoolean("googleV6Auto", true)
        set(v) = sp.edit().putBoolean("googleV6Auto", v).apply()
    // ИИ-ВЫХОД (4.0.1): Gemini и AI Studio — через другую ноду, которую Google
    // пускает, когда выход текущей для Google — запретная страна, а IPv6 не
    // спасает (см. ConfigBuilder.AI_GOOGLE).
    var aiExitAuto: Boolean
        get() = sp.getBoolean("aiExitAuto", true)
        set(v) = sp.edit().putBoolean("aiExitAuto", v).apply()
    // ТУРБО ПРИ ПЛОХОЙ СЕТИ (4.0.1): пинок немых соединений и подогрев радио
    // на любой сотовой сети при включённом экране (ZenVpnService.kickMute,
    // RadioKeeper).
    var turbo: Boolean
        get() = sp.getBoolean("turbo", true)
        set(v) = sp.edit().putBoolean("turbo", v).apply()
    var tunStack: String                       // auto | system | gvisor | mixed
        get() = sp.getString("tunStack", "auto") ?: "auto"
        set(v) = sp.edit().putString("tunStack", v).apply()
    var tlsFpChoice: String                    // light | ios | chrome | firefox
        get() = sp.getString("tlsFpChoice", "light") ?: "light"
        set(v) = sp.edit().putString("tlsFpChoice", v).putString("tlsFp", fpForBox(v))
            .putBoolean("tlsFpLight", true).apply()

    private fun fpForBox(choice: String) = when (choice) {
        "ios" -> "ios"; "chrome" -> "chrome"; "firefox" -> "firefox"; else -> "edge"
    }

    // Перенести всё это в ядра — перед каждой сборкой конфига.
    fun applyTuning() {
        ConfigBuilder.deviceFp = deviceFingerprint()
        ConfigBuilder.blockQuic = blockQuic
        ConfigBuilder.tunStack = tunStack
        XrayEngine.muxOn = muxOn
        XrayEngine.fragOn = fragOn
        XrayEngine.allowHeavy = tlsFpChoice in setOf("chrome", "firefox")
        ConfigBuilder.antiMl = antiMl
        XrayEngine.antiMl = antiMl
        ConfigBuilder.adBlock = adBlock
        ConfigBuilder.fakeIp = fakeIp
        ConfigBuilder.dnsMode = dnsMode
        ConfigBuilder.aiRoute = aiRoute
        ConfigBuilder.userBlock = lines(routeBlock)
        ConfigBuilder.userProxy = lines(routeProxy)
        ConfigBuilder.userDirect = lines(routeDirect)
        ConfigBuilder.structuredRules = RouteRules.parseList(routeRulesJson)
        XrayEngine.memLimitMb = memLimitMb
        XrayEngine.gogc = MemTune.gogc(gcMode)
    }

    private fun lines(s: String) = s.lines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }

    // МАСКИРОВКА ОТ ИИ-ФИЛЬТРА (ноябрь 2026: РКН добавил в ТСПУ машинное
    // обучение). Классификатор смотрит не на содержимое, а на ПОВЕДЕНИЕ
    // потока: ровный ритм, необычная нарезка, постоянный темп. Включено —
    // убираем то, чем мы сами отличаемся от браузера (см. КАРТА-КОДА, 3.9.0).
    var antiMl: Boolean
        get() = sp.getBoolean("antiMl", true)
        set(v) = sp.edit().putBoolean("antiMl", v).apply()

    // МАРШРУТИЗАЦИЯ: свои списки — по строке на домен или адрес/подсеть,
    // после # — комментарий. Порядок правил: блок → через туннель → напрямую.
    // БЫСТРЫЙ DNS (Fake-IP): имени, которое идёт через туннель, отвечаем сразу
    // подставным адресом, а настоящий разрешает сервер. ПО УМОЛЧАНИЮ ВЫКЛ: замер
    // 24.11 (Xiaomi, Wi-Fi, «Каскад France», 4 прогона по 12 популярных сайтов) —
    // с ним до первого байта 657 мс, без него 505: DNS популярных имён через
    // туннель и так 30–40 мс, а резолвер на сервере провайдера медленнее. Помогает,
    // когда DNS через туннель медленный (редкие имена — 180 мс). См. ConfigBuilder.fakeIp.
    var fakeIp: Boolean
        get() = sp.getBoolean("fakeIp", false)
        set(v) {
            val e = sp.edit().putBoolean("fakeIp", v)
            val cur = sp.getString("dnsMode", "") ?: ""
            if (v) e.putString("dnsMode", "fakeip")
            else if (cur == "fakeip") e.putString("dnsMode", "proxy")
            e.apply()
        }
    // Режим DNS как в Karing: direct (напрямую мимо туннеля) | proxy (через текущий сервер) | fakeip (имя домена на сервер).
    var dnsMode: String
        get() = sp.getString("dnsMode", if (sp.getBoolean("fakeIp", false)) "fakeip" else "proxy") ?: "proxy"
        set(v) {
            val m = if (v in setOf("direct", "proxy", "fakeip")) v else "proxy"
            sp.edit().putString("dnsMode", m).putBoolean("fakeIp", m == "fakeip").apply()
        }
    // Режим ИИ/Gemini: auto (автоспасение через ai-exit/google6) | current (строго текущий сервер) | direct (напрямую) | fakeip (домен Fake-IP на текущий сервер).
    var aiRoute: String
        get() = sp.getString("aiRoute", "auto") ?: "auto"
        set(v) {
            val m = if (v in setOf("auto", "current", "direct", "fakeip")) v else "auto"
            sp.edit().putString("aiRoute", m).apply()
        }
    var adBlock: Boolean
        get() = sp.getBoolean("adBlock", true)
        set(v) = sp.edit().putBoolean("adBlock", v).apply()
    var routeDirect: String
        get() = sp.getString("routeDirect", "") ?: ""
        set(v) = sp.edit().putString("routeDirect", v).apply()
    var routeProxy: String
        get() = sp.getString("routeProxy", "") ?: ""
        set(v) = sp.edit().putString("routeProxy", v).apply()
    var routeBlock: String
        get() = sp.getString("routeBlock", "") ?: ""
        set(v) = sp.edit().putString("routeBlock", v).apply()

    // ПОДБОРЩИК (AutoTune): режим off / advise / auto, его счёт по контекстам и
    // текущий сеанс (контекст, сочетание, выбрано ли подборщиком).
    var autoTune: String
        get() = sp.getString("autoTune", "auto") ?: "auto"
        set(v) = sp.edit().putString("autoTune", v).apply()
    var tuneStats: String
        get() = sp.getString("tuneStats", "{}") ?: "{}"
        set(v) = sp.edit().putString("tuneStats", v).apply()
    // МОЗГ СТОРОЖА (WatchBrain): вкл/выкл и его счёт по ситуациям.
    var smartWatch: Boolean
        get() = sp.getBoolean("smartWatch", true)
        set(v) = sp.edit().putBoolean("smartWatch", v).apply()
    var brainStats: String
        get() = sp.getString("brainStats", "{}") ?: "{}"
        set(v) = sp.edit().putString("brainStats", v).apply()
    var tuneMisses: Int
        get() = sp.getInt("tuneMisses", 0)
        set(v) = sp.edit().putInt("tuneMisses", v).apply()
    var tuneCtx: String
        get() = sp.getString("tuneCtx", "") ?: ""
        set(v) = sp.edit().putString("tuneCtx", v).apply()
    var tuneArm: String
        get() = sp.getString("tuneArm", "") ?: ""
        set(v) = sp.edit().putString("tuneArm", v).apply()
    var tuneByTuner: Boolean
        get() = sp.getBoolean("tuneByTuner", false)
        set(v) = sp.edit().putBoolean("tuneByTuner", v).apply()
    // ШЕЙПЕР (core/Shaper, с 3.9.8 вместо подборщика; режим — тот же autoTune):
    // опыт [[контекст, форма, награда]…], текущий сеанс и счёт спасений на лету.
    var shapeLog: String
        get() = sp.getString("shapeLog", "[]") ?: "[]"
        set(v) = sp.edit().putString("shapeLog", v).apply()
    var shapePending: String
        get() = sp.getString("shapePending", "") ?: ""
        set(v) = sp.edit().putString("shapePending", v).apply()
    var shapeSaves: Int
        get() = sp.getInt("shapeSaves", 0)
        set(v) = sp.edit().putInt("shapeSaves", v).apply()

    // Лимиты подписок (Quotas): {адрес: [потрачено, всего, конец, когда узнали]}.
    var subQuotas: String
        get() = sp.getString("subQuotas", "{}") ?: "{}"
        set(v) = sp.edit().putString("subQuotas", v).apply()

    // ПАМЯТЬ ЯДЕР (как «Память» у INCY): предел кучи Go в МБ (0 — сам
    // решает) и как часто собирать мусор: eco / normal / fast.
    var memLimitMb: Int
        get() = sp.getInt("memLimitMb", 0)
        set(v) = sp.edit().putInt("memLimitMb", v).apply()
    var gcMode: String
        get() = sp.getString("gcMode", "normal") ?: "normal"
        set(v) = sp.edit().putString("gcMode", v).apply()

    // Держать процессор бодрствующим, пока работает туннель (wakelock).
    // Xiaomi/HyperOS усыпляет фон так, что туннель замирает, — у INCY это
    // отдельная настройка «нужно на Xiaomi/HyperOS». По умолчанию — на них.
    var holdAwake: Boolean
        get() = sp.getBoolean("holdAwake", android.os.Build.MANUFACTURER.lowercase() in
            setOf("xiaomi", "redmi", "poco"))
        set(v) = sp.edit().putBoolean("holdAwake", v).apply()

    // Ноды, что встают только через sing-box (Xray на них не пошёл) —
    // для них «Авто» начинает с sing-box. См. NodeConfig.prefersXray.
    fun singboxNodes(): Set<String> =
        (sp.getString("singboxNodes", "") ?: "").split("\n").filter { it.isNotEmpty() }.toSet()
    fun rememberSingboxNode(key: String) {
        if (key.isEmpty() || key in singboxNodes()) return
        sp.edit().putString("singboxNodes", (singboxNodes() + key).toList().takeLast(200).joinToString("\n")).apply()
    }
    fun forgetSingboxNode(key: String) {
        val cur = singboxNodes(); if (key !in cur) return
        sp.edit().putString("singboxNodes", (cur - key).joinToString("\n")).apply()
    }

    // Режимы работы (можно оба сразу — «Режим БОГА»).
    var vpnEnabled: Boolean
        get() = sp.getBoolean("vpnOn", true)
        set(v) = sp.edit().putBoolean("vpnOn", v).apply()

    var dpiEnabled: Boolean
        get() = sp.getBoolean("dpiOn", false)
        set(v) = sp.edit().putBoolean("dpiOn", v).apply()

    var dpiStrategy: Int
        get() = sp.getInt("dpiStrat", 0)
        set(v) = sp.edit().putInt("dpiStrat", v).apply()

    // Старый движок щита (ByeDPI) вместо нашего на SPARK. По умолчанию
    // выключено: с 4.0 щит наш. Оставлен переключателем на случай, если
    // какому-то оператору нужен именно приём ByeDPI.
    var dpiLegacy: Boolean
        get() = sp.getBoolean("dpiByeDpi", false)
        set(v) = sp.edit().putBoolean("dpiByeDpi", v).apply()

    // false — системный VPN (TUN, весь трафик телефона);
    // true  — локальный прокси: ядро поднимает SOCKS/HTTP на 127.0.0.1 и
    //         не трогает маршруты. Полезно, когда нужно завернуть только
    //         одно приложение или когда системный VPN занят другим клиентом.
    var proxyMode: Boolean
        get() = sp.getBoolean("proxyMode", false)
        set(v) = sp.edit().putBoolean("proxyMode", v).apply()

    // РЕЖИМ ТУННЕЛЯ — как у INCY: «tun_proxy» (VPN и рядом локальный
    // SOCKS5/HTTP 127.0.0.1:PROXY_PORT для приложений, которые умеют прокси),
    // «tun» (только VPN), «proxy» (только прокси, без VPN = proxyMode).
    var tunnelMode: String
        get() = if (proxyMode) "proxy" else sp.getString("tunnelMode", "tun").let {
            if (it == "tun_proxy") it else "tun" }
        set(v) {
            proxyMode = v == "proxy"
            sp.edit().putString("tunnelMode", v).apply()
        }

    // ЛОГИН И ПАРОЛЬ ЛОКАЛЬНОГО ПРОКСИ.
    //
    // Открытый 127.0.0.1 видят ВСЕ приложения телефона: любое может сходить
    // через него и узнать адрес выхода — так приложения и вычисляют VPN.
    // INCY поэтому держит SOCKS5 с паролем по умолчанию; мы — тоже. Только
    // у тех, кто уже сидел в «Только прокси» без пароля, по умолчанию выкл.:
    // иначе их браузеры и Telegram после обновления молча отвалились бы.
    var localAuth: Boolean
        get() {
            // Умолчание фиксируем при первом чтении: иначе смена режима потом
            // молча переворачивала бы и пароль.
            if (!sp.contains("localAuth")) sp.edit().putBoolean("localAuth", !proxyMode).apply()
            return sp.getBoolean("localAuth", true)
        }
        set(v) = sp.edit().putBoolean("localAuth", v).apply()

    val localUser: String
        get() = sp.getString("localUser", null) ?: run {
            val abc = "0123456789abcdef"
            val r = java.security.SecureRandom()
            "zen_" + (1..8).map { abc[r.nextInt(abc.length)] }.joinToString("")
        }.also { sp.edit().putString("localUser", it).apply() }

    val localPass: String
        get() = sp.getString("localPass", null) ?: newSecret().also { sp.edit().putString("localPass", it).apply() }

    fun resetLocalCreds() { sp.edit().remove("localUser").remove("localPass").apply(); localUser; localPass }

    private fun newSecret(): String {
        val abc = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val r = java.security.SecureRandom()
        return (1..20).map { abc[r.nextInt(abc.length)] }.joinToString("")
    }

    // Цветовая тема (ui/theme/ZenColorRoles.kt, ZEN_THEMES).
    var themeId: String
        get() = sp.getString("themeId", "neon") ?: "neon"
        set(v) = sp.edit().putString("themeId", v).apply()

    // Режим яркости: dark | light | system (по умолчанию dark — привычно ночью).
    var themeMode: String
        get() = sp.getString("themeMode", "dark") ?: "dark"
        set(v) = sp.edit().putString("themeMode", v).apply()

    // AMOLED: чисто чёрный #000000 вместо графитового #141218 в тёмном режиме.
    var amoledMode: Boolean
        get() = sp.getBoolean("amoledMode", false)
        set(v) = sp.edit().putBoolean("amoledMode", v).apply()

    // Dynamic Color (Monet, Android 12+): палитра из обоев с fallback на бренд.
    var dynamicColor: Boolean
        get() = sp.getBoolean("dynamicColor", false)
        set(v) = sp.edit().putBoolean("dynamicColor", v).apply()

    companion object {
        const val PROXY_PORT = 2080

        const val TITLE_MIN = 16
        const val TITLE_MAX = 40

        // Куда приложение ходит за списком версий.
        //
        // Канал живёт в сервере мессенджера, рядом с его собственными
        // обновлениями, но в своём каталоге: server/updates/zen/. Выкладывает
        // туда сборки tools/publish-zen.sh. Свой адрес, а не чужой магазин —
        // обновление не зависит ни от Google Play, ни от чьей-то модерации.
        //
        // Меняется в Настройках; стереть строку = выключить проверки совсем.
        const val DEFAULT_UPDATE_URL = "https://storage-mess.online/api/updates/zen"
    }

    // «Броня»: маскировка от детекта туннеля оператором (PDP).
    var armor: Boolean
        get() = sp.getBoolean("armor", true)
        set(v) = sp.edit().putBoolean("armor", v).apply()

    // Последний рабочий конфиг — нужен, чтобы система могла поднять туннель
    // сама (режим «Постоянная VPN» / перезапуск сервиса), без запуска UI.
    var lastConfig: String
        get() = sp.getString("lastCfg", "") ?: ""
        set(v) = sp.edit().putString("lastCfg", v).apply()

    var lastDpi: Boolean
        get() = sp.getBoolean("lastDpi", false)
        set(v) = sp.edit().putBoolean("lastDpi", v).apply()

    // Конфиг Xray последней сессии (для always-on, когда UI не запускается).
    // Имя ноды последнего конфига. Нужно уведомлению: при запуске из плитки
    // приложение не открывается, Stats.server никто не заполняет, и в шторке
    // вместо сервера висело безликое «ZEN NITRO» — понять, куда подключён,
    // было невозможно.
    var lastServerName: String
        get() = sp.getString("lastSrvName", "") ?: ""
        set(v) = sp.edit().putString("lastSrvName", v).apply()

    var lastXray: String
        get() = sp.getString("lastXray", "") ?: ""
        set(v) = sp.edit().putString("lastXray", v).apply()

    // Второй источник модулей ядер (кроме нашего сервера) — например,
    // релизы на GitHub: https://github.com/<кто>/zen-cores/releases/latest/download/
    // Подпись проверяется та же, так что чужой источник модуль не подсунет.
    var coresSource: String
        get() = sp.getString("coresSource", "") ?: ""
        set(v) = sp.edit().putString("coresSource", v.trim()).apply()

    // Профиль AmneziaWG последней сессии (для always-on без запуска UI).
    var lastAwg: String
        get() = sp.getString("lastAwg", "") ?: ""
        set(v) = sp.edit().putString("lastAwg", v).apply()

    // Ядро Amnezia живёт в отдельном процессе, статикой состояние не передать —
    // флаг пишет сама служба, UI и плитка в шторке его читают.
    //
    // ФАЙЛОМ, а не в SharedPreferences. Настройки каждый процесс держит своей
    // копией в памяти: служба (:awg) писала «поднят», а интерфейс читал свою
    // старую копию «не поднят» — и при каждом возврате в приложение гасил
    // кнопку, хотя туннель работал (поймано 14.10.2026). Файл читается с
    // диска каждый раз, и копий у него нет.
    private fun flag(name: String) = java.io.File(ctx.filesDir, name)
    private fun readFlag(name: String) = try { flag(name).readText() == "1" } catch (_: Throwable) { false }
    private fun writeFlag(name: String, v: Boolean) { try { flag(name).writeText(if (v) "1" else "0") } catch (_: Throwable) {} }

    var awgRunning: Boolean
        get() = readFlag("awg.running")
        set(v) = writeFlag("awg.running", v)

    // Туннель Amnezia идёт на ЗАПАСНОМ ядре (процесс :awg1) — его и гасить.
    var awgLegacyRunning: Boolean
        get() = readFlag("awg1.running")
        set(v) = writeFlag("awg1.running", v)

    // Какое ядро выбрано: 0 — sing-box/Xray (VLESS, Hy2, TUIC…), 1 — Amnezia.
    // Копия — файлом (engine.awg): служба Amnezia в своём процессе должна
    // знать выбор человека, когда её поднимает система (always-on, перезапуск).
    var engine: Int
        get() = sp.getInt("engine", 0)
        set(v) { sp.edit().putInt("engine", v).apply(); writeFlag("engine.awg", v == 1) }
    fun syncEngineFlag() = writeFlag("engine.awg", engine == 1)
    // Выбрана ли Amnezia — читать из ЛЮБОГО процесса. Файла ещё нет (первый
    // запуск после обновления) — не мешаем: null.
    val engineAwgFile: Boolean? get() = if (flag("engine.awg").exists()) readFlag("engine.awg") else null

    // Настройки Zen для туннеля Amnezia (AwgOpts) последнего подключения —
    // файлом, по той же причине: их читает процесс :awg при подъёме системой.
    var awgOpts: String
        get() = try { flag("awg.opts").readText() } catch (_: Throwable) { "" }
        set(v) { try { flag("awg.opts").writeText(v) } catch (_: Throwable) {} }

    // ГДЕ ФИЛЬТР ДУШИТ ДОЛГИЕ ПОТОКИ AMNEZIA: «оператор|сервер» → моменты,
    // когда смена исходного порта вернула замёрзший канал (за трое суток).
    // Набралось два — служба меняет поток заранее, не дожидаясь тишины.
    fun awgFlowKills(key: String, now: Long = System.currentTimeMillis()): Int = try {
        val a = org.json.JSONObject(flag("awg.flowkills").readText()).optJSONArray(key)
        (0 until (a?.length() ?: 0)).count { now - (a?.optLong(it) ?: 0L) < 3 * 86_400_000L }
    } catch (_: Throwable) { 0 }
    fun rememberAwgFlowKill(key: String, now: Long = System.currentTimeMillis()) {
        try {
            val f = flag("awg.flowkills")
            val o = try { org.json.JSONObject(f.readText()) } catch (_: Throwable) { org.json.JSONObject() }
            val old = o.optJSONArray(key)
            val keep = (0 until (old?.length() ?: 0)).map { old!!.optLong(it) }
                .filter { now - it < 3 * 86_400_000L }.takeLast(19) + now
            o.put(key, org.json.JSONArray(keep))
            // Не копить сети, где давно не бывали.
            if (o.length() > 60) o.keys().asSequence().toList().take(o.length() - 60).forEach { o.remove(it) }
            f.writeText(o.toString())
        } catch (_: Throwable) {}
    }

    var selectedAwg: Int
        get() = sp.getInt("selAwg", 0)
        set(v) = sp.edit().putInt("selAwg", v).apply()

    // ---------------------------------------------------- профили Amnezia

    fun awgProfiles(): List<com.zen.blaster.model.AwgProfile> {
        val raw = sp.getString("awg", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { com.zen.blaster.model.AwgProfile.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) { emptyList() }
    }

    fun saveAwgProfiles(list: List<com.zen.blaster.model.AwgProfile>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        sp.edit().putString("awg", arr.toString()).apply()
        Transfer.autoBackup(ctx, this)
    }

    fun addAwgProfile(p: com.zen.blaster.model.AwgProfile) =
        saveAwgProfiles(awgProfiles().filter { it.name != p.name } + p)

    fun removeAwgProfile(index: Int) =
        saveAwgProfiles(awgProfiles().filterIndexed { i, _ -> i != index })

    // ------------------------------------------------- кэш списка серверов
    //
    // Подписки тянутся по сети, а сеть в момент обновления может лежать —
    // особенно когда туннель как раз рвётся. Раньше пустой ответ затирал
    // список, и приложение оставалось с нулём серверов. Держим последний
    // удачный список на диске.

    internal fun cacheSnapshot() = sp.getString("nodeCache", null)

    fun cachedNodes(): List<com.zen.blaster.model.Node> {
        val raw = sp.getString("nodeCache", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { com.zen.blaster.model.Node.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) { emptyList() }
    }

    // Пустым кеш обычно не затираем — но удалённая подписка должна уйти и
    // из него, иначе её ноды вернутся при следующем запуске.
    fun clearNodeCache() { sp.edit().remove("nodeCache").apply() }

    fun cacheNodes(list: List<com.zen.blaster.model.Node>) {
        if (list.isEmpty()) return                 // пустым кэш не затираем
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        sp.edit().putString("nodeCache", arr.toString()).apply()
    }

    // Ноды, убранные крестиком. Ключ — «подписка|адрес:порт»: по нему убранная
    // не возвращается со следующим «обновить», даже если панель её ещё отдаёт.
    // Сменит провайдер ей адрес — это уже другая нода, она придёт заново.
    fun dismissedNodes(): Set<String> = sp.getStringSet("dismissedNodes", emptySet()) ?: emptySet()

    fun dismissNodes(keys: Collection<String>) {
        sp.edit().putStringSet("dismissedNodes", dismissedNodes() + keys).apply()
    }

    fun clearDismissed() { sp.edit().remove("dismissedNodes").apply() }

    // МЕТКИ НОД — подписи человека: «AI» на ноде с чистым выходом для
    // нейросетей и т. п. Ключ — ИМЯ ноды, а не адрес: у каскадов провайдер
    // меняет вход (сегодня NoV переехал на другой IP), а имя остаётся —
    // метка не должна теряться при каждой перенастройке на стороне панели.
    fun nodeLabels(): Map<String, String> = try {
        val o = JSONObject(sp.getString("nodeLabels", "{}") ?: "{}")
        o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotBlank() }
    } catch (_: Throwable) { emptyMap() }

    // Пускают ли нейросети с выхода ноды (см. LocalProbe.ai): имя →
    // «строка для человека|good|когда». Тоже по имени — рядом с меткой.
    fun aiAccess(name: String): Triple<String, Boolean, Long>? = try {
        val o = JSONObject(sp.getString("aiAccess", "{}") ?: "{}").optJSONObject(name)
        o?.let { Triple(it.optString("line"), it.optBoolean("good"), it.optLong("at")) }
    } catch (_: Throwable) { null }

    fun rememberAiAccess(name: String, line: String, good: Boolean) {
        if (name.isBlank()) return
        try {
            val root = JSONObject(sp.getString("aiAccess", "{}") ?: "{}")
            root.put(name, JSONObject().put("line", line).put("good", good)
                .put("at", System.currentTimeMillis()))
            if (root.length() > 200) root.keys().asSequence().firstOrNull()?.let { root.remove(it) }
            sp.edit().putString("aiAccess", root.toString()).apply()
        } catch (_: Throwable) {}
    }

    // Как Google видит выход ноды по IPv4 и IPv6 (LocalProbe.googleExit):
    // имя → {v4, v6, at}. Пустая строка — не ответил / нет IPv6.
    data class GoogleSeen(val v4: String, val v6: String, val at: Long)

    fun googleExit(name: String): GoogleSeen? = try {
        val o = JSONObject(sp.getString("googleExit", "{}") ?: "{}").optJSONObject(name)
        o?.let { GoogleSeen(it.optString("v4"), it.optString("v6"), it.optLong("at")) }
    } catch (_: Throwable) { null }

    fun rememberGoogleExit(name: String, v4: String?, v6: String?) {
        if (name.isBlank()) return
        try {
            val root = JSONObject(sp.getString("googleExit", "{}") ?: "{}")
            root.remove(name)
            root.put(name, JSONObject().put("v4", v4.orEmpty()).put("v6", v6.orEmpty())
                .put("at", System.currentTimeMillis()))
            while (root.length() > 200) root.keys().asSequence().firstOrNull()?.let { root.remove(it) } ?: break
            sp.edit().putString("googleExit", root.toString()).apply()
        } catch (_: Throwable) {}
    }

    // key — «адрес:порт» ноды. По имени метка живёт, пока провайдер не
    // переименует ноду; по адресу с портом — переезжает на новое имя.
    // 07.11: Триллер переименовал «Германия_AWG 3.0» в «Каскад Germany»,
    // и метки, поставленные накануне, отвалились.
    fun setNodeLabel(name: String, label: String?, key: String = "") {
        if (name.isBlank()) return
        try {
            val o = JSONObject(sp.getString("nodeLabels", "{}") ?: "{}")
            val k = JSONObject(sp.getString("nodeLabelKeys", "{}") ?: "{}")
            if (label.isNullOrBlank()) { o.remove(name); k.remove(name) }
            else { o.put(name, label.trim().take(24)); if (key.isNotEmpty()) k.put(name, key) }
            sp.edit().putString("nodeLabels", o.toString()).putString("nodeLabelKeys", k.toString()).apply()
            Transfer.autoBackup(ctx, this)
        } catch (_: Throwable) {}
    }

    fun nodeLabelKeys(): Map<String, String> = try {
        val o = JSONObject(sp.getString("nodeLabelKeys", "{}") ?: "{}")
        o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotBlank() }
    } catch (_: Throwable) { emptyMap() }

    // Метки, чьих имён больше нет в списке, — на ноды с тем же адресом и
    // портом (если у тех своей метки нет). Возвращает «старое → новое».
    fun migrateNodeLabels(current: List<com.zen.blaster.model.Node>): List<Pair<String, String>> {
        val labels = nodeLabels()
        val keys = nodeLabelKeys()
        val names = current.map { it.name }.toSet()
        val moved = mutableListOf<Pair<String, String>>()
        // Тот же сервер под другим адресом. 09.11 Триллер стал отдавать
        // каскады не по имени mos.thriller4ag.com, а прямо по IP
        // 193.111.204.137 — с теми же портами, — и метки за 07.11 (Germany,
        // Netherlands, France…) не нашли своих нод. Порт обязан совпасть, а
        // адрес — либо имя, разрешённое в этот IP (Resolver.lastKnown), либо
        // хотя бы само имя ноды: «Каскад Germany» ⊂ «Каскад Germany_awg
        // (нейросети)».
        fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.toSet()
        fun sameServer(key: String, oldName: String, n: com.zen.blaster.model.Node): Boolean {
            val host = key.substringBeforeLast(':')
            val port = key.substringAfterLast(':').toIntOrNull() ?: return false
            if (n.port != port) return false
            if (host == n.addr) return true
            val a = Resolver.lastKnown(host) ?: host
            val b = Resolver.lastKnown(n.addr) ?: n.addr
            if (a == b) return true
            val w = words(oldName)
            return w.isNotEmpty() && words(n.name).containsAll(w)
        }
        val taken = labels.keys.toMutableSet()
        for ((old, label) in labels) {
            if (old in names) continue
            val key = keys[old] ?: continue
            val n = current.firstOrNull { "${it.addr}:${it.port}" == key && it.name !in taken }
                ?: current.firstOrNull { it.name !in taken && sameServer(key, old, it) } ?: continue
            setNodeLabel(old, null)
            // Адрес — уже нынешний: следующий переезд пойдёт от него.
            setNodeLabel(n.name, label, "${n.addr}:${n.port}")
            taken += n.name
            moved += old to n.name
        }
        // Старым меткам без адреса (поставлены до 3.7.5) — адрес текущей ноды.
        for ((name, _) in nodeLabels()) {
            if (name in keys) continue
            current.firstOrNull { it.name == name }?.let { setNodeLabel(name, nodeLabels()[name], "${it.addr}:${it.port}") }
        }
        return moved
    }

    // Ссылки на отдельные серверы, добавленные вручную (vless://, hy2://…).
    fun manualLinks(): List<String> =
        sp.getStringSet("manualLinks", emptySet())?.toList()?.sorted() ?: emptyList()

    fun addManualLink(link: String) {
        sp.edit().putStringSet("manualLinks", manualLinks().toMutableSet().apply { add(link) }).apply()
        Transfer.autoBackup(ctx, this)
    }

    fun removeManualLink(link: String) {
        sp.edit().putStringSet("manualLinks", manualLinks().toMutableSet().apply { remove(link) }).apply()
        Transfer.autoBackup(ctx, this)
    }

    // ----------------------------------------- аварийный (белосписочный) арсенал
    //
    // Держим ОТДЕЛЬНО от обычных подписок. Когда оператор рубит всё, кроме
    // разрешённого перечня, это последнее, что работает, — искать такую ноду
    // в общей куче из сотни серверов некогда.
    fun wlLinks(): List<String> =
        sp.getStringSet("wlLinks", emptySet())?.toList()?.sorted() ?: emptyList()

    fun addWlLink(link: String) {
        sp.edit().putStringSet("wlLinks", wlLinks().toMutableSet().apply { add(link) }).apply()
        Transfer.autoBackup(ctx, this)
    }

    fun removeWlLink(link: String) {
        sp.edit().putStringSet("wlLinks", wlLinks().toMutableSet().apply { remove(link) }).apply()
        Transfer.autoBackup(ctx, this)
    }

    // ------------------------------------------------- режим белых списков
    //
    // Когда оператор рубит всё, кроме разрешённого перечня сайтов, наружу
    // проходит только трафик, который ВЫГЛЯДИТ походом на разрешённый домен.
    // Подменяем SNI и Host на такой домен, продолжая идти на настоящий IP.
    var whitelistMode: Boolean
        get() = sp.getBoolean("wlMode", false)
        set(v) = sp.edit().putBoolean("wlMode", v).apply()

    // Прикрываемся именно CDN: у операторов в белом списке лежат раздатчики
    // статики VK и Яндекса — картинки, скрипты, видео. Туда ходят все и
    // постоянно, поэтому такой трафик не вызывает вопросов.
    var whitelistDomain: String
        get() = sp.getString("wlDomain", "sun9-1.userapi.com") ?: "sun9-1.userapi.com"
        set(v) = sp.edit().putString("wlDomain", v).apply()

    // ------------------------------------------------- разгон Hysteria2
    //
    // Если скорости НЕ заданы, Hysteria2 работает на BBR: при потерях пакетов
    // он честно сбавляет темп. На мобильной сети потери есть всегда, поэтому
    // скорость и «пердит». Заданные значения включают режим Brutal: ядро
    // держит заявленный темп, не отступая на каждую потерю.
    //
    // Врать нельзя: если поставить больше реального канала, станет ХУЖЕ —
    // клиент будет забивать канал и топить сам себя.
    var hyDownMbps: Int
        get() = sp.getInt("hyDown", 100)
        set(v) = sp.edit().putInt("hyDown", v).apply()

    var hyUpMbps: Int
        get() = sp.getInt("hyUp", 20)
        set(v) = sp.edit().putInt("hyUp", v).apply()

    var hyBoost: Boolean
        get() = sp.getBoolean("hyBoost", true)
        set(v) = sp.edit().putBoolean("hyBoost", v).apply()

    // ------------------------------------------------- раздельное туннелирование
    //
    // Приложения, которые ходят МИМО туннеля — своим настоящим адресом.
    // Нужно для банков, госуслуг, маркетплейсов и всего, что нервничает при
    // виде заграничного IP. Работает через addDisallowedApplication: трафик
    // такого приложения в туннель не заходит вовсе, а не «заходит и выходит».
    //
    // Включается тем же переключателем, что и обход РУ-сайтов (geoRouting):
    // одна кнопка на обе половины, как и просили.
    fun splitApps(): Set<String> = sp.getStringSet("splitApps", emptySet()) ?: emptySet()

    fun setSplitApps(list: Set<String>) =
        sp.edit().putStringSet("splitApps", list).apply()

    // ------------------------------------------------------------------ DNS
    //
    // Номер из DnsChoice.LIST, либо DnsChoice.CUSTOM — тогда берётся dnsCustom.
    // Раньше резолвер был один и зашит намертво; в день, когда оператор его
    // прикрыл, приложение осталось без DNS вообще.
    // По умолчанию больше НЕ Cloudflare (номер 0).
    //
    // С августа 2026 ТСПУ рвёт рукопожатие к 1.1.1.1 и 8.8.8.8 точечно, по их
    // адресам и SNI. Внешне это выглядит хуже, чем полная блокировка: канал
    // живой, сайты «не открываются», и человеку не за что зацепиться. Кто уже
    // выбрал резолвер руками — остаётся на своём, умолчание трогает только
    // тех, кто ни разу не заходил в настройки.
    var dnsProvider: Int
        get() {
            if (!sp.getBoolean("dnsMigrated406", false)) {
                val cur = sp.getInt("dnsProv", DnsChoice.AUTO)
                val next = if (!sp.contains("dnsProv") || cur == DnsChoice.PREFERRED) DnsChoice.AUTO else cur
                sp.edit().putInt("dnsProv", next).putBoolean("dnsMigrated406", true).apply()
                return next
            }
            return sp.getInt("dnsProv", DnsChoice.AUTO)
        }
        set(v) = sp.edit().putInt("dnsProv", v).putBoolean("dnsMigrated406", true).apply()

    var dnsCustom: String
        get() = sp.getString("dnsCustom", "") ?: ""
        set(v) = sp.edit().putString("dnsCustom", v.trim()).apply()

    // НОДЫ, КОТОРЫМ ПОДМЕНА ИМЕНИ ВРЕДИТ.
    //
    //  Клиент умеет откатываться: не встала с подменённым именем — пробует с
    //  собственным. Но открытие жило только до перезапуска, и при каждом
    //  следующем подключении всё начиналось сначала: попытка с подменой,
    //  «peer cert is invalid», отказ, откат. Человек платил за это лишними
    //  секундами и одним неудачным подъёмом каждый раз.
    //
    //  Теперь такие ноды помним. Ключ — тот же, что у выбора сервера
    //  (адрес:порт|имя), так что переехавшая на новый IP нода получит право
    //  на новую попытку — вдруг у неё там всё иначе.
    fun frontHostile(): Set<String> =
        (sp.getString("noFront", "") ?: "").split('\n').filter { it.isNotEmpty() }.toSet()

    fun rememberFrontHostile(key: String) {
        if (key.isEmpty()) return
        val cur = frontHostile()
        if (key in cur) return
        // Держим последние полсотни: список не должен расти бесконечно.
        val next = (cur + key).toList().takeLast(50)
        sp.edit().putString("noFront", next.joinToString("\n")).apply()
    }

    // НОДЫ, КОТОРЫЕ ПОДНИМАЮТСЯ ТОЛЬКО ЧЕРЕЗ XRAY.
    //
    // Серверы Sirius (и не только) настроены под Happ, то есть под Xray: часть
    // из них sing-box не пускает вовсе — «reality verification failed», хотя
    // Xray с теми же ключами проходит за 0,1–0,8 с (проверено 18.10.2026 на
    // de8/srv88/glaveda/paruscamp, gRPC nl7/us7). Раз нода поднялась через
    // Xray после отказа sing-box — запоминаем и в следующий раз идём сразу им.
    fun xrayNodes(): Set<String> =
        (sp.getString("xrayNodes", "") ?: "").split("\n").filter { it.isNotEmpty() }.toSet()

    fun rememberXrayNode(key: String) {
        if (key.isEmpty()) return
        val cur = xrayNodes()
        if (key in cur) return
        sp.edit().putString("xrayNodes", (cur + key).toList().takeLast(200).joinToString("\n")).apply()
    }

    // Ноды (адрес:порт), чей сервер REALITY требует постквантовое приветствие
    // (LightHello.pqNow). Пишем, только когда нода встала с полным Chrome.
    fun pqNodes(): Set<String> =
        (sp.getString("pqNodes", "") ?: "").split("\n").filter { it.isNotEmpty() }.toSet()

    fun rememberPqNode(key: String) {
        if (key.isEmpty()) return
        val cur = pqNodes()
        if (key in cur) return
        sp.edit().putString("pqNodes", (cur + key).toList().takeLast(500).joinToString("\n")).apply()
    }

    fun pqSubs(): Set<String> =
        (sp.getString("pqSubs", "") ?: "").split("\n").filter { it.isNotEmpty() }.toSet()

    fun rememberPqSub(sub: String) {
        val s = sub.trim()
        if (s.isEmpty() || s == "Свои ссылки" || s == "Аварийные") return
        val cur = pqSubs()
        if (s in cur) return
        sp.edit().putString("pqSubs", (cur + s).toList().takeLast(100).joinToString("\n")).apply()
    }

    // Ключи (addr:port) ИИ-выходов, которые не ответили в sing-box pickAi() —
    // уводим их в конец очереди, чтобы рабочие VLESS (напр. DE4) сразу шли в ai-1.
    fun aiBoxBad(): Set<String> =
        (sp.getString("aiBoxBad", "") ?: "").split("\n").filter { it.isNotEmpty() }.toSet()

    fun rememberAiBoxBad(key: String) {
        if (key.isEmpty()) return
        val cur = aiBoxBad()
        if (key in cur) return
        sp.edit().putString("aiBoxBad", (cur + key).toList().takeLast(100).joinToString("\n")).apply()
    }

    fun clearAiBoxBad(key: String) {
        if (key.isEmpty()) return
        val cur = aiBoxBad()
        if (key !in cur) return
        sp.edit().putString("aiBoxBad", (cur - key).joinToString("\n")).apply()
    }

    fun forgetXrayNode(key: String) {
        val cur = xrayNodes()
        if (key !in cur) return
        sp.edit().putString("xrayNodes", (cur - key).joinToString("\n")).apply()
    }

    // ГОНКА ЯДЕР (3.9.9): кто первым поднял ноду НА ЭТОЙ СЕТИ — «xray» или «box».
    //
    // Урок по сети, а не на всю жизнь: 08.12.2026 «ОБХОД № 3» (Hysteria2) шёл
    // через Xray по старой памяти — когда-то на другой сети так вставали две её
    // соседки по адресу, — а sing-box в этой сети взлетал сразу. Урок решает
    // только, кого ждать первым и кому дать фору; поднимают ноду всё равно оба.
    fun coreWin(carrier: String, key: String): String = try {
        JSONObject(sp.getString("coreWins", "{}") ?: "{}").optJSONObject(carrier)
            ?.optString(key).orEmpty().substringBefore('@')
    } catch (_: Throwable) { "" }

    fun rememberCoreWin(carrier: String, key: String, core: String) {
        if (carrier.isEmpty() || key.isEmpty() || core !in setOf("xray", "box")) return
        try {
            val root = JSONObject(sp.getString("coreWins", "{}") ?: "{}")
            val o = root.optJSONObject(carrier) ?: JSONObject()
            o.put(key, "$core@${System.currentTimeMillis()}")
            // 200 свежих на сеть — старое уходит само.
            while (o.length() > 200) {
                val old = o.keys().asSequence()
                    .minByOrNull { o.optString(it).substringAfter('@').toLongOrNull() ?: 0L } ?: break
                o.remove(old)
            }
            root.put(carrier, o)
            sp.edit().putString("coreWins", root.toString()).apply()
        } catch (_: Throwable) {}
    }

    fun forgetFrontHostile(key: String) {
        val next = frontHostile() - key
        sp.edit().putString("noFront", next.joinToString("\n")).apply()
    }

    // Когда в последний раз мерили пинг всего списка. Полный замер — не
    // чаще раза в полчаса; переживает перезапуск, иначе каждое открытие
    // приложения снова запускало бы веер по двум сотням серверов.
    // Тихая проверка модулей ядер: когда была и что нашла («Xray 26.10.29»).
    // Найденное держим и между запусками — по нему горит надпись на главной.
    // Версия модуля ядра, которую снимали (автооткат или «ВЕРНУТЬ ВСТРОЕННОЕ»):
    // сами её больше не ставим, только предлагаем. См. CoreAuto.
    fun rejectedCore(slot: String): String = sp.getString("rejectedCore_$slot", "") ?: ""
    fun setRejectedCore(slot: String, version: String) {
        sp.edit().putString("rejectedCore_$slot", version).apply()
    }

    // Когда последний раз просили снять экономию батареи (не чаще раза в неделю).
    var batteryAskedAt: Long
        get() = sp.getLong("batteryAskedAt", 0L)
        set(v) = sp.edit().putLong("batteryAskedAt", v).apply()

    var lastCoreCheck: Long
        get() = sp.getLong("lastCoreCheck", 0L)
        set(v) = sp.edit().putLong("lastCoreCheck", v).apply()

    var coreOffer: String
        get() = sp.getString("coreOffer", "") ?: ""
        set(v) = sp.edit().putString("coreOffer", v).apply()

    var lastPingAll: Long
        get() = sp.getLong("lastPingAll", 0L)
        set(v) = sp.edit().putLong("lastPingAll", v).apply()

    // НОДЫ, КОТОРЫМ СВЯЗКА С DPI-ЩИТОМ МЕШАЕТ.
    //
    //  Щит режет TLS-приветствие на куски, а часть серверов — особенно всё,
    //  что за CDN, — на такое приветствие не отвечает. Клиент умеет
    //  откатываться: двадцать секунд ждёт через щит, потом пробует напрямую.
    //  Но открытие жило до перезапуска, и в журнале за 30.09–01.10 это
    //  четырнадцать провалов — четырнадцать раз по двадцать секунд впустую,
    //  на одних и тех же нодах. Теперь помним.
    fun chainHostile(): Set<String> =
        (sp.getString("noChain", "") ?: "").split('\n').filter { it.isNotEmpty() }.toSet()

    fun rememberChainHostile(key: String) {
        if (key.isEmpty()) return
        val cur = chainHostile()
        if (key in cur) return
        sp.edit().putString("noChain", (cur + key).toList().takeLast(50).joinToString("\n")).apply()
    }

    // НОДЫ, У КОТОРЫХ СЕРВЕР ПРЕДЪЯВЛЯЕТ ЧУЖОЕ ИМЯ.
    //
    //  Бывает поломка на стороне провайдера: в подписке указано одно имя, а
    //  сервер отдаёт сертификат на другое. Так 6 сентября 2026 встала нода
    //  «ICEbreaker» — подписка вела на sentry.allepal.ee, сервер предъявлял
    //  «*.iperf.uk», и ядро честно отказывалось, раз за разом, по кругу.
    //
    //  Мы такую ноду не бросаем: внешний TLS у XHTTP — это обёртка, а данные
    //  внутри неё всё равно зашифрованы ключами VLESS, и без них сервер
    //  ничего не отдаст. Поэтому для таких нод — и ТОЛЬКО для них — проверку
    //  внешнего имени снимаем, а человеку говорим прямо, что происходит.
    //
    //  Ключ хранения сменён в 3.4 («certOff» → «certOff2»), и это нарочно:
    //  до 3.4 ловец принимал за беду ноды и ошибки СЕРТИФИКАТА DNS-резолвера
    //  (ControlD по неверному адресу, 14.10.2026), и в список попадали
    //  здоровые ноды — с них молча снималась проверка имени. Старый список
    //  выбрасываем целиком; настоящие поломки провайдеров ловец найдёт заново
    //  с первой же попытки.
    fun certMismatch(): Set<String> =
        (sp.getString("certOff2", "") ?: "").split('\n').filter { it.isNotEmpty() }.toSet()

    fun rememberCertMismatch(key: String) {
        if (key.isEmpty()) return
        val cur = certMismatch()
        if (key in cur) return
        sp.edit().putString("certOff2", (cur + key).toList().takeLast(50).joinToString("\n")).apply()
    }

    // Отпечаток TLS этого устройства — выбирается однажды и живёт дальше
    // (см. ConfigBuilder.deviceFp: почему не новый каждую сессию).
    fun deviceFingerprint(): String {
        val cur = sp.getString("tlsFp", "") ?: ""
        // Один раз пересадить с «тяжёлого» отпечатка (chrome/firefox/safari —
        // приветствие с постквантовым ключом больше пакета, 10.11.2026 такие
        // перестали проходить) на лёгкий. Флаг — чтобы выбор человека, если он
        // потом поставит chrome сам, больше не трогать.
        if (cur.isNotEmpty() && (cur !in ConfigBuilder.HEAVY_FP || sp.getBoolean("tlsFpLight", false))) return cur
        val fp = ConfigBuilder.freshFingerprint()
        sp.edit().putString("tlsFp", fp).putBoolean("tlsFpLight", true).apply()
        return fp
    }

    // ПАМЯТЬ УДАЧ ПО ОПЕРАТОРУ: какие ноды поднимались на этой сети и когда.
    //
    //  14.10.2026 на Tele2 одна и та же нода штурмовалась 48 раз (26 провалов),
    //  а соседняя в это же время поднималась 10 раз из 12 — каскад просто не
    //  знал, что на этом операторе работает. Ключ ноды — адрес:порт (имена
    //  провайдеры меняют), время — когда последний раз поднялась.
    fun carrierWins(carrier: String): Map<String, Long> = try {
        val o = JSONObject(sp.getString("carrierWins", "{}") ?: "{}").optJSONObject(carrier)
        o?.keys()?.asSequence()?.associateWith { o.optLong(it) } ?: emptyMap()
    } catch (_: Throwable) { emptyMap() }

    fun rememberCarrierWin(carrier: String, key: String) {
        if (carrier.isEmpty() || key.isEmpty()) return
        try {
            val root = JSONObject(sp.getString("carrierWins", "{}") ?: "{}")
            val o = root.optJSONObject(carrier) ?: JSONObject()
            o.put(key, System.currentTimeMillis())
            // Держим 40 свежих на оператора — старое уходит само.
            if (o.length() > 40) {
                val old = o.keys().asSequence().minByOrNull { o.optLong(it) }
                if (old != null) o.remove(old)
            }
            root.put(carrier, o)
            sp.edit().putString("carrierWins", root.toString()).apply()
        } catch (_: Throwable) {}
    }

    // ПАМЯТЬ ПРОВАЛОВ ПО ОПЕРАТОРУ — первый шаг «змеи».
    //
    //  Удачи мы помнили, провалы — нет: нода, которая на этом операторе
    //  валится раз за разом, снова шла в каскад наравне со всеми. Здесь —
    //  сколько раз ПОДРЯД нода не поднялась на этой сети; удача обнуляет.
    fun carrierLosses(carrier: String): Map<String, Int> = try {
        val o = JSONObject(sp.getString("carrierLosses", "{}") ?: "{}").optJSONObject(carrier)
        o?.keys()?.asSequence()?.associateWith { o.optInt(it) } ?: emptyMap()
    } catch (_: Throwable) { emptyMap() }

    fun rememberCarrierLoss(carrier: String, key: String, lost: Boolean) {
        if (carrier.isEmpty() || key.isEmpty()) return
        try {
            val root = JSONObject(sp.getString("carrierLosses", "{}") ?: "{}")
            val o = root.optJSONObject(carrier) ?: JSONObject()
            if (lost) o.put(key, o.optInt(key) + 1) else o.remove(key)
            if (o.length() > 80) o.keys().asSequence().firstOrNull()?.let { o.remove(it) }
            root.put(carrier, o)
            sp.edit().putString("carrierLosses", root.toString()).apply()
        } catch (_: Throwable) {}
    }

    // Резолвер, который назвала подписка. Хранится, чтобы режим «Авто»
    // работал и до первой загрузки — например сразу после перезапуска.
    var autoDns: String
        get() = sp.getString("autoDns", "") ?: ""
        set(v) = sp.edit().putString("autoDns", v.trim()).apply()

    // Автоматический сброс DNS-кеша при смене сети (Wi-Fi → сотовая и обратно).
    //
    // ЗАЧЕМ: на новой сети адреса нод надо разрешать заново — другой
    // оператор, другие правила, а DoH, который на прошлой сети молчал, на
    // этой может быть жив. Сбрасывается наш кеш адресов и метка «DoH мёртв».
    // Кеш ядра и системный этим не трогаются — см. DnsCacheManager, там
    // объяснено, почему и почему это не страшно.
    //
    // По умолчанию ВКЛЮЧЕН — это безопасно: лишний сброс стоит пару лишних
    // DNS-запросов, а пропущенный сброс стоит минуты без интернета.
    var autoFlushDns: Boolean
        get() = sp.getBoolean("autoFlush", true)
        set(v) = sp.edit().putBoolean("autoFlush", v).apply()

    // Чем ядро разрешает имена ВНУТРИ туннеля (идёт в конфиг).
    fun dnsUrl(): String = DnsChoice.tunnelUrl(dnsProvider, dnsCustom)

    // Чем МЫ разрешаем адрес ноды, пока туннеля ещё нет. Отличается только
    // в режиме «Авто»: совет провайдера хорош внутри канала и опасен снаружи.
    fun preDnsUrl(): String = DnsChoice.preUrl(dnsProvider, dnsCustom)

    // ------------------------------------------- сцеплять ли VPN с ByeDPI
    //
    // ByeDPI задумывался как САМОСТОЯТЕЛЬНАЯ функция: обход без VPN. Но в
    // конфиге он оказался вшит в цепочку — при включённом щите весь трафик
    // ноды шёл через него (detour → dpi-socks). Получилась зависимость,
    // которой не должно было быть: выключаешь щит — и VPN перестаёт работать
    // вовсе, хотя это два независимых механизма.
    //
    // Теперь это ОТДЕЛЬНЫЙ переключатель, а не следствие включённого щита:
    // сцепку можно выключить, не выключая сам щит, и наоборот.
    //
    // Но ПО УМОЛЧАНИЮ она ВКЛЮЧЕНА, и это не лень, а результат проверки на
    // живой сети 14.08.2026 (Tele2/МТС, режим ограничений). Мы отвязали её
    // по умолчанию — и перестали работать ВСЕ ноды разом: и обычная Reality,
    // и обходная через Yandex CDN. Туннель поднимался, а трафик не шёл:
    // «open outbound connection: context deadline exceeded».
    //
    // Вывод: у этих операторов фрагментация ByeDPI — не украшение, а условие,
    // при котором вообще устанавливается соединение с нодой. Выключать её по
    // умолчанию значит отдавать человеку заведомо неработающий клиент.
    var chainVpnViaDpi: Boolean
        get() = sp.getBoolean("chainDpi", true)
        set(v) = sp.edit().putBoolean("chainDpi", v).apply()

    // --------------------------------------------------- чем поднимать ноду
    //
    // 0 — сами решим по транспорту (обычный случай), 1 — только sing-box,
    // 2 — только Xray.
    //
    // Ручной выбор нужен, когда автоматика формально права, а на практике
    // проходит именно второе ядро: они по-разному собирают TLS-приветствие,
    // и сервер бывает согласен ровно с одним. Выбрал руками — значит выбрал:
    // автоматический откат на второе ядро в этом режиме НЕ срабатывает.
    var tunnelEngine: Int
        get() = sp.getInt("tunEngine", 0)
        set(v) = sp.edit().putInt("tunEngine", v).apply()

    // ------------------------------------------------ раздача на компьютер
    //
    // Телефон в режиме модема раздаёт интернет, а компьютер ходит через наш
    // прокси и попадает в туннель. Android не пускает трафик раздачи в TUN
    // (у пересылаемых пакетов нет владельца-приложения, а VPN-правила
    // применяются именно по нему), поэтому прокси — единственный путь без
    // root. Зато компьютер сам решает, идти через туннель или напрямую.
    var lanProxy: Boolean
        get() = sp.getBoolean("lanProxy", false)
        set(v) = sp.edit().putBoolean("lanProxy", v).apply()

    var lanUser: String
        get() = sp.getString("lanUser", "zen") ?: "zen"
        set(v) = sp.edit().putString("lanUser", v.trim()).apply()

    // Пароль на прокси. Пустой — вход свободный, и это опасно: в общей сети
    // таким ретранслятором воспользуется кто угодно, а наружу это пойдёт как
    // наш трафик. Поэтому при первом включении пароль создаётся сам.
    var lanPass: String
        get() = sp.getString("lanPass", "") ?: ""
        set(v) = sp.edit().putString("lanPass", v.trim()).apply()

    fun ensureLanPass(): String {
        if (lanPass.isEmpty()) {
            val abc = "abcdefghijkmnpqrstuvwxyz23456789"   // без похожих 0/o, 1/l
            val r = java.security.SecureRandom()
            lanPass = (1..16).map { abc[r.nextInt(abc.length)] }.joinToString("")
        }
        return lanPass
    }

    // ------------------------------------------------------------ kill switch
    //
    // Когда туннель падает, трафик НЕ должен молча уйти в открытую сеть.
    // Интерфейс остаётся поднятым, но за ним никого нет — пакеты умирают
    // в нём. Снаружи это выглядит как «интернета нет», и это правильное
    // поведение: лучше без сети, чем с засвеченным адресом.
    //
    // По умолчанию ВЫКЛЮЧЕН: включённый по умолчанию оставил бы без связи
    // человека, который просто не понял, почему всё встало.
    var killSwitch: Boolean
        get() = sp.getBoolean("killSwitch", false)
        set(v) = sp.edit().putBoolean("killSwitch", v).apply()

    // --------------------------------------------------------- вид заголовка
    //
    // Готический шрифт зашёл не всем, поэтому надпись сверху настраивается:
    // тап по ней открывает выбор. Пустой текст = «ZEN NITRO».
    var titleText: String
        get() = sp.getString("titleText", "") ?: ""
        set(v) = sp.edit().putString("titleText", titleInput(v)).apply()

    // Стабильный идентификатор гарнитуры. Порядок в меню не влияет на настройки.
    var titleFont: Int
        get() = sp.getInt("titleFont", 0)
        set(v) = sp.edit().putInt("titleFont", v).apply()

    // Кегль в sp. Границы держим здесь, а не в интерфейсе: слишком мелкое
    // не прочитать, слишком крупное наезжает на кнопки справа.
    var titleSize: Int
        get() = sp.getInt("titleSize", 30).coerceIn(TITLE_MIN, TITLE_MAX)
        set(v) = sp.edit().putInt("titleSize", v.coerceIn(TITLE_MIN, TITLE_MAX)).apply()

    // ------------------------------------------------------------- обновления
    //
    // Адрес списка версий. Пустая строка = проверок нет вовсе: никаких
    // походов наружу, никакой кнопки. Так и должно быть у того, кто раздаёт
    // сборку сам и не хочет, чтобы клиент куда-то стучался.
    var updateUrl: String
        get() = sp.getString("updUrl", DEFAULT_UPDATE_URL) ?: DEFAULT_UPDATE_URL
        set(v) {
            if (updateUrl == v.trim()) return
            forgetUpdate()
            sp.edit().putString("updUrl", v.trim()).remove("updAt").apply()
        }

    var updCheckedAt: Long
        get() = sp.getLong("updAt", 0L)
        set(v) = sp.edit().putLong("updAt", v).apply()

    // Последнее известное предложение. Держим на диске, чтобы кнопка была
    // на месте сразу при запуске, а не после ответа сервера.
    var updCode: Int
        get() = sp.getInt("updCode", 0)
        set(v) = sp.edit().putInt("updCode", v).apply()

    var updName: String
        get() = sp.getString("updName", "") ?: ""
        set(v) = sp.edit().putString("updName", v).apply()

    var updNotes: String
        get() = sp.getString("updNotes", "") ?: ""
        set(v) = sp.edit().putString("updNotes", v).apply()

    var updUrl: String
        get() = sp.getString("updApk", "") ?: ""
        set(v) = sp.edit().putString("updApk", v).apply()

    var updSize: Long
        get() = sp.getLong("updSize", 0L)
        set(v) = sp.edit().putLong("updSize", v).apply()

    fun forgetUpdate() = sp.edit()
        .remove("updCode").remove("updName").remove("updNotes")
        .remove("updApk").remove("updSize").apply()

    // Версия скачанных гео-правил. 0 — стоят те, что приехали в сборке.
    var geoVersion: Int
        get() = sp.getInt("geoVer", 0)
        set(v) = sp.edit().putInt("geoVer", v).apply()

    // Произвольные цепочки прокси (Phase 2).
    var chainsJson: String
        get() = sp.getString("chains", "[]") ?: "[]"
        set(v) = sp.edit().putString("chains", v).apply()
    fun chains(): List<ChainProfile> = Chains.parseList(chainsJson)
    fun saveChains(list: List<ChainProfile>) { chainsJson = Chains.serializeList(list); Transfer.autoBackup(ctx, this) }

    // Пользовательские AutoSelector (Phase 2).
    var autoSelectorsJson: String
        get() = sp.getString("autoSelectors", "[]") ?: "[]"
        set(v) = sp.edit().putString("autoSelectors", v).apply()
    fun autoSelectors(): List<AutoSelectorProfile> = AutoSelector.parseList(autoSelectorsJson)
    fun saveAutoSelectors(list: List<AutoSelectorProfile>) { autoSelectorsJson = AutoSelector.serializeList(list); Transfer.autoBackup(ctx, this) }

    // Отредактированные / ручные структурированные ноды (Phase 3).
    var manualNodesJson: String
        get() = sp.getString("manualNodes", "[]") ?: "[]"
        set(v) = sp.edit().putString("manualNodes", v).apply()

    // Структурированные правила маршрутизации (Phase 4).
    var routeRulesJson: String
        get() = sp.getString("routeRules", "") ?: ""
        set(v) = sp.edit().putString("routeRules", v).apply()

    // Автообновление подписок (Phase 5).
    var subServerHours: Int
        get() = sp.getInt("subServerHours", 0)
        set(v) = sp.edit().putInt("subServerHours", v).apply()
    var subAutoUpdateHours: Int
        get() = sp.getInt("subAutoHours", 0)
        set(v) = sp.edit().putInt("subAutoHours", v).apply()
    var subRespectServerInterval: Boolean
        get() = sp.getBoolean("subRespectInterval", true)
        set(v) = sp.edit().putBoolean("subRespectInterval", v).apply()
    var subUpdateWifiOnly: Boolean
        get() = sp.getBoolean("subUpdateWifiOnly", false)
        set(v) = sp.edit().putBoolean("subUpdateWifiOnly", v).apply()
    var subUpdateVpnOnly: Boolean
        get() = sp.getBoolean("subUpdateVpnOnly", false)
        set(v) = sp.edit().putBoolean("subUpdateVpnOnly", v).apply()

    // WebDAV (Phase 5).
    var webdavUrl: String
        get() = sp.getString("webdavUrl", "") ?: ""
        set(v) = sp.edit().putString("webdavUrl", v).apply()
    var webdavUser: String
        get() = sp.getString("webdavUser", "") ?: ""
        set(v) = sp.edit().putString("webdavUser", v).apply()
    var webdavPath: String
        get() = sp.getString("webdavPath", "ZenNitro") ?: "ZenNitro"
        set(v) = sp.edit().putString("webdavPath", v).apply()
    var webdavViaTunnel: Boolean
        get() = sp.getBoolean("webdavViaTunnel", true)
        set(v) = sp.edit().putBoolean("webdavViaTunnel", v).apply()

    // Split tunneling mode: "exclude" | "include" (Phase 7).
    var tunnelProfile: String
        get() = sp.getString("tunnelProfile", "").orEmpty()
        set(value) = sp.edit().putString("tunnelProfile", value).apply()

    fun saveRouting(mode: String, apps: Set<String>) {
        require(mode == "exclude" || (mode == "include" && apps.isNotEmpty()))
        sp.edit().putString("splitMode", mode).putStringSet("splitApps", apps)
            .remove("lastCfg").apply()
        Transfer.autoBackup(ctx, this)
    }

    var splitMode: String
        get() = sp.getString("splitMode", "exclude") ?: "exclude"
        set(v) = sp.edit().putString("splitMode", if (v == "include") "include" else "exclude").apply()

    // Автозапуск VPN после загрузки устройства (по умолчанию выкл, Phase 7).
    var startOnBoot: Boolean
        get() = sp.getBoolean("startOnBoot", false)
        set(v) = sp.edit().putBoolean("startOnBoot", v).apply()

    fun subscriptions(): List<Subscription> {
        val raw = sp.getString("subs", null) ?: return defaultSubs()
        return try {
            val arr = JSONArray(raw)
            val all = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name")
                val url = o.optString("url")
                if (url.isBlank()) null else Subscription(name, url)
            }
            all.distinctBy { it.url.trim() }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun saveSubscriptions(list: List<Subscription>) {
        val arr = JSONArray()
        list.distinctBy { it.url.trim() }.forEach { arr.put(JSONObject().put("name", it.name).put("url", it.url)) }
        sp.edit().putString("subs", arr.toString()).apply()
        Transfer.autoBackup(ctx, this)
    }

    // Имя подписки — по умолчанию адрес сервера, и у одного провайдера их
    // бывает несколько на одном хосте (у Sirius — Main и Ultra на
    // s.creati.men): обе звались «s.creati.men», а их ноды сливались в одну
    // группу. Совпадения разводим номером, а после первой загрузки имя
    // заменяется заголовком самой панели (см. Subscriptions.renamed).
    // false — такая ссылка уже есть.
    fun addSubscription(name: String, url: String): Boolean {
        val cur = subscriptions()
        if (cur.any { SubscriptionSources.key(it.url) == SubscriptionSources.key(url) }) return false
        saveSubscriptions(cur + Subscription(uniqueSubName(name), url))
        return true
    }

    fun uniqueSubName(base: String, exceptUrl: String = ""): String {
        val taken = subscriptions().filter { it.url != exceptUrl }.map { it.name }.toSet()
        if (base !in taken) return base
        var i = 2
        while ("$base ($i)" in taken) i++
        return "$base ($i)"
    }

    fun renameSubscription(url: String, name: String) =
        saveSubscriptions(subscriptions().map { if (it.url == url) it.copy(name = name) else it })

    // По ССЫЛКЕ, а не по номеру строки. Номер брался из списка на экране, а
    // список в настройках мог уже поменяться (сведение повторов, имя от
    // панели): 01.11.2026 «удалить» у Sirius снесла соседнюю FastLane.
    fun removeSubscription(url: String) =
        saveSubscriptions(subscriptions().filter { it.url.trim() != url.trim() })

    // ПУСТО — И ТАК ДОЛЖНО БЫТЬ.
    //
    // Здесь лежали две рабочие подписки с личными токенами. В сборке, которую
    // раздают людям, их быть не может: токен один на всех, провайдер видит
    // массовые подключения с одного ключа и закрывает его — вместе с доступом
    // у владельца. Свои подписки пользователь добавляет сам в настройках.
    private fun defaultSubs(): List<Subscription> = emptyList()
}
