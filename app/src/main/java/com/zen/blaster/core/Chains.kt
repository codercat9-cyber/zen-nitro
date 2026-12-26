package com.zen.blaster.core

import com.zen.blaster.model.Node
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
//  Произвольные цепочки прокси (Нода A → Нода B → … → выход).
//  Первый элемент — входной хоп (к нему дозванивается телефон); последний —
//  выход (получает tag = "proxy" и detour на предыдущий хоп).
// ============================================================================
data class ChainProfile(
    val id: String,
    val name: String,
    val nodeKeys: List<String>,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("nodeKeys", JSONArray(nodeKeys))

    companion object {
        fun fromJson(o: JSONObject): ChainProfile {
            val arr = o.optJSONArray("nodeKeys") ?: JSONArray()
            val keys = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            return ChainProfile(
                id = o.optString("id"),
                name = o.optString("name"),
                nodeKeys = keys,
            )
        }
    }
}

object Chains {
    fun eligible(n: Node) = n.supported() && !n.gone && !XrayEngine.handles(n) &&
        n.transport.lowercase() !in setOf("xhttp", "splithttp", "kcp", "mkcp") &&
        !(n.type == "Shadowsocks" && n.shadowTlsHost.isNotBlank())

    fun key(n: Node) = listOf(n.sub, n.type, n.transport, NodeConfig.keyOf(n)).joinToString("|")

    // Older drafts used host:port. Only accept that key if it uniquely identifies a node.
    fun index(nodes: List<Node>): Map<String, Node> = buildMap {
        for (makeKey in listOf<(Node) -> String>(::key, NodeConfig::traitKey)) {
            nodes.groupBy(makeKey).forEach { (k, candidates) ->
                candidates.singleOrNull()?.let { put(k, it) }
            }
        }
    }


    data class ValidationResult(
        val hops: List<Node>,
        val error: String = "",
    ) {
        val ok: Boolean get() = error.isEmpty()
    }

    fun validate(
        chain: ChainProfile,
        nodesByKey: Map<String, Node>,
    ): ValidationResult {
        if (chain.nodeKeys.size < 2) {
            return ValidationResult(emptyList(), "Цепочка требует минимум 2 узла")
        }
        val seen = HashSet<String>()
        val hops = mutableListOf<Node>()
        for (k in chain.nodeKeys) {
            if (k in seen) {
                return ValidationResult(emptyList(), "Обнаружен цикл или повтор узла: $k")
            }
            val n = nodesByKey[k] ?: return ValidationResult(emptyList(), "Узел не найден: $k")
            if (!eligible(n)) {
                return ValidationResult(emptyList(), "Узел не поддерживается: ${n.name}")
            }
            if (n.raw.isNotEmpty()) {
                return ValidationResult(emptyList(), "Готовый raw-конфиг не может быть звеном цепочки: ${n.name}")
            }
            if (!seen.add(key(n))) return ValidationResult(emptyList(), "Повтор узла в цепочке")
            hops += n
        }
        return ValidationResult(hops)
    }

    fun parseList(raw: String): List<ChainProfile> = try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { ChainProfile.fromJson(it) }?.takeIf { it.id.isNotBlank() }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    fun serializeList(list: List<ChainProfile>): String =
        JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

    // Строит outbounds от внешнего (chain-0) к выходному (proxy).
    // Если exitNode — последний хоп, именно он получает tag = "proxy".
    fun buildOutbounds(
        hops: List<Node>,
        ds: String,
        chainViaDpi: Boolean,
        armor: Boolean,
        fp: String,
        buildSingle: (Node, String, Boolean, Boolean, String) -> JSONObject,
    ): JSONArray {
        val arr = JSONArray()
        hops.forEachIndexed { idx, node ->
            val isFirst = idx == 0
            val isLast = idx == hops.lastIndex
            val tag = if (isLast) "proxy" else "chain-$idx"
            val o = buildSingle(node, ds, isFirst && chainViaDpi, armor, fp)
            o.put("tag", tag)
            if (!isFirst) {
                o.remove("detour")
                o.put("detour", "chain-${idx - 1}")
            }
            arr.put(o)
        }
        return arr
    }
}
