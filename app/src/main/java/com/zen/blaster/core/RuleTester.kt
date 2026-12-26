package com.zen.blaster.core

import java.net.InetAddress

// ============================================================================
//  Pure-Kotlin тестер правил маршрутизации (аналог dialog_rule_tester.cpp).
//  Показывает, какое правило сработало первым, какой outbound и DNS выбраны.
// ============================================================================
object RuleTester {

    data class Query(
        val hostOrIp: String,
        val port: Int = 443,
        val sourcePort: Int = 0,
        val network: String = "tcp",
        val protocol: String = "",
        val packageName: String = "",
    )

    data class Verdict(
        val matchedRule: RouteRule?,
        val outbound: String,
        val dnsServer: String,
        val reason: String,
    )

    fun evaluate(
        query: Query,
        rules: List<RouteRule>,
        finalOutbound: String = "proxy",
        finalDns: String = "remote-dns",
    ): Verdict {
        val target = query.hostOrIp.trim().lowercase().trimEnd('.')
        val isIp = Resolver.isIpLiteral(target)
        val net = query.network.trim().lowercase()
        val proto = query.protocol.trim().lowercase()
        val pkg = query.packageName.trim()

        for (r in rules) {
            if (!r.enabled) continue
            val matchedReasons = mutableListOf<String>()
            if (r.domains.isNotEmpty()) {
                if (isIp || target !in r.domains.map { it.lowercase() }) continue
                matchedReasons += "domain=$target"
            }
            if (r.domainSuffix.isNotEmpty()) {
                if (isIp || r.domainSuffix.none { s -> val t = s.trimStart('.').lowercase(); target == t || target.endsWith(".$t") }) continue
                matchedReasons += "domain_suffix"
            }
            if (r.ipCidr.isNotEmpty()) {
                if (!isIp || r.ipCidr.none { matchesCidr(target, it) }) continue
                matchedReasons += "ip_cidr"
            }
            if (r.ports.isNotEmpty()) {
                if (!matchesPortList(query.port, r.ports)) continue
                matchedReasons += "port=${query.port}"
            }
            if (r.sourcePorts.isNotEmpty()) {
                if (!matchesPortList(query.sourcePort, r.sourcePorts)) continue
                matchedReasons += "source_port=${query.sourcePort}"
            }
            if (r.network.isNotEmpty()) {
                if (r.network.lowercase() != net) continue
                matchedReasons += "network=$net"
            }
            if (r.protocol.isNotEmpty()) {
                if (r.protocol.lowercase() != proto) continue
                matchedReasons += "protocol=$proto"
            }
            if (r.packages.isNotEmpty()) {
                if (pkg.isEmpty() || pkg !in r.packages) continue
                matchedReasons += "package=$pkg"
            }
            if (matchedReasons.isEmpty()) continue
            val dns = r.dnsServer.ifEmpty {
                when (r.action) {
                    "reject" -> "reject"
                    "direct" -> "ru-dns"
                    "proxy" -> "remote-dns"
                    else -> finalDns
                }
            }
            return Verdict(r, r.action, dns, "Правило «${r.name}» (${matchedReasons.joinToString(", ")})")
        }
        return Verdict(null, finalOutbound, finalDns, "Совпадений нет — применён final: $finalOutbound")
    }

    internal fun matchesPortList(port: Int, specs: List<String>): Boolean {
        if (port <= 0) return false
        for (raw in specs) {
            val t = raw.trim()
            if (t.contains('-')) {
                val a = t.substringBefore('-').trim().toIntOrNull() ?: continue
                val b = t.substringAfter('-').trim().toIntOrNull() ?: continue
                if (port in a..b) return true
            } else {
                if (t.toIntOrNull() == port) return true
            }
        }
        return false
    }

    internal fun matchesCidr(ip: String, cidr: String): Boolean = try {
        val parts = cidr.trim().split('/')
        val addr = InetAddress.getByName(ip).address
        val net = InetAddress.getByName(parts[0]).address
        if (addr.size != net.size) return false
        val maxBits = addr.size * 8
        val prefix = if (parts.size == 2) parts[1].toInt() else maxBits
        if (prefix !in 0..maxBits) return false
        var rem = prefix
        for (i in addr.indices) {
            if (rem <= 0) break
            val mask = if (rem >= 8) 0xFF else ((0xFF shl (8 - rem)) and 0xFF)
            if ((addr[i].toInt() and mask) != (net[i].toInt() and mask)) return false
            rem -= 8
        }
        true
    } catch (_: Throwable) {
        false
    }
}
