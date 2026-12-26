package com.zen.blaster.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.zen.blaster.MainActivity
import com.zen.blaster.core.ByeDpi
import com.zen.blaster.core.Stats
import com.zen.blaster.core.XrayCompatibility
import com.zen.blaster.core.XrayEngine
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.io.File
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody

// ============================================================================
//  ZenVpnService — VpnService + встроенное ядро sing-box (libbox).
//  Реализация PlatformInterface сверена с реально собранным libbox.aar
//  (io.nekohasekai.libbox, javap-контракт).
// ============================================================================
class ZenVpnService : VpnService(), PlatformInterface {

    companion object {
        const val ACTION_START = "com.zen.blaster.START"
        const val ACTION_STOP = "com.zen.blaster.STOP"
        // Пометить момент в журнале отладки — кнопкой из шторки.
        const val ACTION_MARK = "com.zen.blaster.MARK"
        // Разбор соединений по команде терминала (flow) — то же, что сторож
        // делает сам, когда канал молчит.
        const val ACTION_FLOW = "com.zen.blaster.FLOW"
        // Перезапуск одного Xray на том же порту — «Освободить память ядра».
        const val ACTION_XRAY_RESPAWN = "com.zen.blaster.XRAY_RESPAWN"
        // Шейпер: пересобрать форму пакетов сейчас, по просьбе человека (терминал «shaper now»).
        const val ACTION_RESHAPE = "com.zen.blaster.RESHAPE"
        const val EXTRA_CONFIG = "config"
        const val EXTRA_DPI = "dpi"            // включать ли ByeDPI
        const val EXTRA_DPI_STRATEGY = "dpiStrategy"
        const val EXTRA_XRAY = "xrayConfig"    // конфиг Xray, если нода его требует
        private const val CHANNEL = "zen_vpn"
        private const val NOTIF_ID = 1

        @Volatile var running: Boolean = false; private set
        @Volatile var verifiedUp: Boolean = false; private set
        val isConnected: Boolean get() = running && verifiedUp && channelProven

        // Kill switch держит трафик закрытым: туннеля нет, но и наружу
        // ничего не уходит. Интерфейсу нужно это показать — иначе человек
        // видит «нет интернета» и не понимает, почему.
        @Volatile var blocked: Boolean = false

        @Volatile var onLog: ((String) -> Unit)? = null
        @Volatile var onState: ((Boolean) -> Unit)? = null
        // ОСТАНОВКА ИЗ-ЗА СБОЯ ПОДЪЁМА, А НЕ РУКОЙ (4.0.1).
        //
        // 09.12.2026 12:44, Tele2: Xray не принял конфиг (код 23), служба
        // погасила себя — а приложение прочло это как «человек выключил»:
        // состояние 0, каскад нод встал, туннеля не было 10 минут, пока
        // человек сам не нажал плитку. Флаг говорит приложению: это провал
        // попытки — сторожу подключения идти дальше, а не замолкать.
        @Volatile var failStop: Boolean = false
        // Сервер отказал ядру sing-box в рукопожатии Reality — подъёму наверху
        // нет смысла ждать таймаута, второе ядро можно пробовать сразу.
        @Volatile var onCoreReject: ((String) -> Unit)? = null
        // Служба сама перешла на другую ноду (ключ «адрес:порт|имя») —
        // приложению обновить выбор на экране.
        @Volatile var onNodeSwitch: ((String) -> Unit)? = null
        // Канал этой попытки уже доказан (замер через ядро прошёл), идут
        // только дополнительные проверки. Таймер отката наверху в этот
        // момент рвать туннель не должен.
        @Volatile var channelProven = false
        // Кто выиграл гонку ядер этой попытки: ConfigBuilder.RACE_XRAY /
        // RACE_BOX, "" — гонки не было или ещё идёт.
        @Volatile var raceWinner = ""

        // ШТОРКА ТЕЛЕФОНА — то, что видно в уведомлении и на плитке быстрых
        // настроек: служба на переднем плане, нода и что с ней сейчас.
        @Volatile var active = false; private set
        @Volatile var shadeNode = ""; private set
        @Volatile var shadeState = ""; private set

        private val http by lazy {
            okhttp3.OkHttpClient.Builder()
                .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                .proxy(java.net.Proxy.NO_PROXY)
                .build()
        }

        private val localDns = object : LocalDNSTransport {
            override fun raw(): Boolean = false
            override fun exchange(ctx: ExchangeContext?, message: ByteArray?) {
                throw UnsupportedOperationException("raw")
            }
            override fun lookup(ctx: ExchangeContext?, network: String?, domain: String?) {
                ctx ?: return
                val name = domain.orEmpty().trimEnd('.')
                val net = com.zen.blaster.core.Resolver.physical()
                if (net == null) { ctx.errorCode(2); return }
                val all = try {
                    net.getAllByName(name)
                } catch (_: java.net.UnknownHostException) {
                    ctx.errorCode(3)
                    return
                } catch (_: Throwable) {
                    ctx.errorCode(2)
                    return
                }
                val want = all.filter {
                    when (network) {
                        "ip4" -> it is java.net.Inet4Address
                        "ip6" -> it is java.net.Inet6Address
                        else -> true
                    }
                }
                ctx.success(want.joinToString("\n") { it.hostAddress?.substringBefore('%').orEmpty() })
            }
        }
    }

    @Volatile private var boxService: BoxCore? = null

    // ОСТАНОВКА ЯДРА sing-box НЕ ДОЛЖНА ВЕШАТЬ ВЫЗЫВАЮЩИЙ ПОТОК.
    //
    // BoxService.close() ждёт, пока закроются все соединения, и на мёртвом
    // канале это секунды, а то и навсегда. Системный архив телефона за
    // 12.10.2026 — три зависания интерфейса («не отвечает»), и во всех трёх
    // главный поток стоял именно здесь: «отключить» звал close() прямо на
    // нём. Сервис живёт в одном процессе с экраном, поэтому замерзал весь
    // экран — отсюда «кнопки пинг, проверка, обновить срываются».
    //
    // Теперь ядро закрывается в своём потоке; ждём его не дольше waitMs
    // (с главного потока — не ждём вовсе). Зависшее ядро бросаем: новый
    // подъём всё равно берёт свободные порты.
    private fun takeBox(): BoxCore? { val b = boxService; boxService = null; return b }

    private fun closeBox(b: BoxCore?, waitMs: Long) {
        b ?: return
        // Сервер управления закрываем сразу и здесь же: это быстро, а уходящий
        // сервер удаляет файл своего сокета — пусть сделает это до того, как
        // следующий запуск заведёт свой (см. BoxCore.detach).
        b.detach()
        val t = kotlin.concurrent.thread(name = "box-close", isDaemon = true) {
            try { b.close() } catch (_: Throwable) {}
        }
        if (waitMs > 0) try { t.join(waitMs) } catch (_: InterruptedException) {}
    }
    @Volatile private var tunFd: ParcelFileDescriptor? = null
    private val tunLock = Any()
    private val blackholeGen = java.util.concurrent.atomic.AtomicInteger(0)
    private val reconnecting = java.util.concurrent.atomic.AtomicBoolean(false)
    private val starting = java.util.concurrent.atomic.AtomicBoolean(false)
    private var monitorHandler: android.os.Handler? = null
    private val ownDnsLog: (String) -> Unit = { msg -> say(msg) }

    // Номер поколения туннеля. Подъём ядра идёт в фоновом потоке и длится
    // секунды (проверки канала, DNS, обхода). Если за это время пользователь
    // сменил сервер, старый поток продолжал работу: перерисовывал уведомление
    // именем ПРОШЛОГО сервера, писал «сервер не отвечает» и мог погасить уже
    // поднятый новый туннель. Теперь каждый старт помнит своё поколение и,
    // увидев чужое, молча выходит.
    private val epoch = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var statsRunning = false
    // Поколение потоков статистики. Сторож спит между замерами до 30 с, и за
    // это время переподключение успевало снова поднять statsRunning — старый
    // поток просыпался и работал дальше рядом с новым: два сторожа, двойные
    // замеры и двойные решения «рвать». Теперь каждый живёт, пока поколение его.
    private val statsGen = java.util.concurrent.atomic.AtomicInteger(0)
    // Будильник сторожа: разблокировка телефона будит его сразу, не дожидаясь
    // конца паузы между замерами.
    private val pingWake = java.util.concurrent.Semaphore(0)
    @Volatile private var wokeAt = 0L
    private var unlockRx: android.content.BroadcastReceiver? = null
    private fun justWoke() = android.os.SystemClock.elapsedRealtime() - wokeAt < 20_000L
    @Volatile private var xrayConfig: String? = null
    // ГОНКА ЯДЕР (3.9.9): участники селектора «proxy» в порядке ожидания
    // (null — гонки нет), состояние Xray в гонке (0 поднимается, 1 слушает,
    // -1 не поднялся) и «запаркован» ли он — гонку взял sing-box, Xray
    // погашен, и поднимать его заново (сторож, встряска, шейпер) незачем.
    @Volatile private var raceOrder: List<String>? = null
    @Volatile private var xrayState = 0
    // Когда Xray умирал под туннелем (не больше трёх последних) и сдался ли сторож.
    private val xrayDeaths = ArrayDeque<Long>()
    @Volatile private var xrayGaveUp = false
    @Volatile private var xrayParked = false
    // Один замер живости через ядро. -1, если не ответило.
    private fun probeOnce(proxyTag: String, budget: Int): Int = try {
        val enc = java.net.URLEncoder.encode(anyProbe(), "UTF-8")
        val req = com.zen.blaster.core.ClashApi.req("/proxies/$proxyTag/delay" +
            "?url=$enc&timeout=$budget").build()
        // Своё ожидание тоже растягиваем: ядру дали больше времени, а обрывали
        // его по прежнему сроку — ответ не успевал прийти.
        probeClient(budget.toLong()).newCall(req).execute().use { resp ->
            org.json.JSONObject(resp.body?.string().orEmpty()).optInt("delay", -1)
        }
    } catch (t: Throwable) {
        android.util.Log.w("ZenStats", "ping: ${t.message}")
        -1
    }

