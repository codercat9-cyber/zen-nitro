package com.zen.trap

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

// ============================================================================
//  Пробы «Охотника» — одна проба = один исход. Все идут мимо туннеля (Zen
//  исключает com.zen.trap из VPN), то есть видят сеть оператора и ТСПУ как есть.
//
//  Исходы:
//   OK     — ответил сам сервер (ServerHello, TLS-алерт, ответ DNS/QUIC);
//   RST    — соединение сброшено: на TCP после приветствия это почерк руки ТСПУ;
//   SILENT — тишина (пакеты съедены — дроп);
//   FREEZE — данные шли и встали (известная «заморозка» ТСПУ на ~16 КБ);
//   FAIL   — не смогли даже начать (нет адреса, нет сети).
// ============================================================================
object Probes {

    enum class Out { OK, RST, SILENT, FREEZE, FAIL }

    data class Res(val out: Out, val ms: Long, val note: String = "")

    // TLS-приветствие с нужным именем (как в Zen LineProbe): лёгкое, ~230 Б.
    fun clientHello(sni: String): ByteArray {
        val rnd = java.security.SecureRandom()
        fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
        fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }
        val ext = ByteArrayOutputStream()
        fun extension(type: Int, body: ByteArray) { ext.write(u16(type)); ext.write(u16(body.size)); ext.write(body) }
        val host = sni.toByteArray()
        extension(0x0000, u16(host.size + 3) + byteArrayOf(0) + u16(host.size) + host)
        extension(0x000a, u16(4) + u16(0x001d) + u16(0x0017))
        val sig = intArrayOf(0x0403, 0x0804, 0x0401, 0x0503, 0x0805, 0x0501, 0x0806, 0x0601)
        extension(0x000d, u16(sig.size * 2) + sig.flatMap { u16(it).toList() }.toByteArray())
        val alpn = byteArrayOf(2) + "h2".toByteArray() + byteArrayOf(8) + "http/1.1".toByteArray()
        extension(0x0010, u16(alpn.size) + alpn)
        extension(0x002b, byteArrayOf(4) + u16(0x0304) + u16(0x0303))
        extension(0x002d, byteArrayOf(1, 1))
        extension(0x0033, u16(36) + u16(0x001d) + u16(32) + random(32))
        val ciphers = intArrayOf(0x1301, 0x1302, 0x1303, 0xc02b, 0xc02f, 0xc02c, 0xc030, 0xcca9, 0xcca8)
        val body = ByteArrayOutputStream().apply {
            write(u16(0x0303)); write(random(32)); write(32); write(random(32))
            write(u16(ciphers.size * 2)); ciphers.forEach { write(u16(it)) }
            write(1); write(0)
            val e = ext.toByteArray(); write(u16(e.size)); write(e)
        }.toByteArray()
        val hs = byteArrayOf(1, 0, (body.size shr 8).toByte(), body.size.toByte()) + body
        return byteArrayOf(0x16, 0x03, 0x01) + u16(hs.size) + hs
    }

    fun resolve(host: String): InetAddress? = try { InetAddress.getByName(host) } catch (_: Throwable) { null }

    // TCP до ip:443 и приветствие с именем sni: что вернулось.
    fun tlsHello(ip: InetAddress, sni: String, timeoutMs: Int = 6000): Res {
        val t0 = System.currentTimeMillis()
        return Socket().use { s ->
            try {
                s.connect(InetSocketAddress(ip, 443), timeoutMs)
            } catch (e: Throwable) {
                val m = e.message.orEmpty()
                return@use if (m.contains("ECONNREFUSED") || m.contains("refused") || m.contains("reset"))
                    Res(Out.RST, ms(t0), "SYN → сброс") else Res(Out.SILENT, ms(t0), "SYN без ответа")
            }
            try {
                s.soTimeout = timeoutMs
                s.getOutputStream().write(clientHello(sni)); s.getOutputStream().flush()
                val buf = ByteArray(16)
                val n = s.getInputStream().read(buf)
                when {
                    n <= 0 -> Res(Out.RST, ms(t0), "закрыли без ответа")
                    buf[0] == 0x16.toByte() -> Res(Out.OK, ms(t0), "ServerHello")
                    buf[0] == 0x15.toByte() -> Res(Out.OK, ms(t0), "TLS-алерт сервера")
                    else -> Res(Out.OK, ms(t0), "ответ 0x%02x".format(buf[0]))
                }
            } catch (_: java.net.SocketTimeoutException) {
                Res(Out.SILENT, ms(t0), "тишина после приветствия")
            } catch (e: Throwable) {
                val m = e.message.orEmpty()
                if (m.contains("reset") || m.contains("ECONNRESET")) Res(Out.RST, ms(t0), "сброс после приветствия")
                else Res(Out.FAIL, ms(t0), e.javaClass.simpleName)
            }
        }
    }

    // QUIC «какая версия?» (1200 Б) на ip:443 — сервер отвечает Version Negotiation.
    fun quic(ip: InetAddress, timeoutMs: Int = 3000): Res {
        val t0 = System.currentTimeMillis()
        val rnd = java.security.SecureRandom()
        val pkt = ByteArray(1200).also { rnd.nextBytes(it) }
        pkt[0] = (0xC0 or (pkt[0].toInt() and 0x0F)).toByte()
        pkt[1] = 0x1a; pkt[2] = 0x2a; pkt[3] = 0x3a; pkt[4] = 0x4a   // версия-«смазка»: сервер обязан ответить VN
        pkt[5] = 8
        return try {
            DatagramSocket().use { d ->
                d.soTimeout = timeoutMs
                d.connect(ip, 443)
                repeat(2) { d.send(DatagramPacket(pkt, pkt.size)) }
                val buf = ByteArray(1500)
                d.receive(DatagramPacket(buf, buf.size))
                Res(Out.OK, ms(t0), "ответ QUIC")
            }
        } catch (_: java.net.SocketTimeoutException) { Res(Out.SILENT, ms(t0), "UDP без ответа")
        } catch (e: Throwable) { Res(Out.FAIL, ms(t0), e.javaClass.simpleName) }
    }

    // DNS-запрос A по UDP к серверу dns: адреса из ответа и не пришёл ли
    // второй, «лишний» ответ (подложенный ответ приходит раньше настоящего).
    fun dnsA(dns: InetAddress, name: String, timeoutMs: Int = 3000): Pair<Res, List<String>> {
        val t0 = System.currentTimeMillis()
        val id = (System.nanoTime() and 0xffff).toInt()
        val q = ByteArrayOutputStream().apply {
            write(id shr 8); write(id and 0xff); write(1); write(0); write(0); write(1)
            repeat(6) { write(0) }
            name.split('.').forEach { write(it.length); write(it.toByteArray()) }
            write(0); write(0); write(1); write(0); write(1)
        }.toByteArray()
        return try {
            DatagramSocket().use { d ->
                d.soTimeout = timeoutMs
                d.send(DatagramPacket(q, q.size, dns, 53))
                val buf = ByteArray(1500); val p = DatagramPacket(buf, buf.size)
                d.receive(p)
                val ips = parseA(buf, p.length, expectedTxId = id)
                // Второй ответ на тот же запрос за 1 с — признак подлога.
                var twice = false
                try { d.soTimeout = 1000; d.receive(DatagramPacket(ByteArray(1500), 1500)); twice = true } catch (_: Throwable) {}
                Res(Out.OK, ms(t0), if (twice) "ДВА ответа на один запрос" else "") to ips
            }
        } catch (_: java.net.SocketTimeoutException) { Res(Out.SILENT, ms(t0), "DNS без ответа") to emptyList()
        } catch (e: Throwable) { Res(Out.FAIL, ms(t0), e.javaClass.simpleName) to emptyList() }
    }

    internal fun parseA(b: ByteArray, n: Int, expectedTxId: Int = -1): List<String> {
        val out = mutableListOf<String>()
        if (n < 12 || n > b.size) return out
        val txId = ((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff)
        if (expectedTxId >= 0 && txId != expectedTxId) return out
        val flags = ((b[2].toInt() and 0xff) shl 8) or (b[3].toInt() and 0xff)
        if ((flags and 0x8000) == 0 || (flags and 0x000f) != 0) return out
        val qd = ((b[4].toInt() and 0xff) shl 8) or (b[5].toInt() and 0xff)
        val an = ((b[6].toInt() and 0xff) shl 8) or (b[7].toInt() and 0xff)
        var i = 12
        repeat(qd) {
            while (i < n) {
                val l = b[i].toInt() and 0xff
                if (l == 0) { i++; break }
                if ((l and 0xc0) == 0xc0) { i += 2; break }
                i += l + 1
            }
            if (i + 4 > n) return out
            i += 4
        }
        repeat(an) {
            if (i >= n) return out
            if ((b[i].toInt() and 0xc0) == 0xc0) {
                i += 2
            } else {
                while (i < n && b[i].toInt() != 0) i += (b[i].toInt() and 0xff) + 1
                if (i >= n) return out
                i++
            }
            if (i + 10 > n) return out
            val type = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
            val rrClass = ((b[i + 2].toInt() and 0xff) shl 8) or (b[i + 3].toInt() and 0xff)
            val len = ((b[i + 8].toInt() and 0xff) shl 8) or (b[i + 9].toInt() and 0xff)
            if (i + 10 + len > n) return out
            if (type == 1 && rrClass == 1 && len == 4)
                out += (0 until 4).joinToString(".") { (b[i + 10 + it].toInt() and 0xff).toString() }
            i += 10 + len
        }
        return out
    }

    // Загрузка по HTTPS: сколько байт за каждую секунду, и не встала ли.
    // FREEZE — пришло что-то, потом 6 с ни байта (классика ТСПУ: ~16 КБ и стоп).
    fun download(url: String, maxBytes: Int, maxSec: Int): Pair<Res, LongArray> {
        val t0 = System.currentTimeMillis()
        val per = LongArray(maxSec)
        var got = 0L
        var c: javax.net.ssl.HttpsURLConnection? = null
        return try {
            c = java.net.URL(url).openConnection() as javax.net.ssl.HttpsURLConnection
            c.connectTimeout = 8000; c.readTimeout = 6000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) ZenTrap/0.1")
            val code = c.responseCode
            if (code !in 200..299) {
                return Res(Out.FAIL, ms(t0), "HTTP $code") to per
            }
            c.inputStream.use { ins ->
                val buf = ByteArray(8192)
                while (got < maxBytes) {
                    val s = ((System.currentTimeMillis() - t0) / 1000).toInt(); if (s >= maxSec) break
                    val n = ins.read(buf); if (n < 0) break
                    got += n; per[s] += n.toLong()
                }
            }
            Res(Out.OK, ms(t0), "${got / 1024} КБ") to per
        } catch (_: java.net.SocketTimeoutException) {
            (if (got > 0) Res(Out.FREEZE, ms(t0), "встало на ${got / 1024} КБ")
             else Res(Out.SILENT, ms(t0), "ни байта")) to per
        } catch (e: Throwable) {
            val m = e.message.orEmpty()
            (if (m.contains("reset")) Res(Out.RST, ms(t0), "сброс на ${got / 1024} КБ")
             else Res(Out.FAIL, ms(t0), e.javaClass.simpleName + (if (got > 0) " на ${got / 1024} КБ" else ""))) to per
        } finally {
            try { c?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun ms(t0: Long) = System.currentTimeMillis() - t0
}
