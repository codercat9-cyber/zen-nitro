package com.zen.blaster.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.SecureRandom

// ============================================================================
//  Pure-Kotlin STUN Binding Request / Response (RFC 5389) через Bypass.socket.
//  Без пересборки libbox.aar.
// ============================================================================
object StunProbe {
    private const val MAGIC_COOKIE = 0x2112A442
    private const val MSG_BINDING_REQ: Short = 0x0001
    private const val MSG_BINDING_RESP: Short = 0x0101
    private const val ATTR_MAPPED_ADDRESS = 0x0001
    private const val ATTR_XOR_MAPPED_ADDRESS = 0x0020

    data class Result(val ip: String, val port: Int, val rttMs: Long)

    fun buildRequest(txId: ByteArray = ByteArray(12).also(SecureRandom()::nextBytes)): ByteArray {
        require(txId.size == 12)
        return ByteBuffer.allocate(20)
            .putShort(MSG_BINDING_REQ)
            .putShort(0)
            .putInt(MAGIC_COOKIE)
            .put(txId)
            .array()
    }

    fun parseResponse(data: ByteArray, expectedTxId: ByteArray): Pair<String, Int>? {
        if (data.size < 20) return null
        val buf = ByteBuffer.wrap(data)
        if (buf.short != MSG_BINDING_RESP) return null
        val msgLen = buf.short.toInt() and 0xFFFF
        if (buf.int != MAGIC_COOKIE) return null
        val tx = ByteArray(12).also(buf::get)
        if (!tx.contentEquals(expectedTxId)) return null
        val end = minOf(data.size, 20 + msgLen)
        var pos = 20
        while (pos + 4 <= end) {
            val type = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            val len = ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
            pos += 4
            if (pos + len > end) break
            if (type == ATTR_XOR_MAPPED_ADDRESS && len >= 8) {
                val fam = data[pos + 1].toInt() and 0xFF
                val xPort = ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
                val port = xPort xor (MAGIC_COOKIE ushr 16)
                if (fam == 0x01 && len >= 8) {
                    val cookieBytes = ByteBuffer.allocate(4).putInt(MAGIC_COOKIE).array()
                    val ip = ByteArray(4) { i -> (data[pos + 4 + i].toInt() xor cookieBytes[i].toInt()).toByte() }
                    return InetAddress.getByAddress(ip).hostAddress.orEmpty() to port
                } else if (fam == 0x02 && len >= 20) {
                    val mask = ByteBuffer.allocate(16).putInt(MAGIC_COOKIE).put(expectedTxId).array()
                    val ip = ByteArray(16) { i -> (data[pos + 4 + i].toInt() xor mask[i].toInt()).toByte() }
                    return InetAddress.getByAddress(ip).hostAddress.orEmpty() to port
                }
            } else if (type == ATTR_MAPPED_ADDRESS && len >= 8) {
                val fam = data[pos + 1].toInt() and 0xFF
                val port = ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
                if (fam == 0x01 && len >= 8) {
                    val ip = data.copyOfRange(pos + 4, pos + 8)
                    return InetAddress.getByAddress(ip).hostAddress.orEmpty() to port
                }
            }
            pos += (len + 3) and 3.inv()
        }
        return null
    }

    fun probe(host: String = "stun.cloudflare.com", port: Int = 3478, timeoutMs: Int = 3000): Result? = try {
        val tx = ByteArray(12).also(SecureRandom()::nextBytes)
        val req = buildRequest(tx)
        val addr = InetAddress.getByName(host)
        val sock: DatagramSocket = DatagramSocket()
        sock.use { s ->
            Bypass.protectorUdp?.invoke(s)
            s.soTimeout = timeoutMs
            val t0 = System.currentTimeMillis()
            s.send(DatagramPacket(req, req.size, addr, port))
            val rx = ByteArray(1500)
            val pkt = DatagramPacket(rx, rx.size)
            s.receive(pkt)
            val parsed = parseResponse(pkt.data.copyOf(pkt.length), tx) ?: return null
            Result(parsed.first, parsed.second, System.currentTimeMillis() - t0)
        }
    } catch (_: Throwable) {
        null
    }
}
