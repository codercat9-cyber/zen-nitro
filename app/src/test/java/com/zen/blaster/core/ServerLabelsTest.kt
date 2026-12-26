package com.zen.blaster.core

import com.zen.blaster.model.AwgProfile
import com.zen.blaster.model.ServerLabels
import org.junit.Assert.*
import org.junit.Test

class ServerLabelsTest {
    private val p = AwgProfile("Amnezia", "", emptyList(),
        junk = mapOf("rekeytimeout" to "5"), endpoint = "awg-133.awg-de-pool.example:51820")

    @Test fun labelMatchesEndpointNotExitOrKey() {
        assertEquals("🇩🇪 Amnezia", ServerLabels.awgTitle(p))
        assertEquals("🇩🇪 Amnezia", ServerLabels.awgTitle(p.copy(endpoint = "awg-133.awg-de-pool2.example:51820")))
        assertEquals("Amnezia", ServerLabels.awgTitle(p.copy(endpoint = "awg-133.awg-de-poolish.example:51820")))
        assertEquals("Ядро AWG 3.1  ·  ID 133", ServerLabels.awgDetails(p, "v3.1.20261221 (модуль)"))
        assertEquals("IP 192.0.2.1:51820", ServerLabels.address(p, "192.0.2.1"))
        assertEquals("IP [2001:db8::1]:51820", ServerLabels.address(p, "2001:db8::1"))
        assertEquals(p.host, ServerLabels.address(p, null))
        assertEquals("🇳🇱 Другая", ServerLabels.awgTitle(p.copy(name = "🇳🇱 Другая")))
        assertEquals("Amnezia", ServerLabels.awgTitle(p.copy(endpoint = "node.unknown.example:443")))
        assertNull(ServerLabels.serverId("192.0.2.33"))
        assertNull(ServerLabels.serverId("relay33.example.org"))
        assertTrue(ServerLabels.awgDetails(p.copy(junk = emptyMap()), "v1.0.4").startsWith("WireGuard · ядро 1.0"))
    }

    @Test fun nonEmptyServerLabels() {
        assertEquals("host", ServerLabels.title(" \u200b\u2060\n", "host"))
        assertEquals("🇩🇪 host", ServerLabels.title("🇩🇪", "host"))
        assertEquals("🇩🇪 Berlin 5", ServerLabels.title("  🇩🇪\nBerlin\t5  ", "host"))
        assertEquals("Личный сервер", ServerLabels.title("Личный сервер", "host"))
    }

    @Test fun updateRequiresANewerBuildAndCompatibleChannel() {
        val gate = Prefs.DEFAULT_UPDATE_URL
        assertTrue(UpdatePolicy.incompatible(gate, "different"))
        assertFalse(UpdatePolicy.incompatible(gate, UpdatePolicy.GATE_SHA256))
        assertFalse(UpdatePolicy.incompatible("https://example.org/update", "different"))
        assertFalse(UpdatePolicy.offer(59, 59, "url", false))
        assertFalse(UpdatePolicy.offer(60, 59, "url", false))
        assertFalse(UpdatePolicy.offer(58, 59, "url", true))
        assertFalse(UpdatePolicy.offer(0, 59, "url", false))
        assertFalse(UpdatePolicy.offer(58, 59, "", false))
        assertTrue(UpdatePolicy.offer(58, 59, "url", false))
    }
}
