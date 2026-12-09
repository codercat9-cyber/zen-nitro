package com.zen.blaster.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// 3.9.9: свою же смерть процесса (killProcess) журнал не выдаёт за оптимизатор.
class ExitLogTest {
    @Test fun markerRightBeforeDeathIsOurs() {
        assertEquals("сменился модуль", ExitLog.selfKillWhy("1000000 сменился модуль", 1_001_500))
        assertEquals("", ExitLog.selfKillWhy("1000000", 1_000_200))
    }

    @Test fun oldOrBrokenMarkerIsNotOurs() {
        assertNull(ExitLog.selfKillWhy("1000000 сменился модуль", 1_020_000))   // смерть через 20 с — чужая
        assertNull(ExitLog.selfKillWhy("1000000 x", 990_000))                     // смерть раньше метки
        assertNull(ExitLog.selfKillWhy(null, 1_000_000))
        assertNull(ExitLog.selfKillWhy("", 1_000_000))
        assertNull(ExitLog.selfKillWhy("мусор", 1_000_000))
    }
}
