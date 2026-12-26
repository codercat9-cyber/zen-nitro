package com.zen.blaster.core

import com.zen.blaster.model.Subscription
import java.net.URI
import java.util.Locale

/** Group only known aliases. Stored URLs, access tokens and manual configs stay intact. */
internal object SubscriptionSources {
    private val fastPanel = Regex("""https://fastlanehosting\.ru/tid/[0-9]+/uid/([a-zA-Z0-9_-]+)/[a-zA-Z]+/?""")
    private val jsonFeed = Regex("""https://[a-zA-Z0-9.-]+/subs/[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}""")

    private fun direct(url: String): String? =
        fastPanel.matchEntire(url)?.let { "https://fastlanehosting.ru/sub/" + it.groupValues[1] }

    fun key(raw: String): String {
        val url = raw.trim()
        if (!url.startsWith("https://") && !url.startsWith("http://")) return url
        return url.substringBefore('#')
    }

    // Only collapse the panel when the matching, explicitly saved feed is present.
    // Never construct a new network destination from an imported URL.
    fun groups(saved: List<Subscription>): List<List<Subscription>> {
        val keys = saved.map { key(it.url) }.toSet()
        return saved.groupBy { s ->
            val k = key(s.url)
            when {
                jsonFeed.matches(k) && "$k.txt" in keys -> "$k.txt"
                else -> direct(k)?.takeIf { it in keys } ?: k
            }
        }.map { (id, entries) -> entries.sortedBy { key(it.url) != id } }
    }

    fun alternatives(groups: List<List<Subscription>>): Map<String, String> =
        groups.mapNotNull { group ->
            val primary = group.first().url
            val alternate = group.firstOrNull {
                jsonFeed.matches(key(it.url)) && key(it.url) + ".txt" == key(primary)
            } ?: return@mapNotNull null
            primary to alternate.url
        }.toMap()

    fun display(raw: String): String {
        val url = raw.trim()
        val scheme = url.substringBefore("://").lowercase(Locale.ROOT)
        return if (scheme == "https" || scheme == "http")
            runCatching { URI(key(url)).host }.getOrNull() ?: "Подписка"
        else when (scheme) {
            "hysteria2", "hy2" -> "Hysteria2"
            "ss" -> "Shadowsocks"
            "vless", "vmess", "tuic", "trojan" -> scheme.uppercase(Locale.ROOT)
            else -> "Конфиг"
        }
    }
}
