package com.zen.blaster.core

import org.junit.Assert.*
import org.junit.Test

class AppOriginTest {
    @Test fun displayHintsAreIndependentOfRouting() {
        assertTrue(RuApps.origin("ru.example.client").startsWith("🇷🇺"))
        assertTrue(RuApps.origin("com.vkontakte.android").startsWith("🇷🇺"))
        assertTrue(RuApps.origin("com.google.android.apps.maps").startsWith("🇺🇸"))
        assertTrue(RuApps.origin("com.xiaomi.account").startsWith("🇨🇳"))
        assertEquals("🌐", RuApps.origin("com.googlefake.android"))
        assertEquals("🌐", RuApps.origin("org.unknown.example"))
        assertFalse(RuApps.isRu("com.google.android.apps.maps"))
        assertFalse(RuApps.isRu("com.yandex.unknown"))
    }
}