    // Клиент под КОНКРЕТНЫЙ замер.
    //
    // Общий http живёт с readTimeout 6 с, и этого хватало, чтобы обрубать
    // собственные проверки раньше, чем ядро успеет ответить. Ядру даём его
    // бюджет, себе — тот же бюджет с запасом на разбор ответа.
    // newBuilder() наследует пул соединений и диспетчер, поэтому это дёшево.
    private fun probeClient(budgetMs: Long) = http.newBuilder()
        .readTimeout(budgetMs + 3_000, java.util.concurrent.TimeUnit.MILLISECONDS)
        .callTimeout(budgetMs + 5_000, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()

    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private val cm get() = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    // Всё, что ядро говорит человеку, одновременно ложится в чёрный ящик.
    //
    // Раньше сообщение уходило только в onLog, то есть в список на вкладке
    // LOGS, — а он живёт в памяти открытого приложения. Между тем ядро чаще
    // всего работает как раз тогда, когда приложение закрыто: обрывы, kill
    // switch, переподключения. Именно эти строки и надо разбирать потом.
    private fun say(msg: String) {
        com.zen.blaster.core.Blackbox.event(msg)
        onLog?.invoke(msg)
    }

    // То же, но для потока логов самих ядер: там сотни строк в минуту, и в
    // файл идёт лишь то, в чём есть жалоба (см. Blackbox.core).
    private fun sayCore(msg: String) {
        com.zen.blaster.core.Blackbox.core(msg)
        // На экран — без терминальной раскраски: иначе вместо «ERROR» человек
        // читает «[31mERROR[0m» и принимает 31 за код ошибки.
        val clean = com.zen.blaster.core.Blackbox.readable(msg)
        onLog?.invoke(clean)
        if (diagCoreLog && diagCoreLines < 30 && DIAG_CORE_RE.containsMatchIn(clean)) {
            diagCoreLines++
            say("   🔬 $clean")
        }
        com.zen.blaster.core.CoreTrail.feed(clean)
        catchCertMismatch(clean)
        catchDeadInterface(clean)
        if (refusal.isEmpty()) com.zen.blaster.core.CoreRefusal.parse(clean)?.let {
            refusal = it
            say("🔑 ${it.replaceFirstChar { c -> c.uppercase() }}")
        }
        // Сброс до ноды — после двух: одна строка бывает случайной, а Xray через
        // mux пишет по строке на попытку раз в ~5 с (эмулятор 06.11: за 9 с
        // попытки — две строки, и при пороге «три» сброс так и не назвали).
        if (refusal.isEmpty()) com.zen.blaster.core.CoreRefusal.refusedTo(clean)?.let { target ->
            val tPort = target.substringAfterLast(':').toIntOrNull()
            val tHost = target.substringBeforeLast(':').trim('[', ']')
            val ours = attemptPort <= 0 || (tPort == attemptPort &&
                (!com.zen.blaster.core.Resolver.isIpLiteral(attemptHost) || tHost == attemptHost))
            if (ours && ++refusedHits >= 2) {
                refusal = com.zen.blaster.core.CoreRefusal.refusedText(target)
                say("⛔ ${refusal.replaceFirstChar { c -> c.uppercase() }}")
            }
        }
        if (!realityRejectSaid && clean.contains("reality verification failed")) {
            realityRejectSaid = true
            onCoreReject?.invoke("reality")
        }
        // Xray: «REALITY: received real certificate» — сервер ответил настоящим
        // сертификатом сайта-прикрытия, то есть нашу подпись Reality не узнал:
        // ключи ноды сменились у провайдера (или соединение увели). sing-box с
        // теми же ключами тоже не пройдёт — 28.11 «ОБХОД № 11»: 206 таких строк
        // у Xray, потом то же «reality verification failed» у sing-box. Порог —
        // три: ТСПУ уводит и отдельные соединения, одна строка ещё не приговор.
        if (!xrayRealCertSaid && clean.contains("REALITY: received real certificate") && ++xrayRealCert >= 3) {
            xrayRealCertSaid = true
            onCoreReject?.invoke("reality-xray")
        }
        catchBlockedTunnelDns(clean)
    }
    @Volatile private var realityRejectSaid = false
    @Volatile private var xrayRealCertSaid = false
    @Volatile private var xrayRealCert = 0
    @Volatile private var dns403Hits = 0
    @Volatile private var dns403Fixed = false

    private fun catchBlockedTunnelDns(line: String) {
        if (dns403Fixed || !up) return
        if (!line.contains("dns:") || !line.contains("exchange failed") || !line.contains("403 Forbidden")) return
        if (++dns403Hits < 2) return
        dns403Fixed = true
        val prefs = com.zen.blaster.core.Prefs(this)
        val cur = prefs.lastConfig
        if (cur.isBlank()) return
        val patched = try {
            val root = org.json.JSONObject(cur)
            val servers = root.optJSONObject("dns")?.optJSONArray("servers") ?: return
            var changed = false
            for (i in 0 until servers.length()) {
                val s = servers.optJSONObject(i) ?: continue
                if (s.optString("tag") != "remote-dns") continue
                val oldHost = s.optString("server")
                val nextHost = if (oldHost == "1.1.1.1") "8.8.8.8" else "1.1.1.1"
                s.put("type", "https")
                s.put("server", nextHost)
                s.put("server_port", 443)
                s.put("path", "/dns-query")
                s.remove("headers")
                s.optJSONObject("tls")?.put("server_name", nextHost)
                changed = true
            }
            if (changed) root.toString() else null
        } catch (_: Throwable) { null } ?: return
        prefs.lastConfig = patched
        say("🛡 DNS-резолвер в туннеле ответил 403 Forbidden для выхода этой ноды — переключаю туннельный DNS на шифрованный 1.1.1.1/8.8.8.8")
        com.zen.blaster.core.Blackbox.note("🛡 403 Forbidden от туннельного DoH — автопереключение remote-dns и переподъём ядра")
        reconnect()
    }
    @Volatile private var diagCoreLog = false
    @Volatile private var diagCoreLines = 0
    private val DIAG_CORE_RE = Regex("hysteria|quic|tls|x509|cert|auth|handshake|timeout|refused|reset|error|warn|udp|hop", RegexOption.IGNORE_CASE)

    // СТРАХОВКА: ЯДРО ЗВОНИТ ЧЕРЕЗ ИНТЕРФЕЙС, КОТОРОГО БОЛЬШЕ НЕТ.
    //
    // Монитор сети (startDefaultInterfaceMonitor) сообщает ядру о смене
    // интерфейса. Но если сообщение всё же разминётся с ядром, оно залипает
    // на исчезнувшем rmnet_dataN и валит каждое соединение: «dial
    // rmnet_data3: network is unreachable» десятки раз в секунду — так было
    // 14.10.2026 в 18:47 на МТС. Человек при этом сидит без связи, пока не
    // нажмёт кнопку сам. Ловим пачку таких строк про интерфейс, которого в
    // системе уже нет, и переподнимаем туннель сами — не чаще раза в минуту.
    private val deadIfaceHits = ArrayDeque<Long>()
    @Volatile private var deadIfaceFixAt = 0L
    private fun catchDeadInterface(line: String) {
        if (!line.contains("network is unreachable") && !line.contains("no available network interface")) return
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(deadIfaceHits) {
            deadIfaceHits.addLast(now)
            while (deadIfaceHits.isNotEmpty() && now - deadIfaceHits.first() > 5_000) deadIfaceHits.removeFirst()
            if (deadIfaceHits.size < 15 || now - deadIfaceFixAt < 60_000 || !everUp) return
            deadIfaceHits.clear()
        }
        val iface = Regex("dial (\\S+) \\(").find(line)?.groupValues?.get(1)
        val live = com.zen.blaster.core.Resolver.physical()?.let { cm.getLinkProperties(it)?.interfaceName }
        if (iface != null && live != null && iface == live) return   // интерфейс жив — дело не в нём
        deadIfaceFixAt = now
        say("🔁 Ядро звонит через пропавший интерфейс ${iface ?: "?"} (сейчас ${live ?: "сети нет"}) — переподнимаю туннель")
        com.zen.blaster.core.Blackbox.note("🔁 ядро залипло на интерфейсе ${iface ?: "?"}, живой — ${live ?: "нет"}: переподъём")
        reconnect()
    }

    // СЕРВЕР ПРЕДСТАВЛЯЕТСЯ НЕ ТЕМ ИМЕНЕМ, КОТОРОЕ ДАЛА ПОДПИСКА.
    //
    // Ядро повторяет эту жалобу десятки раз в секунду, а человек видит стену
    // одинаковых строк и ничего в ней не понимает. Ловим её один раз, говорим
    // по-русски и запоминаем ноду: со следующей попытки проверку внешнего
    // имени для неё снимем, и она поднимется.
    @Volatile private var certSaid = false
    // Сервер ответил ОТКАЗОМ (не принял пароль) — см. CoreRefusal. Пока
    // пусто, отказа не было; иначе — готовая фраза для итога блока.
    @Volatile private var refusal = ""
    @Volatile private var refusedHits = 0
    // Куда идёт ЭТА попытка: сброс засчитываем, только если он про неё, —
    // строки ещё не погасшего прошлого ядра про старую ноду не в счёт.
    @Volatile private var attemptHost = ""
    @Volatile private var attemptPort = -1
    // Ошибка сертификата НОДЫ в этом подъёме и сколько возвратов подряд она
    // повторяется. Это не обрыв, а «сервер не принимает имя ноды» — повтором
    // не лечится. 01.11.2026, Realme: сторож 1989 раз за день поднимал одну
    // ноду (в подписке имя eh.vk.ru, сервер ждёт *.avito.ru), а kill switch
    // всё это время держал телефон без интернета.
    @Volatile private var certHit = false
    @Volatile private var certStreak = 0
    @Volatile private var certReal = ""
    @Volatile private var certWant = ""

    private fun catchCertMismatch(line: String) {
        if (!line.contains("certificate is valid for")) return
        if (!com.zen.blaster.core.CertMismatch.isResolver(line)) {
            com.zen.blaster.core.CertMismatch.parse(line)?.let { h ->
                certHit = true
                certReal = h.real
                certWant = h.want ?: Stats.server.value
            }
        }
        if (certSaid) return
        // Ошибка сертификата DNS-РЕЗОЛВЕРА — не беда ноды. 14.10.2026 с
        // ControlD по неверному адресу каждая строка «dns: exchange failed …
        // certificate is valid for 76.76.2.22…» снимала проверку имени с
        // ни в чём не повинной ноды. Нода — это outbound-соединение, а не DNS.
        if (line.contains("dns:") || line.contains("exchange failed") ||
            line.contains("process packet")) { dnsCertWarn(line); return }
        certSaid = true
        // Ядро перечисляет все имена из сертификата, а строку журнала мы
        // обрезаем — получалось «*.iperf.uk, i». Берём первое имя целиком.
        val real = line.substringAfter("certificate is valid for ")
            .substringBefore(',').take(60).trim().trimEnd('.', ' ')
        // Чьё имя ждали — из «…, not имя». Раньше искали «Post "https://», а
        // его в журнале 1.14 нет: substringAfter возвращал всю строку, и в
        // журнале выходило «подписка ведёт на ERROR[0001] …».
        val want = com.zen.blaster.core.CertMismatch.parse(line)?.want ?: Stats.server.value
        say("🔐 Сервер представляется как $real, а в подписке имя $want —")
        say("   сервер это имя не принимает. Чаще всего подписка устарела:")
        say("   обновите её. Для обычного TLS снимаю проверку имени.")
        com.zen.blaster.core.Blackbox.note(
            "🔐 «${Stats.server.value}»: сертификат на $real вместо $want — " +
            "снимаю проверку внешнего имени")
        // Помечаем по адресу, а не по имени: имя провайдер меняет когда
        // захочет, и пометка перестаёт относиться к той же ноде.
        val prefs = com.zen.blaster.core.Prefs(this)
        prefs.rememberCertMismatch(prefs.selectedKey.substringBefore('|'))
    }

    // Резолвер внутри туннеля отвечает сертификатом не на тот адрес — значит,
    // в туннеле не разрешается НИ ОДНО имя: канал живой, а сайты не
    // открываются. Говорим человеку прямо и один раз за сеанс.
    @Volatile private var dnsCertSaid = false
    private fun dnsCertWarn(line: String) {
        if (dnsCertSaid) return
        dnsCertSaid = true
        val ip = Regex("not ([0-9a-fA-F.:]+)").find(line)?.groupValues?.get(1) ?: "?"
        say("⚠️ DNS-резолвер $ip отвечает чужим сертификатом — имена в туннеле не разрешаются.")
        say("   Смените резолвер: Настройки → Резолвер DNS → «Проверить все».")
    }

    // Сколько туннель продержался до обрыва. «Сорвалось через 8 секунд» и
    // «сорвалось через два часа» — это две разные болезни: первое про ноду и
    // блокировку, второе про сеть, сон модема или оператора.
    private fun uptimeText(): String {
        val since = Stats.since.value
        if (since <= 0) return "неизвестно сколько"
        val s = (System.currentTimeMillis() - since) / 1000
        return when {
            s < 60 -> "$s с"
            s < 3600 -> "${s / 60} мин ${s % 60} с"
            else -> "${s / 3600} ч ${(s % 3600) / 60} мин"
        }
    }

    private fun tryStartForeground(text: String): Boolean = try {
        startForeground(NOTIF_ID, notif(text))
        true
    } catch (t: Throwable) {
        android.util.Log.w("ZenVpn", "startForeground: ${t.javaClass.simpleName}: ${t.message}")
        false
    }

    private fun stopEarly() {
        tryStartForeground("Остановка…")
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        com.zen.blaster.core.Blackbox.init(this)
        com.zen.blaster.core.Prefs(this).applyTuning()
        if (intent?.action == ACTION_STOP) { failStop = false; stopVpn(); return START_NOT_STICKY }
        if (intent?.getStringExtra(EXTRA_CONFIG) == null) kotlin.concurrent.thread(name = "zen-exitlog", isDaemon = true) {
            com.zen.blaster.core.ExitLog.record(this)       // подъём без приложения — записать некому, кроме нас
        }
        if (intent?.action == ACTION_XRAY_RESPAWN) {
            val xc = xrayConfig
            if (running && xc != null && !xrayParked) kotlin.concurrent.thread(name = "zen-xray-respawn", isDaemon = true) {
                say("🧹 Перезапускаю Xray — освобождаю его память, туннель не трогаю")
                XrayEngine.respawn(this, xc) { m -> sayCore(m) }
            } else say("🧹 Xray сейчас не работает — освобождать нечего")
            if (!running) { stopEarly(); return START_NOT_STICKY }
            return START_STICKY
        }
        if (intent?.action == ACTION_RESHAPE) {
            if (running) kotlin.concurrent.thread(name = "zen-reshape", isDaemon = true) { reshapeNow() }
            else say("🧬 shaper now: туннель не поднят — пересобирать нечего")
            if (!running) { stopEarly(); return START_NOT_STICKY }
            return START_STICKY
        }
        if (intent?.action == ACTION_FLOW) {
            if (running && statsRunning) kotlin.concurrent.thread(name = "zen-flow", isDaemon = true) {
                flowDump(null, statsTag, "по команде терминала", live = true)
            } else say("🧪 flow: туннель не поднят — разбирать нечего")
            if (!running) { stopEarly(); return START_NOT_STICKY }
            return START_STICKY
        }
        if (intent?.action == ACTION_MARK) {
            // Метка ставится вместе с обстановкой: что за нода, что с каналом,
            // какая сеть. Через сутки «тут отвалилось» без этого не разобрать.
            com.zen.blaster.core.Blackbox.mark(
                "${Stats.server.value.ifEmpty { "без сервера" }} · " +
                (if (Stats.ping.value >= 0) "пинг ${Stats.ping.value} мс" else "пинга нет") +
                " · ${com.zen.blaster.core.NetInfo.line(this)}")
            say("★ Момент помечен в журнале — ищите ★★★ по времени")
            // Кнопка живёт в уведомлении работающего туннеля, так что обычно мы
            // здесь при живом сервисе — тогда просто ничего не трогаем. Но если
            // метку прислали в неработающий сервис, оставаться поднятым нельзя:
            // сервис без startForeground система убьёт с падением.
            if (!running) { stopEarly(); return START_NOT_STICKY }
            return START_STICKY
        }

        // intent может прийти пустым: система сама поднимает сервис в режиме
        // «Постоянная VPN» (always-on) или после перезапуска. Тогда берём
        // последний рабочий конфиг из настроек.
        val prefs = com.zen.blaster.core.Prefs(this)
        // ПОДНЯЛА СИСТЕМА (always-on, перезагрузка), а выбрана Amnezia — отдаём
        // подъём её службе. Раньше здесь поднимался sing-box с прошлой ноды:
        // человек на Amnezia после перезагрузки оказывался на чужом сервере, а
        // если Amnezia уже работала — sing-box перехватывал VPN, и она рвалась.
        if (intent?.getStringExtra(EXTRA_CONFIG) == null && prefs.engine == 1 && prefs.lastAwg.isNotEmpty()) {
            com.zen.blaster.core.Blackbox.note("↪ подъём системой при выбранной Amnezia — передаю её службе")
            if (!prefs.awgRunning) try { com.zen.blaster.vpn.ZenAwgService.start(this, prefs.lastAwg) } catch (_: Throwable) {}
            stopEarly()
            return START_NOT_STICKY
        }
        val config = intent?.getStringExtra(EXTRA_CONFIG) ?: prefs.lastConfig
        if (config.isBlank()) {
            say("⚠️ Нет сохранённого конфига — откройте приложение и подключитесь один раз.")
            stopEarly()
            return START_NOT_STICKY
        }
        val dpi = intent?.getBooleanExtra(EXTRA_DPI, prefs.lastDpi) ?: prefs.lastDpi
        val strat = intent?.getIntExtra(EXTRA_DPI_STRATEGY, prefs.dpiStrategy) ?: prefs.dpiStrategy
        xrayConfig = intent?.getStringExtra(EXTRA_XRAY) ?: prefs.lastXray.ifEmpty { null }
        // Резолверу нужен доступ к списку сетей: имя ноды разрешается ровно в
        // тот момент, когда системный DNS уже смотрит в наш недоделанный
        // туннель. Подъём из плитки или always-on идёт мимо приложения, поэтому
        // привязку повторяем и здесь.
        com.zen.blaster.core.Resolver.attach(this)
        com.zen.blaster.core.Resolver.preferred = prefs.preDnsUrl()
        // Авто-сброс DNS-кеша при смене сети: ТСПУ отравляет кеш, и при
        // переходе Wi-Fi → сотовая мусор едет с собой.
        com.zen.blaster.core.DnsCacheManager.onLog = ownDnsLog
        com.zen.blaster.core.DnsCacheManager.setAutoFlush(prefs.autoFlushDns)
        com.zen.blaster.core.DnsCacheManager.startWatching(this)
        // Запуск из плитки или always-on идёт мимо приложения, и Stats.server
        // остаётся пустым — в шторке висело безликое «ZEN NITRO». Подставляем
        // имя ноды из настроек, если его никто не выставил.
        if (Stats.server.value.isEmpty() && prefs.lastServerName.isNotEmpty())
            Stats.server.value = prefs.lastServerName
        // Подъём мимо приложения — из плитки в шторке или системой (always-on,
        // перезагрузка). Обстановку записать больше некому: приложения нет.
        if (!com.zen.blaster.core.Blackbox.inSession)
            com.zen.blaster.core.Blackbox.session(
                prefs.lastServerName.ifEmpty { "(сервер из настроек)" },
                listOf(
                    "подъём мимо приложения: плитка, always-on или перезагрузка",
                    "сеть: ${com.zen.blaster.core.NetInfo.line(this)}",
                    "нода: «${prefs.lastServerName}» · ядро: " +
                        (if (xrayConfig != null) "Xray + sing-box" else "sing-box") +
                        " · DPI-щит: ${if (dpi) "вкл" else "выкл"}"
                )
            )
        startVpn(config, dpi, strat)
        return START_STICKY
    }

    private fun startVpn(config: String, dpi: Boolean, dpiStrategy: Int) {
        // ВАЖНО: флаг взводим СИНХРОННО, до ухода в поток.
        // Раньше проверялся `running`, который выставляется уже внутри фонового
        // потока, — два быстрых нажатия успевали проскочить оба и поднимали два
        // ядра. Android отзывал первый TUN, onRevoke закрывал дескриптор
        // второго, интерфейс исчезал, а ядро продолжало жить и рапортовать
        // «Подключено» — весь трафик при этом шёл мимо туннеля, с настоящим IP.
        certSaid = false
        dnsCertSaid = false
        realityRejectSaid = false
        xrayRealCertSaid = false
        xrayRealCert = 0
        dns403Hits = 0
        dns403Fixed = false
        refusal = ""
        refusedHits = 0
        held = false
        channelProven = false
        failStop = false
        starting.set(true)
        // Поколение поднимаем ПЕРВЫМ делом: с этой секунды любой поток прошлого
        // подъёма видит, что он больше не нужен, и не лезет ни в уведомление,
        // ни в состояние.
        val gen = epoch.incrementAndGet()
        stopStats()
        up = false
        if (!tryStartForeground("Подключение…")) {
            starting.set(false)
            active = false
            stopSelf()
            return
        }
        active = true
        holdAwake()
        watchShade()
        // ВАЖНО: подъём ядра (Libbox.newService/start, ByeDPI) — тяжёлый и
        // блокирующий. Сервис живёт в том же процессе, что и UI, поэтому на
        // главном потоке он замораживает анимацию кольца. Уводим в фон.
        kotlin.concurrent.thread(name = "zen-start", isDaemon = true) {
            // СМЕНА СЕРВЕРА — ЭТО ПОСЛЕДОВАТЕЛЬНОСТЬ, А НЕ ГОНКА.
            //
            // Раньше брошенный поток просто выходил по проверке поколения,
            // оставив своё ядро жить. Новое ядро натыкалось на занятый порт
            // clash_api, ждало его до шести секунд, не дожидалось и стартовало
            // поверх — два экземпляра дрались за один порт, а человек эти
            // секунды просто сидел и смотрел на кольцо.
            quiesce()
            if (!alive(gen)) return@thread
            startVpnBlocking(config, dpi, dpiStrategy, gen)
        }
    }

    // Погасить прошлое ядро целиком и убедиться, что порт освободился.
    //
    // Быстро: закрываем всё разом и ждём порт короткими шагами, а не ровными
    // паузами по 200 мс. В обычном случае укладывается в десятки миллисекунд.
    private fun quiesce() {
        stopStats()
        closeBox(takeBox(), 4_000)
        try { ByeDpi.stop() } catch (_: Throwable) {}
        try { XrayEngine.stop() } catch (_: Throwable) {}
        running = false
        val n = com.zen.blaster.core.XrayEngine.reapOrphans()
        if (n > 0) say("♻️ Погасил брошенный Xray от прошлого запуска ($n)")
    }

    // Наше ли ещё поколение? Если нет — этот поток уже никому не нужен.
    private fun alive(gen: Int) = epoch.get() == gen

    private fun startVpnBlocking(config: String, dpi: Boolean, dpiStrategy: Int, gen: Int) {
        // ВСЁ, ЧТО ПРО ОДНУ ПОПЫТКУ, — ОБНУЛЯЕМ ЗДЕСЬ, а не только при запуске
        // с кнопки. 09.11, Wi-Fi: в 04:16 «Каскад USA» сбросил соединение — и
        // флаг отказа так и остался взведённым: каждый возврат после обрыва,
        // на ЛЮБОЙ ноде, за полсекунды кончался «до 193.111.204.137:8465
        // сбрасывают» (адрес USA). Сторож прошёл 8 нод и час долбил Обход-3 —
        // 185 «провалов», ни одной настоящей попытки.
        refusal = ""
        refusedHits = 0
        held = false
        channelProven = false
        raceWinner = ""
        xrayParked = false
        xrayState = 0
        synchronized(xrayDeaths) { xrayDeaths.clear() }
        xrayGaveUp = false
        com.zen.blaster.core.CoreTrail.reset()
        lineTarget(config, xrayConfig).let { attemptHost = it?.host.orEmpty(); attemptPort = it?.port ?: -1 }
        raceOrder = if (xrayConfig != null) raceMembers(config) else null
        try {
            // Кеш адресов перед подъёмом НЕ сбрасываем: в нём лежат только
            // ответы шифрованного DoH, а их не подменить (см. Resolver.resolve).
            // Сброс сделал бы кеш бесполезным — каждый подъём заново ходил бы
            // за адресом ноды.

            // Броня SPARK (ставится в ZenApp при старте процесса): что встало
            // и сколько запретов seccomp уже перехвачено вместо падения.
            say(com.zen.blaster.core.Spark.armorLine())

            // DPI-щит поднимаем ПЕРВЫМ: ядро сразу пойдёт через его SOCKS.
            // Ошибку ByeDPI НЕ считаем фатальной — VPN должен подняться и без него.
            if (dpi) {
                try { ByeDpi.start(this, dpiStrategy) { msg -> say(msg) } }
                catch (t: Throwable) { say("❌ DPI-щит не стартовал: ${t.message}") }
            }

            // Xray-ядро: нужно для транспортов, которых нет в sing-box (XHTTP, kcp).
            // Поднимаем ДО sing-box — тот сразу пойдёт в его SOCKS 127.0.0.1:10809.
            // Отдельный процесс, потому что два gomobile-рантайма в одном не живут.
            val raceX = xrayConfig?.takeIf { raceOrder != null }
            if (raceX != null) startXrayRacing(raceX, gen)
            else xrayConfig?.let { cfg ->
                Stats.stage.value = "Поднимаю ядро Xray…"
                // Какое ядро на самом деле пойдёт: при откате и для голого
                // VLESS — встроенное, даже если модуль стоит. Раньше здесь
                // писалось «модуль», а строкой ниже — «откат на встроенное».
                val viaModule = com.zen.blaster.core.CoreModules.active(this,
                    com.zen.blaster.core.CoreModules.XRAY) != null &&
                    !XrayEngine.builtinNext && XrayCompatibility.builtinReason(cfg) == null
                say("🚀 Ядро Xray ${XrayEngine.version(this, builtin = !viaModule)}" +
                    (if (viaModule) " (модуль)" else "") + " — поднимаю…")
                if (!XrayEngine.start(this, cfg) { msg -> sayCore(msg) }) {
                    if (!alive(gen)) return
                    // Без Xray нода просто не заработает — честно падаем, а не
                    // делаем вид, что подключились в никуда.
                    say("❌ Xray не стартовал: ${XrayEngine.lastError}")
                    com.zen.blaster.core.Blackbox.outcome(false,
                        "ядро Xray не поднялось: ${XrayEngine.lastError.take(160)}")
                    Stats.stage.value = ""
                    failStop = true
                    stopVpn()
                    return
                }
                say("✅ Xray слушает SOCKS ${XrayEngine.port} (с паролем)")
            }

            if (!alive(gen)) return          // сервер уже сменили — уходим тихо

            // Управляющий порт ядра берём СВОБОДНЫЙ, а не зашитый.
            //
            // При смене сервера старое ядро гасится и тут же поднимается новое,
            // а Go-рантайм отпускает сокет clash_api когда сочтёт нужным —
            // иногда через секунды. Пока номер был один на всех, новый
            // экземпляр либо ждал его впустую, либо стартовал с чужим API:
            // ядро вроде живое, а проверка канала и статистика уходили к
            // ОСТАТКАМ прежнего. Теперь драться не за что.
            val port = com.zen.blaster.core.ClashApi.claim()
            com.zen.blaster.core.LocalProbe.claim()
            // upgrade — первым: конфиг мог быть сохранён прошлой версией под
            // ядро 1.11 (плитка, always-on), а 1.14 старый вид не примет.
            val cfg = freshCacheFile(com.zen.blaster.core.ClashApi.retarget(retune(cloudflareSafe(
                lightHello(preresolve(com.zen.blaster.core.SingBoxCompat.upgrade(config)))))))
            // ИИ-выходы этого подъёма (ConfigBuilder.AI_EXIT): есть в конфиге — имена
            // из последней сборки; нет (старый конфиг плитки) — режим ai не включаем.
            aiNames = if (cfg.contains("\"tag\":\"${com.zen.blaster.core.ConfigBuilder.AI_EXIT}\""))
                com.zen.blaster.core.ConfigBuilder.lastAiExits else emptyList()
            aiKeys = if (cfg.contains("\"tag\":\"${com.zen.blaster.core.ConfigBuilder.AI_EXIT}\""))
                com.zen.blaster.core.ConfigBuilder.lastAiExitKeys else emptyList()
            turboOn = com.zen.blaster.core.Prefs(this).turbo
            com.zen.blaster.core.RadioKeeper.turbo = turboOn
            aiVia = ""
            // Сосед по порту — это прошлое ядро, которое ещё закрывается в фоне
            // (см. closeBox). Это нормально и ничему не мешает, а строка в
            // журнале 190 раз за день читалась как «ядро не отпускает порт».
            // Тревожно только когда занято почти всё окно — значит, ядра
            // копятся и не закрываются вовсе.
            if (port >= 9095 + 15) say("⚠️ Управляющий порт ядра: $port — прошлые ядра не закрываются")

            BoxCore.setup(filesDir, cacheDir)
            fun boot(c: String): BoxCore {
                val s = BoxCore(this) { line ->
                    android.util.Log.i("ZenCore", line)   // дублируем в logcat — видно через adb
                    sayCore(line)
                }
                // Держим ссылку ДО старта: если ядро повиснет внутри подъёма,
                // отключение всё равно найдёт его и закроет.
                boxService = s
                try { s.start(c) } catch (t: Throwable) {
                    if (boxService === s) boxService = null
                    closeBox(s, 0)
                    throw t
                }
                return s
            }
            // Порт управления занял недозакрывшийся прошлый экземпляр — между
            // проверкой «свободен» и стартом проходит время (журнал 09.11 с
            // realme: «listen tcp 127.0.0.1:9096: bind: address already in
            // use», нода засчитана мёртвой). Берём другой порт и ещё раз.
            val service = try { boot(cfg) } catch (t: Throwable) {
                if (t.message?.contains("address already in use") != true) throw t
                com.zen.blaster.core.ClashApi.claim()
                say("♻️ Порт управления ядра был занят — беру ${com.zen.blaster.core.ClashApi.port}")
                boot(freshCacheFile(com.zen.blaster.core.ClashApi.retarget(cfg)))
            }
            if (!alive(gen)) { if (boxService === service) boxService = null; closeBox(service, 0); return }
            running = true
            say("✅ sing-box запущен")
            val tag = if (dpi && !hasVpnOutbound(config)) "dpi-socks" else "proxy"

            // ВАЖНО: состояние «Подключено» ставим ТОЛЬКО после проверки.
            // Пока идут замеры — кольцо крутится, а не рапортует об успехе заранее.
            var verified = verifyTunnel(tag, gen)
            if (!verified && alive(gen) && !everUp && refusal.isEmpty()) {
                val fb = hy2SinglePortFallback(cfg)
                if (fb != null) {
                    val noHop = fb.second
                    say(if (noHop) "🧪 Hysteria2 молчит — пробую без смены порта (debug-разбор)…"
                        else "🧪 Hysteria2 молчит — повторяю с debug-разбором…")
                    if (boxService === service) boxService = null
                    closeBox(service, 3_000)
                    if (alive(gen)) {
                        com.zen.blaster.core.ClashApi.claim()
                        val fbCfg = freshCacheFile(com.zen.blaster.core.ClashApi.retarget(fb.first))
                        diagCoreLines = 0
                        diagCoreLog = true
                        try {
                            boot(fbCfg)
                            if (alive(gen)) {
                                running = true
                                verified = verifyTunnel(tag, gen)
                                if (verified && noHop)
                                    say("✅ Hysteria2 поднялась без смены порта (server_port вместо server_ports)")
                            }
                        } catch (t: Throwable) {
                            say("   🔬 debug-ретрай упал: ${t.message}")
                        } finally {
                            diagCoreLog = false
                        }
                    }
                }
            }
            if (!verified) {
                if (!alive(gen)) return
                // Ядро поднялось, а канала нет: сервер не ответил на рукопожатие
                // или ответ до нас не дошёл. Самый частый вид отказа в блокировку.
                lastRefused = refusal.isNotEmpty()
                com.zen.blaster.core.Blackbox.outcome(false, refusal.ifEmpty {
                    "ядро поднялось, но канал не отвечает (сервер молчит либо ответ режут)" })
                com.zen.blaster.core.Shaper.handshake(com.zen.blaster.core.Prefs(this), false, com.zen.blaster.core.Shaper.bytesNow())?.let { say(it) }
                Stats.stage.value = ""
                // Туннель уже работал — значит человек подключён и ждёт связи, а
                // не объяснений. Продолжаем долбиться под капотом; kill switch
                // всё это время держит трафик закрытым.
                if (everUp) {
                    // Без «переходить на другие ноды» — держим, что подняли
                    // (как INCY): ядро и TUN живы, сторож следит за каналом и
                    // скажет «Подключено», когда ответит. Раньше здесь был
                    // новый круг переподъёма — и на глушёной сети они шли
                    // друг за другом, каждый обрывая всё живое.
                    if (!com.zen.blaster.core.Prefs(this).autoSwitchNode) {
                        say("⚠️ Канал пока молчит — туннель поднят, держу его и жду")
                        held = true
                        Stats.stage.value = "Канал молчит — держу туннель"
                        startStats(tag)
                        updateNotif(null)
                        return
                    }
                    say("⚠️ Канал не отозвался — держу туннель и пробую снова")
                    reconnect()
                    return
                }
                // ПЕРВЫЙ ПОДЪЁМ: РЕШЕНИЕ ЗА ВЕРХОМ, А НЕ ЗА НАМИ.
                //
                // Здесь стояло «отключаюсь» — и это рвало связь на ровном
                // месте. Наша проверка канала укладывается примерно в десять
                // секунд, а перебор стратегий наверху отводит ноде от двадцати
                // до сорока пяти: XHTTP через CDN и аварийные ноды медленные по
                // своей природе. Погасив туннель на десятой секунде, мы
                // обрывали этот перебор на полпути — человек видел «отключаюсь»
                // там, где через пару секунд всё бы поднялось.
                //
                // Теперь молча держим защиту и ждём: наверху либо сменят ядро,
                // либо снимут подмену имени, либо опросят сеть. Гасит туннель
                // только человек.
                say("⚠️ Канал пока не отозвался — держу защиту, пробую дальше")
                if (com.zen.blaster.core.Prefs(this).killSwitch)
                    raiseBlackhole("канал не отозвался")
                // Туннель держим, а вот ядро гасим обязательно.
                //
                // Оставленное ядро продолжает жить и держать порт clash_api:
                // следующая попытка потом девять секунд ждёт его впустую и
                // всё равно стартует поверх. «Не рвать связь» — это про
                // интерфейс и про статус, а не про брошенное ядро.
                closeBox(takeBox(), 4_000)
                try { ByeDpi.stop() } catch (_: Throwable) {}
                xrayParked = true             // Xray гонки, если ещё поднимается, погасит себя сам
                try { XrayEngine.stop() } catch (_: Throwable) {}
                up = false
                channelProven = false
                running = false
                failStop = true
                Stats.stage.value = "Канал пока не ответил — пробую дальше…"
                onState?.invoke(false)
                // Без UI (старт из плитки/always-on) каскад некому крутить —
                // повторяем с backoff сами, чтобы killSwitch не запер телефон навсегда.
                if (onState == null && com.zen.blaster.core.Prefs(this).killSwitch &&
                    com.zen.blaster.core.Prefs(this).autoReconnect) {
                    reconnect()
                }
                return
            }
            if (!alive(gen)) return

            Stats.stage.value = ""
            everUp = true
            reconnects = 0                 // связь есть — счётчик неудач обнуляем
            certStreak = 0
            failSince = 0L; failedNodes.clear(); hops = 0; lastRefused = false
            up = true
            onState?.invoke(true)          // ← теперь «Подключено» честное
            askWhereWeAre(gen)
            checkDnsQuietly()
            // Ядра — сами, как облачное обновление: и у тех, кто неделями не
            // открывает приложение, а только держит туннель (см. CoreAuto).
            kotlin.concurrent.thread(name = "zen-cores", isDaemon = true) {
                try { com.zen.blaster.core.CoreAuto.run(this) { say(it) } } catch (_: Throwable) {}
            }
            com.zen.blaster.core.Blackbox.outcome(true,
                if (verifyNote.isEmpty()) "канал проверен" else "канал есть, но $verifyNote")
            com.zen.blaster.core.Shaper.handshake(com.zen.blaster.core.Prefs(this), true, com.zen.blaster.core.Shaper.bytesNow())?.let { say(it) }
            startStats(tag)
            updateNotif(null)
        } catch (t: Throwable) {
            // Throwable, а не Exception: UnsatisfiedLinkError и прочие Error
            // иначе улетают наверх и убивают сервис молча.
            if (!alive(gen)) return
            say("❌ Ошибка ядра: ${t.message}")
            com.zen.blaster.core.Blackbox.outcome(false,
                "ядро упало с исключением: ${t.javaClass.simpleName}: ${t.message?.take(160)}")
            // Падение ядра под работающим туннелем — повод поднять его заново,
            // а не бросать человека без связи и без защиты.
            //
            // Но не по кругу. Конфиг, который ядро не принимает («decode
            // config», «unknown transport»), упадёт и на десятом подъёме:
            // 21.11 XHTTP-нода в sing-box упала 10 раз за 3 с. Та же ошибка
            // второй раз за 30 с — дальше не поднимаем, честно говорим почему.
            val m = t.message.orEmpty().take(120)
            val again = m == lastCrash && System.currentTimeMillis() - lastCrashAt < 30_000L
            lastCrash = m; lastCrashAt = System.currentTimeMillis()
            val badConfig = m.contains("decode config") || m.contains("unknown transport") ||
                m.contains("unknown field") || m.contains("parse ")
            if (badConfig && again) {
                say("⛔ Ядро не принимает этот конфиг (та же ошибка второй раз): $m — по кругу не поднимаю. " +
                    "Выберите «Авто» в ядре или другую ноду")
                com.zen.blaster.core.Blackbox.note("⛔ конфиг отвергнут ядром дважды за 30 с — круг остановлен: $m")
                Stats.stage.value = "Ядро не принимает конфиг"
                failStop = true
                stopVpn()
                return
            }
            if (everUp) { reconnect(); return }
            failStop = true
            stopVpn()
        }
    }

    // ПОДГОНКА КОНФИГА ПОД ТОТ КАНАЛ, КОТОРЫЙ ЕСТЬ ПРЯМО СЕЙЧАС.
    //
    // Конфиг собирается в приложении и сохраняется: переподключение, подъём
    // из плитки и always-on берут готовый. А сеть под ним к этому моменту уже
    // другая — человек вышел из дома, Wi-Fi сменился на сотовый, сотовый упал
    // с LTE на EDGE. И как раз в такие моменты переподключение и случается.
    //
    // Для Hysteria2 это решает судьбу ноды. Заявленная полоса включает режим
    // Brutal: ядро держит темп ЖЁСТКО и на потерях его не снижает. Цифра,
    // честная для домашнего Wi-Fi, на EDGE означает просьбу лить в сотни раз
    // больше, чем канал уносит — буфер модема забивается за секунды, и
    // соединение умирает. Проверено живьём 6 сентября 2026: после пересадки
    // с Wi-Fi на сотовую систему оценила канал в 14 Кбит/с, а в сохранённом
    // конфиге лежало 54 Мбит/с.
    //
    // Поэтому перед каждым стартом пересматриваем полосу по текущей сети:
    // на медленном мобильном канале убираем её вовсе (ядро уходит на BBR),
    // иначе обрезаем оценкой системы.
    private fun retune(config: String): String = try {
        val root = org.json.JSONObject(config)
        val outs = root.optJSONArray("outbounds") ?: return config
        val slow = com.zen.blaster.core.NetInfo.slowMobile(this)
        val kbps = com.zen.blaster.core.NetInfo.downKbps(this)
        var changed = false
        for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            if (o.optString("type") != "hysteria2") continue
            val was = o.optInt("down_mbps", 0)
            if (was <= 0) continue                     // и так на BBR — не трогаем
            when {
                slow -> {
                    o.remove("down_mbps"); o.remove("up_mbps")
                    say("🌊 Канал узкий — Hysteria2 перевожу на BBR вместо Brutal")
                    changed = true
                }
                kbps > 0 -> {
                    val cap = (kbps * 4 / 5 / 1000).coerceAtLeast(1)
                    if (cap < was) {
                        val up = o.optInt("up_mbps", 0)
                        o.put("down_mbps", cap)
                        if (up > 0) o.put("up_mbps", (up * cap / was).coerceAtLeast(1))
                        say("⚡ Hysteria2: темп снижен до $cap↓ Мбит/с — столько даёт канал")
                        changed = true
                    }
                }
            }
        }
        if (changed) root.toString() else config
    } catch (_: Throwable) { config }

