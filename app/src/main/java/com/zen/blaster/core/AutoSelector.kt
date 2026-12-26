package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  Пользовательский AutoSelector (поверх sing-box urltest, без raw от панели).
//  Фильтры: regex имени, коды стран (+ "!RU"), нужные сервисы, порог maxRttMs,
//  приоритетные тиры (regex по убыванию приоритета), свежесть замеров.
// ============================================================================
data class AutoSelectorProfile(
    val id: String,
    val name: String,
    val includeRegex: String = "",
    val countries: List<String> = emptyList(),        // "NL", "DE", "!RU"
    val requiredServices: List<String> = emptyList(), // "openai", "anthropic", "gemini"
    val maxRttMs: Int = 0,
    val tiers: List<String> = emptyList(),            // regex-правила по приоритету
    val testUrl: String = "https://www.gstatic.com/generate_204",
    val intervalSec: Int = 300,
    val toleranceMs: Int = 80,
    val maxMembers: Int = 8,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("includeRegex", includeRegex)
        .put("countries", JSONArray(countries))
        .put("requiredServices", JSONArray(requiredServices))
        .put("maxRttMs", maxRttMs)
        .put("tiers", JSONArray(tiers))
        .put("testUrl", testUrl)
        .put("intervalSec", intervalSec)
        .put("toleranceMs", toleranceMs)
        .put("maxMembers", maxMembers)

    companion object {
        private fun strList(a: JSONArray?): List<String> =
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }

        fun fromJson(o: JSONObject) = AutoSelectorProfile(
            id = o.optString("id"),
            name = o.optString("name"),
            includeRegex = o.optString("includeRegex"),
            countries = strList(o.optJSONArray("countries")),
            requiredServices = strList(o.optJSONArray("requiredServices")),
            maxRttMs = o.optInt("maxRttMs", 0),
            tiers = strList(o.optJSONArray("tiers")),
            testUrl = o.optString("testUrl", "https://www.gstatic.com/generate_204"),
            intervalSec = o.optInt("intervalSec", 300).coerceAtLeast(30),
            toleranceMs = o.optInt("toleranceMs", 80).coerceAtLeast(0),
            maxMembers = o.optInt("maxMembers", 8).coerceIn(1, 32),
        )
    }
}

object AutoSelector {

    private const val LATENCY_TTL_MS = 6 * 3600_000L

    data class Selection(
        val members: List<Node>,
        val skipped: Map<String, Int>,
    )

    fun parseList(raw: String): List<AutoSelectorProfile> = try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { AutoSelectorProfile.fromJson(it) }?.takeIf { it.id.isNotBlank() }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    fun serializeList(list: List<AutoSelectorProfile>): String =
        JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

    // Выделяет код страны из поля или имени ноды (например "NL", "🇩🇪 DE").
    private val CC_TOKEN = Regex("""\b([A-Z]{2})\b""")

    private fun extractCountry(n: Node, countryLookup: (Node) -> String): String {
        val known = countryLookup(n).trim().uppercase()
        if (known.length == 2) return known
        val up = n.name.uppercase()
        return CC_TOKEN.find(up)?.groupValues?.get(1).orEmpty()
    }

    fun select(
        profile: AutoSelectorProfile,
        nodes: List<Node>,
        now: Long = System.currentTimeMillis(),
        countryLookup: (Node) -> String = { "" },
        serviceOkLookup: (Node, String) -> Boolean? = { _, _ -> null },
    ): Selection {
        val skipped = linkedMapOf<String, Int>()
        fun skip(reason: String) { skipped[reason] = (skipped[reason] ?: 0) + 1 }

        val nameRx = profile.includeRegex.trim().takeIf { it.isNotEmpty() }?.let {
            runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull() ?: return Selection(emptyList(), mapOf("invalid_regex" to 1))
        }
        val includeCc = profile.countries.map { it.trim().uppercase() }.filter { it.isNotEmpty() && !it.startsWith("!") }.toSet()
        val excludeCc = profile.countries.map { it.trim().uppercase() }.filter { it.startsWith("!") }.map { it.drop(1).trim() }.filter { it.isNotEmpty() }.toSet()
        val tierRx = profile.tiers.mapNotNull { t -> t.trim().takeIf { it.isNotEmpty() }?.let { runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull() } }

        val qualifying = mutableListOf<Node>()
        val overCap = mutableListOf<Node>()

        for (n in nodes) {
            if (!Chains.eligible(n)) {
                skip("unsupported"); continue
            }
            if (nameRx != null && !nameRx.containsMatchIn(n.name)) {
                skip("name"); continue
            }
            if (includeCc.isNotEmpty() || excludeCc.isNotEmpty()) {
                val cc = extractCountry(n, countryLookup)
                if (cc.isEmpty() || cc in excludeCc || (includeCc.isNotEmpty() && cc !in includeCc)) {
                    skip("country"); continue
                }
            }
            if (profile.requiredServices.isNotEmpty()) {
                var ok = true
                for (svc in profile.requiredServices) {
                    val res = serviceOkLookup(n, svc.lowercase())
                    if (res != true) {
                        skip(if (res == false) "service" else "service_unchecked")
                        ok = false
                        break
                    }
                }
                if (!ok) continue
            }
            val freshPing = n.ping > 0 && (n.pingAt <= 0L || now - n.pingAt <= LATENCY_TTL_MS)
            if (profile.maxRttMs > 0 && freshPing && n.ping >= profile.maxRttMs) {
                overCap += n
                continue
            }
            qualifying += n
        }

        val pool = if (qualifying.isNotEmpty()) qualifying else overCap
        fun tierOf(n: Node): Int {
            val idx = tierRx.indexOfFirst { it.containsMatchIn(n.name) }
            return if (idx >= 0) idx else tierRx.size
        }
        val ranked = pool.sortedWith(
            compareBy<Node> { tierOf(it) }
                .thenBy { if (it.ping > 0 && (it.pingAt <= 0L || now - it.pingAt <= LATENCY_TTL_MS)) 0 else 1 }
                .thenBy { if (it.ping > 0) it.ping else Int.MAX_VALUE }
                .thenByDescending { it.lastOkAt }
        ).distinctBy { NodeConfig.traitKey(it) }.take(profile.maxMembers)

        return Selection(ranked, skipped)
    }

    fun buildOutbounds(
        profile: AutoSelectorProfile,
        members: List<Node>,
        ds: String,
        armor: Boolean,
        fp: String,
        buildSingle: (Node, String, Boolean, Boolean, String) -> JSONObject,
    ): JSONArray {
        require(members.isNotEmpty()) { "AutoSelector «${profile.name}»: нет подходящих узлов" }
        val arr = JSONArray()
        val tags = JSONArray()
        members.forEachIndexed { idx, n ->
            val tag = "sel-$idx"
            tags.put(tag)
            arr.put(buildSingle(n, ds, false, armor, fp).put("tag", tag))
        }
        arr.put(JSONObject()
            .put("type", "urltest")
            .put("tag", "proxy")
            .put("outbounds", tags)
            .put("url", profile.testUrl)
            .put("interval", "${profile.intervalSec}s")
            .put("tolerance", profile.toleranceMs)
            .put("interrupt_exist_connections", true))
        return arr
    }
}
