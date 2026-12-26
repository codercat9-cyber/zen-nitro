package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONObject

/** A saved 4.0.x list always keeps its exclusion semantics. */
data class AppRouting(val bypass: Set<String> = emptySet(), val include: Set<String> = emptySet()) {
    companion object {
        fun resolve(mode: String, geo: Boolean, packages: Set<String>): AppRouting = when {
            mode == "include" -> AppRouting(include = packages)
            geo -> AppRouting(bypass = packages)
            else -> AppRouting()
        }
        fun from(p: Prefs) = resolve(p.splitMode, p.geoRouting, p.splitApps())
    }
}

object TunnelProfile {
    data class Built(val name: String, val config: JSONObject)

    // Do not substitute an ordinary node when a profile is unavailable.
    fun build(id: String, chains: List<ChainProfile>, selectors: List<AutoSelectorProfile>,
              nodes: List<Node>, geo: Boolean, ipv6: Boolean, apps: AppRouting,
              geoDir: String? = null, armor: Boolean = true, dpi: Boolean = false,
              viaDpi: Boolean = false, doh: String = "https://1.1.1.1/dns-query",
              direct: String = "https://9.9.9.9/dns-query",
              base: ((Node) -> JSONObject)? = null): Built {
        chains.firstOrNull { "chain:" + it.id == id }?.let { chain ->
            val map = Chains.index(nodes)
            val check = Chains.validate(chain, map)
            require(check.ok) { check.error }
            return Built(chain.name, ConfigBuilder.buildChain(chain, map, geo, ipv6, geoDir,
                armor, dpi, viaDpi, doh, direct, apps, base?.invoke(check.hops.last())))
        }
        val selector = selectors.firstOrNull { "auto:" + it.id == id }
            ?: throw IllegalArgumentException("Профиль удалён. Выберите другой профиль или сервер")
        val members = AutoSelector.select(selector, nodes).members
        require(members.isNotEmpty()) { "Нет доступных серверов по фильтрам AutoSelector" }
        return Built(selector.name, ConfigBuilder.buildAutoSelector(selector, members, geo, ipv6, geoDir,
            armor, doh, direct, apps, base?.invoke(members.first())))
    }

    fun prepare(id: String, p: Prefs, nodes: List<Node>): Built {
        p.applyTuning()
        require(p.vpnEnabled && !p.proxyMode && p.engine == 0) { "Включите VPN в режиме TUN с ядром sing-box" }
        require(p.tunnelEngine != 2) { "Выберите sing-box или автоматический выбор ядра" }
        val apps = AppRouting.from(p)
        return build(id, p.chains(), p.autoSelectors(), nodes, p.geoRouting, p.ipv6, apps,
            p.geoDir(), p.armor, p.dpiEnabled, p.chainVpnViaDpi, p.dnsUrl(), p.preDnsUrl()) { node ->
            ConfigBuilder.build(node, p.geoRouting, p.ipv6, true, p.dpiEnabled, p.geoDir(), p.armor,
                bypassApps = apps.bypass, includeApps = apps.include,
                lanProxy = p.lanProxy, lanUser = p.lanUser, lanPass = if (p.lanProxy) p.ensureLanPass() else "",
                localProxy = p.tunnelMode == "tun_proxy", localUser = p.localUser,
                localPass = if (p.localAuth) p.localPass else "",
                dohUrl = p.dnsUrl(), directDohUrl = p.preDnsUrl())
        }
    }
}
