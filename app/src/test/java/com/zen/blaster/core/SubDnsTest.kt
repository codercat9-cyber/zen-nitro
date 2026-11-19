package com.zen.blaster.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Резолвер, который советует подписка (19.11.2026): не только DoH — DoT/DoQ и
// обычный адрес тоже (он идёт внутрь туннеля); шифрованное — в приоритете.
class SubDnsTest {
    @Test fun xrayPrefersEncryptedButTakesPlain() {
        assertEquals("tls://dns.google", XrayConfigParser.dnsFrom(
            """{"dns":{"servers":["localhost","1.1.1.1",{"address":"tls://dns.google"}]},"outbounds":[]}"""))
        assertEquals("https://dns.adguard-dns.com/dns-query", XrayConfigParser.dnsFrom(
            """{"dns":{"servers":["8.8.8.8","https://dns.adguard-dns.com/dns-query"]}}"""))
        assertEquals("1.1.1.1", XrayConfigParser.dnsFrom("""[{"dns":{"servers":["fakedns","1.1.1.1"]}}]"""))
        assertNull(XrayConfigParser.dnsFrom("""{"dns":{"servers":["localhost","fakedns"]}}"""))
    }

    @Test fun singBoxNewFormat() {
        assertEquals("https://1.1.1.1/dns-query", SingBoxConfigParser.dnsFrom(
            """{"dns":{"servers":[{"tag":"local","type":"local"},{"tag":"r","type":"https","server":"1.1.1.1"}]}}"""))
        assertEquals("quic://dns.adguard.com:853", SingBoxConfigParser.dnsFrom(
            """{"dns":{"servers":[{"type":"quic","server":"dns.adguard.com","server_port":853}]}}"""))
    }
}
