package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ShareAndQrTest {

    @Test
    fun shareLinkRoundtripsNewAndClassicProtocols() {
        val cases = listOf(
            Node("AnyTLS", "AR", "ex.com", 8443, password = "pw", sni = "vk.com", pbk = "PUB", sid = "12ab", fp = "chrome", echConfig = "AAAA"),
            Node("Shadowsocks", "SS", "ex.com", 443, method = "aes-128-gcm", password = "pass", shadowTlsVersion = 3, shadowTlsHost = "vk.com", shadowTlsPassword = "st"),
            Node("SOCKS", "S5", "1.2.3.4", 1080, username = "u", password = "p", version = 5),
            Node("SSH", "SSH1", "5.6.7.8", 22, username = "alice", password = "pw"),
        )
        for (orig in cases) {
            val uri = ShareLink.toUri(orig)
            val parsed = Subscriptions.parseLine(uri)
            assertNotNull("Failed to parse generated URI: $uri", parsed)
            assertEquals(orig.type, parsed!!.type)
            assertEquals(orig.addr, parsed.addr)
            assertEquals(orig.port, parsed.port)
        }
    }

    @Test
    fun qrToolsEncodesAndDecodesPayloadOffline() {
        val payload = "anytls://secret@example.com:8443?sni=vk.com#Test"
        val matrix = QrTools.encodeMatrix(payload, 256)
        assertNotNull(matrix)
        val w = matrix!!.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
        }
        assertEquals(payload, QrTools.decodePixels(w, h, pixels))
    }
}
