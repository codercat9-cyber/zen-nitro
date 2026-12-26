package com.zen.blaster.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.zen.blaster.MainActivity
import com.zen.blaster.core.AmneziaCore
import com.zen.blaster.core.Resolver
import com.zen.blaster.model.AwgProfile
import org.json.JSONObject

// ============================================================================
//  ZenAwgService — туннель на ядре AmneziaWG (WireGuard, AWG 1.0 … AWG 3).
//
//  Живёт в отдельном процессе (:awg), поэтому со Stats из UI-процесса общается
//  broadcast'ами, а не напрямую.
//
//  Запасное ядро старой ветки (AWG 1.x) — та же служба в своём процессе
//  (:awg1), см. ZenAwgLegacyService ниже. Если основное ядро не дождалось
//  рукопожатия, а конфиг старому ядру по силам, пробуем ещё раз на нём.
// ============================================================================
open class ZenAwgService : VpnService() {

    // Какое ядро у этого процесса. Переопределяет запасная служба.
    protected open val legacyCore = false
    private val slot get() = if (legacyCore) com.zen.blaster.core.CoreModules.AWG_LEGACY
                             else com.zen.blaster.core.CoreModules.AWG

    companion object {
        const val ACTION_START = "com.zen.blaster.AWG_START"
        const val ACTION_STOP = "com.zen.blaster.AWG_STOP"
        const val EXTRA_PROFILE = "profile"          // AwgProfile в JSON
        const val EXTRA_OPTS = "opts"                // AwgOpts в JSON — настройки Zen для туннеля

        // Обратная связь в UI-процесс.
        const val BROADCAST = "com.zen.blaster.AWG_STATE"
        const val B_CONNECTED = "connected"
        const val B_STAGE = "stage"
        const val B_LOG = "log"
        const val B_UP = "up"
        const val B_DOWN = "down"
        const val B_HANDSHAKE = "handshake"
        const val B_PING = "ping"
        const val B_EXIT_PLACE = "exitPlace"
        const val B_EXIT_IP = "exitIp"
        const val B_ENDPOINT = "peerEndpoint"
        const val B_SERVER_IP = "peerIp"
        const val B_CORE = "awgCore"
        // Привязка из главного процесса: вывести его сокет мимо туннеля (см. protectBinder).
        const val ACTION_PROTECT = "com.zen.blaster.AWG_PROTECT"
        const val TX_PROTECT = 1

        private const val CHANNEL = "zen_awg"
        private const val NOTIF_ID = 2

        // Остановить туннель Amnezia, на каком бы ядре он ни шёл. Запасную
        // службу будим, только если она и правда работает: иначе ради одной
        // команды «стоп» система подняла бы лишний процесс.
        // Поднять туннель Amnezia — вместе с настройками Zen, которые его
        // касаются (AwgOpts): процесс :awg свои копии настроек не обновляет.
        fun start(ctx: Context, profileJson: String) {
            val p = com.zen.blaster.core.Prefs(ctx)
            val opts = com.zen.blaster.core.AwgOpts.of(p).toJson()
            p.awgOpts = opts
            androidx.core.content.ContextCompat.startForegroundService(ctx,
                Intent(ctx, ZenAwgService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_PROFILE, profileJson)
                    putExtra(EXTRA_OPTS, opts)
                })
        }

