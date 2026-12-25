package com.zen.trap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ProbesTest {

    @Test fun parseAValidatesTxIdFlagsClassAndBounds() {
        fun pkt(txId: Int, flagsHi: Int, flagsLo: Int, rrClass: Int = 1): ByteArray = byteArrayOf(
            ((txId shr 8) and 0xFF).toByte(), (txId and 0xFF).toByte(),
            flagsHi.toByte(), flagsLo.toByte(),
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00,
            0x00,
            0x00, 0x01,
            ((rrClass shr 8) and 0xFF).toByte(), (rrClass and 0xFF).toByte(),
            0x00, 0x00, 0x00, 0x3C,
            0x00, 0x04, 8, 8, 4, 4,
        )
        val valid = pkt(0x1234, 0x81, 0x80)
        assertEquals(listOf("8.8.4.4"), Probes.parseA(valid, valid.size, expectedTxId = 0x1234))
        assertTrue(Probes.parseA(valid, valid.size, expectedTxId = 0x5678).isEmpty())
        assertTrue(Probes.parseA(pkt(0x1234, 0x01, 0x00), valid.size, expectedTxId = 0x1234).isEmpty())
        assertTrue(Probes.parseA(pkt(0x1234, 0x81, 0x83), valid.size, expectedTxId = 0x1234).isEmpty())
        assertTrue(Probes.parseA(pkt(0x1234, 0x81, 0x80, rrClass = 3), valid.size, expectedTxId = 0x1234).isEmpty())
        assertTrue(Probes.parseA(valid, 10, expectedTxId = 0x1234).isEmpty())
        assertTrue(Probes.parseA(byteArrayOf(0, 1, 0x81.toByte(), 0x80.toByte(), 0, 1, 0, 0, 0, 0, 0, 0, 5, 65), 14).isEmpty())
    }

    @Test fun huntTailLinesReadsSuffixCleanly() {
        val f = Files.createTempFile("hunt-tail", ".jsonl").toFile()
        try {
            f.writeText((1..20).joinToString("\n") { "line-$it" } + "\n", Charsets.UTF_8)
            assertEquals(listOf("line-18", "line-19", "line-20"), Hunt.tailLines(f, 3))
            assertEquals(listOf("line-20"), Hunt.tailLines(f, 1, maxBytes = 12))
        } finally {
            f.delete()
        }
    }
}
