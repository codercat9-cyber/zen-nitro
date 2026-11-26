package com.zen.blaster.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  ПЕРЕНОС МЕЖДУ ОБЫЧНЫМ ZEN И СТЕЛС-ВЕРСИЕЙ, 26.11.2026.
//
//  Стелс-сборка (com.lumen.pad) для Android — другое приложение: свои данные,
//  ни одной подписки. Человек открыл её — «а куда пропали все мои ноды». Чужие
//  данные Android не отдаёт, поэтому переносит само приложение: кнопка в
//  настройках собирает подписки, профили Amnezia и главные настройки и отдаёт
//  их второй версии явным запуском её TransferActivity. Принять может только
//  приложение с нашей подписью (разрешение уровня signature) — посторонний
//  ни отправить, ни перехватить пакет не сможет.
// ============================================================================
object Transfer {

    const val EXTRA = "zen_transfer"
    val target: String get() = if (com.zen.blaster.BuildConfig.STEALTH) "com.zen.nitro" else "com.lumen.pad"
    val targetName: String get() = if (com.zen.blaster.BuildConfig.STEALTH) "обычную версию" else "стелс-версию"

    fun export(p: Prefs): String = JSONObject()
        .put("v", 1)
        .put("subs", JSONArray().apply { p.subscriptions().forEach { put(JSONObject().put("name", it.name).put("url", it.url)) } })
        .put("awg", JSONArray().apply { p.awgProfiles().forEach { put(it.toJson()) } })
        .put("splitApps", JSONArray(p.splitApps().toList()))
        .put("routeBlock", p.routeBlock).put("routeProxy", p.routeProxy).put("routeDirect", p.routeDirect)
        .put("geoRouting", p.geoRouting).put("killSwitch", p.killSwitch)
        .put("antiMl", p.antiMl).put("adBlock", p.adBlock).put("themeId", p.themeId)
        .toString()

    // Сливаем, а не затираем: то, что уже есть во второй версии, остаётся.
    // Возвращает, сколько подписок и профилей добавилось.
    fun import(ctx: Context, json: String): Pair<Int, Int> {
        val p = Prefs(ctx)
        val o = JSONObject(json)
        var subs = 0; var awg = 0
        o.optJSONArray("subs")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let {
            if (p.addSubscription(it.optString("name"), it.optString("url"))) subs++ } }
        val have = p.awgProfiles().map { it.name }.toSet()
        o.optJSONArray("awg")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let {
            val pr = com.zen.blaster.model.AwgProfile.fromJson(it)
            if (pr.name !in have) { p.addAwgProfile(pr); awg++ } } }
        o.optJSONArray("splitApps")?.let { a ->
            val set = (0 until a.length()).map { a.getString(it) }.toSet()
            if (set.isNotEmpty() && p.splitApps().isEmpty()) p.setSplitApps(set) }
        fun str(k: String, set: (String) -> Unit, cur: String) { val v = o.optString(k); if (v.isNotEmpty() && cur.isEmpty()) set(v) }
        str("routeBlock", { p.routeBlock = it }, p.routeBlock)
        str("routeProxy", { p.routeProxy = it }, p.routeProxy)
        str("routeDirect", { p.routeDirect = it }, p.routeDirect)
        if (o.has("geoRouting")) p.geoRouting = o.optBoolean("geoRouting")
        if (o.has("killSwitch")) p.killSwitch = o.optBoolean("killSwitch")
        if (o.has("antiMl")) p.antiMl = o.optBoolean("antiMl")
        if (o.has("adBlock")) p.adBlock = o.optBoolean("adBlock")
        o.optString("themeId").takeIf { it.isNotEmpty() }?.let { p.themeId = it }
        Blackbox.note("📦 перенос из второй версии Zen: подписок +$subs, профилей Amnezia +$awg")
        return subs to awg
    }
}
