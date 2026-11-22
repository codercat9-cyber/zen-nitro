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
