package com.zen.blaster.model

import java.util.Locale

/** Presentation only. Never change profile names used as keys or provider settings. */
object ServerLabels {
    private val spaces = Regex("""[\s\p{Z}\u200B\uFEFF\u2060\u202A-\u202E\u2066-\u2069]+""")
    private val flag = Regex("""[\x{1F1E6}-\x{1F1FF}]{2}""")
    private val country = Regex("""(?:^|\.)(?:awg|wg|vpn)-([a-z]{2})-pool\d*(?:[.-]|$)""", RegexOption.IGNORE_CASE)
    private val number = Regex("""^(?:awg|wg|vpn)[-_](\d+)(?:\.|$)""", RegexOption.IGNORE_CASE)
    private val iso = Locale.getISOCountries().toSet()
    private val version = Regex("""(?:^|[^\d])(\d+\.\d+)(?:\.|$|\s)""")

    fun title(name: String, fallback: String): String {
        val text = name.replace(spaces, " ").trim()
        return when {
            text.none { !it.isWhitespace() && it.category != CharCategory.FORMAT && it != '\uFE0F' } -> fallback
            flag.matches(text) -> "$text $fallback"
            else -> text
        }
    }

    fun awgTitle(p: AwgProfile): String {
        val text = title(p.name, "Amnezia")
        if (flag.containsMatchIn(text)) return text
        val code = country.find(p.host)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        if (code == null || code !in iso) return text
        val emoji = code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
        return "$emoji $text"
    }

    // Only use a server number explicitly encoded by the provider. Never use a peer key or list index.
    fun serverId(host: String): String? = number.find(host)?.groupValues?.get(1)

    fun awgDetails(p: AwgProfile, core: String): String {
        val branch = version.find(core)?.groupValues?.get(1)
        val label = when {
            branch == null -> p.badge()
            p.badge() == "AWG 3" && branch.startsWith("3.") -> "Ядро AWG $branch"
            else -> "${p.badge()} · ядро $branch"
        }
        return label + (serverId(p.host)?.let { "  ·  ID $it" } ?: "")
    }

    fun address(p: AwgProfile, ip: String?): String {
        val addr = ip?.takeIf { it.isNotBlank() } ?: return p.host.ifBlank { "Адрес не указан" }
        return "IP " + (if (':' in addr) "[$addr]" else addr) + ":" + p.port
    }
}
