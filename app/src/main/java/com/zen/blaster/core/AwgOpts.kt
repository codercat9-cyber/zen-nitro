package com.zen.blaster.core

import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  Настройки Zen, которые касаются и туннеля Amnezia (3.9.9).
//
//  Служба Amnezia живёт в своём процессе (:awg), а у каждого процесса своя
//  копия настроек в памяти: переключатель, сдвинутый в приложении, процесс
//  :awg увидел бы только после своего перезапуска. Поэтому то, что нужно
//  туннелю, едет вместе с командой «подключить» — так же, как профиль.
//
//  До 3.9.9 Amnezia не видела ни одной из этих настроек: «держать телефон
//  бодрствующим» (на Xiaomi включено с завода — HyperOS иначе усыпляет
//  процесс, и туннель замирает в кармане), kill switch, авто-реконнект,
//  приложения мимо туннеля, маскировку от ИИ.
// ============================================================================
data class AwgOpts(
    val holdAwake: Boolean = false,
    val killSwitch: Boolean = false,
    val autoReconnect: Boolean = true,
    val antiMl: Boolean = false,
    // Приложения мимо туннеля (тот же список, что у sing-box, — при
    // включённом обходе РУ).
    val bypassApps: Set<String> = emptySet(),
    val includeApps: Set<String> = emptySet()
) {
    fun toJson(): String = JSONObject()
        .put("holdAwake", holdAwake).put("killSwitch", killSwitch)
        .put("autoReconnect", autoReconnect).put("antiMl", antiMl)
        .put("bypassApps", JSONArray(bypassApps.toList()))
        .put("includeApps", JSONArray(includeApps.toList()))
        .toString()

    companion object {
        fun of(p: Prefs, apps: AppRouting = AppRouting.from(p)) = AwgOpts(
            holdAwake = p.holdAwake, killSwitch = p.killSwitch,
            autoReconnect = p.autoReconnect, antiMl = p.antiMl,
            bypassApps = apps.bypass, includeApps = apps.include
        )

        fun fromJson(s: String?): AwgOpts? = try {
            val o = JSONObject(s ?: return null)
            val a = o.optJSONArray("bypassApps")
            val inc = o.optJSONArray("includeApps")
            AwgOpts(
                holdAwake = o.optBoolean("holdAwake"), killSwitch = o.optBoolean("killSwitch"),
                autoReconnect = o.optBoolean("autoReconnect", true), antiMl = o.optBoolean("antiMl"),
                includeApps = (0 until (inc?.length() ?: 0)).mapNotNull { inc?.optString(it)?.ifEmpty { null } }.toSet(),
                bypassApps = (0 until (a?.length() ?: 0)).mapNotNull { a?.optString(it)?.ifEmpty { null } }.toSet()
            )
        } catch (_: Throwable) { null }
    }
}
