package com.zen.blaster.core

// ============================================================================
//  РАЗБОР ОШИБОК ЯДРА ПО БАЙТАМ, 22.11.2026.
//
//  Ошибки ядра («dial tcp 91.243.86.203:8461: connect: connection refused»,
//  «i/o timeout», «reset by peer», «network is unreachable», «broken pipe»)
//  раньше только копились счётчиком в следе ядра (CoreTrail) — и в журнале
//  15–22.11 их 300+ без единого разбора: «почему refused — сервер или ТСПУ?»
//  оставалось без ответа.
//
//  Теперь новая беда с адресом сразу получает свой разбор, мимо туннеля:
//   • чужой адрес — TCP SYN на тот же ip:port (SYN-ACK / RST / тишина и за
//     сколько мс), рядом контроль ya.ru:443 — по времени видно, откуда RST:
//     с дистанции сервера или «слишком быстро» (подделан рядом — оператор/ТСПУ);
//     ответил SYN-ACK — приветствие TLS с hex-дампом, что ушло и что пришло;
//   • 127.0.0.1 — наш Xray: приветствие SOCKS5 с дампом, жив ли процесс, не
//     перезапускался ли (respawn) в эту секунду;
//   • ошибки без адреса — объяснение, что это значит именно у нас.
//  Не чаще раза в 10 мин на одну пару «адрес + беда», не больше 20 в час, по
//  одному разбору за раз. Блок — в журнал, машинная строка #AUTOPSY.
// ============================================================================
object CoreAutopsy {

    @Volatile var enabled = true
    private val seen = HashMap<String, Long>()
    private val hour = ArrayDeque<Long>()
    @Volatile private var busy = false

    private val DIAL = Regex("dial (tcp|udp) \\[?([0-9a-fA-F.:]+?)]?:(\\d+)")
    private val ARROW = Regex("(tcp|udp) \\[?[0-9a-fA-F.:]*]?:\\d+->\\[?([0-9a-fA-F.:]+?)]?:(\\d+)")

    // Вид беды по тексту ядра.
    fun kind(t: String): String? = when {
        Regex("(?i)connection refused").containsMatchIn(t) -> "refused"
        Regex("(?i)i/o timeout|timed out|deadline exceeded").containsMatchIn(t) -> "timeout"
        Regex("(?i)reset by peer|connection reset").containsMatchIn(t) -> "reset"
        Regex("(?i)network is unreachable|no route to host").containsMatchIn(t) -> "unreachable"
        Regex("(?i)broken pipe").containsMatchIn(t) -> "pipe"
        Regex("(?i)\\bEOF\\b").containsMatchIn(t) -> "eof"
        Regex("(?i)reality verification|certificate|x509").containsMatchIn(t) -> "cert"
        else -> null
    }

    // Строка ядра — из CoreTrail.feed (уже очищенная). Дёшево: решаем и уходим.
    fun onError(text: String) {
        if (!enabled) return
        val k = kind(text) ?: return
        // «report handshake success» — не сеть, а приложение на телефоне.
        val local = text.contains("report handshake success")
        val m = DIAL.find(text) ?: ARROW.find(text)
        val ip = m?.groupValues?.get(2).orEmpty()
        val port = m?.groupValues?.get(3)?.toIntOrNull() ?: 0
        val key = if (local) "app:$k" else if (ip.isEmpty()) "noaddr:$k:" + text.replace(Regex("\\d+"), "#").take(60)
                  else "$ip:$port:$k"
        val now = System.currentTimeMillis()
        synchronized(this) {
            if ((seen[key] ?: 0L) > now - 600_000L || busy) return
            while (hour.isNotEmpty() && now - hour.first() > 3_600_000L) hour.removeFirst()
            if (hour.size >= 20) return
            seen[key] = now; hour.addLast(now); busy = true
        }
        Thread({
            try { autopsy(text, k, ip, port, local) } catch (_: Throwable) {} finally { busy = false }
        }, "zen-autopsy").apply { isDaemon = true; start() }
    }

    private fun says(k: String) = when (k) {
        "refused" -> "на наш SYN ответили RST: порт закрыт, либо сброс подделан по пути"
        "timeout" -> "на SYN или данные — тишина: пакеты съедены (дроп) или сервер не успел"
        "reset" -> "уже открытое соединение сбросили (RST посреди потока)"
        "unreachable" -> "у телефона в эту секунду не было маршрута: сеть пропала или менялась"
        "pipe" -> "писали в соединение, которое другой конец уже закрыл"
        "eof" -> "другой конец закрыл соединение раньше ответа"
        "cert" -> "сервер показал не тот сертификат / Reality не сошлась"
        else -> ""
    }

    private fun autopsy(text: String, k: String, ip: String, port: Int, local: Boolean) {
        val out = mutableListOf<String>()
        val d = LinkedHashMap<String, String>()
        out += "🔬 разбор ошибки ядра: «${text.take(150)}»"
        out += "   это значит: ${says(k)}"
        d["err"] = k
        val verdict: String
        when {
            local -> {
                d["ep"] = "app"
                verdict = "Это не сеть: приложение на телефоне бросило соединение раньше, чем ядро дозвонилось " +
                    "до сайта (TUN отвечает приложению только после дозвона). Дозвон шёл дольше, чем приложение ждёт — " +
                    "смотри дозвоны до сервера в следе ядра"
            }
            ip.isEmpty() -> {
                d["ep"] = "-"
                verdict = "Адреса в строке нет — разбирать линию не к чему; " +
                    (if (k == "unreachable") "в журнале рядом должна быть смена сети" else "смотри соседние строки ядра")
            }
            ip == "127.0.0.1" || ip == "::1" -> verdict = loopback(port, k, out, d)
            else -> verdict = remote(ip, port, k, out, d)
        }
        out += "   #AUTOPSY " + d.entries.joinToString(" ") { "${it.key}=${it.value.replace(' ', '_')}" }
        out += "   ⇒ $verdict"
        out.forEach { Blackbox.note(it) }
    }

