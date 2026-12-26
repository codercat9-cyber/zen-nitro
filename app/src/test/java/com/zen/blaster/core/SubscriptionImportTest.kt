package com.zen.blaster.core

import com.zen.blaster.model.Subscription
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class SubscriptionImportTest {
    private val feed = Subscription("First", "https://fastlanehosting.ru/sub/id_1234")
    private val page = Subscription("Second", "https://fastlanehosting.ru/tid/123456789/uid/id_1234/download")
    private val hy = "hysteria2://secret@example.org:443?sni=example.org&obfs=salamander&obfs-password=test#AT"

    @Test fun onlyCollapseMatchingFastLaneAccount() {
        for (pair in listOf(listOf(feed, page), listOf(page, feed)))
            assertEquals(listOf(feed, page), SubscriptionSources.groups(pair).single())
        assertEquals(listOf(page), SubscriptionSources.groups(listOf(page)).single())
        for (other in listOf(page.url.replace("1234", "1235"), page.url + "?token=other",
            page.url.replace("fastlanehosting.ru", "example.org"))) {
            assertEquals(2, SubscriptionSources.groups(listOf(feed, page.copy(url = other))).size)
        }
    }

    @Test fun labelsDoNotExposeTokensOrPasswords() {
        assertEquals("fastlanehosting.ru", SubscriptionSources.display(feed.url))
        assertEquals("Hysteria2", SubscriptionSources.display(hy))
        assertEquals(SubscriptionSources.key(feed.url), SubscriptionSources.key(feed.url + "#label"))
        assertNotEquals(SubscriptionSources.key(feed.url), SubscriptionSources.key(feed.url + "?k=2"))
    }

    @Test fun base64WrappedJsonAndBom() {
        val box = """{"outbounds":[{"type":"hysteria2","tag":"AT","server":"example.org","server_port":443,"password":"test","tls":{"enabled":true,"server_name":"example.org"}}]}"""
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(box.toByteArray())
        for (text in listOf(box, "\uFEFF" + b64.chunked(21).joinToString("\r\n"))) {
            val node = Subscriptions.decode(text).single()
            assertEquals("Hysteria2",node.type)
            assertEquals(443,node.port)
        }
    }

    @Test fun preserveValidLinesAndRejectWebPage() {
        val links = "\uFEFF$hy\nvmess://wrong\n" + hy.replace("#AT","#LV")
        val encoded = Base64.getEncoder().encodeToString(links.toByteArray())
        for (input in listOf(links, encoded)) {
            val nodes = Subscriptions.decode(input)
            assertEquals(2,nodes.size)
            assertTrue(nodes.all { it.hopPorts.isEmpty() && it.port == 443 && it.obfsPw == "test" })
        }
        assertTrue(Subscriptions.decode("<html>\n$hy\n</html>").isEmpty())
    }

    @Test fun pairTxtAndJsonOnlyWhenBothWereSavedForTheSameId() {
        val json = Subscription("Example", "https://example.org/subs/12345678-0000-4000-8000-0123456789ab")
        val txt = Subscription("Example (2)", json.url + ".txt")
        val groups = SubscriptionSources.groups(listOf(json, txt))
        assertEquals(listOf(txt, json), groups.single())
        assertEquals(mapOf(txt.url to json.url), SubscriptionSources.alternatives(groups))
        assertEquals(2, SubscriptionSources.groups(listOf(json, txt.copy(url = txt.url.replace("example.org", "another.org")))).size)
        assertTrue(SubscriptionSources.alternatives(SubscriptionSources.groups(listOf(json))).isEmpty())
    }

    @Test fun flatXrayAndLegacyOutbounds() {
        val user = """{"id":"test-id","encryption":"none"}"""
        val flat = """{"address":"example.org","port":443,"id":"test-id","encryption":"none"}"""
        val legacy = """{"vnext":[{"address":"example.org","port":443,"users":[$user]}]}"""
        for (settings in listOf(flat, legacy)) {
            val body = """[{"remarks":"A","outbounds":[{"protocol":"vless","settings":$settings,"streamSettings":{"network":"xhttp","security":"tls","tlsSettings":{"serverName":"example.org"},"xhttpSettings":{"path":"/test"}}}]}]"""
            val n = Subscriptions.decode(body).single()
            assertEquals("VLESS", n.type)
            assertEquals("test-id", n.uuid)
            assertEquals("example.org", n.sni)
            assertEquals("xhttp", n.transport)
            assertEquals("/test", n.path)
        }
    }
}
