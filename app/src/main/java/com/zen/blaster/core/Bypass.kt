package com.zen.blaster.core

import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

// ============================================================================
//  СОКЕТ МИМО НАШЕГО ЖЕ ТУННЕЛЯ.
//
//  Пинги нод, проверка линии, выбор запасной ноды, скачивание обновления —
//  всё это обязано идти по настоящей сети оператора, а не через туннель.
//  Раньше для этого сокет привязывали к физической сети (Network.bindSocket).
//
//  Работало это только тогда, когда приложение само выведено из туннеля, —
//  а выведено оно лишь при Xray и DPI-щите. На чистом sing-box (Hysteria2,
//  TUIC и т. п.) приложение сидит ВНУТРИ своего туннеля, и Android такую
//  привязку запрещает: «Binding socket to network failed: EPERM». Журнал
//  09.11.2026: в 07:56 «замер задержки: отвечают 0 из 134» — ни одна нода
//  не «ответила», хотя все были живы; проверка линии писала «TCP тишина 1 мс,
//  сеть сама не работает» и жгла живые ноды в конец каскада; обновление «не
//  качалось, пока не выключишь VPN».
//
//  Правильно — как делает само ядро: VpnService.protect(). Владелец VPN
//  вправе вывести из туннеля любой свой сокет. Нет туннеля — привязываем к
//  физической сети, как раньше.
// ============================================================================
object Bypass {

    // Чем защищать: служба VPN кладёт сюда свой protect(), пока жива.
    @Volatile var protector: ((Socket) -> Boolean)? = null
    @Volatile var protectorUdp: ((DatagramSocket) -> Boolean)? = null

    // Сеть, которой выходить мимо туннеля вместо protect(), — NetCheck
    // поймал, что protect() шёл не той сетью (5G↔LTE, двойной Wi-Fi).
    // Помним 3 минуты: дальше сеть могла смениться снова.
    @Volatile private var prefer: android.net.Network? = null
    @Volatile private var preferUntil = 0L
    @Volatile var preferIface = ""

    fun preferFor(n: android.net.Network, iface: String) {
        prefer = n; preferIface = iface; preferUntil = System.currentTimeMillis() + 180_000L
        Blackbox.note("🧭 выход мимо туннеля: protect() молчал, а $iface возит — 3 мин иду привязкой к $iface")
    }

    @Volatile private var lastWarnAt = 0L

    private fun warnUnprotected(kind: String) {
        val now = System.currentTimeMillis()
        if (now - lastWarnAt > 15_000L) {
            lastWarnAt = now
            android.util.Log.w("ZenBypass", "$kind-сокет не удалось вывести из туннеля (protect/bindSocket отказали)")
        }
    }

    // Вывести TCP-сокет из туннеля. Сокет ещё не соединён.
    fun arm(s: Socket): Socket {
        // Дескриптора у нового Socket() ещё нет — любой запрос свойства его
        // заводит (так делает и сам Network.bindSocket).
        try { s.reuseAddress } catch (_: Exception) {}
        val pn = prefer
        if (pn != null && System.currentTimeMillis() < preferUntil &&
            (try { pn.bindSocket(s); true } catch (_: Throwable) { false })) return s
        val prot = protector
        if (prot != null && (try { prot(s) } catch (_: Throwable) { false })) return s
        val bound = Resolver.physical()?.let { n -> try { n.bindSocket(s); true } catch (_: Throwable) { false } } ?: false
        if (prot != null && !bound) warnUnprotected("TCP")
        return s
    }

    fun socket(): Socket = arm(Socket())

    fun datagram(): DatagramSocket {
        val d = DatagramSocket()
        val pn = prefer
        if (pn != null && System.currentTimeMillis() < preferUntil &&
            (try { pn.bindSocket(d); true } catch (_: Throwable) { false })) return d
        val prot = protectorUdp
        if (prot != null && (try { prot(d) } catch (_: Throwable) { false })) return d
        val bound = Resolver.physical()?.let { n -> try { n.bindSocket(d); true } catch (_: Throwable) { false } } ?: false
        if (prot != null && !bound) warnUnprotected("UDP")
        return d
    }

    private inline fun openConnected(block: Socket.() -> Unit): Socket {
        val s = socket()
        return try {
            s.block()
            s
        } catch (t: Throwable) {
            try { s.close() } catch (_: Throwable) {}
            throw t
        }
    }

    // Для OkHttp: он берёт несоединённый сокет и соединяет сам.
    val factory: SocketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = socket()
        override fun createSocket(host: String, port: Int): Socket =
            openConnected { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket =
            openConnected { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: InetAddress, port: Int): Socket =
            openConnected { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket =
            openConnected { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port)) }
    }

    // Готовый клиент мимо туннеля (на базе своего, если он есть).
    fun http(base: okhttp3.OkHttpClient? = null, timeoutMs: Long = 4000): okhttp3.OkHttpClient =
        (base?.newBuilder() ?: okhttp3.OkHttpClient.Builder()
            .connectTimeout(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS))
            .socketFactory(factory).dns(dns).proxy(java.net.Proxy.NO_PROXY).build()

    // Имя — шифрованным DNS (он сам ходит мимо туннеля); не вышло — DNS
    // физической сети. Системный DNS у приложения внутри туннеля ушёл бы в
    // туннель.
    val dns: okhttp3.Dns = object : okhttp3.Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (Resolver.isIpLiteral(hostname)) return listOf(InetAddress.getByName(hostname))
            Resolver.resolve(hostname)?.let { return listOf(InetAddress.getByName(it)) }
            Resolver.physical()?.let { n -> try { return n.getAllByName(hostname).toList() } catch (_: Exception) {} }
            return okhttp3.Dns.SYSTEM.lookup(hostname)
        }
    }
}