    // Подставляет в outbound уже разрешённый IP сервера.
    //
    // Зачем: пока туннеля нет, имя сервера приходится резолвить мимо него —
    // и этот единственный запрос выдаёт оператору, к какому VPN идёт абонент,
    // а резолверу — настоящий IP и страну. Спрашиваем через DoH и дальше
    // ядро вообще не резолвит. SNI при этом остаётся доменом (tls.server_name
    // прописан отдельно), так что TLS не ломается.
    // Hysteria2 fallback: при сбое одиночного server_ports ["p:p"] убираем
    // hop_interval и переходим на чистый server_port + debug-лог ядра, чтобы
    // увидеть реальную причину отказа (x509 / auth / QUIC / timeout).
    private fun hy2SinglePortFallback(config: String): Pair<String, Boolean>? {
        return try {
            val root = org.json.JSONObject(config)
            val outs = root.optJSONArray("outbounds") ?: return null
            var hasHy2 = false
            var noHop = false
            for (i in 0 until outs.length()) {
                val o = outs.optJSONObject(i) ?: continue
                if (o.optString("tag") !in setOf("proxy", com.zen.blaster.core.ConfigBuilder.RACE_BOX)) continue
                if (o.optString("type") != "hysteria2") continue
                hasHy2 = true
                val sp = o.optJSONArray("server_ports")
                if (sp != null && sp.length() == 1) {
                    val range = sp.optString(0).trim()
                    val sep = range.indexOf(':')
                    if (sep > 0) {
                        val a = range.substring(0, sep).trim().toIntOrNull()
                        val b = range.substring(sep + 1).trim().toIntOrNull()
                        if (a != null && a == b) {
                            o.remove("server_ports")
                            o.remove("hop_interval")
                            o.remove("hop_interval_max")
                            o.put("server_port", a)
                            noHop = true
                        }
                    }
                }
            }
            if (!hasHy2) return null
            val logObj = root.optJSONObject("log") ?: org.json.JSONObject().also { root.put("log", it) }
            logObj.put("level", "debug")
            root.toString() to noHop
        } catch (_: Throwable) { null }
    }

