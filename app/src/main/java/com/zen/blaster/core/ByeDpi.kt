package com.zen.blaster.core


// ============================================================================
//  DPI-щит — локальный SOCKS5 с нарезкой первого пакета TLS (обход без рута).
//
//  С 4.0 движок наш: libzenspark.so на SPARK (см. Spark.kt и spark/). Имя
//  объекта осталось от ByeDPI — он теперь запасной движок (Prefs.dpiLegacy
//  или если наша библиотека не загрузилась).
//
//  Щит работает ТОЛЬКО как SOCKS-провайдер на 127.0.0.1. Единственный TUN
//  держит sing-box — поэтому конфликта с VPN нет.
// ============================================================================
object ByeDpi {

    // Порт щита. Был зашит намертво — и это стоило нам подъёмов: прошлый
    // экземпляр ещё держит сокет, новый молча падает («ByeDPI завершился
    // (код 0)»), а нода идёт ЧЕРЕЗ щит и остаётся без выхода. Симптом при
    // этом самый обманчивый: сервер жив, отвечает на пинг, а туннель не
    // встаёт. Теперь берём свободный, как для остальных наших портов.
    private const val FIRST = 1080
    private const val LAST = 1100

    @Volatile
    var port: Int = FIRST
        private set

    fun claim(): Int {
        for (p in FIRST..LAST) if (ClashApi.free(p, reuse = true)) { port = p; return p }
        port = FIRST
        return FIRST
    }

    @Deprecated("Порт больше не постоянный — берите ByeDpi.port")
    const val PORT = 1080

    // name — что видит человек; args — те же приёмы для запасного ByeDPI.
    data class Strategy(val name: String, val args: List<String>)

    // Номер стратегии уходит в наш щит как есть (spark/src/zen_shield.adb,
    // Chain_Kind): каждая — цепочка приёмов, щит идёт по ней сам, если сервер
    // на приветствие промолчал, сбросил или ответил не рукопожатием, и
    // запоминает удачный приём для адреса. Порядок цепочек выведен замерами
    // через ТСПУ домашнего провайдера (декабрь 2026): простая нарезка и
    // одиночный disorder там глохнут, а «мульти», нарезка TLS-записи и OOB по
    // имени открывают всё, что закрыто по SNI.
    //
    // Отдельная беда — «заморозка»: ТСПУ пропускает к зарубежному хостингу
    // (Cloudflare, Fastly) первые 10–20 КБ и глушит поток насовсем, если не
    // узнал в нём имени настоящего сайта, — а нарезка именно имя и прячет.
    // Помогает подстава: целое приветствие с именем известного незапрещённого
    // сайта (*.vk.com той же длины; замер 09.12: годится и *.google.com, и
    // *.iana.org, а выдуманное случайное имя — нет),
    // которое проходит все DPI, но до сервера не долетает (TTL на прыжок
    // короче сервера — щит меряет расстояние сам). Поэтому подстава есть в
    // каждой цепочке, а заметив заморозку, щит сразу переводит на неё и
    // адрес, и всю сеть хостинга.
    //
    // Аргументы ByeDPI — для запасного движка; -A t,r,s значит «следующая
    // группа, если сброс, редирект или ошибка TLS». (До 4.0 здесь были -Ft и
    // -Am, которых ByeDPI не знает, — три стратегии из шести не вставали.)
    val STRATEGIES = listOf(
        Strategy("Бронебойная (авто, 4 приёма)",
            listOf("-Kt", "-d1", "-s2", "-s1+s", "-At,r,s", "-r1+s", "-s1", "-At,r,s", "-o1+s")),
        Strategy("Классическая (OOB по имени)",
            listOf("-Kt", "-o1+s", "-At,r,s", "-r1+s", "-s1", "-At,r,s", "-d1", "-s1+s")),
        Strategy("Агрессивная (подстава + запись)",
            listOf("-Kt", "-r1+s", "-f-1", "-t8", "-At,r,s", "-d1", "-s1+s")),
        Strategy("Мульти-сплит",
            listOf("-Kt", "-d1", "-s2", "-s1+s", "-At,r,s", "-r1+s", "-s1")),
        Strategy("Мягкая (сначала без нарезки)",
            listOf("-Kt", "-At,r,s", "-r1+s", "-s1", "-At,r,s", "-d1", "-s1+s")),
        Strategy("Максимальная (подставной пакет)",
            listOf("-Kt", "-s1", "-f-1", "-t8", "-At,r,s", "-r1+s", "-s1"))
    )

    // Каким движком щит работает сейчас — для журнала и подписи в режимах.
    @Volatile var engine: String = com.zen.blaster.vpn.DpiService.ENGINE_SPARK; private set

    @Volatile var running: Boolean = false; private set

    @Volatile private var app: android.content.Context? = null
    @Volatile private var conn: android.content.ServiceConnection? = null
    @Volatile private var intent: android.content.Intent? = null
    @Volatile private var log: (String) -> Unit = {}

    // Перезапуски после падений — с пределом. Чужой C-код может падать
    // по кругу на одном и том же соединении; поднимать его бесконечно значит
    // жечь батарею и засыпать журнал. Пять раз за десять минут — и хватит.
    private val restarts = ArrayDeque<Long>()
    private const val RESTART_WINDOW = 10 * 60_000L
    private const val RESTART_MAX = 5

    // Запустить щит. Сам он живёт в отдельном процессе (vpn/DpiService) —
    // почему, подробно там. Здесь только привязка и ожидание порта.
    fun start(ctx: android.content.Context, strategyIndex: Int, onLog: (String) -> Unit) =
        start(ctx, strategyIndex, onLog, Prefs(ctx).dpiLegacy || !Spark.available)

