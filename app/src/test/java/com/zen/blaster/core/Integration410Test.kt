package com.zen.blaster.core

import com.zen.blaster.model.Node
import com.zen.blaster.model.Subscription
import com.zen.blaster.vpn.SubUpdateJob
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class Integration410Test {
    private val a = Node("VLESS", "AT", "192.0.2.1", 443,
        uuid = "11111111-1111-1111-1111-111111111111", sub = "A")
    private val b = a.copy(name = "LV", addr = "192.0.2.2", sub = "B")
    private val sources = listOf(Subscription("A", "https://a.example/"), Subscription("B", "https://b.example/"))
    private val pkg = "org.example.chat"

    @Test fun partialRefreshRetainsUnavailableSubscriptionsAndManualNodes() {
        val old = b.copy(ping = 67, lastOkAt = 1234)
        val manual = a.copy(name = "manual", sub = "Свои ссылки", addr = "192.0.2.3")
        val previous = listOf(a, old, manual)
        val once = SubscriptionCache.merge(previous, listOf(a.copy()), sources, emptySet())
        val twice = SubscriptionCache.merge(once, listOf(a.copy()), sources, emptySet())
        assertEquals(3, twice.size)
        assertEquals(67, twice.single { it.sub == "B" }.ping)
        assertFalse(twice.single { it.sub == "B" }.gone)
        assertEquals(previous, SubscriptionCache.merge(previous, emptyList(), sources, emptySet()))
        val hidden = SubscriptionCache.merge(previous, listOf(a.copy()), sources, setOf("A|192.0.2.1:443"))
        assertEquals(setOf("B", "Свои ссылки"), hidden.map { it.sub }.toSet())
    }

    @Test fun aMissingNodeOfAnAnsweredProviderGetsGracePeriod() {
        val extra = b.copy(sub = "A")
        val old = listOf(a, extra)
        val refreshed = SubscriptionCache.merge(old, listOf(a.copy()), sources, emptySet(), 100L)
        assertTrue(refreshed.single { it.name == "LV" }.gone)
        assertEquals(1, SubscriptionCache.merge(refreshed, listOf(a.copy()), sources, emptySet(), 8L * 86400000).size)
    }

    @Test fun serverCannotTurnUpdatesBackOn() {
        for (h in listOf(0, 1, 24, Int.MAX_VALUE)) for (respect in listOf(true, false))
            assertEquals(0, SubUpdateJob.effectiveIntervalHours(0, h, respect))
        assertEquals(6, SubUpdateJob.effectiveIntervalHours(24, 6, true))
        assertEquals(24, SubUpdateJob.effectiveIntervalHours(24, 6, false))
    }

    @Test fun webDavCannotUploadPlaintextOrUseHttp() {
        assertThrows(IllegalArgumentException::class.java) { WebDavBackup("http://server.invalid/") }
        val dav = WebDavBackup("https://server.invalid/")
        assertThrows(IllegalArgumentException::class.java) { dav.upload("zen.znb", "{}".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { BackupCrypto.encrypt(byteArrayOf(1), " ") }
        assertThrows(IllegalArgumentException::class.java) { BackupCrypto.decrypt("{}".toByteArray(), "pass") }
    }

    @Test fun routingModeIsTheSameInSingleNodeChainSelectorAndAwg() {
        val nodes = listOf(a,b)
        val chain = ChainProfile("c", "two", nodes.map(Chains::key))
        val sel = AutoSelectorProfile("s", "test", countries = listOf("AT", "LV"))
        val dir = File("build/zen-410-configs").apply { mkdirs() }
        for (geo in listOf(false, true)) for (mode in listOf("include", "exclude")) {
            val apps = AppRouting.resolve(mode, geo, setOf(pkg))
            val awg = AwgOpts(bypassApps = apps.bypass, includeApps = apps.include)
            assertEquals(awg, AwgOpts.fromJson(awg.toJson()))
            for (id in listOf("single", "chain:c", "auto:s")) {
                val cfg = if (id == "single") ConfigBuilder.build(a, geo, false, true, false,
                    bypassApps = apps.bypass, includeApps = apps.include)
                else TunnelProfile.build(id, listOf(chain), listOf(sel), nodes, geo, false, apps).config
                val tun = cfg.getJSONArray("inbounds").getJSONObject(0)
                assertEquals(mode == "include", tun.optJSONArray("include_package")?.toString()?.contains(pkg) == true)
                assertEquals(mode == "exclude" && geo, tun.optJSONArray("exclude_package")?.toString()?.contains(pkg) == true)
                assertFalse(tun.has("include_package") && tun.has("exclude_package"))
                val outs = cfg.getJSONArray("outbounds")
                val proxy = (0 until outs.length()).map { outs.getJSONObject(it) }.single { it.getString("tag") == "proxy" }
                if (id == "chain:c") assertEquals("chain-0", proxy.getString("detour"))
                if (id == "auto:s") assertEquals("urltest", proxy.getString("type"))
                File(dir, "${id.replace(':','-')}-$mode-$geo.json").writeText(cfg.toString())
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            TunnelProfile.build("chain:c", listOf(chain), listOf(sel), listOf(a), false, false, AppRouting())
        }
        assertFalse(Chains.eligible(a.copy(transport = "xhttp")))
        assertTrue(AutoSelector.select(sel.copy(includeRegex = "["), nodes).members.isEmpty())
    }
}
