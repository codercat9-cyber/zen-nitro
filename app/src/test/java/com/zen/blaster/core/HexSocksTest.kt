package com.zen.blaster.core

import org.junit.Assert.assertTrue
import org.junit.Test

// Ответ SOCKS5 на приветствие — не «неизвестный протокол» (журнал 01–06.12), 06.12.2026.
class HexSocksTest {
    @Test fun socksPasswordRequired() {
        val s = Hex.explainTcp(byteArrayOf(5, 2), 2)
        assertTrue(s, s.startsWith("SOCKS5: нужен логин и пароль"))
    }

    @Test fun socksOpen() {
        assertTrue(Hex.explainTcp(byteArrayOf(5, 0), 2).contains("без пароля"))
    }

    @Test fun selfProbeIsNoise() {
        assertTrue(CoreNoise.benign("from tcp:127.0.0.1:46022 rejected  proxy/socks: failed to read username and password for authentication > EOF"))
    }
}
