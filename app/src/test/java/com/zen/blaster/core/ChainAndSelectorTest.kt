package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainAndSelectorTest {

    private fun sample(name: String, addr: String, port: Int, ping: Int = 50, type: String = "VLESS") = Node(
        type = type, name = name, addr = addr, port = port,
        uuid = "11111111-1111-1111-1111-111111111111", sni = "example.com", ping = ping,
        pingAt = System.currentTimeMillis(),
    )

    @Test
    fun chainBuildsOrderedDetoursAndRejectsCycles() {
        val relay = sample("RU-Relay", "1.1.1.1", 443)
        val exit = sample("NL-Exit", "2.2.2.2", 443)
        val map = listOf(relay, exit).associateBy { NodeConfig.traitKey(it) }

        val badCycle = ChainProfile("c1", "Loop", listOf("1.1.1.1:443", "1.1.1.1:443"))
        assertFalse(Chains.validate(badCycle, map).ok)

        val badMissing = ChainProfile("c2", "Miss", listOf("1.1.1.1:443", "9.9.9.9:443"))
        assertFalse(Chains.validate(badMissing, map).ok)

        val okChain = ChainProfile("c3", "Relay->NL", listOf("1.1.1.1:443", "2.2.2.2:443"))
        val cfg = ConfigBuilder.buildChain(okChain, map, false, false, dpiEnabled = true, chainViaDpi = true)
        val outs = cfg.getJSONArray("outbounds")
        assertEquals("chain-0", outs.getJSONObject(0).getString("tag"))
        assertEquals("dpi-socks", outs.getJSONObject(0).getString("detour"))
        assertEquals("proxy", outs.getJSONObject(1).getString("tag"))
        assertEquals("chain-0", outs.getJSONObject(1).getString("detour"))
    }

    @Test
    fun autoSelectorFiltersCountryServicesRttAndTiers() {
        val ru = sample("RU Fast", "1.1.1.1", 443, ping = 10)
        val nlSlow = sample("NL Slow", "2.2.2.2", 443, ping = 450)
        val deFast = sample("DE Turbo", "3.3.3.3", 443, ping = 60)
        val fiTier = sample("FI Priority", "4.4.4.4", 443, ping = 90)
        val all = listOf(ru, nlSlow, deFast, fiTier)

        val prof = AutoSelectorProfile(
            id = "s1",
            name = "EU AI",
            countries = listOf("!RU"),
            requiredServices = listOf("gemini"),
            maxRttMs = 200,
            tiers = listOf("Priority"),
        )
        val sel = AutoSelector.select(
            prof, all,
            serviceOkLookup = { n, svc -> svc == "gemini" && n.addr != "1.1.1.1" },
        )
        assertEquals(listOf("FI Priority", "DE Turbo"), sel.members.map { it.name })
        assertTrue(sel.skipped.containsKey("country"))

        val cfg = ConfigBuilder.buildAutoSelector(prof, sel.members, false, false)
        val outs = cfg.getJSONArray("outbounds")
        val ut = (0 until outs.length()).map { outs.getJSONObject(it) }.first { it.getString("type") == "urltest" }
        assertEquals("proxy", ut.getString("tag"))
        assertEquals(2, ut.getJSONArray("outbounds").length())
    }

    @Test
    fun autoSelectorFallsBackToOverCapWhenNoneQualify() {
        val nlSlow = sample("NL Slow", "2.2.2.2", 443, ping = 450)
        val prof = AutoSelectorProfile(id = "s2", name = "SlowOk", maxRttMs = 100)
        val sel = AutoSelector.select(prof, listOf(nlSlow))
        assertEquals(1, sel.members.size)
        assertEquals("NL Slow", sel.members[0].name)
    }
}
