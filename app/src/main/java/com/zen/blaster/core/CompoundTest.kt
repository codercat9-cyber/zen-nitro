package com.zen.blaster.core

import com.zen.blaster.model.Node
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

// ============================================================================
//  Пакетный Compound Test (аналог DialogCompoundTest из Throne):
//   1. URL/ping-тест;
//   2. Service Check (только для прошедших шаг 1);
//   3. Speed Test (только для прошедших шаг 2, ограниченный объём).
// ============================================================================
object CompoundTest {

    data class Plan(
        val runUrl: Boolean = true,
        val runServices: Boolean = false,
        val runSpeed: Boolean = false,
        val services: List<String> = emptyList(),
        val concurrency: Int = 3,
    )

    data class NodeResult(
        val node: Node,
        val pingMs: Int = -1,
        val services: Map<String, Boolean> = emptyMap(),
        val bytesDown: Long = 0L,
        val speedError: Boolean = false,
    ) {
        val urlOk: Boolean get() = pingMs in 1..15_000
        val servicesOk: Boolean get() = services.values.all { it }
    }

    fun run(
        nodes: List<Node>,
        plan: Plan,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        urlProbe: (Node) -> Int,
        serviceProbe: (Node, String) -> Boolean = { _, _ -> false },
        speedProbe: (Node) -> Pair<Long, Boolean> = { 0L to false },
        onProgress: (done: Int, total: Int, NodeResult) -> Unit = { _, _, _ -> },
    ): List<NodeResult> {
        if (nodes.isEmpty()) return emptyList()
        val threads = plan.concurrency.coerceIn(1, 4)
        val exec = Executors.newFixedThreadPool(threads)
        return try {
            val futures = mutableListOf<Future<NodeResult>>()
            for (n in nodes) {
                futures += exec.submit<NodeResult> {
                    if (cancelled.get()) return@submit NodeResult(n)
                    val ping = if (plan.runUrl) urlProbe(n) else n.ping
                    if (plan.runUrl && ping !in 1..15_000) {
                        return@submit NodeResult(n, pingMs = ping)
                    }
                    if (cancelled.get()) return@submit NodeResult(n, pingMs = ping)
                    val svcResults = linkedMapOf<String, Boolean>()
                    if (plan.runServices && plan.services.isNotEmpty()) {
                        for (s in plan.services) {
                            if (cancelled.get()) break
                            svcResults[s] = serviceProbe(n, s)
                        }
                        if (svcResults.values.any { !it }) {
                            return@submit NodeResult(n, pingMs = ping, services = svcResults)
                        }
                    }
                    if (cancelled.get()) return@submit NodeResult(n, pingMs = ping, services = svcResults)
                    val (bytes, err) = if (plan.runSpeed) speedProbe(n) else (0L to false)
                    NodeResult(n, pingMs = ping, services = svcResults, bytesDown = bytes, speedError = err)
                }
            }
            val out = mutableListOf<NodeResult>()
            futures.forEachIndexed { idx, f ->
                val r = f.get()
                out += r
                onProgress(idx + 1, nodes.size, r)
            }
            out
        } finally {
            exec.shutdownNow()
        }
    }
}
