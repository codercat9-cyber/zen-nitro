package com.zen.blaster.core

import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  ТУННЕЛЬ ДЛЯ КОМПЬЮТЕРА ЧЕРЕЗ ТЕЛЕФОН-МОДЕМ, 26.11.2026.
//
//  Задача оператора: «пускать прокси и туннель через телефон на USB-модем».
//  Прокси уже есть — «Раздача на компьютер» слушает 0.0.0.0:2080 с паролем.
//  А ТУННЕЛЬ телефон компьютеру не даст: трафик раздачи (USB, Wi-Fi-точка)
//  Android без root пускает МИМО VPN, это не обходится изнутри телефона.
//
//  Поэтому туннель поднимает сам компьютер: sing-box на ПК заводит свой TUN и
//  отдаёт весь трафик в прокси Zen на телефоне — по кабелю, через USB-модем.
//  Все программы компьютера идут через туннель телефона без настройки каждой.
//  Здесь — готовый конфиг: адрес телефона, логин и пароль уже вписаны.
//  Запуск на ПК: Linux — `sudo sing-box run -c zen-pc.json`,
//  Windows — `sing-box.exe run -c zen-pc.json` от администратора.
// ============================================================================
object PcTunnel {

    // Адрес телефона для ПК: сначала раздача по USB, потом по Wi-Fi, потом любой.
    fun phoneIp(): String {
        val a = LanInfo.addresses()
        return (a.firstOrNull { it.kind == "раздача по USB" } ?: a.firstOrNull { it.kind.startsWith("раздача") }
            ?: a.firstOrNull())?.ip.orEmpty()
    }

    fun config(phoneIp: String, port: Int, user: String, pass: String): String {
        val ip = phoneIp.trim()
        require(ip.isNotEmpty() && Resolver.isIpLiteral(ip)) { "Некорректный адрес телефона для прокси ПК" }
        val socks = JSONObject().put("type", "socks").put("tag", "zen")
            .put("server", ip).put("server_port", port).put("version", "5")
        if (pass.isNotEmpty()) socks.put("username", user).put("password", pass)
        return JSONObject()
            .put("log", JSONObject().put("level", "warn"))
            // Имена — шифрованным DoH через телефон: провайдер ПК не видит запросы.
            .put("dns", JSONObject()
                .put("servers", JSONArray().put(JSONObject().put("tag", "remote").put("type", "https")
                    .put("server", "1.1.1.1").put("server_port", 443).put("path", "/dns-query")
                    .put("detour", "zen")))
                .put("final", "remote").put("strategy", "ipv4_only"))
            .put("inbounds", JSONArray().put(JSONObject().put("type", "tun").put("tag", "tun-in")
                .put("address", JSONArray().put("172.31.66.1/30").put("fdfe:dcba:9876::1/126"))
                .put("auto_route", true).put("strict_route", true).put("stack", "mixed")))
            .put("outbounds", JSONArray().put(socks).put(JSONObject().put("type", "direct").put("tag", "direct")))
            .put("route", JSONObject()
                .put("rules", JSONArray()
                    .put(JSONObject().put("action", "sniff"))
                    .put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
                    // Закрываем утечку IPv6 на ПК.
                    .put(JSONObject().put("ip_version", 6).put("action", "reject"))
                    // Сам телефон — напрямую, иначе петля: прокси через прокси.
                    .put(JSONObject().put("ip_cidr", JSONArray().put(if (ip.contains(':')) "$ip/128" else "$ip/32"))
                        .put("outbound", "direct"))
                    .put(JSONObject().put("ip_is_private", true).put("outbound", "direct")))
                .put("final", "zen")
                .put("auto_detect_interface", true)
                .put("default_domain_resolver", "remote"))
            .toString(2)
    }
}
