package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Шейпер: не лезет, пока твоё живёт; на заморозке пересобирает форму, не трогая
// отпечаток; ноды, белые списки и группы провайдера — не его; сеть учится.
class ShaperTest {
    private val reality = Node("VLESS", "r", "1.2.3.4", 443, uuid = "u", sni = "www.microsoft.com", pbk = "k",
        security = "reality", flow = "xtls-rprx-vision")
    private val ws = Node("VLESS", "w", "5.6.7.8", 443, uuid = "u", sni = "cdn.example.com", transport = "ws")
    private val xhttp = Node("VLESS", "x", "9.9.9.9", 443, uuid = "u", sni = "x.example.com", transport = "xhttp")
    private val base = Shaper.base("light", fragOn = true, muxOn = false, userHeavy = false)
    private fun rnd(s: Long = 7) = java.util.Random(s)

    @Test fun keyRoundTrip() {
        val s = base.copy(frag = 2, fLo = 3, fHi = 9, dLo = 0, dHi = 4, reroll = 0, mux = true, xmux = 3, hLo = 5, hHi = 12, fp = "ios")
        assertEquals(s, Shaper.shapeOf(s.key))
        val sp = Shaper.space(ws, antiMl = true, userHeavy = false, viaXray = true)!!
        assertEquals(sp, Shaper.spaceOf(Shaper.spaceKey(sp)))
    }

    @Test fun spaceRespectsLimits() {
        assertNull(Shaper.space(ws.copy(raw = "{}"), true, false, true))               // группа провайдера
        assertNull(Shaper.space(ws.copy(sni = "vk.ru"), true, false, true))            // белые списки
        assertNull(Shaper.space(Node("TUIC", "t", "1.1.1.1", 443), true, false, true))
        val r = Shaper.space(reality, antiMl = true, userHeavy = false, viaXray = true)!!
        assertFalse(r.frag)      // Reality при маскировке от ИИ — целым
        assertFalse(r.mux)       // Vision и mux несовместимы
        assertTrue(Shaper.space(ws, true, false, true)!!.mux)
        assertFalse(Shaper.space(xhttp.copy(extra = "{\"xmux\":{}}"), true, false, true)!!.xmux)
        assertTrue(Shaper.space(xhttp, true, false, true)!!.xmux)
        val box = Shaper.space(ws, true, false, viaXray = false)!!     // через sing-box — только отпечаток
        assertFalse(box.frag || box.reroll || box.mux || box.xmux || box.hop)
        assertTrue(box.fp)
        assertFalse(Shaper.space(ws, true, userHeavy = true, viaXray = true)!!.fp)
        val hy = Shaper.space(Node("Hysteria2", "h", "2.2.2.2", 443, auth = "a"), true, false, true)!!
        assertEquals("udp", hy.cls); assertTrue(hy.hop)
    }

    @Test fun leavesYourSettingsAloneWithoutReason() {
        val sp = Shaper.space(ws, true, false, true)!!
        val ctx = "Tele2|tls|2"
        assertNull(Shaper.pickFrom(emptyList(), ctx, sp, base, null, false, false, rnd()))
        val ok = List(5) { Shaper.Rec(ctx, base.key, 0.9) }
        assertNull(Shaper.pickFrom(ok, ctx, sp, base, null, false, false, rnd()))
    }

    @Test fun movesAwayWhenYoursFreezesHere() {
        val sp = Shaper.space(ws, true, false, true)!!
        val ctx = "Tele2|tls|2"
        val good = base.copy(fLo = 1, fHi = 5, dLo = 1, dHi = 3)
        val recs = List(6) { Shaper.Rec(ctx, base.key, 0.32) } + List(6) { Shaper.Rec(ctx, good.key, 0.92) }
        val p = Shaper.pickFrom(recs, ctx, sp, base, null, false, false, rnd())
        assertNotNull(p)
        assertNotEquals(base, p!!.shape)
        assertTrue(p.mu > p.muBase)
    }

    @Test fun reshapeKeepsFingerprintAndChangesForm() {
        val sp = Shaper.space(ws, true, false, true)!!
        val cur = base.copy(fp = "ios")
        repeat(20) { i ->
            val p = Shaper.pickFrom(emptyList(), "MTS|tls|1", sp, base, cur, lockFp = true, force = true, rnd = rnd(i.toLong()))
            assertNotNull(p)
            assertEquals("ios", p!!.shape.fp)
            assertNotEquals(cur.key, p.shape.key)
        }
    }

    @Test fun neverMuxOnVisionOrXhttp() {
        for ((n, cls) in listOf(reality to "reality", xhttp to "xhttp")) {
            val sp = Shaper.space(n, false, false, true)!!
            repeat(30) { i ->
                val p = Shaper.pickFrom(emptyList(), "x|$cls|0", sp, base, base, true, true, rnd(i.toLong()))
                assertFalse(p!!.shape.mux)
            }
        }
    }

