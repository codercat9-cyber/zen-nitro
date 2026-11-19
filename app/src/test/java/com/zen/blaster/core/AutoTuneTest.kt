package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Подборщик: не лезет, пока твоё работает; ноды и UDP не его дело; учится на счёте.
class AutoTuneTest {
    private val base = AutoTune.Arm("light", true, false)
    private val ctx = "25020|reality|3"
    private fun rnd() = java.util.Random(7)

    @Test fun leavesWorkingSettingsAlone() {
        val st = JSONObject()
        repeat(5) { AutoTune.record(st, ctx, base, true) }
        AutoTune.record(st, ctx, base, false)
        assertNull(AutoTune.pickFrom(st, "reality", ctx, base, rnd()))
        assertNull(AutoTune.pickFrom(JSONObject(), "reality", ctx, base, rnd()))   // ничего не знает — не лезет
    }

    @Test fun switchesToWhatSurvivesWhenYoursFails() {
        val st = JSONObject()
        repeat(4) { AutoTune.record(st, ctx, base, false) }
        val good = AutoTune.Arm("ios", false, false)
        repeat(6) { AutoTune.record(st, ctx, good, true) }
        val p = AutoTune.pickFrom(st, "reality", ctx, base, rnd())
        assertNotNull(p)
        assertEquals(good, p!!.arm)
    }

    @Test fun neverMuxOnRealityOrXhttp() {
        val st = JSONObject()
        repeat(5) { AutoTune.record(st, ctx, base, false) }
        repeat(50) { i -> AutoTune.pickFrom(st, "reality", ctx, base, java.util.Random(i.toLong()))?.let { assertTrue(!it.arm.mux) } }
    }

    @Test fun nodeClassesOnlyTlsFamilies() {
        val hy = Node("Hysteria2", "h", "1.2.3.4", 443, password = "p")
        assertNull(AutoTune.nodeClass(hy))
        val r = Node("VLESS", "r", "1.2.3.4", 443, uuid = "u", sni = "a.com", pbk = "k", security = "reality")
        assertEquals("reality", AutoTune.nodeClass(r))
        assertEquals("light/f/-", base.key)
        assertEquals(base, AutoTune.armOf(base.key))
    }
}
