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
        .put("v", 2)
        .put("engine", p.engine).put("selectedAwg", p.selectedAwg)
        .put("subs", JSONArray().apply { p.subscriptions().forEach { put(JSONObject().put("name", it.name).put("url", it.url)) } })
        .put("wlLinks", JSONArray(p.wlLinks()))
        .put("manualLinks", JSONArray(p.manualLinks()))
        .put("awg", JSONArray().apply { p.awgProfiles().forEach { put(it.toJson()) } })
        .put("nodeLabels", JSONObject().apply { p.nodeLabels().forEach { (k, v) -> put(k, v) } })
        .put("splitApps", JSONArray(p.splitApps().toList()))
        .put("routeBlock", p.routeBlock).put("routeProxy", p.routeProxy).put("routeDirect", p.routeDirect)
        .put("geoRouting", p.geoRouting).put("killSwitch", p.killSwitch)
        .put("antiMl", p.antiMl).put("adBlock", p.adBlock).put("themeId", p.themeId)
        .put("chains", p.chainsJson).put("autoSelectors", p.autoSelectorsJson)
        .put("routeRules", p.routeRulesJson).put("manualNodes", p.manualNodesJson)
        .put("splitMode", p.splitMode).put("startOnBoot", p.startOnBoot)
        .toString()

    // Автоматическое зеркало подписок и профилей во внутренней закрытой папке
    // приложения (filesDir, не доступно по USB/MTP): пустым набором не затираем.
    fun autoBackup(ctx: Context, p: Prefs = Prefs(ctx)) {
        try {
            if (p.subscriptions().isEmpty() && p.wlLinks().isEmpty() &&
                p.manualLinks().isEmpty() && p.awgProfiles().isEmpty()) return
            val dir = ctx.filesDir
            val out = java.io.File(dir, "zen-auto-backup.json")
            val tmp = java.io.File(dir, "zen-auto-backup.json.tmp")
            tmp.writeText(export(p), Charsets.UTF_8)
            if (!tmp.renameTo(out)) {
                out.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
                tmp.delete()
            }
            // Подчищаем старый открытый файл из external storage после переноса.
            ctx.getExternalFilesDir(null)?.let { ext ->
                runCatching { java.io.File(ext, "zen-auto-backup.json").delete() }
            }
        } catch (_: Throwable) {}
    }

    fun tryRestoreIfEmpty(ctx: Context, p: Prefs = Prefs(ctx)): Boolean = try {
        if (p.subscriptions().isNotEmpty() || p.wlLinks().isNotEmpty() ||
            p.manualLinks().isNotEmpty() || p.awgProfiles().isNotEmpty()) false
        else {
            val internal = java.io.File(ctx.filesDir, "zen-auto-backup.json")
            val legacy = ctx.getExternalFilesDir(null)?.let { java.io.File(it, "zen-auto-backup.json") }
            val f = when {
                internal.isFile && internal.length() > 10 -> internal
                legacy != null && legacy.isFile && legacy.length() > 10 -> legacy
                else -> null
            }
            if (f != null) {
                val (s, a) = import(ctx, f.readText(Charsets.UTF_8), restoreSelection = true)
                if (f === legacy) runCatching { legacy.delete() }
                s > 0 || a > 0 || p.wlLinks().isNotEmpty() || p.manualLinks().isNotEmpty()
            } else false
        }
    } catch (_: Throwable) { false }

    // Сливаем, а не затираем: то, что уже есть во второй версии, остаётся.
    // Возвращает, сколько подписок и профилей добавилось.
    fun import(ctx: Context, json: String, restoreSelection: Boolean = false): Pair<Int, Int> {
        val p = Prefs(ctx)
        val o = JSONObject(json)
        var subs = 0; var awg = 0
        o.optJSONArray("subs")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let {
            if (p.addSubscription(it.optString("name"), it.optString("url"))) subs++ } }
        o.optJSONArray("wlLinks")?.let { a -> for (i in 0 until a.length()) {
            val u = a.optString(i).trim(); if (u.isNotEmpty()) p.addWlLink(u) } }
        o.optJSONArray("manualLinks")?.let { a -> for (i in 0 until a.length()) {
            val u = a.optString(i).trim(); if (u.isNotEmpty()) p.addManualLink(u) } }
        val have = p.awgProfiles().map { it.name }.toSet()
        o.optJSONArray("awg")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let {
            val pr = com.zen.blaster.model.AwgProfile.fromJson(it)
            if (pr.name !in have) { p.addAwgProfile(pr); awg++ } } }
        o.optJSONObject("nodeLabels")?.let { nl ->
            val cur = p.nodeLabels()
            nl.keys().forEach { k -> if (k !in cur) p.setNodeLabel(k, nl.optString(k)) }
        }
        o.optJSONArray("splitApps")?.let { a ->
            val set = (0 until a.length()).map { a.getString(it) }.toSet()
            if (set.isNotEmpty() && p.splitApps().isEmpty()) {
                p.saveRouting(if (o.optString("splitMode") == "include") "include" else "exclude", set)
            } }
        fun str(k: String, set: (String) -> Unit, cur: String) { val v = o.optString(k); if (v.isNotEmpty() && cur.isEmpty()) set(v) }
        str("routeBlock", { p.routeBlock = it }, p.routeBlock)
        str("routeProxy", { p.routeProxy = it }, p.routeProxy)
        str("routeDirect", { p.routeDirect = it }, p.routeDirect)
        if (o.has("geoRouting")) p.geoRouting = o.optBoolean("geoRouting")
        if (o.has("killSwitch")) p.killSwitch = o.optBoolean("killSwitch")
        if (o.has("antiMl")) p.antiMl = o.optBoolean("antiMl")
        if (o.has("adBlock")) p.adBlock = o.optBoolean("adBlock")
        o.optString("themeId").takeIf { it.isNotEmpty() }?.let { p.themeId = it }
        // Restore the selection only on first launch. Merging a second app's
        // profiles must not switch an existing connection.
        if (restoreSelection && awg > 0) {
            val selected = o.optInt("selectedAwg", 0)
            if (selected in p.awgProfiles().indices) p.selectedAwg = selected
            if (o.optInt("engine", 0) == 1) p.engine = 1
        }
        str("chains", { p.chainsJson = it }, p.chainsJson.takeUnless { it == "[]" }.orEmpty())
        str("autoSelectors", { p.autoSelectorsJson = it }, p.autoSelectorsJson.takeUnless { it == "[]" }.orEmpty())
        str("routeRules", { p.routeRulesJson = it }, p.routeRulesJson)
        str("manualNodes", { p.manualNodesJson = it }, p.manualNodesJson.takeUnless { it == "[]" }.orEmpty())
        if (o.has("startOnBoot")) p.startOnBoot = o.optBoolean("startOnBoot")
        autoBackup(ctx, p)
        Blackbox.note("📦 перенос из второй версии Zen: подписок +$subs, профилей Amnezia +$awg")
        return subs to awg
    }
}
