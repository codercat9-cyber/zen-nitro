package com.zen.blaster.core

import org.junit.Assert.assertEquals
import org.junit.Test

// Разбор ошибок ядра: какой адрес — куда звонили, какой — наш конец (22.11.2026).
class CoreAutopsyTest {
    @Test fun dialTarget() {
        val e = CoreAutopsy.parse("open connection to 172.121.110.215:4238 using outbound/vless[proxy]: dial rmnet_data1 (17): dial tcp 91.243.86.203:8461: connect: connection refused")
        assertEquals("91.243.86.203", e.ip); assertEquals(8461, e.port); assertEquals("", e.srcIp)
        assertEquals("refused", CoreAutopsy.kind("dial tcp 91.243.86.203:8461: connect: connection refused"))
    }

    @Test fun arrowKeepsBothEnds() {
        // Журнал 22.11 03:00: Xray про свой вход — A его SOCKS, B временный порт sing-box.
        val e = CoreAutopsy.parse("failed to process outbound traffic > proxy/hysteria: connection ends > read tcp 127.0.0.1:35006->127.0.0.1:38552: read: connection reset by peer")
        assertEquals("127.0.0.1", e.srcIp); assertEquals(35006, e.srcPort)
        assertEquals("127.0.0.1", e.ip); assertEquals(38552, e.port)
        assertEquals("reset", CoreAutopsy.kind("read: connection reset by peer"))
        val u = CoreAutopsy.parse("write udp [::]:58774->147.45.71.21:443: sendto: network is unreachable")
        assertEquals("147.45.71.21", u.ip); assertEquals(443, u.port); assertEquals(58774, u.srcPort)
        assertEquals("unreachable", CoreAutopsy.kind("sendto: network is unreachable"))
    }
}

// Шум ядра — не ошибка (26.11.2026).
class CoreNoiseTest {
    @Test fun benignVsReal() {
        org.junit.Assert.assertTrue(CoreNoise.benign("connection: connection download closed: close tcp 172.19.0.1:59218->194.221.250.50:443: endpoint not connected"))
        org.junit.Assert.assertTrue(CoreNoise.benign("connection: report handshake success: connection refused"))
        org.junit.Assert.assertTrue(CoreNoise.benign("network: missing default interface"))
        org.junit.Assert.assertFalse(CoreNoise.benign("open connection to 1.2.3.4:443 using outbound/vless[proxy]: dial tcp 91.243.86.203:8461: connect: connection refused"))
        org.junit.Assert.assertFalse(CoreNoise.benign("open connection to 149.154.167.41:443 using outbound/hysteria2[proxy]: context deadline exceeded"))
    }
}