    // Наш Xray: SOCKS5 «какие способы входа?» — 05 02 00 02, ответ 05 xx.
    private fun loopback(port: Int, k: String, out: MutableList<String>, d: MutableMap<String, String>): String {
        d["ep"] = "127.0.0.1:$port"
        val ours = port == XrayEngine.port
        out += "   1 127.0.0.1:$port — " + (if (ours) "это SOCKS нашего Xray" else "локальный порт (не Xray: у Xray сейчас ${XrayEngine.port})")
        out += "   2 Xray: процесс ${if (XrayEngine.running) "жив" else "НЕ жив"}" +
            (if (XrayEngine.respawning) ", прямо сейчас перезапускается" else "") +
            (if (XrayEngine.lastError.isNotEmpty()) " · последняя ошибка: ${XrayEngine.lastError.take(80)}" else "")
        d["xray"] = if (XrayEngine.running) "alive" else "dead"
        val code = LineProbe.exchangeFor("127.0.0.1", port, byteArrayOf(5, 2, 0, 2),
            "SOCKS5 приветствие", out, "   3 SOCKS")
        d["socks"] = code
        return when {
            !ours -> "Порт $port уже не наш Xray — ядро стучалось в старый порт после перезапуска Xray (sing-box ещё со старым конфигом)"
            code.startsWith("junk05") -> "Xray отвечает SOCKS5 как положено — ошибка была на миг перезапуска (respawn) и прошла"
            !XrayEngine.running -> "Xray упал — sing-box стучится в пустой порт. Сторож поднимет Xray заново"
            else -> "Xray жив, но SOCKS не отвечает как надо ($code) — Xray завис; поможет перезапуск Xray"
        }
    }

    private fun remote(ip: String, port: Int, k: String, out: MutableList<String>, d: MutableMap<String, String>): String {
        d["ep"] = "$ip:$port"
        val (ms, e) = LineProbe.synFor(ip, port)
        val syn = if (e == null) "SYN-ACK" else Hex.errno(e)
        out += "   1 TCP SYN → $ip:$port мимо туннеля: $syn за $ms мс"
        d["syn"] = "$syn:$ms"
        val (cms, ce) = LineProbe.synFor(Resolver.resolve("ya.ru") ?: "5.255.255.242", 443)
        out += "   2 контроль ya.ru:443: ${if (ce == null) "SYN-ACK" else Hex.errno(ce)} за $cms мс"
        d["ctl"] = (if (ce == null) "ok" else Hex.errno(ce)) + ":$cms"
        out += "   3 сети: ${Resolver.app?.let { NetCheck.netsLine(it) } ?: "?"}"
        if (e == null) {
            // Сервер отвечает: приветствие TLS с именем ноды, если это она.
            val sni = nodeSni(ip)
            if (port != 80 && sni.isNotEmpty()) {
                val (ok, code, v) = LineProbe.helloFor(ip, port, sni, out, "   4 TLS")
                d["tls"] = code
                return if (ok) "Сейчас $ip:$port отвечает и на SYN, и на приветствие TLS — ошибка была мгновенной (провал сети, пересадка). Линия чистая"
                       else "SYN проходит, а приветствие — нет: $v"
            }
            return "Сейчас $ip:$port отвечает на SYN за $ms мс — ошибка была мгновенной (провал сети, пересадка, перегруз сервера)"
        }
        val en = Hex.errno(e)
        return when {
            ce != null -> "Молчит и контроль ya.ru — в эту секунду не возит сама сеть, к серверу претензий нет"
            en == "ECONNREFUSED" && ms * 3 < cms.coerceAtLeast(1) && ms < 15 ->
                "RST пришёл за $ms мс — втрое быстрее, чем живой ya.ru ($cms мс): сброс подделан рядом (оператор/ТСПУ), до сервера SYN не дошёл"
            en == "ECONNREFUSED" ->
                "RST за $ms мс (ya.ru — $cms мс): порт $port на сервере закрыт или сервис на нём лежит — это у провайдера ноды"
            en == "ETIMEDOUT" ->
                "SYN до $ip:$port без ответа, а ya.ru жив за $cms мс — адрес режут (дроп по IP/порту) или сервер выключен"
            else -> "До $ip:$port: $en за $ms мс при живом ya.ru ($cms мс)"
        }
    }

    // Имя для приветствия: если адрес — нашей текущей ноды, её SNI.
    @Volatile var nodeHost = ""
    @Volatile var nodeSniName = ""
    private fun nodeSni(ip: String): String =
        if (nodeHost.isNotEmpty() && (ip == nodeHost || Resolver.resolve(nodeHost) == ip)) nodeSniName.ifEmpty { nodeHost } else ""
}