    private fun preresolve(config: String): String = try {
        val root = org.json.JSONObject(config)
        val outs = root.optJSONArray("outbounds") ?: return config
        var changed = false
        for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            // При гонке ядер свой выход sing-box — «proxy-sb», а «proxy» — селектор без адреса.
            // ИИ-выходы ai-1/ai-2 не трогаем: их адрес ядро спросит само (domain_resolver),
            // когда понадобятся, — лишний DoH на подъёме стоил бы секунд на плохой сети.
            if (o.optString("tag") !in setOf("proxy", com.zen.blaster.core.ConfigBuilder.RACE_BOX)) continue
            val server = o.optString("server")
            if (server.isEmpty() || com.zen.blaster.core.Resolver.isIpLiteral(server)) continue
            // Сервер должен предъявлять сертификат на своё имя — если SNI не
            // задан, подменять адрес на IP нельзя, порвётся проверка TLS.
            val sni = o.optJSONObject("tls")?.optString("server_name").orEmpty()
            if (o.has("tls") && sni.isEmpty()) continue
            val ip = com.zen.blaster.core.Resolver.resolve(server) ?: continue
            if (ip == server) continue
            o.put("server", ip)
            say("🔎 $server → $ip")
            changed = true
        }
        if (changed) root.toString() else config
    } catch (_: Throwable) { config }

    // СВОЙ ФАЙЛ КЕША НА КАЖДЫЙ ПОДЪЁМ.
    //
    // Ядро всегда открывает базу кеша (cache.db) и запирает её на время
    // работы. Если прошлое ядро зависло при закрытии (мёртвый канал — см.
    // closeBox), замок остаётся у него, а новое ждёт его 10 раз по секунде
    // и падает с «initialize cache-file: timeout». Со стороны — «прошлое
    // ядро держит, новое не поднимается». На стенде с тем же libbox: при
    // зависшем прошлом ядре подъём 9,5 с и отказ; с отдельным файлом —
    // 60 мс. Старые файлы удаляем: у зависшего владельца файл живёт, пока он
    // его держит, а новому ядру он не мешает.
    //
    // FAKE-IP ПЕРЕЖИВАЕТ ПОДЪЁМ (28.11.2026). С 3.9.2 в кеше лежит карта
    // подставных адресов (store_fakeip), но здесь объект cache_file
    // собирался заново — без store_fakeip, — а старый файл стирался: карта
    // пропадала на каждом переподключении. Приложения, запомнившие адрес
    // 198.18.x.x, получали «missing fakeip record» (журнал 25–28.11: 20 раз,
    // соединение рвётся). Теперь поля из конфига сохраняются, а последний
    // файл кеша копируется в новый. Копия битая (прошлое ядро писало в миг
    // копирования) — sing-box сам сбрасывает базу («database corrupted:
    // resetting») и стартует: проверено на ПК, 1.14.6, 0,11 с.
    private fun freshCacheFile(config: String): String = try {
        val dir = File(filesDir, "work").apply { mkdirs() }
        val old = dir.listFiles { f -> f.name.startsWith("cache") && f.name.endsWith(".db") }.orEmpty()
        val fresh = File(dir, "cache-${System.currentTimeMillis()}.db")
        val root = org.json.JSONObject(config)
        val exp = root.optJSONObject("experimental") ?: org.json.JSONObject().also { root.put("experimental", it) }
        val cf = exp.optJSONObject("cache_file") ?: org.json.JSONObject()
        if (cf.optBoolean("store_fakeip"))
            old.maxByOrNull { it.lastModified() }?.let { runCatching { it.copyTo(fresh, overwrite = true) } }
        old.forEach { it.delete() }
        exp.put("cache_file", cf.put("enabled", true).put("path", fresh.absolutePath))
        root.toString()
    } catch (_: Throwable) { config }

    // Отпечаток, потяжелевший в sing-box 1.14.6, — на лёгкий (core/LightHello.kt).
    // Тяжёлым оставляем только ЯВНЫЙ выбор человека в настройках: XrayEngine.allowHeavy
    // не ставит никто, кроме человека: шейпер (core/Shaper) берёт только лёгкие
    // отпечатки — Chrome 120 и iOS.
    private fun lightHello(config: String): String {
        val (out, done) = com.zen.blaster.core.LightHello.apply(config,
            com.zen.blaster.core.Prefs(this).tlsFpChoice in setOf("chrome", "firefox") || com.zen.blaster.core.LightHello.pqNow)
        if (done.isNotEmpty()) say("🪶 Отпечаток ${done.joinToString(", ")}: в sing-box 1.14.6 с ним " +
            "постквантовый ключ, приветствие 1,5–1,9 КБ двумя пакетами — такие ТСПУ глушит")
        return out
    }

    // Нода за Cloudflare — отпечаток без постквантового ключа.
    //
    // Зовётся ПОСЛЕ preresolve: судим по адресу, а он известен только там.
    // Отпечаток устройства (chrome) к Cloudflare ТСПУ глушит — подробности и
    // замеры в core/Cloudflare.kt. Reality не трогаем: там отпечаток часть
    // маскировки, а за Cloudflare Reality не живёт.
    private fun cloudflareSafe(config: String): String = try {
        val root = org.json.JSONObject(config)
        val outs = root.optJSONArray("outbounds") ?: return config
        var changed = false
        for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            val tls = o.optJSONObject("tls") ?: continue
            if (!tls.optBoolean("enabled")) continue
            if (tls.optJSONObject("reality")?.optBoolean("enabled") == true) continue
            if (!com.zen.blaster.core.Cloudflare.owns(o.optString("server"))) continue
            val utls = tls.optJSONObject("utls")
            val fp = if (utls?.optBoolean("enabled") == true) utls.optString("fingerprint") else ""
            if (!com.zen.blaster.core.Cloudflare.risky(fp)) continue
            tls.put("utls", org.json.JSONObject().put("enabled", true)
                .put("fingerprint", com.zen.blaster.core.Cloudflare.SAFE_FP))
            say("☁️ Нода за Cloudflare — отпечаток ${com.zen.blaster.core.Cloudflare.SAFE_FP} " +
                "вместо ${fp.ifEmpty { "стандартного" }}: chrome к Cloudflare ТСПУ глушит")
            changed = true
        }
        if (changed) root.toString() else config
    } catch (_: Throwable) { config }

    // Есть ли в конфиге VLESS/Hy2/… outbound с тегом proxy (т.е. включён VPN).
    private fun hasVpnOutbound(config: String): Boolean =
        config.contains("\"tag\":\"proxy\"") || config.contains("\"tag\": \"proxy\"")

    private fun stopVpn() {
        // Незакрытая запись означала бы «процесс умер на середине». Если сеанс
        // ещё открыт, значит туннель гасят до исхода — так и пишем, иначе в
        // журнале останется поклёп на ноду.
        com.zen.blaster.core.Blackbox.abandon("туннель остановлен")
        com.zen.blaster.core.Shaper.end(com.zen.blaster.core.Prefs(this), com.zen.blaster.core.Shaper.bytesNow())?.let { say(it) }
        // Сразу помечаем поколение устаревшим: поток, который сейчас поднимает
        // туннель, увидит это и выйдет, не трогая ни уведомление, ни состояние.
        epoch.incrementAndGet()
        stopStats()
        // Здесь чаще всего ГЛАВНЫЙ поток (кнопка, шторка, система). Быстрое —
        // сразу, тяжёлое (закрытие ядра, ожидание выхода Xray) — в фоне.
        val box = takeBox()
        val xray = XrayEngine.detach()
        try { ByeDpi.stop() } catch (_: Throwable) {}
        // TUN закрываем ДО ядра: читающая его горутина сразу получает ошибку
        // и выходит — закрытию ядра остаётся меньше, чего ждать.
        try { tunFd?.close() } catch (_: Exception) {}
        tunFd = null
        kotlin.concurrent.thread(name = "zen-teardown", isDaemon = true) {
            closeBox(box, 5_000)
            XrayEngine.kill(xray)
        }
        tunUsed = false
        // Явное отключение выпускает трафик: это решение человека, а не сбой.
        blackholeUp = false
        blocked = false
        Stats.blocked.value = false
        running = false
        channelProven = false
        starting.set(false)
        reconnects = 0
        // Человек отключился сам — со следующего запуска отсчёт с чистого листа.
        everUp = false
        held = false; silenceSince = 0L; netDeadSaid = false
        lastNotifKey = ""
        // Снимаем авто-сброс DNS и монитор сети при остановке, чтобы не держать
        // ссылку на сервис между stopVpn() и onDestroy().
        com.zen.blaster.core.DnsCacheManager.stopWatching(this)
        closeDefaultInterfaceMonitor(null)
        up = false
        active = false
        releaseAwake()
        shadeNode = ""; shadeState = ""
        com.zen.blaster.core.Prefs(this).connectedKey = ""
        pokeTile()
        onState?.invoke(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // Пока служба жива, её protect() выводит из туннеля сокеты наших же
    // проверок (пинги, проверка линии, обновление) — см. core/Bypass.
    override fun onCreate() {
        super.onCreate()
        com.zen.blaster.core.MemTune.applyEnv(this)   // до первой загрузки libbox (Go читает env раз)
        com.zen.blaster.core.Bypass.protector = { s -> protect(s) }
        com.zen.blaster.core.Bypass.protectorUdp = { s -> protect(s) }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (running || starting.get() || active || blocked) {
            try { startForeground(NOTIF_ID, notif(null)) } catch (_: Throwable) {}
            com.zen.blaster.core.Blackbox.note("🛡 карточку приложения смахнули — VPN-служба остаётся работать")
            System.gc()
            return
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        com.zen.blaster.core.Bypass.protector = null
        com.zen.blaster.core.Bypass.protectorUdp = null
        if (com.zen.blaster.core.DnsCacheManager.onLog === ownDnsLog) {
            com.zen.blaster.core.DnsCacheManager.onLog = null
        }
        closeDefaultInterfaceMonitor(null)
        stopVpn()
        super.onDestroy()
    }
    override fun onRevoke() { failStop = false; stopVpn(); super.onRevoke() }

    // ------------------------------------------------- маскировка проверок
    //
    //  Служебные запросы клиента — тоже отпечаток. Раньше туннель раз в 5 секунд
    //  ровно дёргал ОДИН и тот же адрес: содержимое зашифровано, но ритм виден
    //  снаружи как пульс, и по нему соединение опознаётся без разбора пакетов.
    //  Проверка после подключения ходила по фиксированному списку в неизменном
    //  порядке — такой же подарок для анализа.
    //
    //  Теперь: адрес выбирается из пула, порядок проверок случайный, интервал
    //  пинга гуляет. Это не делает нас невидимыми, но убирает ровный рисунок,
    //  за который проще всего зацепиться.
    private val probePool = listOf(
        "http://cp.cloudflare.com/generate_204",
        "http://connectivitycheck.gstatic.com/generate_204",
        "http://www.msftconnecttest.com/connecttest.txt",
        "http://detectportal.firefox.com/success.txt"
    )

    private fun anyProbe() = probePool.random()

    // 5 секунд ровно → 4…9 секунд вразнобой.
    private fun pingDelay() = 4000L + (0..5000).random()

    // ---------------------------------------------------------- статистика

    // Скорость берём из clash_api (/traffic отдаёт поток JSON), пинг — через
    // /proxies/<tag>/delay: замер делает САМО ядро через туннель, поэтому
    // цифра честная (наше приложение исключено из TUN и мерило бы прямой канал).
    private fun startStats(proxyTag: String) {
        if (statsRunning) return
        statsTag = proxyTag
        statsRunning = true
        val sg = statsGen.incrementAndGet()
        txSnap = -1L; seenAt.clear(); connBytes.clear()
        Stats.since.value = System.currentTimeMillis()
        com.zen.blaster.core.RadioKeeper.start(this) { say(it) }

        // ПРОВЕРКА ПРИ РАЗБЛОКИРОВКЕ (у INCY — «Подключать при разблокировке»).
        //
        // Пока экран погашен, телефон спит, а оператор и роутер забывают наши
        // соединения: человек снимает блокировку — и первые секунды, а то и
        // минуты, «интернета нет», пока сторож не дойдёт до замера. INCY в этот
        // момент переподключается целиком, обрывая и живое. Мы сначала просто
        // мерим канал: живой не трогаем, молчащему сразу сбрасываем соединения
        // ядра и переспрашиваем часто, а не раз в полминуты.
        unlockRx?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        unlockRx = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                wokeAt = android.os.SystemClock.elapsedRealtime()
                pingWake.release()
            }
        }.also { rx ->
            try {
                androidx.core.content.ContextCompat.registerReceiver(this, rx,
                    android.content.IntentFilter(Intent.ACTION_USER_PRESENT),
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            } catch (_: Exception) {}
        }

        // Скорость: опрашиваем /connections и считаем дельту.
        // (/traffic в sing-box 1.11 — websocket, обычным чтением не берётся.)
        Thread({
            var prevUp = -1L; var prevDown = -1L; var prevT = 0L
            var prevProxyRx = -1L; var prevProxyTx = -1L
            var accProxyRx = 0L; var accProxyTx = 0L; var accDirectRx = 0L; var accDirectTx = 0L
            var lastFlushMs = System.currentTimeMillis()
            val store = runCatching { com.zen.blaster.core.TrafficStore(applicationContext) }.getOrNull()
            fun flushTraffic(force: Boolean) {
                val nowMs = System.currentTimeMillis()
                if (!force && nowMs - lastFlushMs < 60_000L) return
                lastFlushMs = nowMs
                val prof = Stats.server.value.ifEmpty {
                    com.zen.blaster.core.Prefs(applicationContext).lastServerName.ifEmpty { "default" }
                }
                val sec = nowMs / 1000L
                runCatching {
                    store?.addDelta(sec, "proxy", prof, accProxyRx, accProxyTx)
                    store?.addDelta(sec, "direct", prof, accDirectRx, accDirectTx)
                    if (force) store?.pruneOld(sec)
                }
                accProxyRx = 0L; accProxyTx = 0L; accDirectRx = 0L; accDirectTx = 0L
            }
            try {
            while (statsRunning && statsGen.get() == sg) {
                try {
                    val req = com.zen.blaster.core.ClashApi.req("/connections").build()
                    val body = http.newCall(req).execute().use { it.body?.string().orEmpty() }
                    val o = org.json.JSONObject(body)
                    val u = o.optLong("uploadTotal"); val d = o.optLong("downloadTotal")
                    val now = System.currentTimeMillis()
                    val pRx = proxyRx(o, proxyTag)
                    val pTx = proxyTx(o, proxyTag)
                    if (prevUp >= 0 && now > prevT) {
                        val dt = (now - prevT) / 1000.0
                        val dUp = (u - prevUp).coerceAtLeast(0L)
                        val dDown = (d - prevDown).coerceAtLeast(0L)
                        Stats.up.value = (dUp / dt).toLong()
                        Stats.down.value = (dDown / dt).toLong()
                        if (pRx != null && prevProxyRx >= 0L) {
                            val prd = (pRx - prevProxyRx).coerceAtLeast(0L)
                            accProxyRx += prd
                            accDirectRx += (dDown - prd).coerceAtLeast(0L)
                        }
                        if (pTx != null && prevProxyTx >= 0L) {
                            val ptd = (pTx - prevProxyTx).coerceAtLeast(0L)
                            accProxyTx += ptd
                            accDirectTx += (dUp - ptd).coerceAtLeast(0L)
                        }
                        flushTraffic(false)
                        updateNotif(null)
                    }
                    if (pRx != null) {
                        prevProxyRx = pRx
                        if (pRx > trafficTotal) {
                            trafficTotal = pRx
                            trafficAt = android.os.SystemClock.elapsedRealtime()
                        }
                    }
                    if (!statsRunning || statsGen.get() != sg) return@Thread
                    if (pTx != null) prevProxyTx = pTx
                    watchOneWay(o, proxyTag)
                    prevUp = u; prevDown = d; prevT = now
                } catch (t: Throwable) {
                    android.util.Log.w("ZenStats", "traffic: ${t.message}")
                }
                // Сторож утечки: если TUN отвалился (система отозвала VPN), нельзя
                // молча оставаться в состоянии «Подключено» — весь трафик пойдёт
                // мимо туннеля с настоящим IP. Лучше честно отключиться.
                // В режиме прокси TUN не создаётся вовсе — сторожить нечего.
                if (tunUsed && tunFd?.fileDescriptor?.valid() != true) {
                    say("❌ Туннель отозван системой — отключаюсь, чтобы не светить IP")
                    com.zen.blaster.core.Blackbox.note(
                        "❌ TUN отобрала система после ${uptimeText()} работы " +
                        "(другой VPN, «Постоянная VPN» у соседа или запрет фона) · " +
                        com.zen.blaster.core.NetInfo.line(this))
                    stopVpn()
                    return@Thread
                }
                Thread.sleep(1000)
            }
            } finally {
                flushTraffic(true)
                runCatching { store?.close() }
            }
        }, "zen-traffic").apply { isDaemon = true }.start()

        // Периодический пинг. Он же — сторож живости канала: подряд провалившиеся
        // замеры означают, что туннель фактически мёртв, хотя формально поднят.
        Thread({
            var misses = 0
            var missSince = 0L
            var noNetLogged = false
            var trafficLogged = false
            while (statsRunning && statsGen.get() == sg) {
                // Терпение под канал, а не одно на всех.
                //
                // Замер — это полноценный HTTP-запрос наружу через ядро, и на
                // EDGE он не укладывается в пять секунд НИКОГДА. Раньше цифра
                // была зашита, и на медленной сотовой связи клиент гарантированно
                // набирал пять промахов и рвал живой туннель.
                val pat = com.zen.blaster.core.NetInfo.patience(this)
                val budget = 5000 * pat                    // 5 / 10 / 20 секунд
                // Xray умер сам (вылет, система прибила процесс) — поднимаем
                // его на том же порту сразу, не дожидаясь промахов: туннель и
                // sing-box живы, им нужен только он.
                xrayConfig?.let { xc ->
                    if (running && !xrayParked && !XrayEngine.running && !XrayEngine.respawning) {
                        if (raceOrder != null && xrayState != 0) {
                            // ГОНКА ЯДЕР: у sing-box свой выход на эту ноду (proxy-sb).
                            // 09.12.2026, Tele2: гонка кончилась без победителя (сети
                            // не было), селектор остался на Xray, а Xray падал на
                            // конфиге — сторож поднимал его 18 раз подряд, и всё это
                            // время трафик стучался в пустой порт. Теперь мёртвый
                            // Xray сразу уступает sing-box; вернуть Xray, если
                            // sing-box здесь не возит, — дело swapCore.
                            val b = com.zen.blaster.core.ConfigBuilder.RACE_BOX
                            if (raceWinner != b) {
                                selectProxy(b)
                                raceWinner = b
                                say("🔀 Xray не работает${XrayEngine.lastError.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""}" +
                                    " — трафик перевёл на sing-box, TUN не рвал")
                                com.zen.blaster.core.Blackbox.note("🔀 Xray умер под туннелем — трафик на sing-box той же ноды")
                            }
                            parkXray()
                        } else if (synchronized(xrayDeaths) {
                                xrayDeaths.size >= 3 &&
                                    android.os.SystemClock.elapsedRealtime() - xrayDeaths.first() < 60_000
                            }) {
                            // Три смерти за минуту — Xray с этим конфигом не живёт
                            // (битый конфиг, код 23). Перезапуск по кругу только
                            // жжёт батарею; дальше — обычный путь сторожа.
                            if (!xrayGaveUp) {
                                xrayGaveUp = true
                                say("❌ Xray падает сразу после запуска (${XrayEngine.lastError}) — перестаю его поднимать")
                                com.zen.blaster.core.Blackbox.note("❌ Xray с этим конфигом не живёт: ${XrayEngine.lastError}")
                            }
                        } else {
                            synchronized(xrayDeaths) {
                                xrayDeaths.addLast(android.os.SystemClock.elapsedRealtime())
                                while (xrayDeaths.size > 3) xrayDeaths.removeFirst()
                            }
                            say("♻️ Процесс Xray завершился — поднимаю его заново, туннель не трогаю")
                            com.zen.blaster.core.Blackbox.note("♻️ Xray умер под туннелем — перезапуск на порту ${XrayEngine.port}")
                            XrayEngine.respawn(this, xc) { m -> sayCore(m) }
                        }
                    }
                }
                // ЛУЧШИЙ ИЗ ДВУХ.
                //
                // Приём подсмотрен у Happ (у него это отдельный режим пинга
                // «Double»): промахнулся первый запрос — тут же переспрашиваем,
                // не дожидаясь следующего круга. Одиночный затык на сотовой
                // связи — обычное дело: модем вышел из спячки, сота
                // перегружена, случилась пересадка. Второй запрос через
                // мгновение почти всегда проходит, и такой промах вообще не
                // должен доходить до счётчика.
                val probeStarted = android.os.SystemClock.elapsedRealtime()
                var delay = probeOnce(proxyTag, budget)
                if (delay <= 0 && !movingRecently(pat)) delay = probeOnce(proxyTag, budget)
                if (!statsRunning || statsGen.get() != sg) return@Thread
                Stats.ping.value = delay
                Stats.feedPing(Stats.ping.value)

                if (Stats.ping.value > 0) probeOkAt = android.os.SystemClock.elapsedRealtime()
                if (Stats.ping.value > 0) {
                    // Один промах, тут же закрытый вторым замером, — не событие.
                    // За 14.10.2026 журнал набрал 57 «восстановился» и 45 «не
                    // отозвался»: почти всё это — одиночные осечки сотовой
                    // связи, и за ними терялись настоящие провалы.
                    if (misses >= 2) say("✅ Канал восстановился после $misses промахов")
                    misses = 0
                    silenceSince = 0L
                    heldAlive(sg)
                    netBack()
                    // Пинг через туннель вдруг втрое хуже обычного — похоже, сота
                    // сбросила на медленную полосу. Встряхиваем радио (keepmts).
                    val best = Stats.shownPing.value
                    if (best > 0 && Stats.ping.value > 500 && Stats.ping.value > best * 3)
                        com.zen.blaster.core.RadioKick.kick(this,
                            "пинг ${Stats.ping.value} мс при обычных $best") { say(it) }
                    clearWaitStage()
                    noNetLogged = false
                    trafficLogged = false
                } else if (movingRecently(pat) || rxGrewAt >= probeStarted) {
                    // ТРАФИК ВАЖНЕЕ ЗАМЕРА.
                    //
                    // Счётчики ядра растут — значит через туннель прямо сейчас
                    // ходят чужие байты: человек листает ленту, играет музыка,
                    // качается обновление. Канал живой, что бы ни говорил наш
                    // служебный запрос: на забитом узком канале он встаёт в
                    // очередь последним и промахивается именно тогда, когда
                    // туннелем активнее всего пользуются. Рвать в этот момент —
                    // худшее, что можно сделать.
                    if (!trafficLogged && misses > 0) {
                        say("… замер не прошёл, но трафик идёт — туннель не трогаю")
                        trafficLogged = true
                    }
                    misses = 0
                    silenceSince = 0L
                    heldAlive(sg)
                    netBack()
                    clearWaitStage()
                    noNetLogged = false
                } else if (statsRunning) {
                    // СНАЧАЛА смотрим, есть ли у телефона сеть вообще.
                    //
                    // Раньше промахи считались вслепую, и туннель рвался на
                    // ровном месте: в лифте, в метро, при пересадке Wi-Fi→LTE
                    // и просто когда модем засыпает, замер не проходит — но
                    // виноват в этом не сервер. Переподключение в такой момент
                    // только вредит: оно гасит рабочий туннель и поднимает
                    // новый в сети, которой ещё нет.
                    if (!hasUnderlyingNet()) {
                        if (!noNetLogged) {
                            say("… сети нет — жду, туннель не трогаю")
                            noNetLogged = true
                        }
                        // На кольце — правда: «Нет сети», а не «Подключено»
                        // (01.11.2026, Xiaomi: 32 с без сети, кольцо молчало).
                        Stats.stage.value = "Нет сети — жду"
                        misses = 0
                    } else {
                        noNetLogged = false
                        misses++
                        if (misses == 1) missSince = System.currentTimeMillis()
                        if (misses >= 4 && System.currentTimeMillis() - missSince >= 45_000L && !movingRecently(2))
                            Stats.stage.value = "Канал молчит — восстанавливаю"
                        // Телефон только что разбудили, а канал молчит: почти
                        // всегда это забытые за сон соединения (NAT роутера,
                        // QUIC-сессия), а не мёртвый сервер. Сброс дешёвый —
                        // делаем его сразу, но только один раз за пробуждение
                        // и только если через прокси правда не идут байты.
                        if (misses == 2 && justWoke() && !movingRecently(2)) {
                            wokeAt = 0L
                            boxService?.resetNetwork()
                            say("♻️ Телефон проснулся, а канал молчит — сразу сбросил соединения ядра")
                        }
                        // Второй промах подряд при живой сети — пора будить
                        // радио: на сотовой связи чаще всего это модем уснул
                        // или сота увела на EDGE, а не сервер умер.
                        if (misses == 2) com.zen.blaster.core.RadioKick.kick(this,
                            "канал молчит") { say(it) }
                        // И сразу — разбор по байтам, пока туннель ещё «висит»
                        // и след ядра свежий: 09.11 «АВТО ВЫБОР» Пантеры две
                        // минуты не мог дозвониться до 103.76.130.95:445, а в
                        // журнале было только «восстановился после 5 промахов».
                        if (misses == 3) {
                            probeLineFromConfig(com.zen.blaster.core.Prefs(this).lastConfig, xrayConfig, "канал молчит")
                            flowDump(null, proxyTag, "канал молчит")
                        }
                        // МЯГКИЙ СБРОС — только после четырёх подряд промахов
                        // и реальной тишины (≥ 45 с без байтов приёма). Раньше
                        // сброс убивал живой HTTP/2 пул DoH («ClientConn.Close»)
                        // из-за коротких задержек пинга на сотовой сети.
                        if (misses == 4 && System.currentTimeMillis() - missSince >= 45_000L && !movingRecently(2)) {
                            boxService?.resetNetwork()
                            say("♻️ Сбросил соединения ядра — канал молчит ($misses промаха подряд)")
                        }
                        // Сколько промахов терпим, прежде чем поверить в отвал.
                        //
                        // Порог тоже привязан к каналу: на проводе и уверенном
                        // Wi-Fi пять промахов подряд — действительно отвал, а на
                        // сотовой связи это будни, и раньше клиент на них
                        // покупался. Теперь на медленном мобильном канале нужно
                        // двадцать промахов подряд, и при этом ни одного байта
                        // трафика между ними — только тогда туннель правда мёртв.
                        // ПОРОГ — ПО ВРЕМЕНИ, А НЕ ПО ЧИСЛУ ЗАМЕРОВ.
                        //
                        // Было «5 × терпение» замеров, а каждый замер и так
                        // растянут терпением (двойной, по 5–20 с) — на сотовой
                        // связи мёртвый канал держали ~4,5 минуты, прежде чем
                        // что-то делать; на эмуляторе 06.11 — 80 с на Wi-Fi.
                        // Держим, как просил человек, «а вдруг подымется», но
                        // не дольше: 45 с тишины (на медленной сети до 90) и
                        // не меньше трёх промахов подряд при живой сети и без
                        // единого байта трафика.
                        // 09.11: на 45 с туннель рвали слишком часто — каждый
                        // перезапуск обрывает ВСЕ соединения. Ядро и само
                        // переподключает каждое новое соединение; рвём только
                        // по-настоящему мёртвое — 2–3 минуты тишины.
                        val holdMs = (60_000L * pat).coerceIn(120_000L, 180_000L)
                        // ДЕРЖАТЬ, А НЕ РВАТЬ — как INCY (разбор его службы 12.11.2026).
                        //
                        // У INCY нет сторожа «канал молчит → переподнять»: поднятый
                        // туннель он не трогает, пока не сменится сама сеть. Глушат —
                        // соединения висят и сами оживают, как только отпустит. Мы
                        // же рвали туннель через 2–3 мин тишины, а переподъём на
                        // глушёной сети не проходил проверку и рвал снова: журнал
                        // 10–12.11 — 13 срывов и по 2–35 попыток на каждый, до
                        // трёх часов без связи (12.11 08:37 → 11:39).
                        //
                        // Теперь без «переходить на другие ноды» туннель держим
                        // всегда. Раз в окно тишины — мягкая встряска: сброс
                        // соединений ядра и перезапуск одного Xray на том же порту
                        // (он заново спросит адрес сервера). Полный переподъём —
                        // не чаще раза в 10 минут и только при живой сети.
                        // Мёртвой сеть считаем не дольше 4 минут подряд: дальше
                        // трясём всё равно — вдруг молчит только наш замер, а
                        // ядро уже может (так было 20.11: «сеть мертва», а
                        // через 3 с канал ожил сам).
                        val deadTooLong = deadSince > 0 && System.currentTimeMillis() - deadSince >= 240_000L
                        // МОЗГ СТОРОЖА (WatchBrain) решает первым: ждать, сбросить,
                        // встряхнуть или переподнять — по опыту этой ситуации.
                        // Выключен или уснул — ниже прежние правила.
                        val bp = com.zen.blaster.core.Prefs(this)
                        val recoveryDue = !bp.autoSwitchNode && misses >= 3 &&
                            System.currentTimeMillis() - missSince >= holdMs
                        val alive = !recoveryDue || controlAlive()
                        val pick = if (recoveryDue) {
                            if (alive) deadSince = 0L else if (deadSince == 0L) deadSince = System.currentTimeMillis()
                            val fresh = System.currentTimeMillis() - lastKindAt < 600_000L
                            val kind = when { !alive -> "NET"; fresh && lastKind != "NET" -> lastKind; else -> "-" }
                            com.zen.blaster.core.WatchBrain.choose(bp,
                                com.zen.blaster.core.WatchBrain.ctx(kind, com.zen.blaster.core.NetInfo.snapshot(this).mobile, lastUdp),
                                rebuildOk = android.os.SystemClock.elapsedRealtime() - lastFullRebuild >= 10 * 60_000L)
                                ?.also { if (!alive) netDeadSaid = true }
                        } else null
                        // controlAlive() and diagnostics can outlive the outage.
                        if (!statsRunning || statsGen.get() != sg) return@Thread
                        if (movingRecently(pat) || rxGrewAt >= probeStarted) {
                            misses = 0
                            silenceSince = 0L
                            heldAlive(sg)
                            netBack()
                            clearWaitStage()
                        } else if (pick != null) {
                            val silent = (System.currentTimeMillis() - missSince) / 1000
                            say("🧠 ${pick.act.word} — ${pick.why}")
                            com.zen.blaster.core.Blackbox.note("🧠 сторож: ${pick.act.word} · молчит $silent с · ${pick.why} · " +
                                com.zen.blaster.core.NetInfo.line(this))
                            when (pick.act) {
                                com.zen.blaster.core.WatchBrain.Act.WAIT -> Stats.stage.value = if (netDeadSaid) "Канал молчит, и мимо туннеля тоже — жду сеть"
                                    else "Канал молчит — жду, не рву"
                                com.zen.blaster.core.WatchBrain.Act.RESET -> boxService?.resetNetwork()
                                com.zen.blaster.core.WatchBrain.Act.RESPAWN -> softRecover("канал молчит $silent с")
                                com.zen.blaster.core.WatchBrain.Act.REBUILD -> {
                                    lastFullRebuild = android.os.SystemClock.elapsedRealtime()
                                    misses = 0
                                    reconnect()
                                    return@Thread
                                }
                            }
                            missSince = System.currentTimeMillis()
                        } else if (recoveryDue && !deadTooLong && !alive) {
                            // СЕТЬ МОЛЧИТ САМА — ТРЯСТИ ТУННЕЛЬ БЕСПОЛЕЗНО.
                            //
                            // Журнал 14–19.11: из 43 встрясок большая часть шла,
                            // когда Tele2 не пускал даже ya.ru (разбор линии — NET,
                            // канал ~14 Кбит/с, интерфейс прыгал rmnet0→4→1), и
                            // перезапуск Xray, и переподъём раз в 10 мин там только
                            // жгли батарею. Ждём сеть; как вернётся — сброс
                            // соединений (ниже, в ветке удачного замера).
                            if (!netDeadSaid) {
                                say("🌐 Сеть сама не отвечает — даже ya.ru и vk.com мимо туннеля молчат. " +
                                    "Туннель не трогаю, жду сеть")
                                com.zen.blaster.core.Blackbox.note("🌐 сеть мертва и мимо туннеля — встряску не делаю · " +
                                    com.zen.blaster.core.NetInfo.line(this))
                                netDeadSaid = true
                            }
                            Stats.stage.value = "Канал молчит, и мимо туннеля тоже — жду сеть"
                            missSince = System.currentTimeMillis()
                            silenceSince = 0L       // ждём сеть, а не ноду: к 10-минутному переподъёму не копим
                        } else if (!com.zen.blaster.core.Prefs(this).autoSwitchNode && misses >= 3 &&
                                System.currentTimeMillis() - missSince >= holdMs) {
                            if (deadTooLong) {
                                say("🌐 Мимо туннеля молчит уже 4 мин — всё равно встряхиваю: вдруг молчит только наш замер")
                                deadSince = System.currentTimeMillis()
                            } else
                            if (netDeadSaid) { netDeadSaid = false; say("🌐 Сеть мимо туннеля снова отвечает") }
                            val silent = (System.currentTimeMillis() - missSince) / 1000
                            softRecover(if (deadTooLong) "канал молчит $silent с, и мимо туннеля тоже" else "канал молчит $silent с при живой сети")
                            missSince = System.currentTimeMillis()
                            if (silenceSince == 0L) silenceSince = System.currentTimeMillis() - silent * 1000
                            val longDead = System.currentTimeMillis() - silenceSince >= 10 * 60_000L &&
                                android.os.SystemClock.elapsedRealtime() - lastFullRebuild >= 10 * 60_000L
                            if (longDead) {
                                lastFullRebuild = android.os.SystemClock.elapsedRealtime()
                                say("⚠️ Канал молчит больше 10 минут — переподнимаю туннель целиком (раз в 10 мин)")
                                com.zen.blaster.core.Blackbox.note(
                                    "💔 «${Stats.server.value}» (${Stats.mode.value}) молчит " +
                                    "${(System.currentTimeMillis() - silenceSince) / 1000} с — полный переподъём · " +
                                    com.zen.blaster.core.NetInfo.line(this))
                                misses = 0
                                reconnect()
                                return@Thread
                            }
                        } else if (misses >= 3 && System.currentTimeMillis() - missSince >= holdMs) {
                            say("⚠️ Канал не отвечает при живой сети — переподключаюсь")
                            com.zen.blaster.core.Blackbox.note(
                                "💔 «${Stats.server.value}» (${Stats.mode.value}) сорвалась " +
                                "после ${uptimeText()} работы: $misses замеров подряд мимо за " +
                                "${(System.currentTimeMillis() - missSince) / 1000} с " +
                                "и ни байта трафика · " + com.zen.blaster.core.NetInfo.line(this))
                            misses = 0
                            reconnect()
                            return@Thread
                        }
                    }
                }
                updateNotif(null)
                // Пока через туннель идут чужие байты, канал доказан и без нас —
                // служебный замер раз в несколько секунд ничего не добавляет,
                // а нагрузку даёт. Реже — раз в полминуты. Замолчит трафик —
                // вернёмся к частым замерам: тогда сторож и нужен.
                // Только что разблокировали, а канал молчит — переспрашиваем
                // через 2 с: человек смотрит в экран и ждёт интернет сейчас.
                val nap = when {
                    justWoke() && misses > 0 -> 2_000L
                    movingRecently(pat) -> 30_000L
                    else -> pingDelay()
                }
                pingWake.tryAcquire(nap, java.util.concurrent.TimeUnit.MILLISECONDS)
                pingWake.drainPermits()
            }
        }, "zen-ping").apply { isDaemon = true }.start()
    }

    private fun stopStats() {
        statsRunning = false; Stats.reset()
        statsTag = "proxy"
        statsGen.incrementAndGet(); pingWake.release()
        synchronized(xrayDeaths) { xrayDeaths.clear() }
        synchronized(kickLock) {
            kickedIds.clear(); kickTimes.clear(); kickWait.clear(); kickHostsNow.clear()
            kickN = 0; kickRevived = 0; kickDead = 0
        }
        unlockRx?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        unlockRx = null
        com.zen.blaster.core.RadioKeeper.stop()
        trafficTotal = 0L; trafficAt = 0L; rxGrewAt = 0L; txGrewAt = 0L; probeOkAt = 0L
    }

    // Сколько байт принято через прокси и когда счётчик последний раз вырос.
    // Пишет поток статистики, читает сторож живости.
    //
    // Время — elapsedRealtime, а не стенные часы: перевод времени, поправка
    // по NTP и смена пояса не должны выглядеть как обрыв связи. Оно же
    // единственное правильно идёт, пока телефон спит.
    @Volatile private var trafficTotal = 0L
    @Volatile private var trafficAt = 0L

    // Сумма принятых байт по соединениям, идущим через прокси.
    //
    // Соединения приходят и уходят, поэтому сумма живых может и упасть —
    // тогда мы просто не считаем это ростом. Нам нужен не точный объём, а
    // сам факт: пришло ли через туннель хоть что-то с прошлого раза.
    private fun proxyRx(o: org.json.JSONObject, tag: String): Long? = try {
        val arr = o.optJSONArray("connections") ?: return null
        var sum = 0L
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val chains = c.optJSONArray("chains") ?: continue
            var mine = false
            for (j in 0 until chains.length())
                if (chains.optString(j) == tag) { mine = true; break }
            if (mine) sum += c.optLong("download")
        }
        sum
    } catch (_: Throwable) { null }

    private fun proxyTx(o: org.json.JSONObject, tag: String): Long? = try {
        val arr = o.optJSONArray("connections") ?: return null
        var sum = 0L
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val chains = c.optJSONArray("chains") ?: continue
            var mine = false
            for (j in 0 until chains.length())
                if (chains.optString(j) == tag) { mine = true; break }
            if (mine) sum += c.optLong("upload")
        }
        sum
    } catch (_: Throwable) { null }

    // ---------------------------------------- «подключено», а байты не текут
    //
    // 09.11.2026, 23:06: кольцо «Подключено», ↓ 0 Б/с, отдача есть, Telegram
    // и YouTube мертвы. Сторож молчал: замер то проходил, то нет, а в журнале
    // не было ни слова о том, ЧТО происходит с соединениями. Теперь ядро
    // спрашиваем по соединениям: через прокси отдача растёт, а приём стоит
    // 15 с и дольше — значит, наши байты уходят и ни один не возвращается.
    // Это случай для разбора: какие хосты, сколько ушло, сколько пришло,
    // давно ли висят. По нему видно, режут ли поток после рукопожатия
    // (немые все), мёртв ли выход сервера или режут отдельные направления
    // (немые часть).
    @Volatile private var txSnap = -1L
    @Volatile private var txGrewAt = 0L
    @Volatile private var rxGrewAt = 0L
    @Volatile private var lastFlowDump = 0L
    // Когда соединение впервые попало в опрос (id → elapsedRealtime): его возраст.
    private val seenAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    // Байты каждого соединения на прошлом опросе: id → (отдано, получено).
    private val connBytes = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Long>>()

    private fun watchOneWay(o: org.json.JSONObject, tag: String) {
        val arr = o.optJSONArray("connections") ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        // РОСТ — ПО КАЖДОМУ СОЕДИНЕНИЮ, А НЕ ПО СУММЕ.
        //
        // Сумма по открытым сейчас соединениям падает, когда закрывается
        // большое: приём «не рос», а отдача новых рукопожатий росла — и на
        // живом Wi-Fi журнал 19–22.11 набрал 518 ложных «отдаём, а в ответ ни
        // байта» с выводом «канал жив». Теперь приём вырос, если хоть одно
        // соединение получило байты с прошлого опроса (новое — с байтами).
        var txUp = false; var rxUp = false
        var proxied = 0; var mute = 0       // через прокси всего; немых — ушло, не пришло ничего
        val cur = HashMap<String, Pair<Long, Long>>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            if (!viaProxy(c, tag)) continue
            val id = c.optString("id"); val up = c.optLong("upload"); val dn = c.optLong("download")
            cur[id] = up to dn
            proxied++; if (up > 0 && dn == 0L) mute++
            val was = connBytes[id]
            if (up > (was?.first ?: 0L)) txUp = true
            if (dn > (was?.second ?: 0L)) rxUp = true
        }
        connBytes.clear(); connBytes.putAll(cur)
        val ids = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }.toSet()
        ids.forEach { seenAt.putIfAbsent(it, now) }
        seenAt.keys.retainAll(ids)
        if (txSnap < 0) { txSnap = 0; txGrewAt = now; rxGrewAt = now; return }
        if (txUp) txGrewAt = now
        if (rxUp) {
            rxGrewAt = now
            // A probe may still be blocked for tens of seconds. Do not leave a
            // stale loss warning on screen while the proxy is receiving data.
            if (Stats.stage.value.startsWith("Канал молчит") ||
                Stats.stage.value.startsWith("Нет сети")) clearWaitStage()
        }
        if (turboOn) kickMute(arr, tag, now, cur, ids)
        val rxIdle = now - rxGrewAt
        // 22.11: и по соединениям тревога всё равно звенела 5 раз за 25 мин на живом
        // Wi-Fi — фоновые приложения шлют пинги без ответа по 15–20 с, это норма
        // («немых 0», получено 544 КБ). Настоящий односторонний обрыв глушит
        // многие соединения сразу: ждём хотя бы двух немых и не меньше трети.
        if (now - txGrewAt < 3_000L && rxIdle >= 20_000L && mute >= 2 && mute * 3 >= proxied &&
                now - lastFlowDump > 180_000L) {
            lastFlowDump = now
            flowDump(o, tag, "отдаём, а в ответ ни байта ${rxIdle / 1000} с")
        }
    }

    // ТУРБО: ПИНОК НЕМЫХ СОЕДИНЕНИЙ (4.0.1).
    //
    // 09.12.2026, Tele2: в разборах «канал молчит» раз за разом часть
    // соединений немая — приложение отдало приветствие (517 Б), а в ответ ни
    // байта, хотя соседние через ту же ноду качают (googlevideo 304 КБ).
    // ТСПУ глушит отдельный поток, или пакеты его рукопожатия потерялись на
    // радио. Приложение ждёт свой таймаут — 10–30 с — и только потом
    // повторяет. Турбо не ждёт: TCP через прокси без единого байта ответа
    // дольше 6 с (на Wi-Fi — 4 с), когда канал в целом жив (за 10 с хоть
    // кто-то получил байты), закрываем — приложение сразу открывает новое, с
    // новыми портами, то есть новым потоком для ТСПУ. Не чаще трёх пинков на
    // хост за 2 мин — по кругу не пинаем. Раз в минуту — итог в журнал: сколько
    // пнули и сколько хостов после пинка ожило (новое соединение получило байты).
    @Volatile private var turboOn = false
    // Последний удачный замер канала через ядро (elapsedRealtime): канал жив,
    // даже если телефон простаивает и байты ни к кому не текут.
    @Volatile private var probeOkAt = 0L
    private val KICK_PORTS = setOf("443", "8443", "853", "993", "995", "465", "5228", "5223")
    private val kickLock = Any()
    private val kickedIds = HashMap<String, Long>()
    private val kickTimes = HashMap<String, ArrayDeque<Long>>()
    private val kickWait = HashMap<String, Long>()      // хост → когда пнули (ждём, оживёт ли)
    private val kickHostsNow = LinkedHashSet<String>()
    private var kickN = 0; private var kickRevived = 0; private var kickDead = 0
    private var kickSaidAt = 0L
    private var kickMobile = true; private var kickMobileAt = 0L

    private fun kickMute(arr: org.json.JSONArray, tag: String, now: Long,
                         cur: Map<String, Pair<Long, Long>>, ids: Set<String>) = synchronized(kickLock) {
        kickedIds.keys.retainAll(ids)
        if (now - kickMobileAt > 10_000L) {
            kickMobile = try { com.zen.blaster.core.NetInfo.snapshot(this).mobile } catch (_: Throwable) { true }
            kickMobileAt = now
        }
        val limit = if (kickMobile) 20_000L * com.zen.blaster.core.NetInfo.patience(this).coerceAtMost(2) else 15_000L
        // Канал в целом жив: кто-то получил байты за 10 с или замер прошёл за 30 с.
        // На простаивающем телефоне (09.12, проверка nc) байты не текут ни к кому —
        // и одно немое соединение без замера так и висело бы.
        val alive = now - rxGrewAt <= 10_000L || now - probeOkAt <= 30_000L
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            if (!viaProxy(c, tag)) continue
            val md = c.optJSONObject("metadata") ?: continue
            if (!md.optString("network").equals("tcp", true)) continue
            // Только TLS-порты: там ответ «ни байта» значит, что приветствие
            // без ответа. Простой HTTP на 80 сервер может думать дольше.
            if (md.optString("destinationPort") !in KICK_PORTS) continue
            val id = c.optString("id")
            val (up, dn) = cur[id] ?: continue
            val host = md.optString("host").ifEmpty { md.optString("destinationIP") }
            if (host.isEmpty()) continue
            if (shouldSkipKick(host)) continue
            if (dn > 0) { if (kickWait.remove(host) != null) kickRevived++; continue }
            if (up <= 0 || !alive || id in kickedIds) continue
            if (now - (seenAt[id] ?: now) < limit) continue
            val q = kickTimes.getOrPut(host) { ArrayDeque() }
            while (q.isNotEmpty() && now - q.first() > 120_000L) q.removeFirst()
            if (q.size >= 3) continue
            if (com.zen.blaster.core.ClashApi.close(id)) {
                q.addLast(now); kickedIds[id] = now; kickN++
                kickHostsNow += host; kickWait[host] = now
            }
        }
        // Не ожил за 30 с — считаем, что пинок не помог.
        kickWait.entries.removeIf { (_, t) -> (now - t > 30_000L).also { if (it) kickDead++ } }
        kickTimes.entries.removeIf { (_, q) -> q.isEmpty() || now - q.last() > 120_000L }
        if (kickN > 0 && now - kickSaidAt > 60_000L) {
            kickSaidAt = now
            val hosts = kickHostsNow.take(4).joinToString(", ") + if (kickHostsNow.size > 4) " и ещё ${kickHostsNow.size - 4}" else ""
            com.zen.blaster.core.Blackbox.note("🦵 Турбо: пнул немых соединений $kickN ($hosts) — " +
                "ожило после пинка $kickRevived, не ожило $kickDead · " + com.zen.blaster.core.NetInfo.line(this))
            say("🦵 Турбо: $kickN немых соединений закрыл досрочно — приложения переоткрыли их сразу" +
                (if (kickRevived > 0) ", ожило $kickRevived" else ""))
            kickN = 0; kickRevived = 0; kickDead = 0; kickHostsNow.clear()
        }
    }

    private fun viaProxy(c: org.json.JSONObject, tag: String): Boolean {
        val chains = c.optJSONArray("chains") ?: return false
        for (j in 0 until chains.length()) if (chains.optString(j) == tag) return true
        return false
    }

    // Разбор по соединениям — в журнал. Без запроса к ядру, если снимок есть.
    // live — ещё и в живой журнал приложения (по команде терминала flow);
    // сторож пишет только в файл, чтобы не засыпать экран.
    private fun flowDump(o: org.json.JSONObject?, tag: String, why: String, live: Boolean = false) {
        try {
            val snap = o ?: org.json.JSONObject(http.newCall(com.zen.blaster.core.ClashApi.req("/connections").build())
                .execute().use { it.body?.string().orEmpty() })
            val arr = snap.optJSONArray("connections") ?: return
            data class C(val host: String, val net: String, val up: Long, val down: Long, val ageS: Long)
            val nowE = android.os.SystemClock.elapsedRealtime()
            val mine = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { viaProxy(it, tag) }.map { c ->
                val m = c.optJSONObject("metadata") ?: org.json.JSONObject()
                val host = m.optString("host").ifEmpty { m.optString("destinationIP") } + ":" + m.optString("destinationPort")
                C(host, m.optString("network"), c.optLong("upload"), c.optLong("download"),
                    (nowE - (seenAt[c.optString("id")] ?: nowE)) / 1000)
            }
            val all = arr.length()
            val silent = mine.filter { it.up > 0 && it.down == 0L }
            val talking = mine.filter { it.down > 0 }
            fun kb(b: Long) = if (b < 1024) "$b Б" else if (b < 1_048_576) "%.1f КБ".format(b / 1024.0) else "%.1f МБ".format(b / 1_048_576.0)
            val B = object { fun note(s: String) { com.zen.blaster.core.Blackbox.note(s); if (live) onLog?.invoke(s) } }
            B.note("🧪 $why — разбор соединений через «${Stats.server.value}» · " +
                com.zen.blaster.core.NetInfo.line(this))
            B.note("   всего соединений $all, через прокси ${mine.size}: отдали ${kb(mine.sumOf { it.up })}, " +
                "получили ${kb(mine.sumOf { it.down })} · немых (ушло, не пришло ничего) ${silent.size}")
            mine.sortedWith(compareBy({ it.down > 0 }, { -it.up })).take(8).forEach {
                B.note("   ${if (it.down == 0L && it.up > 0) "🔇" else "✓"} ${it.net} ${it.host} · ↑${kb(it.up)} ↓${kb(it.down)} · ${it.ageS} с")
            }
            com.zen.blaster.core.CoreTrail.lines().forEach { B.note("   $it") }
            val verdict = when {
                mine.isEmpty() -> "Через прокси нет ни одного соединения — приложения до туннеля не доходят (DNS, маршрут)"
                talking.isEmpty() -> "Ответа нет ни по одному соединению: наши байты уходят, ни один не возвращается. " +
                    "Либо поток режут после рукопожатия (ТСПУ морозит), либо выход сервера мёртв — нужна другая нода"
                silent.isNotEmpty() -> "Часть соединений отвечает, часть немая (${silent.size} из ${mine.size}) — " +
                    "режут отдельные направления: на выходе сервера или ТСПУ морозит отдельные потоки"
                else -> "Соединения отвечают — канал жив, затык выше (приложение или сайт)"
            }
            B.note("   ⇒ $verdict")
            B.note("   #FLOW conns=$all proxy=${mine.size} up=${mine.sumOf { it.up }} down=${mine.sumOf { it.down }} " +
                "silent=${silent.size} core=${com.zen.blaster.core.CoreTrail.code()} hosts=" +
                silent.take(5).joinToString(",") { it.host.replace(' ', '_') })
        } catch (_: Throwable) {}
    }

    // Шли ли через туннель байты только что.
    //
    // Окно привязано к терпению: на медленном канале между двумя порциями
    // данных законно проходит больше времени, а на проводе тишина дольше
    // десяти секунд уже подозрительна. Пока трафик идёт, сторож молчит —
    // даже если его собственный служебный замер не проходит.
    private fun movingRecently(patience: Int): Boolean {
        val last = maxOf(trafficAt, rxGrewAt)
        if (last == 0L) return false
        return android.os.SystemClock.elapsedRealtime() - last < 15_000L * patience
    }

    // Есть ли у телефона рабочая сеть под нами.
    //
    // Наше приложение исключено из TUN, поэтому его «активная сеть» — это
    // настоящий физический канал. Если сети нет вовсе (доза, лифт, метро,
    // пересадка Wi-Fi→LTE), провалившийся замер ничего не говорит о сервере,
    // и рвать из-за него живой туннель нельзя.
    // Канал ожил — снимаем с кольца «Нет сети» / «Канал молчит».
    private fun clearWaitStage() {
        val s = Stats.stage.value
        if (s.startsWith("Нет сети") || s.startsWith("Канал молчит") || s.startsWith("Сеть не отвечает") ||
            s.startsWith("Оператор режет")) Stats.stage.value = ""
    }

    // 22.11: не только «активная» сеть — на Xiaomi при пересадке 5G↔LTE и
    // wlan0↔wlan1 она на миг пустая, а новая уже есть; кольцо писало «Нет сети».
    private fun hasUnderlyingNet(): Boolean = try {
        val n = cm.activeNetwork
        val c = n?.let { cm.getNetworkCapabilities(it) }
        (c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) ||
            com.zen.blaster.core.NetCheck.physicals(this).isNotEmpty()
    } catch (_: Throwable) {
        true    // не смогли выяснить — ведём себя как раньше, не глушим сторожа
    }

    // Поднять туннель заново тем же конфигом, не трогая выбор пользователя.
    //
    // Сеть на телефоне рвётся постоянно: пересадка с Wi-Fi на LTE, смена
    // соты, засыпание модема. Раньше после такого туннель оставался «поднят»,
    // но трафик не шёл, и приходилось вручную тыкать кнопку.
    @Volatile private var reconnects = 0

    // Туннель хотя бы раз доходил до проверенного состояния «Подключено».
    //
    // С этого момента гасить его по своему усмотрению НЕЛЬЗЯ ни при каких
    // обстоятельствах: человек нажал «Подключить» и ждёт, что связь будет
    // восстанавливаться сама, сколько бы это ни заняло. Отключение — только
    // по его команде. Раньше клиент сдавался сам: не уложился в проверку за
    // 20 секунд или исчерпал пять попыток — и туннель падал вместе с защитой.
    @Volatile private var everUp = false

    // ------------------------------------------------- держать, а не рвать
    //
    // silenceSince — с какого момента канал молчит без перерыва (0 — говорит);
    // lastFullRebuild — когда последний раз переподнимали туннель целиком;
    // held — туннель поднят, но проверку канала не прошёл, и мы его ДЕРЖИМ:
    // сторож объявит «Подключено», как только канал ответит.
    @Volatile private var silenceSince = 0L
    @Volatile private var lastFullRebuild = 0L
    @Volatile private var held = false
    @Volatile private var netDeadSaid = false
    // Последнее падение ядра — чтобы не поднимать по кругу конфиг, который оно не берёт.
    @Volatile private var lastCrash = ""
    @Volatile private var lastCrashAt = 0L

    // Жива ли сама сеть — мимо туннеля, до разрешённых сайтов (ya.ru, vk.com):
    // хоть один ответил на TCP за 2,5 с — сеть есть, молчит только туннель.
    //
    // 22.11: одного пути (protect) мало — он врал «сеть мертва» при живом 5G
    // и рабочем INCY. Теперь NetCheck: protect и привязка к каждой физической
    // сети параллельно, и каждая попытка — в журнал.
    private fun controlAlive(): Boolean {
        val r = com.zen.blaster.core.NetCheck.check(this)
        if (r.protectLied)
            say("🧭 Мимо туннеля protect() молчал, а ${com.zen.blaster.core.Bypass.preferIface} возит — " +
                "проверки и пинги иду через ${com.zen.blaster.core.Bypass.preferIface}")
        if (!r.alive)
            com.zen.blaster.core.Blackbox.note("🌐 контроль мимо туннеля: ${r.line()} · сети: " +
                com.zen.blaster.core.NetCheck.netsLine(this) + " · #NETCHK " + r.code())
        // Мертво всеми путями — сотовая, похоже, зависла: просим Android пересобрать.
        if (!r.alive) com.zen.blaster.core.NetCheck.reportStall(this).let {
            if (it.isNotEmpty()) say("📡 Сеть не возит ни одним путём — сообщил Android про $it: пусть пересоберёт передачу данных") }
        return r.alive
    }
    // Последний вердикт разбора линии (для мозга сторожа) и UDP ли нода.
    @Volatile private var lastKind = "-"
    @Volatile private var lastKindAt = 0L
    @Volatile private var lastUdp = false
    // С какого момента сторож считает сеть мёртвой (0 — живая).
    @Volatile private var deadSince = 0L

    // Сеть вернулась после «не отвечает»: соединения, открытые в провал, висят
    // мёртвыми — сбрасываем их сразу, чтобы приложения переоткрыли.
    private fun netBack() {
        deadSince = 0L
        com.zen.blaster.core.Shaper.recovered(com.zen.blaster.core.Prefs(this))?.let { say(it); com.zen.blaster.core.Blackbox.note(it) }
        if (com.zen.blaster.core.WatchBrain.hasPending) com.zen.blaster.core.WatchBrain.recovered(com.zen.blaster.core.Prefs(this))
        if (!netDeadSaid) return
        netDeadSaid = false
        boxService?.resetNetwork()
        say("🌐 Сеть вернулась — сбросил зависшие соединения ядра")
    }
    // Выход туннеля, через который считаем трафик (proxy или dpi-socks).
    @Volatile private var statsTag = "proxy"

    // ПЕРЕСБОРКА ПО ПРОСЬБЕ (терминал «shaper now», как в C#-ядре): та же новая
    // форма, что на заморозке, но прошлую не судим как замёрзшую. Xray — на том
    // же порту, TUN не рвём, нода и отпечаток прежние.
    private fun reshapeNow() {
        val p = com.zen.blaster.core.Prefs(this)
        val sh = com.zen.blaster.core.Shaper
        val xc = xrayConfig?.takeIf { !xrayParked }
        val rs = sh.reshape(p, xc, sh.bytesNow(), froze = false)
        rs?.say?.forEach { say(it) }
        val c = rs?.config
        if (rs == null || c == null) {
            if (rs == null) say("🧬 Пересобирать нечего: " + when {
                p.autoTune != "auto" -> "шейпер не в режиме «подбирает сам» (set tune auto)"
                xc == null -> "эта нода идёт не через Xray — на лету шейпер крутит только его"
                sh.restore(p) == null -> "нода не его (белые списки, группа провайдера, AWG, TUIC) или сеанс не начат"
                else -> "у этой ноды на лету крутить нечего"
            })
            return
        }
        xrayConfig = c
        p.lastXray = c
        val ok = XrayEngine.respawn(this, c) { m -> sayCore(m) }
        say(if (ok) "🧬 Xray с новой формой на том же порту — TUN не рвали"
            else "🧬 Xray с новой формой не поднялся: ${XrayEngine.lastError}")
    }

    // Мягкая встряска: туннель и TUN остаются, приложения ничего не теряют.
    private fun softRecover(why: String) {
        // ШЕЙПЕР: канал замёрз — награда прошлой форме и новая форма на конфиг
        // Xray до его перезапуска. Нода и отпечаток те же, TUN не рвём. Сеть
        // мертва и мимо туннеля — форма ни при чём, её не судим и не меняем.
        if (deadSince == 0L && swapCore(why)) return
        if (deadSince == 0L && !xrayParked) com.zen.blaster.core.Shaper.reshape(com.zen.blaster.core.Prefs(this), xrayConfig,
            com.zen.blaster.core.Shaper.bytesNow())?.let { rs ->
            rs.config?.let { c ->
                xrayConfig = c
                com.zen.blaster.core.Prefs(this).lastXray = c
                com.zen.blaster.core.Shaper.reshapedAt = System.currentTimeMillis()
            }
            rs.say.forEach { say(it) }
            rs.say.lastOrNull()?.let { com.zen.blaster.core.Blackbox.note(it) }
        }
        boxService?.resetNetwork()
        com.zen.blaster.core.Resolver.forgetAll()
        val xc = xrayConfig?.takeIf { !xrayParked }
        val xr = if (xc != null && running) XrayEngine.respawn(this, xc) { m -> sayCore(m) } else null
        say("🫸 ${why.replaceFirstChar { it.uppercase() }} — туннель не рву: сбросил соединения ядра" +
            when (xr) {
                true -> ", Xray перезапустил на том же порту"
                false -> ", Xray не поднялся: ${XrayEngine.lastError}"
                null -> ""
            })
        com.zen.blaster.core.Blackbox.note("🫸 мягкая встряска вместо обрыва: $why" +
            (if (xr != null) " · Xray ${if (xr) "перезапущен" else "не поднялся"}" else "") +
            " · " + com.zen.blaster.core.NetInfo.line(this))
    }

    // Удержанный туннель ожил — теперь он «Подключено» по-честному.
    private fun heldAlive(sg: Int) {
        if (!held || !running || !statsRunning || statsGen.get() != sg) return
        held = false
        // The current stats worker saw a tunnel reply or incoming traffic.
        channelProven = true
        up = true
        reconnects = 0; certStreak = 0
        failSince = 0L; failedNodes.clear(); hops = 0; lastRefused = false
        Stats.stage.value = ""
        onState?.invoke(true)
        say("✅ Канал ожил — туннель держали, не рвали")
        com.zen.blaster.core.Blackbox.note("✅ «${Stats.server.value}» ожила на удержанном туннеле · " +
            com.zen.blaster.core.NetInfo.line(this))
        updateNotif(null)
    }

    // ------------------------------------------------------------ kill switch
    //
    // Глухой туннель: интерфейс поднят, маршруты забирают весь трафик, а за
    // ним никого нет — пакеты уходят в дескриптор, который никто не читает.
    // Снаружи это «интернета нет», и ровно это нам и нужно: пока настоящий
    // туннель лежит, ни один пакет не должен уйти в открытую сеть с настоящим
    // адресом.
    //
    // Поднимаем ДО закрытия старого дескриптора: establish() заменяет прежний
    // интерфейс, поэтому щели без защиты не возникает. Приложения, выведенные
    // из туннеля намеренно (банки, госуслуги), остаются исключёнными и здесь —
    // иначе kill switch отрубал бы связь как раз тем, ради кого делался обход.
    @Volatile private var blackholeUp = false
    @Volatile private var blackholeAt = 0L

    private fun raiseBlackhole(reason: String): Boolean {
        return try {
            val prefs = com.zen.blaster.core.Prefs(this)
            val b = Builder()
            b.setSession("ZEN NITRO — трафик заблокирован")
            b.setMtu(1420)
            b.addAddress("172.19.0.1", 30)
            b.addRoute("0.0.0.0", 0)
            b.addRoute("::", 0)
            // Себя не блокируем: иначе не поднять туннель заново и не сходить
            // за подписками — приложение осталось бы без рук.
            val apps = com.zen.blaster.core.AppRouting.from(prefs)
            if (apps.include.isNotEmpty()) {
                for (p in apps.include) try { b.addAllowedApplication(p) } catch (_: Exception) {}
            } else {
                for (p in apps.bypass + packageName + com.zen.blaster.core.ConfigBuilder.TRAP_PKG)
                    try { b.addDisallowedApplication(p) } catch (_: Exception) {}
            }
            b.setBlocking(false)
            val pfd = b.establish() ?: return false
            synchronized(tunLock) {
                try { tunFd?.close() } catch (_: Exception) {}
                tunFd = pfd
                blackholeUp = true
                blackholeAt = System.currentTimeMillis()
                blackholeGen.incrementAndGet()
            }
            blocked = true
            Stats.blocked.value = true
            say("🔒 ${if (reason.startsWith("Kill") || reason.startsWith("Переподключение")) reason else "Kill switch: $reason"} — трафик заблокирован")
            updateNotif("🔒 Трафик заблокирован — туннель лежит")
            true
        } catch (t: Throwable) {
            say("❌ Kill switch не поднялся: ${t.message}")
            false
        }
    }

    // ЗАЛИПАНИЕ КАНАЛА — СНАЧАЛА ВЫЯСНИТЬ, НА КАКОМ УРОВНЕ РЕЖУТ.
    //
    //  Permanent packet drop бывает и с TCP: ТСПУ молча выбрасывает пакеты
    //  потока, порта, адреса или имени. Слепое переподключение помогает
    //  только при дропе потока; при «сгоревшем» адресе оно крутится впустую.
    //  Проверка линии по данным из конфига — в журнал, параллельно с
    //  переподключением (его не задерживаем). Не чаще раза в 2 минуты:
    //  и при первом «канал молчит», и при самом переподключении.
    @Volatile private var lastLineProbe = 0L
    private class LineTarget(val host: String, val port: Int, val sni: String, val udp: Boolean, val tls: Boolean,
                             val reality: Boolean = false, val obfsPw: String = "")

    // Пароль Salamander, где бы он ни лежал: у sing-box — obfs.password,
    // у Xray — маска finalmask {type: salamander, settings: {password}}.
    private fun salamanderPw(j: Any?): String = when (j) {
        is org.json.JSONObject ->
            if (j.optString("type").equals("salamander", true))
                j.optJSONObject("settings")?.optString("password").orEmpty().ifEmpty { j.optString("password") }
            else j.keys().asSequence().map { salamanderPw(j.opt(it)) }.firstOrNull { it.isNotEmpty() }.orEmpty()
        is org.json.JSONArray -> (0 until j.length()).map { salamanderPw(j.opt(it)) }.firstOrNull { it.isNotEmpty() }.orEmpty()
        else -> ""
    }

    private fun lineTarget(cfg: String, xray: String?): LineTarget? = try {
        val outs = org.json.JSONObject(cfg).optJSONArray("outbounds")
        var o: org.json.JSONObject? = null
        for (i in 0 until (outs?.length() ?: 0)) {
            val x = outs?.optJSONObject(i)
            // Селектор гонки ядер адреса не несёт — берём свой выход sing-box.
            if (x?.optString("tag") in setOf("proxy", com.zen.blaster.core.ConfigBuilder.RACE_BOX) &&
                x?.optString("type") != "selector") { o = x; break }
        }
        if (o != null && o.optString("type") != "socks") {
            val tls = o.optJSONObject("tls")
            LineTarget(o.optString("server"), o.optInt("server_port"), tls?.optString("server_name").orEmpty(),
                o.optString("type") in setOf("hysteria2", "tuic"), tls?.optBoolean("enabled") == true,
                tls?.optJSONObject("reality")?.optBoolean("enabled") == true,
                salamanderPw(o.optJSONObject("obfs")))
        } else if (xray != null) {
            // Первый настоящий выход: у конфига-группы провайдера (Node.raw)
            // нулевым может стоять что угодно.
            val xo = org.json.JSONObject(xray).getJSONArray("outbounds")
            val x = (0 until xo.length()).mapNotNull { xo.optJSONObject(it) }.firstOrNull {
                it.optString("protocol") in setOf("vless", "vmess", "trojan", "hysteria") } ?: xo.getJSONObject(0)
            // Hysteria2 через Xray: адрес в settings, а сам порт живёт по UDP.
            if (x.optString("protocol") == "hysteria") {
                val st = x.getJSONObject("settings")
                val sni = x.optJSONObject("streamSettings")?.optJSONObject("tlsSettings")
                    ?.optString("serverName").orEmpty()
                LineTarget(st.getString("address"), st.getInt("port"), sni, true, true,
                    obfsPw = salamanderPw(x.optJSONObject("streamSettings")))
            } else {
                val v = x.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
                val ss = x.optJSONObject("streamSettings")
                val sec = ss?.optString("security").orEmpty()
                val sni = (ss?.optJSONObject("realitySettings") ?: ss?.optJSONObject("tlsSettings"))
                    ?.optString("serverName").orEmpty()
                LineTarget(v.getString("address"), v.getInt("port"), sni, false, sec == "tls" || sec == "reality",
                    sec == "reality")
            }
        } else null
    } catch (_: Throwable) { null }

    private fun probeLineFromConfig(cfg: String, xray: String?, why: String = "канал залип") {
        val now = System.currentTimeMillis()
        if (now - lastLineProbe < 2 * 60_000L) return
        val t = lineTarget(cfg, xray) ?: return
        if (t.host.isEmpty() || t.port <= 0) return
        lastLineProbe = now
        // След ядра — сейчас: переподключение его обнулит раньше, чем
        // закончится проверка.
        val trail = com.zen.blaster.core.CoreTrail.lines()
        val trailCode = com.zen.blaster.core.CoreTrail.code()
        val node = Stats.server.value
        kotlin.concurrent.thread(name = "zen-lineprobe", isDaemon = true) {
            val r = com.zen.blaster.core.LineProbe.runRaw(t.host, t.port, t.sni, t.udp, t.tls, t.reality,
                t.obfsPw, trail, trailCode)
            com.zen.blaster.core.Blackbox.note("🩺 $why — разбор линии до «$node» ${t.host}:${t.port} · " +
                com.zen.blaster.core.NetInfo.line(this))
            r.lines.forEach { com.zen.blaster.core.Blackbox.note("   $it") }
            com.zen.blaster.core.Blackbox.note("   ⇒ ${r.verdict}")
            lastKind = r.kind.name; lastKindAt = System.currentTimeMillis(); lastUdp = t.udp
            // UDP К НОДЕ РЕЖУТ, А СЕТЬ ЖИВА — ГОВОРИМ ЭТО ПРЯМО.
            //
            // 21.11, Tele2: «Bypass-hy2-AT» (Hysteria2) 12 минут молчала, сторож
            // тряс её по кругу, а разбор уже знал ответ: UDP к 147.45.71.21
            // тишина, ya.ru по QUIC отвечает за 56 мс, сам сервер по TCP — за
            // 85 мс. Hysteria и TUIC ходят только по UDP — на этой сети они не
            // встанут ни с какой встряски, а INCY в это время сидел на TCP-ноде.
            //
            // 06.12: НЕ СДАЁМСЯ, А ПРОРЫВАЕМСЯ. ТСПУ режет поток (четвёрку
            // адресов и портов) на 420 с, а не сервер целиком — новый поток с
            // нового исходного порта проходит. Поток и так меняется каждые
            // 10–25 с (кольчуга, см. ConfigBuilder/XrayEngine), а здесь — сразу,
            // не дожидаясь очередного прыжка: sing-box закрывает QUIC Hysteria
            // (InterfaceUpdated) и звонит с нового сокета, Xray — перезапуск.
            // Не чаще раза в 45 с: шторм переподключений ТСПУ сам наказывает.
            // Только если и три прорыва подряд за 10 минут не помогли —
            // говорим, что нужна TCP-нода.
            if (r.kind == com.zen.blaster.core.LineProbe.Kind.UDP && t.udp) {
                val now2 = System.currentTimeMillis()
                if (now2 - udpBreakAt > 10 * 60_000L) udpBreaks = 0
                if (udpBreaks < 3 && now2 - udpBreakAt >= 45_000L) {
                    udpBreakAt = now2; udpBreaks++
                    say("📵 UDP до «$node» режут — прорываюсь: новый поток с нового порта " +
                        "(прорыв $udpBreaks из 3; дальше поток и так меняется каждые 10–25 с)")
                    Stats.stage.value = "Оператор режет UDP — меняю поток"
                    boxService?.resetNetwork()
                    val xc = xrayConfig
                    if (xc != null && running && !xrayParked && xc.contains("\"hysteria\""))
                        XrayEngine.respawn(this, xc) { m -> sayCore(m) }
                    com.zen.blaster.core.Blackbox.note("🛡 прорыв UDP №$udpBreaks: новый поток до «$node» · " +
                        com.zen.blaster.core.NetInfo.line(this))
                } else if (udpBreaks >= 3) {
                    val auto = com.zen.blaster.core.Prefs(this).autoSwitchNode
                    Stats.stage.value = "Оператор режет UDP к ноде — нужна TCP-нода"
                    say("📵 UDP до «$node» режут и после трёх прорывов — на этой сети нужна нода на TCP: " +
                        "VLESS Reality или XHTTP" + (if (auto) "" else " — сам на другие ноды не перехожу, это в настройках"))
                }
                updateNotif(null)
            }
            // АДРЕС НОДЫ РЕЖУТ: TCP до сервера молчит, а разрешённый сайт жив.
            // Журнал 15–22.11: так — 119 встрясок, помогла одна. Трясти нечего.
            if (r.kind == com.zen.blaster.core.LineProbe.Kind.IP) {
                Stats.stage.value = "Оператор режет адрес ноды — нужна другая нода"
                say("⛔ До «$node» (${t.host}) не доходит даже SYN, а ya.ru мимо туннеля отвечает — " +
                    "адрес ноды режут. Встряски тут не помогают; выберите ноду на другом адресе")
                updateNotif(null)
            }
        }
    }

    // ДРУГАЯ НОДА, КОГДА СВОЯ НЕ ВСТАЁТ.
    //
    // Пока туннель хоть раз поднялся, восстановление было делом службы — а
    // служба умела только повторять ту же ноду. Журнал 05–06.11: вход NoV
    // лёг целиком, и «🇺🇸 Каскад NoV-US» поднимали 3957 раз за шесть часов,
    // хотя живые ноды на других входах были в списке. Теперь: своя нода не
    // встаёт 30 с (держим её столько, сколько просил человек: «а вдруг
    // подымется») и три попытки при живой сети — уходим на следующую тем же
    // порядком, что у каскада в приложении (см. NodeConfig.next). Не больше
    // восьми переходов за один обрыв: дальше держимся последней с паузой.
    @Volatile private var udpBreakAt = 0L
    @Volatile private var udpBreaks = 0
    @Volatile private var failSince = 0L
    private val failedNodes = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile private var hops = 0
    @Volatile private var lastRefused = false

    private fun switchNodeIfStuck(prefs: com.zen.blaster.core.Prefs) {
        if (!prefs.autoSwitchNode || prefs.tunnelProfile.isNotEmpty()) return
        val since = failSince
        if (since <= 0L || reconnects < 3 || hops >= 8) return
        val secs = (System.currentTimeMillis() - since) / 1000
        if (secs < 30 || !hasUnderlyingNet()) return
        val curKey = prefs.selectedKey.substringBefore('|')
        if (curKey.isEmpty()) return
        failedNodes += curKey
        // Отказ (сброс, пароль) — скорее всего, лёг весь вход: его соседей
        // пробуем после всех остальных.
        val deadEntry = if (lastRefused) curKey.substringBeforeLast(':') else null
        // Первая из очереди, что отвечает мимо туннеля (не больше восьми
        // проверок по 2 с); не ответившие — в пробованные, чтобы не крутить их.
        var next: com.zen.blaster.model.Node? = null
        for (c in com.zen.blaster.core.NodeConfig.ranked(this, prefs, failedNodes, deadEntry).take(8)) {
            if (com.zen.blaster.core.NodeConfig.reachable(c)) { next = c; break }
            failedNodes += com.zen.blaster.core.NodeConfig.traitKey(c)
            com.zen.blaster.core.Blackbox.note("   🔀 «${c.name}» ${c.addr}:${c.port} не отвечает мимо туннеля — пропускаю")
        }
        if (next == null) return
        val built = try { com.zen.blaster.core.NodeConfig.build(this, prefs, next) } catch (t: Throwable) {
            say("⚠️ Не собрал конфиг «${next.name}»: ${t.message}"); failedNodes += com.zen.blaster.core.NodeConfig.traitKey(next); return
        }
        // Другая нода — сеанс формы закрыт; её форму шейпер не трогает (поднял не человек).
        com.zen.blaster.core.Shaper.end(prefs, com.zen.blaster.core.Shaper.bytesNow())
        val was = Stats.server.value
        prefs.rememberCarrierLoss(com.zen.blaster.core.NetInfo.carrierKey(this), curKey, lost = true)
        prefs.lastConfig = built.first
        prefs.lastXray = built.second
        prefs.lastServerName = next.name
        prefs.selectedKey = com.zen.blaster.core.NodeConfig.keyOf(next)
        prefs.connectedKey = prefs.selectedKey
        Stats.server.value = next.name
        Stats.mode.value = if (prefs.dpiEnabled) "VPN + DPI" else next.badge()
        say("🔀 «$was» не встаёт $secs с ($reconnects попыт.) — перехожу на «${next.name}»")
        com.zen.blaster.core.Blackbox.note("🔀 сторож: «$was» не встаёт $secs с, $reconnects попыток" +
            (if (lastRefused) ", отказ" else "") + " — перехожу на «${next.name}» ${next.addr}:${next.port}")
        failSince = System.currentTimeMillis()
        hops++
        reconnects = 1
        lastRefused = false
        onNodeSwitch?.invoke(prefs.selectedKey)
    }

    private fun reconnect() {
        if (!reconnecting.compareAndSet(false, true)) return
        val prefs = com.zen.blaster.core.Prefs(this)
        up = false        // шторка — сразу «Переподключаюсь», а не «Подключено»
        // СБРОС КЕША АДРЕСОВ ПРИ ПЕРЕПОДКЛЮЧЕНИИ.
        //
        // Обрыв часто совпадает с тем, что нода переехала: провайдеры крутят
        // адреса, и кеш на пять минут держал бы старый — переподъём стучался
        // бы туда, где сервера уже нет. Заодно снимаем метку «DoH мёртв»:
        // обрыв бывает от смены сети, а на новой DoH может быть жив.
        com.zen.blaster.core.Resolver.forgetAll()
        com.zen.blaster.core.Resolver.resetDeadMark()
        // Пока переподключаемся, дыры быть не должно: между падением старого
        // туннеля и подъёмом нового трафик иначе уходит в открытую сеть.
        //
        // FAIL-CLOSED ПО УМОЛЧАНИЮ (26.11.2026, спецификация «client hardening»,
        // п. 2.3). Без kill switch глухой туннель на время переподъёма не
        // поднимался: старый TUN закрывали, и несколько секунд банки,
        // маркетплейсы и телеметрия ходили напрямую — с домашним адресом и в
        // тот момент, когда туннель только что был виден. Теперь окно закрыто
        // всегда. Без kill switch — не дольше 90 с: не вернулась нода за это
        // время — выпускаем трафик и говорим об этом (человек не просил держать
        // его без связи); с kill switch — держим, как и раньше, до конца.
        val bhRaised = raiseBlackhole(if (prefs.killSwitch) "Kill switch: переподключение"
                else "Переподключение: окно закрыто, пока туннель не встанет (≤90 с)")
        if (bhRaised && !prefs.killSwitch) {
            val bhEpoch = blackholeGen.get()
            kotlin.concurrent.thread(name = "zen-blackhole-release", isDaemon = true) {
                Thread.sleep(90_000L)
                val released = synchronized(tunLock) {
                    if (blackholeGen.get() == bhEpoch && blackholeUp && !up &&
                        System.currentTimeMillis() - blackholeAt >= 89_000L &&
                        !com.zen.blaster.core.Prefs(this).killSwitch) {
                        blackholeUp = false; blocked = false; Stats.blocked.value = false
                        try { tunFd?.close() } catch (_: Exception) {}
                        tunFd = null
                        true
                    } else false
                }
                if (released) {
                    say("🔓 Туннель не вернулся за 90 с — выпускаю трафик в обычную сеть (kill switch выключен). " +
                        "Пробую подняться дальше")
                    com.zen.blaster.core.Blackbox.note("🔓 окно переподъёма открыто через 90 с — kill switch выкл")
                }
            }
        }
        if (!prefs.autoReconnect) {
            reconnecting.set(false)
            if (prefs.killSwitch) {
                say("↺ Автоподключение выключено, но kill switch держит трафик закрытым")
                say("   Отключить и выпустить трафик — кнопкой в приложении.")
                return
            }
            say("↺ Автоподключение выключено — отключаюсь"); stopVpn(); return
        }
        // РАНЬШЕ ЗДЕСЬ БЫЛА КАПИТУЛЯЦИЯ: после пяти неудач подряд клиент
        // переставал пытаться. Для человека это выглядело как «сам отвалился»:
        // он нажимал «Подключить», видел «Подключено», а через минуту связи не
        // было и никто её не восстанавливал. Пока туннель хоть раз поднялся,
        // мы пробуем бесконечно — решение прекратить принимает только человек.
        // Три возврата подряд упали на «сервер не принимает имя ноды» —
        // дальше не долбим: это не обрыв, повтор не поможет. Kill switch
        // трафик не выпускает, но петли больше нет, а причина — на экране.
        certStreak = if (certHit) certStreak + 1 else 0
        certHit = false
        if (certStreak >= 3) {
            reconnecting.set(false)
            say("⛔ Нода не принимает соединение: сервер ждёт $certReal, а в подписке имя $certWant.")
            say("   Повтором это не лечится — обновите подписку или выберите другую ноду.")
            com.zen.blaster.core.Blackbox.note("⛔ сторож остановлен: $certStreak возврата подряд — " +
                "сервер не принимает имя ноды ($certWant, сервер — $certReal)")
            Stats.stage.value = "Нода не принимает соединение — обновите подписку"
            if (prefs.killSwitch) {
                say("🔒 Kill switch держит трафик закрытым — откройте Zen и смените ноду")
                return
            }
            stopVpn(); return
        }
        if (reconnects >= 5 && !everUp) {
            reconnecting.set(false)
            say("❌ Пять неудачных попыток подряд — сдаюсь, смените сервер")
            if (prefs.killSwitch) {
                say("🔒 Kill switch включён — трафик остаётся заблокированным")
                return
            }
            stopVpn(); return
        }
        if (reconnects == 5 && everUp)
            say("↻ Связь не возвращается — продолжаю пробовать, пока не отключите")
        // Настоящий обрыв (туннель стоял и упал) или очередная неудачная
        // попытка вернуться — разные вещи: удача обнуляет счётчик.
        val realDrop = reconnects == 0
        if (realDrop) { failSince = System.currentTimeMillis(); failedNodes.clear(); hops = 0 }
        reconnects++

        // Разбор почерка обрыва. На мобильной сети пачка обрывов подряд — это
        // почти всегда не «сервер плохой», а погашенная оператором сессия.
        // Менять в такой ситуации ноды по кругу бесполезно, и человек должен
        // это видеть, а не гадать.
        val mobile = try {
            cm.getNetworkCapabilities(cm.activeNetwork)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        } catch (_: Throwable) { false }
        val badge = Stats.mode.value
        val quicNode = badge.contains("Hy2") || badge.contains("Hysteria") || badge.contains("TUIC")
        // Считаем только НАСТОЯЩИЕ обрывы. Наши же неудачные попытки
        // вернуться шли сюда как «обрывы оператора»: журнал 06.11 — «224 за
        // 10 минут — похоже, сессию гасит оператор», а гас вход ноды.
        if (realDrop && com.zen.blaster.core.PdpGuard.onDrop(mobile, System.currentTimeMillis())) {
            say("📵 " + com.zen.blaster.core.PdpGuard.lastVerdict)
            say("   " + com.zen.blaster.core.PdpGuard.advice(quicNode))
        }

        // Возвращаемся с НОВЫМ отпечатком TLS. Готовый конфиг несёт тот, что
        // выбрали при сборке, и без подмены мы стучались бы одним и тем же
        // приветствием после каждого обрыва.
        kotlin.concurrent.thread(name = "zen-reconnect", isDaemon = true) {
            try {
            // Гасим всё старое и держим паузу: сети нужно время встать.
            stopStats()
            epoch.incrementAndGet()
            closeBox(takeBox(), 4_000)
            ByeDpi.stop(); XrayEngine.stop()
            // Старый дескриптор TUN обязательно закрыть: иначе система отзовёт
            // его уже ПОСЛЕ того, как поднимется новый, и убьёт свежий туннель.
            //
            // Исключение — поднятый глухой туннель kill switch: его закрывать
            // нельзя, он и есть защита на время паузы (и при включённом killSwitch
            // не закрываем tunFd даже если raiseBlackhole не смог пересоздать).
            synchronized(tunLock) {
                if (!blackholeUp && !prefs.killSwitch) {
                    try { tunFd?.close() } catch (_: Exception) {}
                    tunFd = null
                }
            }
            running = false
            Stats.stage.value = "Переподключаюсь (попытка $reconnects)…"
            val step = reconnects.coerceAtMost(8)
            Thread.sleep(1500L * step + (0..750L * step).random())

            if (everUp) switchNodeIfStuck(prefs)
            val cfg = com.zen.blaster.core.PdpGuard.freshenFingerprint(prefs.lastConfig)
            val dpi = prefs.lastDpi
            val strat = prefs.dpiStrategy
            xrayConfig = prefs.lastXray.ifEmpty { null }
            probeLineFromConfig(cfg, xrayConfig)

            starting.set(false)
            val gen = epoch.incrementAndGet()
            com.zen.blaster.core.Blackbox.session(
                Stats.server.value,
                listOf(
                    "возврат после обрыва · попытка $reconnects из 5",
                    "сеть: ${com.zen.blaster.core.NetInfo.line(this)}",
                    "нода: «${Stats.server.value}» (${Stats.mode.value})" +
                        " · отпечаток TLS прежний (${com.zen.blaster.core.ConfigBuilder.pickFingerprint()})" +
                        (if (com.zen.blaster.core.PdpGuard.lastVerdict.isNotEmpty())
                            " · ${com.zen.blaster.core.PdpGuard.lastVerdict}" else "")
                )
            )
            reconnecting.set(false)
            startVpnBlocking(cfg, dpi, strat, gen)
            } finally {
                reconnecting.set(false)
            }
        }
    }

    // Проверка канала перед тем, как объявить «Подключено».
    // Замер делает САМО ядро через туннель (/proxies/<tag>/delay), поэтому
    // результат честный: если прокси мёртв — узнаем сразу, а не «через 5 минут».
    // Что проверка нашла неладного при живом канале — для честного итога
    // блока: «✔ канал проверен» рядом с «не пришло ни байта» было враньём.
    @Volatile private var verifyNote = ""

    private fun verifyTunnel(tag: String, gen: Int): Boolean {
        verifyNote = ""
        // 1. ждём, пока поднимется локальный API ядра
        Stats.stage.value = "Поднимаю ядро…"
        var apiUp = false
        for (i in 1..25) {
            if (!alive(gen)) return false
            if (!running && boxService == null) return false
            try {
                val r = com.zen.blaster.core.ClashApi.req("/proxies").build()
                http.newCall(r).execute().use { if (it.isSuccessful) apiUp = true }
            } catch (_: Throwable) {}
            if (apiUp) break
            Thread.sleep(200)
        }
        if (!apiUp) { say("⚠️ API ядра не поднялся"); return false }

        // 2. живой ли канал вообще (замер до Cloudflare)
        Stats.stage.value = "Проверяю канал…"
        val race = raceOrder
        val delay = if (race != null && tag == "proxy") raceCores(gen, race)
        else raceDelay(tag, gen, List(3) { anyProbe() }) { launched ->
            Stats.stage.value = "Проверяю канал… ($launched/3)"
        }
        if (!alive(gen) || delay <= 0) return false
        Stats.ping.value = delay
        Stats.feedPing(delay)
        channelProven = true
        say("✅ Канал живой: $delay мс")
        Stats.stage.value = "Канал живой · $delay мс"
        // «ПОДКЛЮЧЕНО» — КАК ТОЛЬКО КАНАЛ ДОКАЗАН (3.9.9).
        //
        // Дальше шли YouTube и DNS — ещё до 10 с, и всё это время человек
        // смотрел на кольцо при живом канале. INCY говорит «подключено» по
        // первому ответу ядра. Обе проверки остаются, но уже после: что они
        // найдут — в журнал и человеку, туннель от них не зависит.
        kotlin.concurrent.thread(name = "zen-verify-rest", isDaemon = true) {
            try { verifyRest(tag, gen) } catch (_: Throwable) {}
        }
        return true
    }

    // Проверки после «Подключено» (см. выше): пробивается ли блокировка и
    // разрешаются ли имена через туннель.
    private fun verifyRest(tag: String, gen: Int) {
        Thread.sleep(600)            // дать «Подключено» и статистике встать
        // 3. САМОЕ ГЛАВНОЕ: пробивается ли блокировка. Дёргаем заблокированный
        //    ресурс через туннель — если ок, значит обход реально работает.
        if (!alive(gen)) return
        // (стадию на кольце не трогаем: там уже «Подключено»)
        val yt = raceDelay(tag, gen, List(2) { "https://www.youtube.com/generate_204" })
        if (!alive(gen)) return
        if (yt > 0) {
            say("✅ Обход блокировок работает (YouTube: $yt мс)")
        } else {
            say("⚠️ Канал есть, но YouTube не ответил — смените сервер или стратегию DPI.")
            verifyNote = "YouTube не ответил"
            // Сколько пройдёт ЧЕРЕЗ туннель, прежде чем встанет: по этой
            // цифре отличаем заморозку потока на линии от глухого выхода.
            if (alive(gen)) {
                val (b, stalled) = com.zen.blaster.core.LocalProbe.volume()
                val kb = b / 1024
                say(when {
                    b == 0L -> "🩺 Через туннель не пришло ни байта — не везёт выход сервера"
                    stalled && kb < 64 -> "🩺 Через туннель пришло $kb КБ, потом тишина — " +
                        "поток заморозили на линии (почерк поведенческой блокировки), сервер отвечал"
                    stalled -> "🩺 Через туннель пришло $kb КБ, потом тишина"
                    else -> "🩺 Через туннель $kb КБ прошли без остановки — канал везёт, " +
                        "не отвечает именно YouTube на выходе сервера"
                })
            }
        }
        Thread.sleep(500)

        // 4. DNS через туннель.
        //
        // Проверяем НЕ по dns.google: с августа 2026 ТСПУ бьёт точечно по
        // Google и Cloudflare, и проба падала всегда — даже когда имена
        // прекрасно разрешались. Берём заведомо нейтральный адрес, который
        // никому не мешает, и пробуем несколько: одна осечка ничего не значит.
        //
        // Проба важна не сама по себе. Если канал живой, а имена не
        // разрешаются, человек видит худший из возможных отказов: «интернет
        // есть, но ничего не открывается». Значит об этом надо сказать прямо
        // и подсказать, что делать.
        //
        // СПРАШИВАЕМ САМ DNS ТУННЕЛЯ, а не сайты. Раньше «DNS через туннель»
        // проверяли запросом к трём сайтам через ноду — но имя такого запроса
        // разрешает СЕРВЕР, а не DNS туннеля. Журнал 04.11, SPb-AT: три сайта
        // не ответили, в итог ушло «имена не разрешаются», а через секунду
        // определение выхода (тоже по имени) спокойно сработало. Теперь
        // вопрос задаём DNS-модулю ядра (/dns/query) — тем же путём, каким
        // имена разрешают приложения. Не ответил и он — тогда правда беда.
        val dns = tunnelDns(gen, listOf("www.wikipedia.org", "www.bbc.com"))
        if (!alive(gen)) return
        if (dns > 0) {
            say("✅ DNS через туннель: $dns мс")
        } else {
            say("⚠️ Имена через туннель не разрешаются — канал есть, а сайты не откроются.")
            verifyNote = listOf(verifyNote, "имена не разрешаются").filter { it.isNotEmpty() }.joinToString(", ")
            say("   Смените резолвер в настройках: Cloudflare и Google сейчас режут.")
            com.zen.blaster.core.Blackbox.note(
                "🚫 DNS через туннель не работает (резолвер " +
                com.zen.blaster.core.DnsChoice.tunnelName(
                    com.zen.blaster.core.Prefs(this).dnsProvider,
                    com.zen.blaster.core.Prefs(this).dnsCustom) + ")")
        }
        verifyNote.takeIf { it.isNotEmpty() }?.let { com.zen.blaster.core.Blackbox.note("⚠️ после подключения: канал есть, но $it") }
    }

    // ГДЕ МЫ ВЫШЛИ НА САМОМ ДЕЛЕ.
    //
    // Имя ноды пишет провайдер, и оно врёт чаще, чем кажется: каскадные ноды
    // называют точку ВХОДА, а выходят в третьей стране — выбранная «🇫🇮 Каскад
    // NoV-FI» 27.08.2026 вышла в Румынии. Человек выбирает страну не просто
    // так, поэтому спрашиваем у внешней службы и показываем ответ рядом с
    // именем: выбрал Финляндию — видишь, что попал в Румынию.
    //
    // Спрашиваем в фоне и не мешаем подключению: не ответили — ну и ладно,
    // просто не покажем.
    // ПРОВЕРКА DNS — САМА, БЕЗ КНОПКИ.
    //
    // Детекция отравления, которую никто не нажимает, бесполезна: человек
    // узнаёт о подмене, только когда сайт уже не открылся. Поэтому после
    // каждого подъёма — но не чаще раза в час, она стоит десятка запросов —
    // проверяем молча в фоне и пишем в журнал итог. Отдельно говорим
    // громко, если оператор подменяет ответы, а человек сидит на
    // «Системном»: адрес ноды при этом спрашивается у того, кто врёт.
    @Volatile private var dnsCheckedAt = 0L
    private fun checkDnsQuietly() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (dnsCheckedAt != 0L && now - dnsCheckedAt < 60 * 60_000L) return
        dnsCheckedAt = now
        kotlin.concurrent.thread(name = "zen-dns-check", isDaemon = true) {
            Thread.sleep(4000)             // дать туннелю разогнаться
            // Писать — в журнал сервиса. Кнопка в приложении перенаправляет
            // этот вывод на экран, и последний назначивший побеждает.
            com.zen.blaster.core.DnsCacheManager.onLog = ownDnsLog
            val p = com.zen.blaster.core.Prefs(this)
            if (p.dnsProvider == com.zen.blaster.core.DnsChoice.SYSTEM) {
                val r = com.zen.blaster.core.DnsCacheManager.checkHealth(checkOperator = true)
                if (r.operatorLies > 0) {
                    say("⚠️ Оператор подменяет DNS, а у вас выбран «Системный».")
                    say("   Адреса нод спрашиваются у него — выберите любой другой резолвер.")
                }
            } else {
                com.zen.blaster.core.DnsCacheManager.checkHealth(checkOperator = false)
            }
            val spoof = com.zen.blaster.core.Resolver.lastSpoof
            if (spoof.isNotEmpty()) {
                say("🛡 Поймана подмена адреса: $spoof — взял настоящий через шифрованный DNS")
                com.zen.blaster.core.Resolver.lastSpoof = ""
            }
        }
    }

    private fun askWhereWeAre(gen: Int) {
        Stats.exitPlace.value = ""
        Stats.exitIp.value = ""
        kotlin.concurrent.thread(name = "zen-where", isDaemon = true) {
            // Режим «Google через IPv6» — сразу, по памяти о ноде: ядро помнит
            // режим прошлого подъёма (cache_file), а тот мог быть с другой ноды.
            val google6Known = googleModeFromMemory()
            // Ядро только что поднялось: локальному входу нужно мгновение.
            Thread.sleep(1200)
            if (!alive(gen) || !running) return@thread
            val googleSwitched = googleSix(gen, google6Known)
            if (!alive(gen) || !running) return@thread
            val w = com.zen.blaster.core.LocalProbe.where(viaTunnel = true) ?: return@thread
            if (!alive(gen) || !running) return@thread
            Stats.exitPlace.value = w.short()
            Stats.exitIp.value = w.ip
            say("🌍 Фактический выход: ${w.short()} · ${w.ip}" +
                (if (w.isp.isNotEmpty()) " · ${w.isp}" else ""))
            com.zen.blaster.core.Blackbox.note(
                "🌍 «${Stats.server.value}» вышла в ${w.short()} (${w.ip})")
            // Нейросети — раз в 12 часов на ноду: выход каскада меняется
            // (WARP сегодня в Шарлотте, завтра на Кипре), но не каждую минуту.
            val name = Stats.server.value
            val prefs = com.zen.blaster.core.Prefs(this)
            val nodeKey = curTraitKey(prefs)
            val seen = prefs.aiAccess(nodeKey)
            val age = System.currentTimeMillis() - (seen?.third ?: 0L)
            // Проверка 3.9.8 и раньше Gemini не знала — такую повторяем сразу.
            // Плохой ответ — через 10 мин: путь к Google мог смениться (режим
            // «через IPv6» включили), а с ним и вердикт. Режим только что
            // переключился — повторяем немедленно.
            if (name.isNotEmpty() && (seen == null || age > 12 * 3600_000L || googleSwitched ||
                    ((!seen.first.contains("Gemini") || !seen.second) && age > 10 * 60_000L))) {
                val a = com.zen.blaster.core.LocalProbe.ai()
                if (!alive(gen) || !running) return@thread
                if (a.openai != null || a.anthropic != null) {
                    // Gemini в режиме ИИ-выхода меряется через ДРУГУЮ ноду — так и пишем.
                val line = a.line() + (if (aiOn && aiVia.isNotEmpty()) " · Gemini — через «$aiVia»" else "")
                prefs.rememberAiAccess(nodeKey, line, a.good)
                say("🤖 Нейросети: $line")
                com.zen.blaster.core.Blackbox.note("🤖 нейросети через «$name»: $line")
                // Если по прямому замеру самой страницы Gemini всё равно оказался
                // запретный регион (напр. Google Home был закэширован или не ответил,
                // либо выбранный ai-выход тоже попал в RU), сразу переключаем Gemini
                // на живой разрешённый ИИ-выход!
                if (a.gemini == true && aiOn && aiViaKey.isNotEmpty() && a.gcc.isNotEmpty() &&
                        a.gcc !in com.zen.blaster.core.LocalProbe.GOOGLE_BLOCKED) {
                    prefs.rememberGoogleExit(aiViaKey, a.gcc, null)
                }
                if (a.gemini == false && prefs.aiExitAuto && prefs.aiRoute == "auto" && aiNames.isNotEmpty() && alive(gen) && running) {
                    val badAiKey = if (aiOn) aiViaKey else ""
                    if (badAiKey.isNotEmpty() && a.gcc.isNotEmpty())
                        prefs.rememberGoogleExit(badAiKey, a.gcc, null)
                    val badWord = a.gcc.ifEmpty { "RU" }
                    val why = if (google6On) "IPv6 для Gemini тоже $badWord" else "регион $badWord"
                    if (pickAi(skipKey = badAiKey) && setCoreMode(com.zen.blaster.core.ConfigBuilder.AI_MODE)) {
                        val closed = com.zen.blaster.core.ClashApi.closeMatching(com.zen.blaster.core.ConfigBuilder.AI_GOOGLE)
                        val tail = if (closed > 0) " (переоткрыл $closed соед.)" else ""
                        say("🤖 Gemini увидел запретный регион ($why) — перевёл Gemini и AI Studio на «$aiVia»$tail")
                        com.zen.blaster.core.Blackbox.note("🤖 автоспасение Gemini: $why → перевод на «$aiVia»$tail")
                        val g2 = com.zen.blaster.core.LocalProbe.geminiNow()
                        if (!g2.isNullOrEmpty() && g2 !in com.zen.blaster.core.LocalProbe.GOOGLE_BLOCKED) {
                            if (aiViaKey.isNotEmpty()) prefs.rememberGoogleExit(aiViaKey, g2, null)
                            val a2 = com.zen.blaster.core.LocalProbe.AiAccess(a.openai, a.anthropic, a.loc, gemini = true, gcc = g2)
                            val line2 = a2.line() + " · Gemini — через «$aiVia»"
                            prefs.rememberAiAccess(nodeKey, line2, a2.good)
                            say("✅ Gemini теперь открыт ($g2) через «$aiVia»")
                            com.zen.blaster.core.Blackbox.note("✅ Gemini открыт ($g2) через «$aiVia»")
                        }
                    }
                }
                }
            }
        }
    }

    // GOOGLE ЧЕРЕЗ IPv6 ВЫХОДА (3.9.9) — зачем, см. ConfigBuilder.GOOGLE.
    // ИИ-ВЫХОД (4.0.1) — зачем, см. ConfigBuilder.AI_GOOGLE.
    //
    // После подъёма: режим по памяти о ноде — сразу; затем (если замер
    // старше 30 мин) спрашиваем Google, какой он видит выход по IPv4 и по
    // IPv6, и переключаем режим ядра на лету. Режимов три: Rule (как есть),
    // google6 (Google — по IPv6 выхода), ai (Gemini — через другую ноду,
    // которую Google пускает). Сменили — соединения к Google закрываем:
    // приложения переоткроют их уже по новому пути.
    @Volatile private var google6On = false
    @Volatile private var aiOn = false
    @Volatile private var aiVia = ""          // через какую ноду идёт Gemini (имя)
    @Volatile private var aiViaKey = ""       // ключ addr:port выбранной ai-ноды
    @Volatile private var aiNames: List<String> = emptyList()   // ai-1, ai-2 этого подъёма
    @Volatile private var aiKeys: List<String> = emptyList()    // addr:port для ai-1, ai-2

    private fun curTraitKey(p: com.zen.blaster.core.Prefs): String =
        p.selectedKey.substringBefore('|').ifEmpty { Stats.server.value }

    private val KICK_SKIP_SUFFIXES = listOf(
        "google.com", "googleapis.com", "gstatic.com", "gemini.google", "googlevideo.com",
        "chatgpt.com", "openai.com", "anthropic.com", "claude.ai",
        "ipwho.is", "ip-api.com", "ifconfig.co",
        "storage-mess.online", "storageandmess.duckdns.org",
        "facebook.com", "fbcdn.net", "whatsapp.com", "whatsapp.net",
        "telegram.org", "t.me"
    )
    private val KICK_SKIP_IP_PREFIXES = listOf("149.154.", "91.108.", "2001:67c:4e8:")

    private fun shouldSkipKick(rawHost: String): Boolean {
        val h = rawHost.lowercase().trimEnd('.')
        if (KICK_SKIP_IP_PREFIXES.any { h.startsWith(it) }) return true
        return com.zen.blaster.core.ClashApi.matchesSuffix(h, KICK_SKIP_SUFFIXES)
    }

    private fun setCoreMode(mode: String): Boolean {
        val ok = com.zen.blaster.core.ClashApi.setMode(mode)
        if (ok) {
            google6On = mode == com.zen.blaster.core.ConfigBuilder.GOOGLE6_MODE
            aiOn = mode == com.zen.blaster.core.ConfigBuilder.AI_MODE
        }
        return ok
    }

    private fun currentMode(): String = when {
        google6On -> com.zen.blaster.core.ConfigBuilder.GOOGLE6_MODE
        aiOn -> com.zen.blaster.core.ConfigBuilder.AI_MODE
        else -> com.zen.blaster.core.ConfigBuilder.RULE_MODE
    }

    // Выбрать в группе селектора участника (ClashApi PUT /proxies/<группа>).
    private fun selectIn(group: String, member: String): Boolean = try {
        val body = org.json.JSONObject().put("name", member).toString()
            .toRequestBody("application/json".toMediaTypeOrNull())
        http.newCall(com.zen.blaster.core.ClashApi.req("/proxies/$group").put(body).build())
            .execute().use { it.isSuccessful }
    } catch (_: Throwable) { false }

    private val aiDeadUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    // Живой ИИ-выход: первый из ai-1..ai-3, через который отвечает Google
    // И который сам не выходит в запретную для Gemini страну.
    private fun pickAi(skipKey: String = ""): Boolean {
        val p = com.zen.blaster.core.Prefs(this)
        val blocked = com.zen.blaster.core.LocalProbe.GOOGLE_BLOCKED
        val now = System.currentTimeMillis()
        for ((i, nm) in aiNames.withIndex()) {
            val key = aiKeys.getOrElse(i) { nm }
            if (skipKey.isNotEmpty() && key == skipKey) continue
            if (p.googleExit(key)?.let { it.v4 in blocked || (it.v4.isEmpty() && it.v6 in blocked) } == true) continue
            val deadAt = aiDeadUntil[key] ?: 0L
            if (now < deadAt) continue
            val tag = "ai-${i + 1}"
            val d = probeDelay(tag, "https://www.gstatic.com/generate_204", maxBudgetMs = 4500L)
            if (d > 0 && selectIn(com.zen.blaster.core.ConfigBuilder.AI_EXIT, tag)) {
                aiDeadUntil.remove(key)
                p.clearAiBoxBad(key)
                aiVia = nm
                aiViaKey = key
                com.zen.blaster.core.Blackbox.note("🤖 ИИ-выход «$nm» отвечает за $d мс")
                return true
            }
            aiDeadUntil[key] = now + 10 * 60_000L
            p.rememberAiBoxBad(key)
            com.zen.blaster.core.Blackbox.note("🤖 ИИ-выход «$nm» не ответил")
        }
        aiVia = ""
        aiViaKey = ""
        return false
    }

    // Нужен ли ИИ-выход: IPv4 выхода Google видит запретной страной (либо IPv4
    // вообще не ответил, а IPv6 — запретная страна!), и IPv6 не спасает.
    private fun aiWanted(p: com.zen.blaster.core.Prefs, v4: String?, v6: String?): Boolean {
        if (!p.aiExitAuto || p.aiRoute != "auto" || aiNames.isEmpty()) return false
        if (p.googleV6Auto && com.zen.blaster.core.LocalProbe.wantGoogle6(v4, v6)) return false
        val blocked = com.zen.blaster.core.LocalProbe.GOOGLE_BLOCKED
        val v4Bad = !v4.isNullOrEmpty() && v4 in blocked
        val v6OnlyBad = v4.isNullOrEmpty() && !v6.isNullOrEmpty() && v6 in blocked
        return v4Bad || v6OnlyBad
    }

    private fun googleModeFromMemory(): String {
        val p = com.zen.blaster.core.Prefs(this)
        if (p.aiRoute != "auto") {
            for (i in 0 until 5) { if (setCoreMode(com.zen.blaster.core.ConfigBuilder.RULE_MODE)) break; Thread.sleep(200) }
            return currentMode()
        }
        val name = Stats.server.value
        val nodeKey = curTraitKey(p)
        val g = p.googleExit(nodeKey)
        val six = p.googleV6Auto && g != null &&
            com.zen.blaster.core.LocalProbe.wantGoogle6(g.v4, g.v6)
        val first = if (six) com.zen.blaster.core.ConfigBuilder.GOOGLE6_MODE
            else com.zen.blaster.core.ConfigBuilder.RULE_MODE
        // Ядро встаёт — управляющий порт отвечает не в ту же миллисекунду.
        for (i in 0 until 5) { if (setCoreMode(first)) break; Thread.sleep(200) }
        if (six && g != null) com.zen.blaster.core.Blackbox.note(
            "🔁 Google через IPv6 выхода «$name» (замер: IPv4 — ${g.v4.ifEmpty { "?" }}, IPv6 — ${g.v6})")
        if (g != null && aiWanted(p, g.v4, g.v6.ifEmpty { null }) && pickAi() &&
                setCoreMode(com.zen.blaster.core.ConfigBuilder.AI_MODE)) {
            val closed = com.zen.blaster.core.ClashApi.closeMatching(com.zen.blaster.core.ConfigBuilder.AI_GOOGLE)
            val tail = if (closed > 0) " (переоткрыл $closed соед.)" else ""
            val bad = g.v4.ifEmpty { g.v6.ifEmpty { "?" } }
            say("🤖 Gemini и AI Studio — через «$aiVia»: для Google выход «$name» — $bad (по памяти)$tail")
            com.zen.blaster.core.Blackbox.note("🤖 ИИ-выход по памяти: Gemini через «$aiVia», выход «$name» для Google — $bad$tail")
        }
        return currentMode()
    }

    // true — режим на лету переключили (вердикт по Gemini устарел).
    private fun googleSix(gen: Int, known: String): Boolean {
        val p = com.zen.blaster.core.Prefs(this)
        if (p.aiRoute != "auto") return false
        val name = Stats.server.value
        if (name.isEmpty()) return false
        val nodeKey = curTraitKey(p)
        val seen = p.googleExit(nodeKey)
        if (seen != null && seen.v4.isNotEmpty() && System.currentTimeMillis() - seen.at < 30 * 60_000L) return false
        val g = com.zen.blaster.core.LocalProbe.googleExit()
        if (!alive(gen) || !running) return false
        if (g.v4 == null && g.v6 == null) return false   // Google не ответил вовсе — судить не по чему
        var switched = false
        p.rememberGoogleExit(nodeKey, g.v4, g.v6)
        val fits = com.zen.blaster.core.LocalProbe.wantGoogle6(g.v4, g.v6)
        val six = p.googleV6Auto && fits
        val v4s = g.v4 ?: "не ответил"
        val v6s = g.v6 ?: "нет IPv6"
        com.zen.blaster.core.Blackbox.note("🔎 Google видит выход «$name»: IPv4 — $v4s, IPv6 — $v6s")
        val wantAi = !six && aiWanted(p, g.v4, g.v6)
        val want = when {
            six -> com.zen.blaster.core.ConfigBuilder.GOOGLE6_MODE
            wantAi && (aiOn || pickAi()) -> com.zen.blaster.core.ConfigBuilder.AI_MODE
            else -> com.zen.blaster.core.ConfigBuilder.RULE_MODE
        }
        if (!alive(gen) || !running) return false
        if (want != known || want != currentMode()) {
            val was = currentMode()
            if (setCoreMode(want)) {
                switched = want != known
                val closed = com.zen.blaster.core.ClashApi.closeMatching(
                    com.zen.blaster.core.ConfigBuilder.GOOGLE + com.zen.blaster.core.ConfigBuilder.AI_GOOGLE)
                val tail = if (closed > 0) " (переоткрыл $closed соед.)" else ""
                when (want) {
                    com.zen.blaster.core.ConfigBuilder.GOOGLE6_MODE -> {
                        say("🔁 Для Google IPv4 выхода — $v4s, а IPv6 — ${g.v6}: Google, YouTube и Gemini " +
                            "пускаю через IPv6$tail")
                        com.zen.blaster.core.Blackbox.note("🔁 Google через IPv6 выхода «$name»: IPv4 — $v4s, " +
                            "IPv6 — ${g.v6}$tail")
                    }
                    com.zen.blaster.core.ConfigBuilder.AI_MODE -> {
                        val cc = p.googleExit(aiViaKey.ifEmpty { aiVia })?.v4.orEmpty()
                        say("🤖 Для Google выход «$name» — $v4s" + (if (g.v6 != null) " (IPv6 — ${g.v6})" else ", IPv6 нет") +
                            ": Gemini и AI Studio пускаю через «$aiVia»" + (if (cc.isNotEmpty()) " (её Google видит как $cc)" else "") +
                            ", остальное — как было$tail")
                        com.zen.blaster.core.Blackbox.note("🤖 ИИ-выход: Gemini через «$aiVia», выход «$name» для Google — $v4s$tail")
                    }
                    else -> if (was != com.zen.blaster.core.ConfigBuilder.RULE_MODE) {
                        say("↩️ Google снова через IPv4 выхода ($v4s)$tail")
                        com.zen.blaster.core.Blackbox.note("↩️ Google через IPv4 выхода «$name» ($v4s, IPv6 — $v6s)$tail")
                    }
                }
            }
        }
        val blocked = com.zen.blaster.core.LocalProbe.GOOGLE_BLOCKED
        if (fits && !six) {
            say("💡 Для Google IPv4 выхода — $v4s, а IPv6 — ${g.v6}. Включите в настройках " +
                "«Google, YouTube и Gemini через IPv6» — и Gemini с этой ноды заработает")
        } else if (!fits && (g.v4 in blocked || (g.v4 == null && g.v6 in blocked)) && !aiOn) {
            val why = when {
                !p.aiExitAuto -> " Включите «ИИ-выход» в настройках — Gemini пойдёт через ноду, которую Google пускает."
                aiNames.isEmpty() -> " ИИ-выходу некуда: нет ноды, которую Google по замеру пускает (замер появляется, " +
                    "когда к ноде подключались)."
                else -> " ИИ-выходы (${aiNames.joinToString { "«$it»" }}) в этой сети не ответили."
            }
            val msg = "Для Google выход «$name» — $v4s по IPv4" +
                (if (g.v6 != null) " и ${g.v6} по IPv6" else ", а IPv6 у выхода нет") +
                ": Gemini с этой ноды не ответит, Google и YouTube покажут эту страну." + why
            say("⚠️ $msg")
            com.zen.blaster.core.Blackbox.note("⚠️ $msg")
        }
        return switched
    }

    // ГОНКА ЯДЕР (3.9.9).
    //
    // 08.12.2026: «ОБХОД № 3» и «Bypass-hy2-LV» (Hysteria2) висели на
    // «Проверяю канал (3/3)» через Xray — выбранный по памяти («в прошлый
    // раз встала через Xray»), — а sing-box в той же сети поднимал их сразу.
    // Угадывать ядро и ждать 20–45 с, прежде чем пробовать второе, — это и
    // был «мозг, который не думает». Теперь ноду, которую умеют оба ядра,
    // поднимают оба сразу: sing-box держит TUN и селектор «proxy» из двух
    // выходов — «proxy-x» (SOCKS к Xray) и «proxy-sb» (свой выход), — замеры
    // идут через каждого внахлёст, трафик переводится на того, кто ответил.
    // Тот, кого ждём первым (урок этой сети), получает фору в 1,5 с.

    // Участники гонки из конфига (селектор «proxy» с proxy-x и proxy-sb), в
    // порядке ожидания: урок ЭТОЙ сети важнее порядка, с которым конфиг
    // собрали (переподъём берёт сохранённый конфиг — он мог устареть).
    private fun raceMembers(config: String): List<String>? = try {
        val outs = org.json.JSONObject(config).optJSONArray("outbounds")
        val sel = (0 until (outs?.length() ?: 0)).mapNotNull { outs?.optJSONObject(it) }
            .firstOrNull { it.optString("tag") == "proxy" && it.optString("type") == "selector" }
        val m = sel?.optJSONArray("outbounds")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val x = com.zen.blaster.core.ConfigBuilder.RACE_XRAY
        val b = com.zen.blaster.core.ConfigBuilder.RACE_BOX
        if (x !in m || b !in m) null
        else when (com.zen.blaster.core.Prefs(this).coreWin(
                com.zen.blaster.core.NetInfo.carrierKey(this), "$attemptHost:$attemptPort")) {
            "xray" -> listOf(x, b)
            "box" -> listOf(b, x)
            else -> m.filter { it == x || it == b }
        }
    } catch (_: Throwable) { null }

    // Xray в гонке — в своём потоке: sing-box стартует, не дожидаясь его.
    // Порт и пароль заняты заранее (preclaim) — они уже вписаны в «proxy-x».
    private fun startXrayRacing(cfg: String, gen: Int) {
        val viaModule = com.zen.blaster.core.CoreModules.active(this,
            com.zen.blaster.core.CoreModules.XRAY) != null &&
            !XrayEngine.builtinNext && XrayCompatibility.builtinReason(cfg) == null
        XrayEngine.preclaim()
        val xFirst = raceOrder?.firstOrNull() == com.zen.blaster.core.ConfigBuilder.RACE_XRAY
        say("🏁 Гонка ядер: sing-box и Xray ${XrayEngine.version(this, builtin = !viaModule)}" +
            (if (viaModule) " (модуль)" else "") + " поднимаю разом — трафик пойдёт через того, кто ответит" +
            " (первым жду ${if (xFirst) "Xray" else "sing-box"})")
        kotlin.concurrent.thread(name = "zen-xray-race", isDaemon = true) {
            val ok = try { XrayEngine.start(this, cfg, claimed = true) { m -> sayCore(m) } } catch (_: Throwable) { false }
            val mine = XrayEngine.current()
            if (!alive(gen) || xrayParked) {
                // Гонка кончилась без него или попытка сменилась — сиротой не
                // оставляем. Чужой (новой попытки) Xray не трогаем.
                if (ok && mine != null && XrayEngine.current() === mine) XrayEngine.kill(XrayEngine.detach())
                return@thread
            }
            xrayState = if (ok) 1 else -1
            if (ok) say("✅ Xray слушает SOCKS ${XrayEngine.port} (с паролем) — в гонке")
            else say("⚠️ Xray в гонке не поднялся: ${XrayEngine.lastError} — канал проверяю через sing-box")
        }
    }

    // Перевести селектор «proxy» на участника (clash_api PUT /proxies/proxy).
    private fun selectProxy(member: String): Boolean = try {
        val body = org.json.JSONObject().put("name", member).toString()
            .toRequestBody("application/json".toMediaTypeOrNull())
        http.newCall(com.zen.blaster.core.ClashApi.req("/proxies/proxy").put(body).build())
            .execute().use { it.isSuccessful }
    } catch (_: Throwable) { false }

    private fun coreName(member: String) =
        if (member == com.zen.blaster.core.ConfigBuilder.RACE_XRAY) "Xray" else "sing-box"

    // Xray больше не нужен (трафик через sing-box): гасим, сторож и встряски
    // его не поднимают. Процесс забираем здесь, гасим в фоне (ждёт до 2 с).
    private fun parkXray() {
        xrayParked = true
        val p = XrayEngine.detach()
        kotlin.concurrent.thread(name = "zen-xray-park", isDaemon = true) { XrayEngine.kill(p) }
    }

    // Победитель гонки: селектор на него, урок сети, Xray — в парк, если не он.
    private fun crown(w: String, d: Int, other: String, otherMs: Int?) {
        selectProxy(w)
        raceWinner = w
        val x = com.zen.blaster.core.ConfigBuilder.RACE_XRAY
        val tail = when {
            otherMs != null -> " (${coreName(other)} — $otherMs мс)"
            other == x && xrayState == -1 -> " (Xray не поднялся)"
            else -> ""
        }
        say("🏁 Гонку ядер взял ${coreName(w)}: $d мс$tail — трафик через него")
        com.zen.blaster.core.Blackbox.note("🏁 гонка ядер: ${coreName(w)} $d мс$tail · " +
            com.zen.blaster.core.NetInfo.line(this))
        val p = com.zen.blaster.core.Prefs(this)
        if (attemptHost.isNotEmpty() && attemptPort > 0)
            p.rememberCoreWin(com.zen.blaster.core.NetInfo.carrierKey(this), "$attemptHost:$attemptPort",
                if (w == x) "xray" else "box")
        if (w != x) parkXray()
        // Шейпер собирал форму под одно ядро, а трафик пошёл через другое —
        // судить эту форму нечем: сеанс снимаем без награды.
        val lv = com.zen.blaster.core.Shaper.restore(p)
        if (lv != null && (lv.space.reroll || lv.space.hop) != (w == x)) {
            com.zen.blaster.core.Shaper.drop(p)
            say("🧬 Форма шейпера была под ${if (w == x) "sing-box" else "Xray"} — этот сеанс не сужу")
        }
        // Жалобы проигравшего ядра (сброс, отказ Reality) к победителю не относятся.
        refusal = ""; refusedHits = 0
    }

    // Сама гонка: замеры через каждого участника внахлёст (по три с шагом в
    // секунду, как raceDelay), Xray — как только слушает. Задержка
    // победителя или -1, если не ответил никто.
    private fun raceCores(gen: Int, order: List<String>): Int {
        val x = com.zen.blaster.core.ConfigBuilder.RACE_XRAY
        val b = com.zen.blaster.core.ConfigBuilder.RACE_BOX
        val pref = order.first()
        selectProxy(pref)                 // cache_file мог помнить прошлого
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        try {
            val cs = java.util.concurrent.ExecutorCompletionService<Pair<String, Int>>(pool)
            val t0 = System.currentTimeMillis()
            val launched = hashMapOf(x to 0, b to 0)
            val pending = hashMapOf(x to 0, b to 0)
            val readyAt = hashMapOf(b to t0)
            val got = hashMapOf<String, Int>()
            var first = ""; var firstAt = 0L
            // Xray, который за столько не открыл SOCKS, в гонке уже не участник.
            val xrayWait = 15_000L * com.zen.blaster.core.NetInfo.patience(this).coerceAtMost(2)
            var shown = ""
            while (true) {
                if (!alive(gen)) return -1
                if (!com.zen.blaster.core.LightHello.pqNow && xrayRealCertSaid && realityRejectSaid && first.isEmpty()) {
                    return -1
                }
                val now = System.currentTimeMillis()
                if (x !in readyAt && xrayState == 1) readyAt[x] = now
                val xOut = x !in readyAt && (xrayState == -1 || now - t0 > xrayWait)
                for (m in order) {
                    val r = readyAt[m] ?: continue
                    val k = launched.getValue(m)
                    if (k < 3 && now - r >= k * 1000L) {
                        cs.submit(java.util.concurrent.Callable { m to probeDelay(m, anyProbe()) })
                        launched[m] = k + 1; pending[m] = pending.getValue(m) + 1
                    }
                }
                val st = "Гонка ядер · sing-box ${launched[b]}/3 · Xray " + when {
                    xOut -> "—"; x !in readyAt -> "поднимается"; else -> "${launched[x]}/3" }
                if (st != shown) { Stats.stage.value = st; shown = st }
                fun spent(m: String) = if (m == x && xOut) true
                    else launched.getValue(m) >= 3 && pending.getValue(m) == 0
                if (first.isNotEmpty()) {
                    val other = if (first == x) b else x
                    if (first == pref || spent(pref) || now - firstAt >= 1500L) {
                        crown(first, got.getValue(first), other, got[other]); return got.getValue(first)
                    }
                } else if (spent(x) && spent(b)) return -1
                val f = cs.poll(150, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                val (m, d) = try { f.get() } catch (_: Throwable) { continue }
                pending[m] = pending.getValue(m) - 1
                if (d <= 0 || m in got) continue
                got[m] = d
                if (first.isEmpty()) { first = m; firstAt = System.currentTimeMillis() }
                // Тот, кого ждали, ответил вслед за соперником в пределах форы — он.
                else if (m == pref) { crown(pref, d, first, got[first]); return d }
            }
        } finally { pool.shutdownNow() }
    }

    // ГОРЯЧАЯ ПЕРЕСАДКА ЯДРА — TUN НЕ РВЁМ.
    //
    // Канал через победителя гонки замёрз, а сеть мимо туннеля жива. Второе
    // ядро в той же сети могло остаться живым: ТСПУ режет поток по почерку,
    // а почерк у Xray (нарезка, шейпер) и sing-box разный. Проверяем его и,
    // если отвечает, переводим селектор — приложения переподключаются, TUN и
    // защита остаются. Запаркованный Xray для этого поднимаем заново.
    private fun swapCore(why: String): Boolean {
        if (raceOrder == null || !running) return false
        val x = com.zen.blaster.core.ConfigBuilder.RACE_XRAY
        val b = com.zen.blaster.core.ConfigBuilder.RACE_BOX
        val cur = raceWinner.ifEmpty { return false }
        val other = if (cur == x) b else x
        if (other == x) {
            val xc = xrayConfig ?: return false
            if (!XrayEngine.running) {
                xrayParked = false
                if (!XrayEngine.respawn(this, xc) { m -> sayCore(m) }) {
                    xrayParked = true
                    return false
                }
            }
        }
        val budget = (5000 * com.zen.blaster.core.NetInfo.patience(this))
        val d = probeOnce(other, budget).let { if (it <= 0) probeOnce(other, budget) else it }
        if (d <= 0) {
            if (other == x) parkXray()
            return false
        }
        // Текущий мог ожить за это время — тогда пересаживаться незачем.
        if (probeOnce(cur, 2500) > 0) { if (other == x) parkXray(); return false }
        selectProxy(other)
        raceWinner = other
        if (other == b) parkXray()
        val p = com.zen.blaster.core.Prefs(this)
        if (attemptHost.isNotEmpty() && attemptPort > 0)
            p.rememberCoreWin(com.zen.blaster.core.NetInfo.carrierKey(this), "$attemptHost:$attemptPort",
                if (other == x) "xray" else "box")
        com.zen.blaster.core.Shaper.restore(p)?.let { com.zen.blaster.core.Shaper.drop(p) }
        say("🔀 ${why.replaceFirstChar { it.uppercase() }}: через ${coreName(cur)} — тишина, а ${coreName(other)} " +
            "отвечает за $d мс — перевёл трафик на него, TUN не рвал")
        com.zen.blaster.core.Blackbox.note("🔀 горячая пересадка ${coreName(cur)} → ${coreName(other)} ($d мс): $why · " +
            com.zen.blaster.core.NetInfo.line(this))
        Stats.ping.value = d
        return true
    }

    // ЗАМЕРЫ ВНАХЛЁСТ, А НЕ ПО ОЧЕРЕДИ.
    //
    // Журнал 04.11, Tele2, каскады Триллера: часть отдельных соединений
    // через вход виснет на все 15 с (ядро пишет «context deadline
    // exceeded»), соседние в ту же секунду проходят. Замеры шли по одному:
    // первый попадал в зависшее соединение и съедал 15 с, второй успевал
    // на 18,5 с — на волоске от срока «не отозвался за 20 с», а чаще не
    // успевал, и рабочую ноду бросали. Каждый замер ядра — своё
    // соединение, поэтому три с шагом в секунду: зависание одного больше
    // не решает судьбу ноды, засчитываем первый ответ.
    //
    // Возвращает первый удачный замер или -1; оставшиеся замеры гасим.
    private fun raceDelay(tag: String, gen: Int, targets: List<String>,
                          onLaunch: (Int) -> Unit = {}): Int {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(targets.size)
        try {
            val cs = java.util.concurrent.ExecutorCompletionService<Int>(pool)
            var launched = 0
            var finished = 0
            val t0 = System.currentTimeMillis()
            while (launched < targets.size || finished < launched) {
                if (!alive(gen)) return -1
                // Сервер уже сказал «не пущу» — ждать замеров незачем.
                if (refusal.isNotEmpty()) return -1
                if (launched < targets.size && System.currentTimeMillis() - t0 >= launched * 1000L) {
                    val target = targets[launched]
                    cs.submit(java.util.concurrent.Callable { probeDelay(tag, target) })
                    launched++
                    if (launched > 1) onLaunch(launched)
                }
                val f = cs.poll(250, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                finished++
                val d = try { f.get() } catch (_: Throwable) { -1 }
                if (d > 0) return d
            }
            return -1
        } finally { pool.shutdownNow() }
    }

    // Запрос имени через DNS-модуль ядра (clash_api /dns/query): два имени
    // внахлёст, первый ответ с адресами — время в мс, иначе -1.
    private fun tunnelDns(gen: Int, names: List<String>): Int {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(names.size)
        try {
            val cs = java.util.concurrent.ExecutorCompletionService<Int>(pool)
            names.forEach { name ->
                cs.submit(java.util.concurrent.Callable {
                    val t = System.currentTimeMillis()
                    try {
                        val r = com.zen.blaster.core.ClashApi.req("/dns/query?name=$name&type=A").build()
                        val body = probeClient(12_000).newCall(r).execute().use { it.body?.string().orEmpty() }
                        val ok = org.json.JSONObject(body).optJSONArray("Answer")?.length()?.let { it > 0 } == true
                        if (ok) (System.currentTimeMillis() - t).toInt().coerceAtLeast(1) else -1
                    } catch (_: Throwable) { -1 }
                })
            }
            repeat(names.size) {
                while (true) {
                    if (!alive(gen)) return -1
                    val f = cs.poll(250, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                    val d = try { f.get() } catch (_: Throwable) { -1 }
                    if (d > 0) return d
                    break
                }
            }
            return -1
        } finally { pool.shutdownNow() }
    }

    // Замер задержки до конкретного URL силами ядра (через туннель).
    private fun probeDelay(tag: String, target: String, maxBudgetMs: Long = 0L): Int = try {
        val enc = java.net.URLEncoder.encode(target, "UTF-8")
        // 8 секунд, а не 4: у XHTTP/gRPC первый запрос поднимает мультиплексную
        // сессию и на мобильной сети легко занимает больше пяти секунд —
        // с прежним лимитом рабочие ноды браковались как мёртвые.
        //
        // И столько же надо дать СЕБЕ. Здесь была тихая беда: ядру мы просили
        // восемь секунд, а общий клиент бросал вызов на шестой — то есть
        // цифра 8000 была мёртвой буквой, и всё, что честно отвечало дольше
        // шести секунд, записывалось в мёртвые ноды. В журнале это видно по
        // отсутствию: за весь день нет НИ ОДНОГО замера длиннее 5887 мс, хотя
        // сотовая связь регулярно выдаёт больше.
        val rawBudget = 8000L * com.zen.blaster.core.NetInfo.patience(this)
        val budget = if (maxBudgetMs > 0L) rawBudget.coerceAtMost(maxBudgetMs) else rawBudget
        val r = com.zen.blaster.core.ClashApi.req("/proxies/$tag/delay?url=$enc&timeout=$budget").build()
        val body = probeClient(budget).newCall(r).execute().use { it.body?.string().orEmpty() }
        org.json.JSONObject(body).optInt("delay", -1)
    } catch (_: Throwable) { -1 }

    // ---------------------------------------------------------- PlatformInterface
    // Контракт libbox 1.14.4 (26 методов). Сверка: javap -cp classes.jar
    // io.nekohasekai.libbox.PlatformInterface. SSH, Tailscale, мосты и
    // уведомления ядра нам не нужны — честно отказываем.

    // Создавался ли TUN в этой сессии (в режиме прокси — нет).
    @Volatile private var tunUsed = false

    override fun openTun(options: TunOptions): Int {
        tunUsed = true
        val b = Builder()
        b.setSession("ZEN NITRO")
        b.setMtu(options.getMTU())

        val v4 = options.getInet4Address()
        while (v4.hasNext()) { val p = v4.next(); b.addAddress(p.address(), p.prefix()) }
        val v6 = options.getInet6Address()
        while (v6.hasNext()) { val p = v6.next(); b.addAddress(p.address(), p.prefix()) }

        if (options.getAutoRoute()) {
            b.addRoute("0.0.0.0", 0)
            b.addRoute("::", 0)
            // В 1.14 адресов DNS у туннеля может быть несколько — отдаём все.
            try {
                val dns = options.getDNSServerAddress()
                while (dns.hasNext()) { val d = dns.next(); if (d.isNotEmpty()) b.addDnsServer(d) }
            } catch (_: Exception) {}
        }

        // Android VpnService.Builder запрещает сочетать addAllowedApplication и addDisallowedApplication.
        val inc = options.getIncludePackage()
        val requestedInclude = inc.hasNext()
        var hasAllowed = false
        while (inc.hasNext()) {
            try { b.addAllowedApplication(inc.next()); hasAllowed = true } catch (_: Exception) {}
        }
        check(!requestedInclude || hasAllowed) { "В списке VPN нет установленных приложений" }
        if (!hasAllowed) {
            val exc = options.getExcludePackage()
            while (exc.hasNext()) { try { b.addDisallowedApplication(exc.next()) } catch (_: Exception) {} }
        }

        // НЕ ЛИМИТНЫЙ, ЕСЛИ СЕТЬ ПОД НИМ НЕ ЛИМИТНАЯ (подсмотрено у INCY).
        //
        // С Android 10 любой VPN по умолчанию считается лимитным: под ним
        // Wi-Fi превращается для системы в «мобильный трафик» — Play и MIUI
        // откладывают обновления «до Wi-Fi», фоновые загрузки встают, а
        // «Экономия трафика» душит приложения. С false лимитность берётся
        // с настоящей сети: на Wi-Fi безлимит, на сотовой — лимит, как и было.
        if (Build.VERSION.SDK_INT >= 29) try { b.setMetered(false) } catch (_: Exception) {}
        b.setBlocking(false)
        // establish() бывает null на миг — пока система ещё отпускает прошлый
        // VPN (свой или чужой). INCY повторяет через секунду; один повтор и у нас,
        // иначе это записывалось ноде в провал, хотя нода ни при чём.
        val pfd = b.establish() ?: run { Thread.sleep(1000); b.establish() }
            ?: throw IllegalStateException("establish() null — нет разрешения VPN?")
        // Настоящий туннель заменил глухой — защита больше не «висит».
        synchronized(tunLock) {
            if (blackholeUp) {
                blackholeUp = false; blocked = false; Stats.blocked.value = false
                blackholeGen.incrementAndGet()
                say("🔓 Туннель поднят — трафик снова идёт")
            }
            try { tunFd?.close() } catch (_: Exception) {}
            tunFd = pfd
        }
        return pfd.fd
    }

    // Защита исходящего сокета ядра от зацикливания в туннеле.
    @Volatile private var lastProtectWarnAt = 0L
    override fun autoDetectInterfaceControl(fd: Int) {
        if (!protect(fd)) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastProtectWarnAt > 10_000L) {
                lastProtectWarnAt = now
                say("⚠️ protect($fd) вернул false — возможна петля сокета ядра")
            }
        }
    }
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true
    // useProcFS() убран из PlatformInterface в libbox 1.14.4 (сверка javap 31.10.2026).
    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun clearDNSCache() {}
    override fun sendNotification(notification: io.nekohasekai.libbox.Notification?) {}
    override fun cancelNotification(identifier: String?, typeID: Int) {}
    override fun readWIFIState(): WIFIState = WIFIState("", "")
    override fun registerMyInterface(name: String?) {}
    override fun startNeighborMonitor(listener: NeighborUpdateListener?) {}
    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) {}
    // Владельца соединения ядро 1.14 на Android спрашивает у КАЖДОГО
    // соединения, даже без правил по приложениям. Отказ исключением стоил
    // строки «failed to search process» в журнале на каждое соединение и
    // лишнего перехода через JNI. Правил по приложениям у нас нет (раздельное
    // туннелирование делает сам VpnService) — отвечаем «неизвестен» и всё.
    override fun findConnectionOwner(ipProtocol: Int, sourceAddress: String?, sourcePort: Int,
                                     destinationAddress: String?, destinationPort: Int): ConnectionOwner =
        ConnectionOwner().apply { userId = -1 }
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell() { throw UnsupportedOperationException("shell") }
    override fun openShellSession(user: PlatformUser?, command: String?, environ: StringIterator?,
                                  term: String?, rows: Int, cols: Int): ShellSession =
        throw UnsupportedOperationException("shell")
    override fun lookupUser(username: String?): PlatformUser = throw UnsupportedOperationException("ssh")
    override fun lookupSFTPServer(): String = throw UnsupportedOperationException("ssh")
    override fun readSystemSSHHostKey(): String = throw UnsupportedOperationException("ssh")
    override fun tailscaleHostname(): String = ""
    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions?): BridgeSession = throw UnsupportedOperationException("bridge")

    // СИСТЕМНЫЙ РЕЗОЛВЕР ДЛЯ ЯДРА («DNS: системный», ru-dns, DoH по имени).
    //
    // В 1.11 ядро ходило к резолверу оператора само. В 1.14 «local» на
    // Android обязано идти через приложение — иначе ядро ищет
    // /etc/resolv.conf, которого на телефоне нет, и имена не разрешаются.
    // Спрашиваем ФИЗИЧЕСКУЮ сеть, а не сеть по умолчанию: пока поднят
    // туннель, сеть по умолчанию для нас — он сам, и запрос ушёл бы по кругу.
    override fun localDNSTransport(): LocalDNSTransport = localDns

    // Перечисление сетевых интерфейсов для ядра.
    override fun getInterfaces(): NetworkInterfaceIterator {
        val list = ArrayList<io.nekohasekai.libbox.NetworkInterface>()
        // Что о каждом интерфейсе знает система: тип связи, DNS, платный ли.
        // Ядро 1.14 этим пользуется при выборе сети и для «local»-DNS.
        class Meta(val type: Int, val dns: List<String>, val metered: Boolean)
        val meta = HashMap<String, Meta>()
        try {
            @Suppress("DEPRECATION")
            for (n in cm.allNetworks) {
                val lp = cm.getLinkProperties(n) ?: continue
                val name = lp.interfaceName ?: continue
                val caps = cm.getNetworkCapabilities(n) ?: continue
                val type = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                    else -> Libbox.InterfaceTypeOther
                }
                meta[name] = Meta(type,
                    lp.dnsServers.mapNotNull { it.hostAddress?.substringBefore('%') },
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            }
        } catch (_: Exception) {}
        try {
            for (ni in java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp) continue
                val box = io.nekohasekai.libbox.NetworkInterface()
                box.name = ni.name
                box.index = ni.index
                box.setMTU(try { ni.mtu } catch (_: Exception) { 1500 })
                // Go парсит адреса через netip.ParsePrefix — нужен ИМЕННО CIDR
                // ("10.1.2.3/24"), причём без зоны IPv6 ("%rmnet_data0"),
                // иначе ядро паникует: ParsePrefix(...): no '/'.
                val addrs = ni.interfaceAddresses.mapNotNull { ia ->
                    val host = ia.address?.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                    val len = ia.networkPrefixLength.toInt()
                    if (len < 0) null else "$host/$len"
                }
                box.addresses = BoxCore.Strings(addrs)
                // Флаги в формате Go net.Flags — БЕЗ FlagUp(1) ядро считает
                // интерфейс нерабочим → "no available network interface".
                var flags = 0
                if (ni.isUp) flags = flags or 0x01            // FlagUp
                if (ni.supportsMulticast()) flags = flags or 0x10 // FlagMulticast
                if (ni.isLoopback) flags = flags or 0x04      // FlagLoopback
                if (ni.isPointToPoint) flags = flags or 0x08  // FlagPointToPoint
                if (ni.isUp) flags = flags or 0x20            // FlagRunning
                box.flags = flags
                val m = meta[ni.name]
                box.type = m?.type ?: Libbox.InterfaceTypeOther
                box.setDNSServer(BoxCore.Strings(m?.dns ?: emptyList()))
                box.metered = m?.metered ?: false
                list.add(box)
            }
        } catch (_: Exception) {}
        return NetIfaceList(list)
    }

    // Монитор дефолтной сети — сообщает ядру активный интерфейс.
    //
    // ГЛАВНОЕ: спрашивать систему про лучшую сеть БЕЗ VPN, а не про «сеть по
    // умолчанию» приложения. Пока туннель поднят, сеть по умолчанию для нас
    // самих — это наш же туннель (приложение исключено из него не всегда, а
    // только в связке с Xray или щитом). Раньше монитор видел tun0, пропускал
    // его — и больше НИЧЕГО ядру не сообщал. Стоило оператору перевесить
    // мобильный интерфейс (rmnet_data1 → rmnet_data2, у Tele2 и МТС это
    // будни на слабом сигнале), ядро продолжало звонить в исчезнувший:
    // «dial rmnet_data1: network is unreachable», «no available network
    // interface» — каждое соединение мимо, хотя сеть жива. В журнале за
    // 14.10.2026 таких строк сотни; со стороны — «интернета нет весь день».
    //
    // registerBestMatchingNetworkCallback (Android 12+) отдаёт ровно одну
    // сеть — ту, которую система сама выбрала бы для запроса «интернет, не
    // VPN», то есть настоящий физический канал, и сообщает о его смене. На
    // старых Android то же делает requestNetwork. Так устроено и в
    // официальном клиенте sing-box.
    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        if (listener == null) return
        closeDefaultInterfaceMonitor(null)
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        monitorHandler = h
        val cb = object : ConnectivityManager.NetworkCallback() {
            @Volatile var current: String = ""
            override fun onAvailable(network: Network) = report(network, cm.getLinkProperties(network))
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = report(network, lp)
            override fun onLost(network: Network) {
                // Сеть ушла — пусть ядро не держится за мёртвый интерфейс.
                if (currentNet == network || currentNet == null) {
                    current = ""
                    currentNet = null
                    try { setUnderlyingNetworks(null) } catch (_: Exception) {}
                    try { listener.updateDefaultInterface("", -1, false, false) } catch (_: Exception) {}
                }
            }
            @Volatile var currentNet: Network? = null
            @Volatile var lastNet: Network? = null
            @Volatile var lastAddrs: Set<String> = emptySet()
            private fun report(network: Network, lp: LinkProperties?) {
                val name = lp?.interfaceName ?: return
                if (name.startsWith("tun")) return          // это наш же туннель — не годится
                val idx = try { java.net.NetworkInterface.getByName(name)?.index ?: -1 } catch (_: Exception) { -1 }
                if (idx <= 0) return
                val addrs = try {
                    lp.linkAddresses.mapNotNull { it.address?.hostAddress }.toSet()
                } catch (_: Exception) { emptySet() }
                if (name != current && current.isNotEmpty())
                    com.zen.blaster.core.Blackbox.note("🔁 Физическая сеть сменилась: $current → $name — сообщил ядру")
                // Та же сеть по имени, но НОВАЯ сессия данных. Оператор
                // пересоздаёт сессию на том же rmnet_dataN с новым адресом
                // (15.10.2026 — десятки раз за день: NO_GPRS_CONTEXT,
                // EMM_DETACHED). Но если IP-адреса не изменились (HyperOS
                // перепривязал объект Network), соединения не рвём — иначе
                // летят живые HTTP/2 DoH и стримы.
                val sameIp = addrs.isNotEmpty() && lastAddrs.isNotEmpty() && addrs == lastAddrs
                val renewed = currentNet != null && currentNet != network && name == current && !sameIp
                // ПЕРЕХОД LTE ↔ Wi-Fi — ТОЖЕ СБРОС (если старая сеть умерла или IP сменился).
                val switched = currentNet != network && lastNet != null && lastNet != network && !sameIp
                val prev = lastNet
                currentNet = network
                lastNet = network
                if (addrs.isNotEmpty()) lastAddrs = addrs
                current = name
                try { listener.updateDefaultInterface(name, idx, false, false) } catch (_: Exception) {}
                // И системе — по какой сети на самом деле идёт туннель. Без
                // этого Android считает VPN отдельной сетью неизвестного рода:
                // не видит Wi-Fi под ним и не знает, лимитный ли канал.
                try { setUnderlyingNetworks(arrayOf(network)) } catch (_: Exception) {}
                if (renewed) {
                    boxService?.resetNetwork()
                    com.zen.blaster.core.Blackbox.note("♻️ Новая сессия данных на $name — сбросил соединения ядра")
                } else if (switched && alive(prev)) {
                    // СТАРАЯ СЕТЬ ЖИВА — СОЕДИНЕНИЯ НЕ РВЁМ (06.12.2026).
                    //
                    // Журнал 01–06.12, Xiaomi: каждые ~20 минут лучшая сеть на
                    // секунду уходит на wlan1 (вторая Wi-Fi-связь HyperOS) и
                    // обратно на wlan0 — 49 сбросов «Сеть сменилась». Обе сети
                    // при этом живы, а сброс рвал ВСЕ соединения: Telegram
                    // висел на «Обновлении», YouTube вставал. Соединения через
                    // живую сеть рабочие — новые пойдут по новой, старые
                    // доживут. Сбрасываем, только если старая сеть умрёт в
                    // ближайшую минуту (тогда её соединения повисли бы до
                    // таймаута — ради этого сброс и делался, журнал 3.6).
                    com.zen.blaster.core.Blackbox.note("🔁 Сеть $name, прежняя ещё жива — соединения не рву, слежу минуту")
                    watchOld(prev!!, network, System.currentTimeMillis())
                } else if (switched) {
                    boxService?.resetNetwork()
                    com.zen.blaster.core.Blackbox.note("♻️ Сеть сменилась ($name) — сбросил соединения ядра")
                }
            }
            private fun alive(n: Network?): Boolean = n != null && try {
                cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                    cm.getLinkProperties(n) != null
            } catch (_: Exception) { false }
            // Раз в 5 с: вернулись на старую — отбой; старая умерла — сброс;
            // минута прошла, а старая жива — её соединения и так работают.
            private fun watchOld(old: Network, now: Network, since: Long) {
                h.postDelayed({
                    when {
                        lastNet == old -> {}
                        lastNet != now -> {}                       // уже другая смена — следит её проверка
                        !alive(old) -> {
                            boxService?.resetNetwork()
                            com.zen.blaster.core.Blackbox.note("♻️ Прежняя сеть пропала — сбросил её соединения")
                        }
                        System.currentTimeMillis() - since < 60_000L -> watchOld(old, now, since)
                    }
                }, 5_000L)
            }
        }
        netCallback = cb
        val req = android.net.NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 31) cm.registerBestMatchingNetworkCallback(req, cb, h)
            else cm.registerNetworkCallback(req, cb, h)
            // Первый отчёт — сразу, не дожидаясь системы: ядро стартует
            // прямо сейчас, и без интерфейса его первые соединения пропадут.
            com.zen.blaster.core.Resolver.physical()?.let { n -> cb.onAvailable(n) }
        } catch (_: Exception) {
            try { cm.registerDefaultNetworkCallback(cb); cm.activeNetwork?.let { n -> cb.onAvailable(n) } }
            catch (_: Exception) {}
        }
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        monitorHandler?.removeCallbacksAndMessages(null)
        monitorHandler = null
        netCallback?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {} }
        netCallback = null
    }

    // Итераторы для контракта libbox.
    private class NetIfaceList(private val items: List<io.nekohasekai.libbox.NetworkInterface>) : NetworkInterfaceIterator {
        private var i = 0
        override fun hasNext() = i < items.size
        override fun next(): io.nekohasekai.libbox.NetworkInterface = items[i++]
    }

    // ---------------------------------------------------------- уведомление

    // Уведомление в шторке: сервер + режим, скорость ↓/↑, пинг, время сессии.
    @Volatile private var channelReady = false

    // WAKELOCK, пока туннель работает (см. Prefs.holdAwake): HyperOS иначе
    // усыпляет процесс, и туннель «замирает» в кармане.
    private val wakeLock = Any()
    private var wake: android.os.PowerManager.WakeLock? = null
    private fun holdAwake() {
        if (!com.zen.blaster.core.Prefs(this).holdAwake) return
        synchronized(wakeLock) {
            if (wake?.isHeld == true) return
            try {
                wake = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "ZenNitro:tunnel")
                    .apply { setReferenceCounted(false); acquire(12 * 60 * 60_000L) }
                com.zen.blaster.core.Blackbox.note("🔋 держу телефон бодрствующим, пока работает туннель")
            } catch (_: Throwable) {}
        }
    }
    private fun releaseAwake() {
        synchronized(wakeLock) {
            try { wake?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
            wake = null
        }
    }

    // Работает ли туннель прямо сейчас (канал проверен и не сорвался).
    private var up: Boolean
        get() = verifiedUp
        set(v) { verifiedUp = v }

    // Что сказать в шторке одной строкой.
    private fun shadeLine(): String {
        val st = Stats.stage.value
        return when {
            blocked && !up -> "🔒 Трафик закрыт — восстанавливаю туннель"
            st.startsWith("Нет сети") -> "Нет сети — жду"
            st.startsWith("Канал молчит") -> "Канал молчит — восстанавливаю"
            st.startsWith("Оператор режет UDP") -> "📵 Оператор режет UDP к ноде — нужна TCP-нода"
            st.startsWith("Оператор режет адрес") -> "⛔ Оператор режет адрес ноды — нужна другая нода"
            st.startsWith("Переподключаюсь") -> st
            st.startsWith("Нода не принимает") -> st
            !up -> if (st.isNotEmpty() && st != "Готово") "Подключаюсь · $st" else "Подключаюсь…"
            else -> "Подключено"
        }
    }

    // ШТОРКА ДОЛЖНА СОВПАДАТЬ С ТЕМ, ЧТО ПОДКЛЮЧЕНО.
    //
    // Уведомление обновлялось только из цикла замеров — а он стоит, пока
    // туннель поднимается, переподключается или сторож переходит на другую
    // ноду. В шторке висели старая нода и старые скорости. Теперь: сменилась
    // нода, стадия или «работает/нет» — уведомление и плитка быстрых настроек
    // перерисовываются сразу (проверка раз в 0,4 с, без сети и без ядра).
    @Volatile private var shadeWatching = false
    private fun watchShade() {
        if (shadeWatching) return
        shadeWatching = true
        kotlin.concurrent.thread(name = "zen-shade", isDaemon = true) {
            var last = ""
            try {
                while (active) {
                    val node = Stats.server.value
                    val line = shadeLine()
                    val key = "$node|$line|${Stats.mode.value}"
                    if (key != last) {
                        last = key
                        shadeNode = node; shadeState = line
                        try {
                            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                                .notify(NOTIF_ID, notif(null))
                            lastNotifKey = ""
                        } catch (_: Throwable) {}
                        pokeTile()
                    }
                    Thread.sleep(400)
                }
            } finally { shadeWatching = false }
        }
    }

    private fun pokeTile() {
        try {
            android.service.quicksettings.TileService.requestListeningState(this,
                android.content.ComponentName(this, ZenTileService::class.java))
        } catch (_: Throwable) {}
    }

    private fun notif(overrideText: String?): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !channelReady) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "VPN", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                }
            )
            channelReady = true
        }
        // SINGLE_TOP + CLEAR_TOP: тап по уведомлению должен вернуть уже открытое
        // окно, а не создать второе — иначе экран стартует с нуля и показывает
        // «Подключиться» при работающем туннеле.
        val pi = android.app.PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE)

        // Кнопка «Отключить» прямо из шторки.
        val stopPi = android.app.PendingIntent.getService(this, 1,
            Intent(this, ZenVpnService::class.java).apply { action = ACTION_STOP },
            android.app.PendingIntent.FLAG_IMMUTABLE)

        // Кнопка «Метка» — она же мост к тому, кто будет разбирать журнал.
        //
        // Странность видна В МОМЕНТ, когда она случилась, и именно тогда до
        // приложения обычно не добраться: тестируют на ходу, экран занят
        // чем-то другим, а «сейчас отвалилось» через час уже не найти среди
        // сотен строк. Из шторки — два касания, не отрываясь от того, что
        // делаешь.
        val markPi = android.app.PendingIntent.getService(this, 2,
            Intent(this, ZenVpnService::class.java).apply { action = ACTION_MARK },
            android.app.PendingIntent.FLAG_IMMUTABLE)

        val srv = Stats.server.value.ifEmpty { "ZEN NITRO" }
        val pingTxt = if (Stats.shownPing.value > 0) "${Stats.shownPing.value} мс" else "—"
        val state = shadeLine()
        // Скорости — только когда туннель правда работает. Во время подъёма,
        // переподключения или без сети здесь висели старые цифры старой ноды,
        // и шторка врала «всё хорошо».
        val text = overrideText ?: if (state != "Подключено") state else buildString {
            append("↓ ").append(Stats.fmtSpeed(Stats.down.value))
            append("   ↑ ").append(Stats.fmtSpeed(Stats.up.value))
            append("   •   ").append(pingTxt)
        }
        val sub = if (overrideText != null || state != "Подключено") Stats.mode.value
                  else "${Stats.mode.value} · ${Stats.fmtDuration()}"

        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(srv)
            .setContentText(text)
            .setSubText(sub)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Отключить", stopPi)
            .addAction(0, "Метка", markPi)
            .build()
    }

    @Volatile private var lastNotifKey = ""
    @Volatile private var lastNotifAt = 0L

    // Перерисовываем уведомление ТОЛЬКО когда изменилось что-то значимое.
    //
    // Защита «обновлять при изменении» тут уже стояла, но не работала: в ключ
    // входила Stats.fmtDuration() — время подключения, которое тикает КАЖДУЮ
    // секунду. Ключ поэтому отличался всегда, и MIUI по-прежнему пересобирал
    // карточку раз в секунду. Отсюда подвисания шторки, мигание и пустые
    // карточки. Длительность из ключа убрана: она всё равно обновится вместе
    // со следующим изменением скорости или пинга.
    //
    // Второй слой — ограничение частоты: не чаще раза в 2 секунды. Скорость
    // скачет постоянно, и без этого ключ менялся бы почти каждую секунду.
    private fun updateNotif(text: String?) {
        try {
            // Скорости огрубляем до 8 КБ, пинг — до 25 мс: рябь в младших
            // разрядах не должна дёргать шторку.
            val key = text ?: "${Stats.server.value}|${Stats.mode.value}|" +
                "${Stats.down.value / 8192}|${Stats.up.value / 8192}|${Stats.shownPing.value}"
            val now = System.currentTimeMillis()
            val forced = text != null                     // явный текст — показываем сразу
            if (!forced && key == lastNotifKey) return
            if (!forced && now - lastNotifAt < 2000) return
            lastNotifKey = key
            lastNotifAt = now
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIF_ID, notif(text))
        } catch (_: Throwable) {}
    }
}
