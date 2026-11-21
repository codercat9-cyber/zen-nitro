package com.zen.blaster.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Мозг сторожа: стартует с журнала 15–22.11, учится на исходах, держит рамки (22.11.2026).
class WatchBrainTest {
    // Один генератор на все 400 выборов: у Random(1), Random(2)… первые числа почти одинаковы.
    private fun many(st: JSONObject, ctx: String, rebuildOk: Boolean = true, waits: Int = 0): List<WatchBrain.Act> {
        val r = java.util.Random(42)
        return (1..400).map { WatchBrain.pickFrom(st, ctx, rebuildOk, waits, r).act }
    }

    @Test fun startsFromJournal() {
        // Адрес режут: встряска помогла 1 раз из 119 — почти не трясёт.
        val ip = many(JSONObject(), WatchBrain.ctx("IP", true, false))
        assertTrue(ip.count { it == WatchBrain.Act.RESPAWN } < 60)
        // Без разбора: переподъём 0 из 90 — почти никогда.
        val none = many(JSONObject(), WatchBrain.ctx("-", true, true))
        assertTrue(none.count { it == WatchBrain.Act.REBUILD } < 20)
        // Сеть «мертва»: встряска помогала в трети случаев — это главный выбор.
        val net = many(JSONObject(), WatchBrain.ctx("NET", true, true))
        assertTrue(net.count { it == WatchBrain.Act.RESPAWN } > 120)
        assertTrue(net.count { it == WatchBrain.Act.REBUILD } < 40)
    }

    @Test fun learnsFromOutcomes() {
        val st = JSONObject(); val ctx = WatchBrain.ctx("IP", true, false)
        repeat(30) { WatchBrain.record(st, ctx, WatchBrain.Act.RESET, true) }
        repeat(30) { WatchBrain.record(st, ctx, WatchBrain.Act.WAIT, false) }
        val picks = many(st, ctx)
        assertTrue(picks.count { it == WatchBrain.Act.RESET } > 300)
    }

    @Test fun keepsRails() {
        val ctx = WatchBrain.ctx("NET", false, false)
        assertTrue(many(JSONObject(), ctx, rebuildOk = false).none { it == WatchBrain.Act.REBUILD })
        assertTrue(many(JSONObject(), ctx, waits = 2).none { it == WatchBrain.Act.WAIT })
        assertNotEquals("", WatchBrain.pickFrom(JSONObject(), ctx, true, 0, java.util.Random(1)).why)
    }
}

