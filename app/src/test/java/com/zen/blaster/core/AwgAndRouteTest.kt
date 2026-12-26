package com.zen.blaster.core

import com.zen.blaster.model.AwgProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class AwgAndRouteTest {

    private fun key32(seed: Byte): String = Base64.getEncoder().encodeToString(ByteArray(32) { seed })

    @Test
    fun awgValidatorDetectsOverlappingHRangesAndValidatesGeneratedBaits() {
        val baits = AwgValidator.generateBaits(3)
        assertEquals(3, baits.size)
        baits.values.forEach { assertTrue(AwgBait.valid(it)) }

        val good = AwgProfile(
            name = "TestAWG",
            privateKey = key32(1),
            addresses = listOf("10.8.0.2/32"),
            peerPublicKey = key32(2),
            endpoint = "1.2.3.4:51820",
            junk = mapOf("jc" to "4", "jmin" to "40", "jmax" to "70", "h1" to "10-20", "h2" to "30-40") + baits,
        )
        assertTrue("Expected no issues, got ${AwgValidator.validate(good)}", AwgValidator.validate(good).isEmpty())

        val bad = good.copy(
            junk = mapOf("jmin" to "100", "jmax" to "50", "h1" to "10-25", "h2" to "20-40", "i1" to "INVALID"),
        )
        val issues = AwgValidator.validate(bad).map { it.field }
        assertTrue(issues.contains("jmin/jmax"))
        assertTrue(issues.contains("H1/H2"))
        assertTrue(issues.contains("i1"))
    }

    @Test
    fun routeRulesMigrateLegacyAndRuleTesterMatchesFirst() {
        val rules = RouteRules.migrateLegacy(
            block = "doubleclick.net\n# comment\n203.0.113.5",
            proxy = "gemini.google.com",
            direct = "sberbank.ru\n192.168.0.0/16",
        )
        assertEquals(5, rules.size)
        val v1 = RuleTester.evaluate(RuleTester.Query("ads.doubleclick.net"), rules)
        assertEquals("reject", v1.outbound)
        assertEquals("reject", v1.dnsServer)
        val v2 = RuleTester.evaluate(RuleTester.Query("192.168.1.55"), rules)
        assertEquals("direct", v2.outbound)
        val v3 = RuleTester.evaluate(RuleTester.Query("example.org"), rules)
        assertEquals(null, v3.matchedRule)
        assertEquals("proxy", v3.outbound)
        assertNotNull(rules[0].toSingBoxDnsRule())
    }

    @Test
    fun ruleSetManagerRejectsHtmlErrorPayload() {
        assertFalse(RuleSetManager.isLikelyBinarySrs("<html>404 Not Found</html>".repeat(10).toByteArray()))
        assertFalse(RuleSetManager.isLikelyBinarySrs(ByteArray(10) { 1 }))
        assertTrue(RuleSetManager.isLikelyBinarySrs(ByteArray(256) { 2 }))
    }

    @Test
    fun configBuilderEnforcesExclusiveIncludePackageAndFiltersSelfAndTrap() {
        val node = com.zen.blaster.model.Node("VLESS", "Test", "1.1.1.1", 443, uuid = "11111111-1111-1111-1111-111111111111")
        val cfg = ConfigBuilder.build(
            node, false, false, true, false,
            includeApps = setOf("com.example.browser", com.zen.blaster.BuildConfig.APPLICATION_ID, ConfigBuilder.TRAP_PKG),
        )
        val tun = cfg.getJSONArray("inbounds").getJSONObject(0)
        assertTrue(tun.has("include_package"))
        assertFalse(tun.has("exclude_package"))
        val inc = tun.getJSONArray("include_package")
        assertEquals(1, inc.length())
        assertEquals("com.example.browser", inc.getString(0))
        assertEquals("gvisor", tun.getString("stack"))
    }
}