        fun stopAll(ctx: Context) {
            ctx.startService(Intent(ctx, ZenAwgService::class.java).apply { action = ACTION_STOP })
            if (com.zen.blaster.core.Prefs(ctx).awgLegacyRunning)
                ctx.startService(Intent(ctx, ZenAwgLegacyService::class.java).apply { action = ACTION_STOP })
        }
    }

    // PROTECT ДЛЯ ГЛАВНОГО ПРОЦЕССА (22–24.11.2026).
    //
    // Ядро Amnezia живёт в процессе :awg, а пинги нод, подписки, проверки сети —
    // в главном. protect() есть только у службы VPN, и под Amnezia главный процесс
    // выйти мимо туннеля не мог: привязка к сети оператора изнутри своего же VPN —
    // EPERM. Его сокеты шли в туннель: пинги нод мерили путь через сервер AWG
    // или пропадали, «встряска радио» писала «сеть оператора сама молчит», когда
    // молчал туннель (журнал 23–24.11 — 17 раз). Теперь главный процесс отдаёт
    // сюда копию дескриптора сокета (ParcelFileDescriptor через binder), служба
    // зовёт protect(fd) — метка ставится на сам сокет, общий для обоих процессов.
    // Только своему приложению: чужой UID отвергаем.
    private val protectBinder = object : android.os.Binder() {
        override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
            if (code != TX_PROTECT) return super.onTransact(code, data, reply, flags)
            if (android.os.Binder.getCallingUid() != android.os.Process.myUid()) { reply?.writeInt(0); return true }
            val pfd = try { data.readFileDescriptor() } catch (_: Throwable) { null }
            val ok = try { pfd != null && protect(pfd.fd) } catch (_: Throwable) { false }
            try { pfd?.close() } catch (_: Throwable) {}
            reply?.writeInt(if (ok) 1 else 0)
            return true
        }
    }

    override fun onBind(intent: Intent?): android.os.IBinder? =
        if (intent?.action == ACTION_PROTECT) protectBinder else super.onBind(intent)

    @Volatile private var tunFd: ParcelFileDescriptor? = null
    private val tunLock = Any()
    private val epoch = java.util.concurrent.atomic.AtomicInteger(0)
    private val statsGen = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var statsRunning = false
    private var profile: AwgProfile? = null
    @Volatile private var opts = com.zen.blaster.core.AwgOpts()
    // Рукопожатия не было, но kill switch: туннель держим (трафик закрыт) и
    // ждём сервер — «Подключено» скажем по первому пришедшему байту.
    @Volatile private var held = false
    private val ownProtectorTcp: (java.net.Socket) -> Boolean = { s -> protect(s) }
    private val ownProtectorUdp: (java.net.DatagramSocket) -> Boolean = { s -> protect(s) }

    private fun tryStartForeground(text: String): Boolean = try {
        startForeground(NOTIF_ID, notif(text))
        true
    } catch (t: Throwable) {
        android.util.Log.w("ZenAwg", "startForeground: ${t.javaClass.simpleName}: ${t.message}")
        false
    }

    private fun stopEarly() {
        tryStartForeground("Остановка…")
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AmneziaCore.legacy = legacyCore
        // Модуль ядра, если поставлен (см. CoreModules). Задаём до первой
        // загрузки библиотеки в этом процессе.
        com.zen.blaster.core.CoreModules.active(this, slot).let {
            AmneziaCore.modulePath = it?.path
            AmneziaCore.moduleVersion = it?.version
        }
        com.zen.blaster.core.Blackbox.initRemote(this)
        // Физическая сеть (для встряски радио и выбора сокета) ищется через
        // Resolver — в этом процессе его тоже надо привязать к контексту,
        // иначе physical() всегда пуст и встряска молча не срабатывает.
        Resolver.attach(this)
        // Свои служебные сокеты этого процесса (встряска радио, разбор линии,
        // проверка сети) — мимо туннеля, как у службы sing-box.
        com.zen.blaster.core.Bypass.protector = ownProtectorTcp
        com.zen.blaster.core.Bypass.protectorUdp = ownProtectorUdp
        if (intent?.action == ACTION_STOP) { stop(); return START_NOT_STICKY }
        // Новый подъём отменяет отложенное «погасить процесс» от прошлого «стоп».
        main.removeCallbacks(suicide)
        val prefs = com.zen.blaster.core.Prefs(this)
        // ПОДНЯЛА СИСТЕМА (always-on, перезапуск убитого процесса), а человек
        // с тех пор ушёл на sing-box — не перехватываем у него VPN. Иначе
        // туннель Amnezia поднимался поверх рабочего sing-box, и тот рвался.
        if (intent?.action != ACTION_START && prefs.engineAwgFile == false) {
            stopEarly(); return START_NOT_STICKY
        }
        opts = com.zen.blaster.core.AwgOpts.fromJson(intent?.getStringExtra(EXTRA_OPTS))
            ?: com.zen.blaster.core.AwgOpts.fromJson(prefs.awgOpts) ?: com.zen.blaster.core.AwgOpts.of(prefs)
        val json = intent?.getStringExtra(EXTRA_PROFILE) ?: prefs.lastAwg
        if (json.isBlank()) {
            say(log = "⚠️ Профиль Amnezia не задан — импортируйте конфиг.")
            stopEarly(); return START_NOT_STICKY
        }
        if (!tryStartForeground("Подключение…")) {
            stopSelf(); return START_NOT_STICKY
        }
        val gen = epoch.incrementAndGet()
        startPending = true
        kotlin.concurrent.thread(name = "awg-start", isDaemon = true) {
            try { startBlocking(json, gen) } finally { if (epoch.get() == gen) startPending = false }
        }
        return START_STICKY
    }

    private fun startBlocking(json: String, gen: Int) {
        try {
            if (epoch.get() != gen) return
            // Новый старт поверх работающего ядра (смена профиля, повторное
            // нажатие) — сперва гасим прежнее. Иначе в процессе оставались
            // два живых устройства AWG, и старое продолжало слать пакеты.
            synchronized(tunLock) {
                if (AmneziaCore.running || tunFd != null) {
                    statsRunning = false
                    statsGen.incrementAndGet()
                    held = false
                    unwatchNetwork()
                    com.zen.blaster.core.RadioKeeper.stop()
                    AmneziaCore.down()
                    try { tunFd?.close() } catch (_: Exception) {}
                    tunFd = null
                    com.zen.blaster.core.Blackbox.abandon("переключение профиля")
                }
            }
            if (epoch.get() != gen) return
            val p = AwgProfile.fromJson(JSONObject(json))
            profile = p
            serverIp = ""
            val coreName = if (legacyCore) "запасное ${AmneziaCore.label()} (AWG 1.x)"
                           else AmneziaCore.label()
            // Сеанс в журнале — как у sing-box и Xray. Раньше попытки Amnezia
            // в журнал не попадали вовсе: 14 октября 2026 от пяти провалов
            // осталось пять одинаковых строк «сервер не ответил» без единой
            // подробности, и причину пришлось искать в чужом приложении.
            com.zen.blaster.core.Blackbox.session(p.name, listOf(
                "сеть: ${com.zen.blaster.core.NetInfo.line(this)}",
                "нода: «${p.name}» [${p.badge()}] ${p.host}:${p.port}",
                "ядро: AmneziaWG $coreName",
                // Только НАЗВАНИЯ параметров: значения — это ключи и подпись
                // маскировки, журнал уходит наружу.
                "параметры: " + (p.junk.keys.joinToString(" ").ifEmpty { "нет (чистый WireGuard)" }) +
                    (if (p.keepaliveRange.isNotEmpty()) " keepalive-диапазон" else ""),
                "MTU ${p.mtu} · DNS ${p.dns.joinToString(", ").ifEmpty { "не задан" }}" +
                    (if (p.raw.isEmpty()) " · профиль из старой версии (без исходника)" else ""),
                "настройки Zen: " + listOfNotNull(
                    if (opts.holdAwake) "не усыплять" else null,
                    if (opts.killSwitch) "kill switch" else null,
                    if (opts.autoReconnect) "авто-реконнект" else null,
                    if (opts.antiMl) "маскировка от ИИ" else null,
                    if (opts.bypassApps.isNotEmpty()) "мимо туннеля ${opts.bypassApps.size} прил." else null
                ).joinToString(", ").ifEmpty { "ничего" }
            ))
            say(stage = "Поднимаю ядро ${p.badge()}…",
                log = "🚀 Ядро AmneziaWG ${AmneziaCore.version()} · ${p.badge()}" +
                    (if (AmneziaCore.loadedPath != null) " · модуль" else ""))
            // Модуль был задан, но не загрузился — работаем на встроенном и
            // засчитываем отказ модулю (после трёх подряд он выключится).
            if (AmneziaCore.modulePath != null && AmneziaCore.loadedPath == null) {
                say(log = "⚠️ Модуль ядра не загрузился (${AmneziaCore.moduleError.take(120)}) — работаю на встроенном")
                com.zen.blaster.core.CoreModules.report(this, slot, false, "не загрузился: ${AmneziaCore.moduleError.take(80)}")
            }

            // Имя сервера разрешаем сами: внутри Go-ядра системного резолвера
            // может не оказаться, а системный DNS оператор ещё и подменяет.
            say(stage = "Ищу сервер…")
            val ip = Resolver.resolve(p.host)
            if (epoch.get() != gen) return
            if (ip == null) { fail("не удалось разрешить ${p.host}"); return }
            if (ip != p.host) say(log = "🔎 ${p.host} → $ip")

            val pfd = buildTun(p) ?: run { fail("нет разрешения VPN"); return }
            if (epoch.get() != gen) { try { pfd.close() } catch (_: Exception) {}; return }
            synchronized(tunLock) {
                try { tunFd?.close() } catch (_: Exception) {}
                tunFd = pfd
            }

            // Ядро забирает дескриптор себе — отдаём его detachFd(), иначе
            // ParcelFileDescriptor закроет его у нас под ногами.
            val fd = synchronized(tunLock) {
                val owned = tunFd ?: return
                tunFd = null
                owned.detachFd()
            }
            val uapi = AmneziaCore.buildUapi(p, ip, legacyCore, antiMl = opts.antiMl)
            if (AmneziaCore.lastFix.isNotEmpty()) say(log = "🔧 Конфиг Amnezia: ${AmneziaCore.lastFix}")
            if (AmneziaCore.lastMask.isNotEmpty()) say(log = "🛡 Маскировка от ИИ (AWG 3, только наша сторона): ${AmneziaCore.lastMask}")
            serverIp = ip
            say(stage = "Устанавливаю соединение…")
            val h = AmneziaCore.up("zen0", fd, uapi)
            if (epoch.get() != gen) { AmneziaCore.down(); return }
            if (h < 0) {
                // Причину говорит само ядро: «invalid UAPI device key: …»,
                // «S1 must be more then 12 to use headerProtection» и т.п.
                val why = AmneziaCore.lastError().ifEmpty { "без объяснений" }
                if (AmneziaCore.loadedPath != null &&
                    com.zen.blaster.core.CoreModules.report(this, slot, false, "не принял конфиг: ${why.take(80)}"))
                    say(log = "↩️ Модуль ядра трижды не принял конфиг — выключен, дальше встроенное")
                fail("ядро AmneziaWG не приняло конфиг: $why")
                return
            }

            // Сокет наружу обязан идти мимо туннеля, иначе трафик зациклится.
            protectSockets()

            if (!waitHandshake(gen)) {
                if (epoch.get() != gen) return
                // Разбор линии — пока туннель ещё стоит и protect работает.
                probeLine(p, ip, "рукопожатие не прошло")
                if (!legacyCore && p.legacyCapable()) {
                    handOverToLegacy(json); return
                }
                // KILL SWITCH: туннель не гасим — трафик закрыт, пока сервер
                // молчит, а сторож меняет поток и ждёт. Раньше здесь всегда
                // «отключаюсь» — и трафик шёл мимо, с настоящим адресом.
                if (opts.killSwitch) {
                    held = true
                    com.zen.blaster.core.Blackbox.outcome(false, "рукопожатие не прошло — kill switch: туннель держу закрытым, жду сервер")
                    say(stage = "Сервер молчит — трафик закрыт, жду",
                        log = "🔒 Kill switch: сервер не ответил — трафик закрыт, туннель держу и пробую дальше (новый поток каждые 15 с)")
                    if (epoch.get() != gen) return
            holdAwake()
                    startStats()
                    updateNotif("Сервер молчит — трафик закрыт")
                    return
                }
                fail("сервер не ответил на рукопожатие за 24 с" +
                    (if (p.raw.isEmpty() && p.badge() != "WireGuard")
                        " — профиль добавлен старой версией Zen и мог потерять параметры AWG 3: добавьте конфиг заново"
                     else " — сервер выключен, ключи не те или UDP до него режут"))
                return
            }
            if (epoch.get() != gen) return
            holdAwake()
            com.zen.blaster.core.Blackbox.outcome(true, "рукопожатие прошло")
            if (AmneziaCore.loadedPath != null) com.zen.blaster.core.CoreModules.report(this, slot, true)
            if (legacyCore) com.zen.blaster.core.Prefs(this).awgLegacyRunning = true
            say(connected = true, stage = "")
            startStats()
            askWhereWeAre(p)
            updateNotif(null)
        } catch (t: Throwable) {
            fail(t.message ?: "ошибка ядра")
        }
    }

    private fun protectSockets() {
        for (s in AmneziaCore.sockets()) {
            if (!protect(s)) {
                say(log = "⚠️ protect($s) вернул false — возможна петля сокета Amnezia")
            }
        }
    }

    // TUN под профиль. Отдельно — его же строит и переподъём на лету (rebuild).
    private fun buildTun(p: AwgProfile): ParcelFileDescriptor? {
        val b = Builder()
        b.setSession("ZEN NITRO · ${p.badge()}")
        b.setMtu(p.mtu)
        for (a in p.addresses) {
            val slash = a.indexOf('/')
            val addr = if (slash < 0) a.trim() else a.substring(0, slash).trim()
            val len = if (slash < 0) (if (addr.contains(':')) 128 else 32)
                      else a.substring(slash + 1).trim().toIntOrNull() ?: continue
            try { b.addAddress(addr, len) } catch (_: Exception) {}
        }
        var hasV4Default = false
        var hasV6Route = false
        for (r in p.allowedIps) {
            val slash = r.indexOf('/')
            val addr = if (slash < 0) r.trim() else r.substring(0, slash).trim()
            val len = if (slash < 0) (if (addr.contains(':')) 128 else 32)
                      else r.substring(slash + 1).trim().toIntOrNull() ?: continue
            if (addr == "0.0.0.0" && len == 0) hasV4Default = true
            if (addr.contains(':')) hasV6Route = true
            try { b.addRoute(addr, len) } catch (_: Exception) {}
        }
        // Закрываем утечку IPv6, если профиль маршрутизирует весь IPv4 без IPv6.
        if (hasV4Default && !hasV6Route) {
            try { b.addRoute("::", 0) } catch (_: Exception) {}
        }
        if (p.dns.isNotEmpty()) {
            for (d in p.dns) try { b.addDnsServer(d) } catch (_: Exception) {}
        } else {
            // Без DNS в профиле запросы уходили бы в физическую сеть оператора.
            try { b.addDnsServer("1.1.1.1") } catch (_: Exception) {}
        }
        // Раздельное туннелирование: includeApps и excludeApps взаимоисключающие в Android VpnService.
        if (opts.includeApps.isNotEmpty() || p.includeApps.isNotEmpty()) {
            val allowed = if (opts.includeApps.isNotEmpty()) opts.includeApps else p.includeApps.toSet() - opts.bypassApps
            var installed = false
            for (pkg in allowed) try { b.addAllowedApplication(pkg); installed = true } catch (_: Exception) {}
            check(installed) { "В списке VPN нет установленных приложений" }
        } else {
            val excluded = LinkedHashSet<String>()
            excluded.addAll(p.excludeApps)
            excluded.addAll(opts.bypassApps)
            excluded.add(com.zen.blaster.core.ConfigBuilder.TRAP_PKG)
            for (pkg in excluded) try { b.addDisallowedApplication(pkg) } catch (_: Exception) {}
        }
        // Не лимитный, если сеть под ним не лимитная — как у sing-box (иначе
        // под Amnezia Wi-Fi для системы «мобильный трафик»: обновления ждут,
        // «Экономия трафика» душит фон).
        if (Build.VERSION.SDK_INT >= 29) try { b.setMetered(false) } catch (_: Exception) {}
        return b.establish()
    }

    // НЕ УСЫПЛЯТЬ, ПОКА РАБОТАЕТ ТУННЕЛЬ (Prefs.holdAwake — на Xiaomi включено
    // с завода). У sing-box это было с 3.6, а процесс Amnezia его не видел:
    // HyperOS усыпляла :awg в кармане, ядро переставало отвечать, и туннель
    // «рвался» — после разблокировки поднимался заново.
    private val wakeLock = Any()
    private var wake: android.os.PowerManager.WakeLock? = null
    private fun holdAwake() {
        if (!opts.holdAwake) return
        synchronized(wakeLock) {
            if (wake?.isHeld == true) return
            try {
                wake = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "ZenNitro:awg")
                    .apply { setReferenceCounted(false); acquire(12 * 60 * 60_000L) }
                say(log = "🔋 Держу телефон бодрствующим, пока работает Amnezia")
            } catch (_: Throwable) {}
        }
    }
    private fun releaseAwake() {
        synchronized(wakeLock) {
            try { wake?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
            wake = null
        }
    }

    // ПЕРЕПОДЪЁМ НА ЛЕТУ (авто-реконнект). Канал молчит минутами, новые порты
    // не помогли: заново спрашиваем адрес сервера (провайдер мог сменить IP —
    // так 10.11 умер 50.7.87.251 у Xray), строим новый TUN поверх старого (Android
    // меняет интерфейс без щели — трафик мимо не уходит) и заново поднимаем ядро.
    @Volatile private var rebuiltAt = 0L
    private val rebuildBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun rebuild(why: String): Boolean {
        val p = profile ?: return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - rebuiltAt < 5 * 60_000L) return false
        if (!rebuildBusy.compareAndSet(false, true)) return false
        try {
            val gen = epoch.get()
            rebuiltAt = now
            say(stage = "Переподнимаю Amnezia…", log = "♻️ $why — переподнимаю Amnezia на лету (адрес сервера заново, TUN без щели)")
            com.zen.blaster.core.Blackbox.note("♻️ Amnezia «${p.name}»: переподъём на лету — $why · " +
                com.zen.blaster.core.NetInfo.line(this))
            com.zen.blaster.core.Resolver.forgetAll()
            // Сетевой запрос выполняем вне tunLock.
            val ip = Resolver.resolve(p.host) ?: serverIp.ifEmpty { null }
            if (ip == null) { say(log = "… адрес ${p.host} не разрешился — жду сеть"); return false }
            if (epoch.get() != gen) return false
            if (ip != serverIp && serverIp.isNotEmpty()) say(log = "🔎 Сервер сменил адрес: $serverIp → $ip")
            val pfd = try { buildTun(p) } catch (_: Throwable) { null }
                ?: run { say(log = "… новый TUN не построился — держу прежний"); return false }
            val h = synchronized(tunLock) {
                if (epoch.get() != gen) { try { pfd.close() } catch (_: Exception) {}; return false }
                AmneziaCore.down()
                try { tunFd?.close() } catch (_: Exception) {}
                tunFd = null
                val rawFd = pfd.detachFd()
                AmneziaCore.up("zen0", rawFd, AmneziaCore.buildUapi(p, ip, legacyCore, antiMl = opts.antiMl))
            }
            if (h < 0) { fail("ядро AmneziaWG не поднялось заново: ${AmneziaCore.lastError()}"); return false }
            protectSockets()
            serverIp = ip
            say(stage = "")
            return true
        } finally {
            rebuildBusy.set(false)
        }
    }

    // Основное ядро не дозвалось сервера старой ветки — отдаём попытку
    // запасному. Туннель гасим полностью: VPN у Android один, и запасная
    // служба поднимет свой.
    @Volatile private var handedOver = false

    private fun handOverToLegacy(json: String) {
        handedOver = true
        say(log = "↻ Основное ядро не дозвалось — пробую запасное ядро AWG 1.x")
        com.zen.blaster.core.Blackbox.outcome(false, "не ответил на основном ядре — передаю запасному")
        statsRunning = false
        AmneziaCore.down()
        try { tunFd?.close() } catch (_: Exception) {}
        tunFd = null
        try {
            androidx.core.content.ContextCompat.startForegroundService(this,
                Intent(this, ZenAwgLegacyService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_PROFILE, json)
                    putExtra(EXTRA_OPTS, opts.toJson())
                })
        } catch (t: Throwable) {
            fail("запасное ядро не запустилось: ${t.message}")
            return
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // Хендшейк WireGuard молчаливый: факт соединения виден только по счётчикам
    // и времени последнего рукопожатия в UAPI-дампе.
    //
    // 24 с, а не 15 (3.9.9): вторая попытка через полминуты на Tele2 проходила
    // за 2–4 с — то есть хватало нового потока и времени. Новый порт — каждые 5 с.
    private fun waitHandshake(gen: Int): Boolean {
        for (i in 1..48) {
            if (epoch.get() != gen) return false
            val cfg = AmneziaCore.config()
            val hs = cfg.lines().firstOrNull { it.startsWith("last_handshake_time_sec=") }
                ?.substringAfter('=')?.toLongOrNull() ?: 0
            if (hs > 0) { say(log = "✅ Рукопожатие прошло за ${"%.1f".format(i * 0.5)} с"); return true }
            val (rx, _) = AmneziaCore.traffic()
            if (rx > 0) return true
            if (i % 6 == 0) say(stage = "Жду ответа сервера… (${i / 6}/8)")
            // РУКОПОЖАТИЯ НЕТ 5 С — НОВЫЙ ИСХОДНЫЙ ПОРТ, НЕ ДОЖИДАЯСЬ ПРОВАЛА.
            // Журнал 23–24.11, Tele2: первая попытка — «не ответил за 15 с», вторая
            // через полминуты — рукопожатие за 2–4 с. Фильтр держится за конкретный
            // UDP-поток (адрес+порт): новый порт для него — новый поток.
            if (i % 10 == 0 && i < 48) try {
                if (AmneziaCore.rebind()) {
                    protectSockets()
                    say(log = "🔀 Рукопожатия нет ${i / 2} с — шлю с нового порта")
                }
            } catch (_: Throwable) {}
            Thread.sleep(500)
        }
        return false
    }

    // РАЗБОР ЛИНИИ ДО СЕРВЕРА AWG — по байтам, мимо туннеля (Bypass с protect):
    // жив ли UDP вообще (QUIC до ya.ru), жив ли сам хост по TCP, жива ли сеть
    // (NetCheck всеми путями). Ответить на чужой пакет сервер AWG не обязан —
    // поэтому вывод о сервере только вместе с контролями. Не чаще раза в 2 мин.
    @Volatile private var serverIp = ""

    // ВЫХОД — КАК У sing-box: где нас видит интернет. У Amnezia строки «🌍 вышла
    // в …» не было вовсе, и на главной вместо места и адреса — пусто. Обычный
    // сокет этого процесса идёт через туннель AWG — им и спрашиваем.
    private fun askWhereWeAre(p: AwgProfile) {
        kotlin.concurrent.thread(name = "awg-where", isDaemon = true) {
            Thread.sleep(800)
            if (!statsRunning) return@thread
            val w = com.zen.blaster.core.LocalProbe.where(viaTunnel = false) ?: return@thread
            if (!statsRunning) return@thread
            val i = Intent(BROADCAST).setPackage(packageName)
                .putExtra(B_EXIT_PLACE, w.short()).putExtra(B_EXIT_IP, w.ip)
            try { sendBroadcast(i) } catch (_: Throwable) {}
            say(log = "🌍 Фактический выход: ${w.short()} · ${w.ip}" + (if (w.isp.isNotEmpty()) " · ${w.isp}" else ""))
            com.zen.blaster.core.Blackbox.note("🌍 «${p.name}» вышла в ${w.short()} (${w.ip})")
        }
    }
    @Volatile private var lastLineProbe = 0L
    private fun probeLine(p: AwgProfile, ip: String, why: String) {
        val now = System.currentTimeMillis()
        if (now - lastLineProbe < 120_000L) return
        lastLineProbe = now
        kotlin.concurrent.thread(name = "awg-lineprobe", isDaemon = true) {
            try {
                val r = com.zen.blaster.core.LineProbe.runRaw(ip, p.port, "", udp = true, tls = false)
                com.zen.blaster.core.Blackbox.note("🩺 $why — разбор линии до «${p.name}» $ip:${p.port} · " +
                    com.zen.blaster.core.NetInfo.line(this))
                r.lines.forEach { com.zen.blaster.core.Blackbox.note("   $it") }
                com.zen.blaster.core.Blackbox.note("   ⇒ ${r.verdict}")
                say(log = "🩺 $why: ${r.verdict}")
                if (r.kind == com.zen.blaster.core.LineProbe.Kind.NET) reportStall()
            } catch (_: Throwable) {}
        }
    }

    // СОТОВАЯ ЗАВИСЛА: значок 5G есть, а не ходит ничего ни одним путём. Говорим
    // Android, что эта сеть (именно физическая, не наш VPN) не возит, — он её
    // перепроверит и, если правда зависла, сам пересоберёт передачу данных (то,
    // что вручную делают «режимом полёта»). Не чаще раза в 3 мин.
    @Volatile private var lastStall = 0L
    private fun reportStall() {
        val now = System.currentTimeMillis()
        if (now - lastStall < 180_000L) return
        lastStall = now
        val n = com.zen.blaster.core.NetCheck.reportStall(this)
        if (n.isNotEmpty()) say(log = "📡 Сообщил Android, что $n не возит — пусть пересоберёт передачу данных")
    }

    // ПИНГ ЧЕРЕЗ ТУННЕЛЬ.
    //
    // У Amnezia его не было вовсе: пинг в Zen меряет сторож sing-box, а у
    // этой службы своего сторожа не было — в интерфейс уходила только
    // скорость, и на главном экране и в шторке вместо цифры стоял прочерк.
    //
    // Меряем время TCP-подключения к 1.1.1.1:80. Наш собственный трафик
    // Amnezia ведёт через туннель, так что это ровно один круг «телефон →
    // сервер AWG → Cloudflare → обратно», без данных и без DNS. Раз в 30
    // секунд; после неудачи — через 10.
    // Второй адрес — Яндекс DNS: у сервера AWG в России выход на Cloudflare
    // режут (ТСПУ с августа 2026), и замер падал бы всегда — сторож менял бы
    // порт живому каналу каждую минуту.
    private fun pingOnce(): Int {
        for (target in listOf("1.1.1.1" to 80, "77.88.8.8" to 443)) try {
            val t0 = android.os.SystemClock.elapsedRealtime()
            java.net.Socket().use { s ->
                s.connect(java.net.InetSocketAddress(target.first, target.second), 5000)
            }
            return (android.os.SystemClock.elapsedRealtime() - t0).toInt().coerceAtLeast(1)
        } catch (_: Throwable) {}
        return -1
    }

    private fun startPing(sg: Int) {
        Thread({
            var misses = 0
            while (statsRunning && statsGen.get() == sg) {
                val ms = pingOnce().let { if (it > 0) it else pingOnce() }
                // В шторке — та же «прибитая» цифра, что у sing-box: лучшая
                // за полчаса, а не каждый замер (у этого процесса свой Stats).
                com.zen.blaster.core.Stats.feedPing(ms)
                say(ping = ms)
                if (ms > 0) {
                    if (misses >= 2) say(log = "✅ Канал Amnezia снова отвечает: $ms мс")
                    misses = 0
                } else if (rxMovingRecently()) {
                    // Замер не прошёл, а байты из туннеля идут — канал жив,
                    // просто служебный запрос встал в очередь на узком канале.
                    misses = 0
                } else {
                    misses++
                    if (misses == 1) com.zen.blaster.core.RadioKick.kick(this, "Amnezia молчит") { say(log = it) }
                    // Второй провал подряд — разбор по байтам: UDP вообще жив? хост жив?
                    // сеть жива всеми путями? (сеть мертва — заодно просим Android
                    // пересобрать сотовую передачу данных, см. reportStall).
                    if (misses == 2) profile?.let { pr -> if (serverIp.isNotEmpty()) probeLine(pr, serverIp, "канал Amnezia молчит") }
                    if (misses == 2 || (misses > 2 && (misses - 2) % 3 == 0))
                        renewPort("канал молчит ~${misses * 20} с")
                    if (misses == 3) {
                        say(log = "⚠️ Канал Amnezia не отвечает уже ~1 мин — сервер молчит или сеть пропала")
                        com.zen.blaster.core.Blackbox.note(
                            "⚠️ Amnezia «${profile?.name}»: канал молчит · " +
                            com.zen.blaster.core.NetInfo.line(this))
                    }
                }
                updateNotif(null)
                try { Thread.sleep(if (ms > 0) 30_000L else 10_000L) } catch (_: InterruptedException) { break }
            }
        }, "awg-ping").apply { isDaemon = true }.start()
    }

    // Когда из туннеля последний раз пришли байты (пишет поток статистики).
    @Volatile private var rxAt = 0L
    private fun rxMovingRecently() =
        rxAt > 0 && android.os.SystemClock.elapsedRealtime() - rxAt < 20_000L

    // Новый исходный порт — и сразу защитить новые сокеты от собственного
    // туннеля. Не чаще раза в 15 с: смена сети и сторож могут прийти разом.
    // quiet — плановая смена потока: в журнал не каждую, а каждую десятую.
    @Volatile private var renewedAt = 0L
    @Volatile private var rotations = 0
    @Synchronized private fun renewPort(why: String, quiet: Boolean = false): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - renewedAt < 15_000L) return false
        renewedAt = now
        if (!AmneziaCore.rebind()) {
            say(log = "… сменить порт Amnezia не вышло (${AmneziaCore.lastError().ifEmpty { "старое ядро" }})")
            return false
        }
        protectSockets()
        // Сервер узнаёт новый порт из первого НАШЕГО пакета. Без него всё, что
        // сервер шлёт в паузе, уходило бы на старый порт до следующего
        // keepalive (до 25 с) — шлём пакет сразу.
        kotlin.concurrent.thread(name = "awg-poke", isDaemon = true) { pingOnce() }
        if (quiet) {
            rotations++
            if (rotations == 1 || rotations % 10 == 0)
                com.zen.blaster.core.Blackbox.note("🔀 Amnezia: плановая смена потока №$rotations — $why")
            return true
        }
        val msg = "🔀 Amnezia: новый порт — $why"
        say(log = msg)
        com.zen.blaster.core.Blackbox.note(msg)
        return true
    }

    // СМЕНА ФИЗИЧЕСКОЙ СЕТИ — СРАЗУ НОВЫЙ ПОРТ.
    //
    // За день 15.10 сессия данных пересоздавалась десятки раз: оператор
    // гасил её сам (NO_GPRS_CONTEXT, EMM_DETACHED), данные переезжали между
    // симками. Каждый раз сокет ядра оставался старым, и туннель ждал, пока
    // сторож заметит тишину. Теперь меняем порт в момент смены сети: пакеты
    // сразу уходят новым путём, а сервер узнаёт новый адрес из первого же.
    private var netCb: android.net.ConnectivityManager.NetworkCallback? = null
    private fun watchNetwork() {
        unwatchNetwork()
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            @Volatile var current: android.net.Network? = null
            override fun onAvailable(network: android.net.Network) {
                val was = current
                current = network
                if (Build.VERSION.SDK_INT >= 22) try { setUnderlyingNetworks(arrayOf(network)) } catch (_: Throwable) {}
                if (was != null && was != network && statsRunning)
                    kotlin.concurrent.thread(isDaemon = true) { renewPort("сеть сменилась") }
            }
            override fun onLost(network: android.net.Network) {
                if (current == network) {
                    current = null
                    if (Build.VERSION.SDK_INT >= 22) try { setUnderlyingNetworks(null) } catch (_: Throwable) {}
                }
            }
        }
        val req = android.net.NetworkRequest.Builder()
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        try {
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            if (Build.VERSION.SDK_INT >= 31) cm.registerBestMatchingNetworkCallback(req, cb, h)
            else cm.registerNetworkCallback(req, cb, h)
            netCb = cb
            Resolver.physical()?.let { if (Build.VERSION.SDK_INT >= 22) try { setUnderlyingNetworks(arrayOf(it)) } catch (_: Throwable) {} }
        } catch (_: Throwable) {}
    }

    private fun unwatchNetwork() {
        val cb = netCb ?: return
        netCb = null
        try {
            (getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
                .unregisterNetworkCallback(cb)
        } catch (_: Throwable) {}
    }

    private fun startStats() {
        if (statsRunning) return
        statsRunning = true
        val sg = statsGen.incrementAndGet()
        com.zen.blaster.core.Stats.reset()       // окно «лучшего пинга» — с нуля
        rxAt = 0L
        startPing(sg)
        watchNetwork()
        com.zen.blaster.core.RadioKeeper.turbo = com.zen.blaster.core.Prefs(this).turbo
        com.zen.blaster.core.RadioKeeper.start(this) { say(log = it) }
        // СТОРОЖ ПО СЧЁТЧИКАМ (3.9.9) — БЕЗ ЕДИНОГО ЛИШНЕГО ПАКЕТА.
        //
        // Замер раз в 30 с замечал замёрзший поток через 40–60 с: два промаха
        // подряд, и только тогда новый порт. Это и были «обрывы» Amnezia —
        // минута тишины на ровном месте. Теперь смотрим на счётчики ядра раз в
        // секунду: мы шлём (ушло больше 1,2 КБ), а в ответ 8 с ничего — поток
        // задушен, новый порт сразу. Простой без трафика тишиной не считается:
        // keepalive раз в 25 с — это 32 байта.
        //
        // Где смена потока уже возвращала канал (две за трое суток в этой сети,
        // Prefs.awgFlowKills), поток меняем заранее, раз в 1–2,5 мин, пока он
        // жив, — фильтр не успевает его задушить.
        val prefs = com.zen.blaster.core.Prefs(this)
        val key = "${com.zen.blaster.core.NetInfo.carrierKey(this)}|${profile?.host.orEmpty()}"
        var rotating = prefs.awgFlowKills(key) >= 2
        if (rotating) say(log = "🔀 В этой сети фильтр уже душил долгие потоки Amnezia — меняю поток заранее, раз в 1–2,5 мин")
        fun gap() = 60_000L + (0..90_000L).random()
        Thread({
            var pRx = -1L; var pTx = -1L; var pT = 0L
            var txAtRx = 0L               // tx в момент последнего прихода байтов
            var silentFrom = 0L           // с какого момента шлём в пустоту
            var renews = 0                // новых портов за эту тишину
            var renewEl = 0L              // когда меняли порт в последний раз
            // Первые три смены — каждые 15 с, дальше раз в минуту: сервер
            // может молчать долго (выход упал), журнал не должен тонуть.
            fun renewDue(el: Long) = renews < 3 || el - renewEl >= 60_000L
            var heldFrom = android.os.SystemClock.elapsedRealtime()
            var rotateAt = android.os.SystemClock.elapsedRealtime() + gap()
            while (statsRunning && statsGen.get() == sg) {
                try {
                    val (rx, tx) = AmneziaCore.traffic()
                    val now = System.currentTimeMillis()
                    val el = android.os.SystemClock.elapsedRealtime()
                    // Ядро переподняли — его счётчики снова с нуля.
                    if (rx < pRx || tx < pTx) { pRx = -1L; pTx = -1L }
                    if (pRx < 0) { txAtRx = tx; if (rxAt == 0L && !held) rxAt = el }
                    if (pRx in 0 until rx) {
                        if (held) {
                            held = false
                            com.zen.blaster.core.Blackbox.outcome(true, "сервер ответил после удержания (kill switch)")
                            say(connected = true, stage = "", log = "✅ Сервер Amnezia ответил — туннель открыт")
                            profile?.let { askWhereWeAre(it) }
                        }
                        if (renews > 0 && silentFrom > 0) {
                            val secs = (el - silentFrom) / 1000
                            say(log = "✅ Канал Amnezia ожил через $secs с — помог новый поток (фильтр держался за старый)")
                            com.zen.blaster.core.Blackbox.note("✅ Amnezia ожила через $secs с после смены потока · " +
                                com.zen.blaster.core.NetInfo.line(this))
                            prefs.rememberAwgFlowKill(key)
                            if (!rotating && prefs.awgFlowKills(key) >= 2) {
                                rotating = true
                                say(log = "🔀 В этой сети фильтр душит долгие потоки Amnezia — дальше меняю поток заранее, раз в 1–2,5 мин")
                            }
                        }
                        rxAt = el; txAtRx = tx; silentFrom = 0L; renews = 0
                    }
                    if (held) {
                        // Сервер ещё ни разу не ответил: новый поток каждые 15 с,
                        // раз в 3 мин — заново и адрес сервера.
                        if (renewDue(el) && renewPort("сервер молчит, трафик закрыт (kill switch)")) { renews++; renewEl = el }
                        if (opts.autoReconnect && el - heldFrom >= 180_000L &&
                            rebuild("сервер молчит ${(el - heldFrom) / 1000} с")) { heldFrom = el; pRx = -1L; Thread.sleep(1000); continue }
                    } else if (pRx >= 0 && rxAt > 0) {
                        val quiet = el - rxAt
                        val sent = tx - txAtRx
                        if (quiet >= 8_000L && sent >= 1_200L) {
                            if (silentFrom == 0L) silentFrom = rxAt
                            if (renewDue(el) && renewPort("ушло ${sent / 1024} КБ, в ответ ${quiet / 1000} с тишины")) { renews++; renewEl = el }
                            if (renews == 2) {
                                com.zen.blaster.core.RadioKick.kick(this, "Amnezia молчит") { say(log = it) }
                                profile?.let { pr -> if (serverIp.isNotEmpty()) probeLine(pr, serverIp, "канал Amnezia молчит") }
                            }
                            if (quiet >= 180_000L && opts.autoReconnect &&
                                rebuild("канал молчит ${quiet / 1000} с, новые потоки не помогли")) {
                                pRx = -1L; rxAt = android.os.SystemClock.elapsedRealtime(); Thread.sleep(1000); continue
                            }
                        }
                    }
                    // Плановая смена потока — только пока канал жив (байты шли
                    // последние 5 с): живой поток меняем, мёртвый спасает сторож.
                    if (rotating && !held && el >= rotateAt && el - rxAt < 5_000L) {
                        renewPort("заранее: в этой сети фильтр душит долгие потоки", quiet = true)
                        rotateAt = el + gap()
                    }
                    if (pRx >= 0 && now > pT) {
                        val dt = (now - pT) / 1000.0
                        say(down = (((rx - pRx).coerceAtLeast(0)) / dt).toLong(),
                            up = (((tx - pTx).coerceAtLeast(0)) / dt).toLong())
                        updateNotif(null)
                    }
                    pRx = rx; pTx = tx; pT = now
                } catch (_: Throwable) {}
                Thread.sleep(1000)
            }
        }, "awg-stats").apply { isDaemon = true }.start()
    }

    private fun fail(msg: String) {
        say(log = "❌ $msg", stage = "")
        com.zen.blaster.core.Blackbox.outcome(false, msg)
        stop()
    }

    private fun stop() {
        epoch.incrementAndGet()
        statsGen.incrementAndGet()
        com.zen.blaster.core.Blackbox.abandon("туннель остановлен")
        if (legacyCore) com.zen.blaster.core.Prefs(this).awgLegacyRunning = false
        statsRunning = false
        held = false
        releaseAwake()
        unwatchNetwork()
        com.zen.blaster.core.RadioKeeper.stop()
        synchronized(tunLock) {
            AmneziaCore.down()
            try { tunFd?.close() } catch (_: Exception) {}
            tunFd = null
        }
        // Передали попытку запасному ядру — для интерфейса туннель не
        // «отключился», он переезжает. Иначе кнопка мигнула бы в «выкл».
        if (!handedOver) say(connected = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        // Запасное ядро нужно редко, а рантайм Go держит ~120 МБ памяти и
        // после остановки: процесс :awg1 так и висел в фоне. Гасим его сами.
        // Тот же приём, если сменили модуль ядра: библиотека уже сидит в этом
        // процессе, и подменить её можно только новым процессом.
        //
        // Только если ядро в этом процессе ВООБЩЕ загружено. 08.12.2026 на
        // телефоне: «подключить» сперва шлёт «стоп» (stopAll), свежий :awg
        // получал его с пустым ядром, считал модуль «сменившимся» и через 1,5 с
        // убивал себя — посреди только что начатого подъёма (SIGKILL, status 9,
        // пять раз за 14:03–14:09). Туннель висел на «Устанавливаю соединение…».
        // И любой новый «подключить» отложенную смерть отменяет (onStartCommand).
        val stale = AmneziaCore.isLoaded &&
            AmneziaCore.loadedPath != com.zen.blaster.core.CoreModules.active(this, slot)?.path
        if ((legacyCore && AmneziaCore.isLoaded) || stale) {
            main.removeCallbacks(suicide)
            main.postDelayed(suicide, 1500)
        }
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    // Пока ждали, могла прийти новая команда «подключить» — тогда процесс нужен.
    private val suicide = Runnable {
        if (!startPending && !AmneziaCore.running && tunFd == null) {
            com.zen.blaster.core.ExitLog.markSelfKill(this,
                if (legacyCore) "запасное ядро AWG 1.x больше не нужно — освобождаю память"
                else "сменился модуль ядра Amnezia — новый подхватит следующий запуск")
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
    @Volatile private var startPending = false

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Смахивание карточки приложения не должно рвать работающий туннель Amnezia.
        if (tunFd != null || startPending || AmneziaCore.running) {
            updateNotif(null)
            return
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (com.zen.blaster.core.Bypass.protector === ownProtectorTcp) com.zen.blaster.core.Bypass.protector = null
        if (com.zen.blaster.core.Bypass.protectorUdp === ownProtectorUdp) com.zen.blaster.core.Bypass.protectorUdp = null
        stop()
        super.onDestroy()
    }
    override fun onRevoke() { stop(); super.onRevoke() }

    // ------------------------------------------------------- связь с UI

    @Volatile private var lastUp = 0L
    @Volatile private var lastDown = 0L

    private fun say(connected: Boolean? = null, stage: String? = null, log: String? = null,
                    up: Long? = null, down: Long? = null, ping: Int? = null) {
        up?.let { lastUp = it }; down?.let { lastDown = it }
        // Флаг в настройках читают UI и плитка в шторке (мы в другом процессе).
        connected?.let { com.zen.blaster.core.Prefs(this).awgRunning = it }
        val i = Intent(BROADCAST).setPackage(packageName)
        connected?.let { i.putExtra(B_CONNECTED, it) }
        // The VPN runs in another process. Report the actual peer, including after a
        // network change or UI restart. The public exit address is a different value.
        if (connected != false && serverIp.isNotBlank() && (connected == true || up != null || stage == "")) {
            profile?.let {
                i.putExtra(B_ENDPOINT, it.endpoint)
                i.putExtra(B_SERVER_IP, serverIp)
                i.putExtra(B_CORE, AmneziaCore.label())
            }
        }
        stage?.let { i.putExtra(B_STAGE, it) }
        // В журнал — отсюда же: приложение закрыто чаще, чем открыто, а
        // раньше строки Amnezia попадали в файл, только пока его экран
        // принимал broadcast. Экран их в журнал больше не пишет (см. awgReceiver).
        log?.let { i.putExtra(B_LOG, it); android.util.Log.i("ZenAwg", it); com.zen.blaster.core.Blackbox.event(it) }
        up?.let { i.putExtra(B_UP, it) }
        down?.let { i.putExtra(B_DOWN, it) }
        ping?.let { i.putExtra(B_PING, it) }
        try { sendBroadcast(i) } catch (_: Throwable) {}
    }

    // ------------------------------------------------------- уведомление

    private fun notif(overrideText: String?): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "AmneziaWG", NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) })
        }
        val pi = android.app.PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE)
        val stopPi = android.app.PendingIntent.getService(this, 1,
            Intent(this, ZenAwgService::class.java).apply { action = ACTION_STOP },
            android.app.PendingIntent.FLAG_IMMUTABLE)

        val p = profile
        val text = overrideText ?: ("↓ ${com.zen.blaster.core.Stats.fmtSpeed(lastDown)}   ↑ ${com.zen.blaster.core.Stats.fmtSpeed(lastUp)}" +
            com.zen.blaster.core.Stats.shownPing.value.let { if (it > 0) "   · $it мс" else "" })
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(p?.name ?: "ZEN NITRO · AmneziaWG")
            .setContentText(text)
            .setSubText(p?.badge() ?: "AmneziaWG")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Отключить", stopPi)
            .build()
    }

    private fun updateNotif(text: String?) {
        try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIF_ID, notif(text))
        } catch (_: Throwable) {}
    }
}

// Запасное ядро старой ветки AWG 1.x (libwg1.so) — в своём процессе :awg1.
// Два рантайма Go в одном процессе не уживаются, поэтому не «переключатель
// ядра», а отдельная служба.
class ZenAwgLegacyService : ZenAwgService() {
    override val legacyCore = true
}
