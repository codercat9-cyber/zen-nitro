package com.zen.blaster.core

import com.zen.blaster.model.Node
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

class RoadmapPhase56Test {

    @Test
    fun backupCryptoRoundtripsAndRejectsWrongPasswordOrTamper() {
        val raw = """{"subs":[{"name":"Test","url":"https://example.com"}]}""".toByteArray(Charsets.UTF_8)
        val enc = BackupCrypto.encrypt(raw, "s3cr3t-pass")
        assertTrue(BackupCrypto.isEncrypted(enc))
        assertArrayEquals(raw, BackupCrypto.decrypt(enc, "s3cr3t-pass"))

        var wrongFailed = false
        try { BackupCrypto.decrypt(enc, "wrong-pass") } catch (_: Throwable) { wrongFailed = true }
        assertTrue(wrongFailed)

        val tampered = enc.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        var tamperFailed = false
        try { BackupCrypto.decrypt(tampered, "s3cr3t-pass") } catch (_: Throwable) { tamperFailed = true }
        assertTrue(tamperFailed)
    }

    @Test
    fun webDavSameOriginGuardAndEffectiveInterval() {
        assertTrue(WebDavBackup.sameOrigin("https://dav.example.com/a".toHttpUrl(), "https://dav.example.com:443/b".toHttpUrl()))
        assertFalse(WebDavBackup.sameOrigin("https://dav.example.com/a".toHttpUrl(), "https://evil.example.net/b".toHttpUrl()))
        assertFalse(WebDavBackup.sameOrigin("https://dav.example.com/a".toHttpUrl(), "http://dav.example.com/a".toHttpUrl()))

        assertEquals(0, com.zen.blaster.vpn.SubUpdateJob.effectiveIntervalHours(0, 0, true))
        assertEquals(6, com.zen.blaster.vpn.SubUpdateJob.effectiveIntervalHours(12, 6, true))
        assertEquals(12, com.zen.blaster.vpn.SubUpdateJob.effectiveIntervalHours(12, 6, false))
    }

    @Test
    fun compoundTestShortCircuitsAndRespectsCancel() {
        val n1 = Node("VLESS", "FastOk", "1.1.1.1", 443)
        val n2 = Node("VLESS", "Dead", "2.2.2.2", 443)
        val n3 = Node("VLESS", "BlockedSvc", "3.3.3.3", 443)
        val res = CompoundTest.run(
            nodes = listOf(n1, n2, n3),
            plan = CompoundTest.Plan(runUrl = true, runServices = true, runSpeed = true, services = listOf("gemini"), concurrency = 2),
            urlProbe = { if (it.name == "Dead") -1 else 45 },
            serviceProbe = { n, _ -> n.name == "FastOk" },
            speedProbe = { 262_144L to false },
        )
        assertEquals(262_144L, res.first { it.node.name == "FastOk" }.bytesDown)
        assertEquals(0L, res.first { it.node.name == "Dead" }.bytesDown)
        assertEquals(0L, res.first { it.node.name == "BlockedSvc" }.bytesDown)

        val cancelled = AtomicBoolean(true)
        val cr = CompoundTest.run(listOf(n1), CompoundTest.Plan(), cancelled, urlProbe = { 50 })
        assertEquals(-1, cr.single().pingMs)
    }

    @Test
    fun trafficStoreAggregatesAndStunParsesXorMappedAddress() {
        val rows = listOf(
            TrafficStore.Row(3600, "proxy", "NL", 100, 20),
            TrafficStore.Row(7200, "proxy", "NL", 50, 10),
            TrafficStore.Row(7200, "direct", "NL", 999, 111),
        )
        assertEquals(mapOf("NL" to (150L to 30L)), TrafficStore.aggregateByProfile(rows, "proxy"))
        assertEquals(3600L, TrafficStore.bucketStart(3655L, TrafficStore.HOUR_SECS))

        val tx = ByteArray(12) { (it + 1).toByte() }
        val cookie = 0x2112A442
        val resp = ByteBuffer.allocate(32)
            .putShort(0x0101)
            .putShort(12)
            .putInt(cookie)
            .put(tx)
            .putShort(0x0020) // XOR-MAPPED-ADDRESS
            .putShort(8)
            .put(0).put(1) // IPv4
            .putShort((12345 xor (cookie ushr 16)).toShort())
            .putInt(0x01020304 xor cookie)
            .array()
        val parsed = StunProbe.parseResponse(resp, tx)
        assertNotNull(parsed)
        assertEquals("1.2.3.4", parsed!!.first)
        assertEquals(12345, parsed.second)
    }
}