    @Test fun ensembleLearnsWhatWorks() {
        val ctx = "Beeline|tls|3"
        val crumbs = base.copy(fLo = 1, fHi = 5, dLo = 1, dHi = 3)
        val recs = (0 until 40).flatMap { i ->
            listOf(Shaper.Rec(ctx, crumbs.key, 0.9), Shaper.Rec(ctx, base.copy(fLo = 150 + i, fHi = 300 + i).key, 0.3))
        }
        val e = Shaper.Ensemble(recs)
        val good = e.score(ctx, crumbs.copy(fHi = 6)).first
        val bad = e.score(ctx, base.copy(fLo = 180, fHi = 330)).first
        assertTrue("good=$good bad=$bad", good > bad + 0.2)
    }

    @Test fun rewardOrder() {
        assertEquals(0.0, Shaper.reward(false, 10_000_000, 3_600_000, false), 0.0)
        val early = Shaper.reward(true, 20_000, 30_000, froze = true)
        val late = Shaper.reward(true, 8_000_000, 1_800_000, froze = true)
        val clean = Shaper.reward(true, 30_000, 25_000, froze = false)
        assertTrue(early < 0.45); assertTrue(late > early); assertTrue(clean >= 0.7)
    }

    private fun xrayCfg(dp: String = "frag") = JSONObject().put("outbounds", JSONArray()
        .put(JSONObject().put("tag", "proxy").put("protocol", "vless")
            .put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject().put("address", "5.6.7.8").put("port", 443))))
            .put("streamSettings", JSONObject().put("network", "ws")
                .put("sockopt", JSONObject().put("dialerProxy", dp).put("tcpUserTimeout", 12000))))
        .put(JSONObject().put("tag", "direct").put("protocol", "freedom"))
        .put(JSONObject().put("tag", "frag").put("protocol", "freedom")
            .put("settings", JSONObject().put("fragment", JSONObject().put("packets", "tlshello").put("length", "100-200").put("interval", "10-20")))
            .put("streamSettings", JSONObject().put("sockopt", JSONObject().put("tcpUserTimeout", 12000)))))

    @Test fun applyXrayShapesAndIsIdempotent() {
        val sp = Shaper.space(ws, true, false, true)!!
        val s = base.copy(frag = 2, fLo = 3, fHi = 9, dLo = 2, dHi = 6, reroll = 8000, mux = true)
        val once = Shaper.applyXray(xrayCfg().toString(), s, sp)
        assertEquals(once, Shaper.applyXray(once, s, sp))
        val o = JSONObject(once)
        val outs = o.getJSONArray("outbounds")
        val px = outs.getJSONObject(0)
        assertEquals("frag", px.getJSONObject("streamSettings").getJSONObject("sockopt").getString("dialerProxy"))
        assertEquals(8000, px.getJSONObject("streamSettings").getJSONObject("sockopt").getInt("tcpUserTimeout"))
        assertTrue(px.getJSONObject("mux").getBoolean("enabled"))
        val fr = (0 until outs.length()).map { outs.getJSONObject(it) }.first { it.optString("tag") == "frag" }
        val f = fr.getJSONObject("settings").getJSONObject("fragment")
        assertEquals("1-3", f.getString("packets")); assertEquals("3-9", f.getString("length")); assertEquals("2-6", f.getString("interval"))
        assertEquals("5.6.7.8:443", Shaper.proxyAddr(once))
        // Целым и без переброса — нарезчик и таймаут сняты, mux выключен.
        val whole = JSONObject(Shaper.applyXray(once, s.copy(frag = 0, reroll = 0, mux = false), sp))
        val wo = whole.getJSONArray("outbounds")
        assertTrue((0 until wo.length()).none { wo.getJSONObject(it).optString("tag") == "frag" })
        assertFalse(wo.getJSONObject(0).getJSONObject("streamSettings").has("sockopt"))
        assertFalse(wo.getJSONObject(0).has("mux"))
    }

    @Test fun applyXrayLeavesByeDpiChainAlone() {
        val sp = Shaper.space(ws, true, false, true)!!
        val o = JSONObject(Shaper.applyXray(xrayCfg(dp = "dpi").toString(), base.copy(frag = 0), sp))
        assertEquals("dpi", o.getJSONArray("outbounds").getJSONObject(0).getJSONObject("streamSettings")
            .getJSONObject("sockopt").getString("dialerProxy"))
    }

    @Test fun summaryShowsWhatTheClassTurns() {
        val s = base.copy(hLo = 25, hHi = 50, xmux = 2)
        val udp = s.text(Shaper.viewOf("udp"))
        assertEquals("UDP-поток каждые 25–50 с", udp)
        val xh = s.text(Shaper.viewOf("xhttp"))
        assertTrue(xh, xh.contains("нарезка") && xh.contains("отпечаток") && !xh.contains("UDP"))
        assertFalse(s.text(Shaper.viewOf("reality")).contains("UDP"))
    }

    @Test fun stableBucketMatchesDesktop() {
        // Тот же FNV-1a, что в ZenNitro.Core (Shaper.Bucket): «Tele2» → 5, «wifi» → 0.
        assertEquals(5, Shaper.bucket("Tele2", 8))
        assertEquals(0, Shaper.bucket("wifi", 8))
    }
}