    private fun start(ctx: android.content.Context, strategyIndex: Int, onLog: (String) -> Unit,
                      legacy: Boolean) {
        if (running) return
        claim()
        val idx = if (strategyIndex in STRATEGIES.indices) strategyIndex else 0
        val s = STRATEGIES[idx]
        val a = ctx.applicationContext
        app = a
        log = onLog
        restarts.clear()
        engine = if (legacy) com.zen.blaster.vpn.DpiService.ENGINE_BYEDPI
                 else com.zen.blaster.vpn.DpiService.ENGINE_SPARK
        onLog(if (legacy) "🛡️ DPI-щит (запасной движок ByeDPI): ${s.name}"
              else "🛡️ DPI-щит Zen (SPARK): ${s.name}")
        // ВАЖНО: ByeDPI ждёт СКЛЕЕННЫЕ короткие опции ("-i127.0.0.1", "-p1080"),
        // раздельные ("-i", "127.0.0.1") парсер отвергает → возврат -1.
        val args = (listOf("ciadpi", "-i127.0.0.1", "-p$port") + s.args).toTypedArray()
        intent = android.content.Intent(a, com.zen.blaster.vpn.DpiService::class.java)
            .putExtra(com.zen.blaster.vpn.DpiService.EXTRA_ENGINE, engine)
            .putExtra(com.zen.blaster.vpn.DpiService.EXTRA_PORT, port)
            .putExtra(com.zen.blaster.vpn.DpiService.EXTRA_STRATEGY, idx)
            .putExtra(com.zen.blaster.vpn.DpiService.EXTRA_ARGS, args)
        running = true
        bind()
        // Ждём, пока щит начнёт принимать соединения: ядро пойдёт в его порт
        // сразу после нас. Раньше здесь была пауза вслепую на 400 мс.
        if (waitPort()) return
        if (!legacy) {
            // Наш щит не встал (такого не видели, но прошивки бывают разные) —
            // не оставляем человека без щита: тот же порт, запасной движок.
            onLog("⚠️ Щит SPARK не открыл порт за 3 с — включаю запасной движок ByeDPI")
            Blackbox.note("⚠️ щит SPARK не встал — откат на ByeDPI")
            stop()
            Thread.sleep(600)   // процесс :dpi гасится в onUnbind
            start(ctx, idx, onLog, legacy = true)
        } else onLog("⚠️ DPI-щит не открыл порт $port за 3 с")
    }

    private fun waitPort(): Boolean {
        for (i in 1..40) {
            if (!ClashApi.free(port, reuse = true)) return true
            Thread.sleep(75)
        }
        return false
    }

    private fun bind() {
        val a = app ?: return
        val i = intent ?: return
        val c = object : android.content.ServiceConnection {
            override fun onServiceConnected(n: android.content.ComponentName?, b: android.os.IBinder?) {}
            // Процесс щита умер, а привязку мы не снимали — значит упал.
            // Туннель при этом жив: раньше в этот момент умирало всё
            // приложение вместе с ним.
            //
            // Сам Android такую привязку НЕ восстанавливает — проверено на
            // телефоне 1 октября 2026: после падения процесс щита не вернулся
            // и через полминуты, а привязка висела помеченной DEAD. Поэтому
            // поднимаем сами.
            override fun onServiceDisconnected(n: android.content.ComponentName?) = revive(this)
            override fun onBindingDied(n: android.content.ComponentName?) = revive(this)
        }
        conn = c
        a.bindService(i, c,
            android.content.Context.BIND_AUTO_CREATE or android.content.Context.BIND_IMPORTANT)
    }

    @Synchronized
    private fun revive(dead: android.content.ServiceConnection) {
        // Падение уже обработано (пришли оба вызова) или щит выключают сами.
        if (!running || conn !== dead) return
        conn = null
        try { app?.unbindService(dead) } catch (_: Throwable) {}

        val now = android.os.SystemClock.elapsedRealtime()
        while (restarts.isNotEmpty() && now - restarts.first() > RESTART_WINDOW) restarts.removeFirst()
        if (restarts.size >= RESTART_MAX) {
            running = false
            log("❌ DPI-щит падает раз за разом — оставляю его выключенным.")
            log("   Туннель работает и без него. Смените стратегию щита в настройках.")
            Blackbox.note("❌ DPI-щит упал $RESTART_MAX раз за 10 минут — выключен до переподключения")
            return
        }
        restarts.addLast(now)
        // Наш щит упал второй раз подряд — дальше запасной движок. Падать
        // ему не из чего (доказательство), но процесс может убить и система,
        // и прошивка; гонять по кругу то, что не держится, не будем.
        if (engine == com.zen.blaster.vpn.DpiService.ENGINE_SPARK && restarts.size >= 2) {
            engine = com.zen.blaster.vpn.DpiService.ENGINE_BYEDPI
            intent = intent?.putExtra(com.zen.blaster.vpn.DpiService.EXTRA_ENGINE, engine)
            log("⚠️ Щит SPARK падает — перехожу на запасной движок ByeDPI")
        }
        log("⚠️ DPI-щит упал — туннель жив, поднимаю щит заново")
        Blackbox.note("⚠️ процесс DPI-щита упал; туннель не пострадал, щит перезапускается")
        // Щит встаёт на тот же порт: на него уже смотрит конфиг ядра.
        kotlin.concurrent.thread(name = "dpi-revive", isDaemon = true) {
            Thread.sleep(500)
            synchronized(this@ByeDpi) {
                if (!running || conn != null) return@thread
                bind()
            }
            if (waitPort()) log("✅ DPI-щит снова в строю")
        }
    }

    @Synchronized
    fun stop() {
        val c = conn
        running = false
        conn = null
        log = {}
        intent = null
        if (c != null) try { app?.unbindService(c) } catch (_: Throwable) {}
    }
}
