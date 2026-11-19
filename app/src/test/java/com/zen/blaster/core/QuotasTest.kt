package com.zen.blaster.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Лимиты подписок из «subscription-userinfo» (19.11.2026).
class QuotasTest {
    private val day = 86_400L

    @Test fun parsesPanelHeader() {
        val now = System.currentTimeMillis() / 1000
        val q = Quotas.parse("upload=1073741824; download=4294967296; total=53687091200; expire=${now + 34 * day + 3600}")!!
        assertEquals(5368709120L, q.used)
        assertEquals(45L * 1073741824, q.left)
        assertEquals(34, q.daysLeft())
        assertTrue(Quotas.text(q).startsWith("💾 45,0 из 50,0 ГБ · 📅 ещё 34 дн."))
        assertEquals(0, Quotas.level(q))
        assertNull(Quotas.parse("upload=0; download=0; total=0; expire=0"))
        assertNull(Quotas.parse(null))
    }

    @Test fun warnsAndExpires() {
        val now = System.currentTimeMillis() / 1000
        val low = Quotas.parse("upload=0; download=49392123904; total=53687091200; expire=0")!!   // 46 из 50 потрачено — меньше 10 %
        assertEquals(1, Quotas.level(low))
        val soon = Quotas.parse("total=0; download=10; expire=${now + 2 * day}")!!
        assertEquals(1, Quotas.level(soon))
        val gone = Quotas.parse("download=10; expire=${now - day}")!!
        assertEquals(2, Quotas.level(gone))
        assertTrue(Quotas.text(gone).contains("срок истёк"))
        val unlimited = Quotas.parse("upload=1; download=2147483648; total=0; expire=0")!!
        assertTrue(Quotas.text(unlimited).contains("без предела"))
    }
}
