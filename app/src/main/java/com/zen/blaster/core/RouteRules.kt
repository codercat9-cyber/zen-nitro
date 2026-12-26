package com.zen.blaster.core

import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  Структурированные правила маршрутизации (Phase 4).
//  Поддерживают автоматическую миграцию из старых полей routeBlock/routeProxy/routeDirect.
// ============================================================================
data class RouteRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val domains: List<String> = emptyList(),
    val domainSuffix: List<String> = emptyList(),
    val ipCidr: List<String> = emptyList(),
    val ports: List<String> = emptyList(),        // "443", "8000-9000"
    val sourcePorts: List<String> = emptyList(),
    val network: String = "",                      // "" | "tcp" | "udp"
    val protocol: String = "",                     // "" | "dns" | "http" | "tls" | "quic"
    val ruleSet: List<String> = emptyList(),
    val packages: List<String> = emptyList(),
    val action: String = "proxy",                  // "proxy" | "direct" | "reject" | "<tag>"
    val dnsServer: String = "",                    // "" | "remote-dns" | "ru-dns" | "boot-dns" | "reject"
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("enabled", enabled)
        .put("domains", JSONArray(domains))
        .put("domainSuffix", JSONArray(domainSuffix))
        .put("ipCidr", JSONArray(ipCidr))
        .put("ports", JSONArray(ports))
        .put("sourcePorts", JSONArray(sourcePorts))
        .put("network", network)
        .put("protocol", protocol)
        .put("ruleSet", JSONArray(ruleSet))
        .put("packages", JSONArray(packages))
        .put("action", action)
        .put("dnsServer", dnsServer)

    fun toSingBoxRule(): JSONObject? {
        if (!enabled) return null
        val o = JSONObject()
        if (domains.isNotEmpty()) o.put("domain", JSONArray(domains))
        if (domainSuffix.isNotEmpty()) o.put("domain_suffix", JSONArray(domainSuffix))
        if (ipCidr.isNotEmpty()) o.put("ip_cidr", JSONArray(ipCidr))
        val exactPorts = ports.mapNotNull { it.trim().toIntOrNull() }
        val rangePorts = ports.filter { it.contains('-') }.map { it.replace('-', ':') }
        if (exactPorts.isNotEmpty()) o.put("port", JSONArray(exactPorts))
        if (rangePorts.isNotEmpty()) o.put("port_range", JSONArray(rangePorts))
        val exactSrc = sourcePorts.mapNotNull { it.trim().toIntOrNull() }
        val rangeSrc = sourcePorts.filter { it.contains('-') }.map { it.replace('-', ':') }
        if (exactSrc.isNotEmpty()) o.put("source_port", JSONArray(exactSrc))
        if (rangeSrc.isNotEmpty()) o.put("source_port_range", JSONArray(rangeSrc))
        if (network.isNotEmpty()) o.put("network", network)
        if (protocol.isNotEmpty()) o.put("protocol", protocol)
        if (ruleSet.isNotEmpty()) o.put("rule_set", JSONArray(ruleSet))
        if (packages.isNotEmpty()) o.put("package_name", JSONArray(packages))
        if (o.length() == 0) return null
        when (action) {
            "reject" -> o.put("action", "reject")
            else -> o.put("outbound", action)
        }
        return o
    }

    fun toSingBoxDnsRule(): JSONObject? {
        if (!enabled || (domains.isEmpty() && domainSuffix.isEmpty() && ruleSet.isEmpty())) return null
        val srv = dnsServer.ifEmpty {
            when (action) {
                "reject" -> "reject"
                "direct" -> "ru-dns"
                "proxy" -> "remote-dns"
                else -> return null
            }
        }
        val o = JSONObject()
        if (domains.isNotEmpty()) o.put("domain", JSONArray(domains))
        if (domainSuffix.isNotEmpty()) o.put("domain_suffix", JSONArray(domainSuffix))
        if (ruleSet.isNotEmpty()) o.put("rule_set", JSONArray(ruleSet))
        if (srv == "reject") o.put("action", "reject") else o.put("server", srv)
        return o
    }

    companion object {
        private fun list(a: JSONArray?): List<String> =
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).trim().takeIf(String::isNotEmpty) }

        fun fromJson(o: JSONObject) = RouteRule(
            id = o.optString("id"),
            name = o.optString("name"),
            enabled = o.optBoolean("enabled", true),
            domains = list(o.optJSONArray("domains")),
            domainSuffix = list(o.optJSONArray("domainSuffix")),
            ipCidr = list(o.optJSONArray("ipCidr")),
            ports = list(o.optJSONArray("ports")),
            sourcePorts = list(o.optJSONArray("sourcePorts")),
            network = o.optString("network"),
            protocol = o.optString("protocol"),
            ruleSet = list(o.optJSONArray("ruleSet")),
            packages = list(o.optJSONArray("packages")),
            action = o.optString("action", "proxy"),
            dnsServer = o.optString("dnsServer"),
        )
    }
}

object RouteRules {

    private val CIDR = Regex("^[0-9a-fA-F:.]+(/[0-9]{1,3})?$")
    private fun isIpOrCidr(s: String) = CIDR.matches(s) && (s.count { it == '.' } == 3 || s.contains(':'))

    fun parseList(raw: String): List<RouteRule> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(RouteRule::fromJson)?.takeIf { r -> r.id.isNotBlank() } }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun serializeList(list: List<RouteRule>): String =
        JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

    // Безболезненная миграция старых текстовых списков routeBlock/routeProxy/routeDirect.
    // Домены и IP/CIDR разделяем на разные правила: в sing-box поля внутри одного rule объединяются по И (AND).
    fun migrateLegacy(block: String, proxy: String, direct: String): List<RouteRule> {
        fun build(id: String, name: String, raw: String, action: String, dns: String): List<RouteRule> {
            val lines = raw.lines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) return emptyList()
            val ips = lines.filter { isIpOrCidr(it) }.map {
                if (it.contains('/')) it else if (it.contains(':')) "$it/128" else "$it/32"
            }
            val doms = lines.filter { !isIpOrCidr(it) }.map { it.removePrefix("*.").removePrefix(".").lowercase() }
            return buildList {
                if (doms.isNotEmpty()) add(RouteRule(id = "$id-dom", name = "$name (домены)", domainSuffix = doms, action = action, dnsServer = dns))
                if (ips.isNotEmpty()) add(RouteRule(id = "$id-ip", name = "$name (IP)", ipCidr = ips, action = action, dnsServer = dns))
            }
        }
        return build("legacy-block", "Блокировать", block, "reject", "reject") +
            build("legacy-proxy", "Через туннель", proxy, "proxy", "remote-dns") +
            build("legacy-direct", "Напрямую", direct, "direct", "ru-dns")
    }

    fun loadOrMigrate(prefs: Prefs): List<RouteRule> {
        val raw = prefs.routeRulesJson
        if (raw.isNotBlank()) return parseList(raw)
        return migrateLegacy(prefs.routeBlock, prefs.routeProxy, prefs.routeDirect)
    }
}
