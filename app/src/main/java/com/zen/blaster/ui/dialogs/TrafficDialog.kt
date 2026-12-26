package com.zen.blaster.ui.dialogs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zen.blaster.core.TrafficStore
import com.zen.blaster.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun TrafficDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val cs = MaterialTheme.colorScheme
    var periodIdx by remember { mutableIntStateOf(0) } // 0=24h, 1=7d, 2=30d, 3=90d
    var routeIdx by remember { mutableIntStateOf(0) }  // 0=all, 1=proxy, 2=direct
    var rows by remember { mutableStateOf<List<TrafficStore.Row>>(emptyList()) }

    val periodSecs = when (periodIdx) {
        1 -> 7L * TrafficStore.DAY_SECS
        2 -> 30L * TrafficStore.DAY_SECS
        3 -> 90L * TrafficStore.DAY_SECS
        else -> TrafficStore.DAY_SECS
    }
    val bucketSecs = if (periodIdx == 0) TrafficStore.HOUR_SECS else TrafficStore.DAY_SECS
    val routeFilter = when (routeIdx) {
        1 -> "proxy"
        2 -> "direct"
        else -> null
    }

    LaunchedEffect(periodIdx, routeIdx) {
        rows = withContext(Dispatchers.IO) {
            runCatching {
                val now = System.currentTimeMillis() / 1000L
                TrafficStore(ctx).use { it.queryTotals(now - periodSecs, routeFilter) }
            }.getOrDefault(emptyList())
        }
    }

    val byProfile = remember(rows, routeFilter) {
        TrafficStore.aggregateByProfile(rows, routeFilter)
            .entries.sortedByDescending { it.value.first + it.value.second }
    }
    val totalRx = rows.sumOf { it.rx }
    val totalTx = rows.sumOf { it.tx }
    val buckets = remember(rows, bucketSecs) {
        rows.groupBy { TrafficStore.bucketStart(it.bucketTs, bucketSecs) }
            .entries.sortedBy { it.key }
            .map { e -> e.key to e.value.sumOf { it.rx + it.tx } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("История трафика") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf("24ч", "7д", "30д", "90д").forEachIndexed { i, lbl ->
                        SegmentedButton(
                            selected = periodIdx == i,
                            onClick = { periodIdx = i },
                            shape = SegmentedButtonDefaults.itemShape(i, 4),
                        ) { Text(lbl) }
                    }
                }
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf("Все", "Proxy", "Direct").forEachIndexed { i, lbl ->
                        SegmentedButton(
                            selected = routeIdx == i,
                            onClick = { routeIdx = i },
                            shape = SegmentedButtonDefaults.itemShape(i, 3),
                        ) { Text(lbl) }
                    }
                }
                Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Приём (↓)", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            Text(fmtBytes(totalRx), style = MaterialTheme.typography.titleMedium.tabular(), color = cs.primary)
                        }
                        Column {
                            Text("Отдача (↑)", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            Text(fmtBytes(totalTx), style = MaterialTheme.typography.titleMedium.tabular(), color = cs.secondary)
                        }
                    }
                }
                if (buckets.isNotEmpty()) {
                    val maxVal = buckets.maxOf { it.second }.coerceAtLeast(1L)
                    val barColor = cs.primary
                    val trackColor = cs.surfaceContainerHighest
                    Canvas(modifier = Modifier.fillMaxWidth().height(96.dp).padding(vertical = 4.dp)) {
                        val n = buckets.size.coerceAtLeast(1)
                        val gap = 4.dp.toPx()
                        val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)
                        buckets.forEachIndexed { idx, (_, v) ->
                            val x = idx * (barW + gap)
                            drawRoundRect(
                                color = trackColor,
                                topLeft = Offset(x, 0f),
                                size = Size(barW, size.height),
                                cornerRadius = CornerRadius(4f, 4f),
                            )
                            val h = (v.toFloat() / maxVal.toFloat()) * size.height
                            if (h > 0f) {
                                drawRoundRect(
                                    color = barColor,
                                    topLeft = Offset(x, size.height - h),
                                    size = Size(barW, h),
                                    cornerRadius = CornerRadius(4f, 4f),
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Данных за этот период пока нет. Статистика сбрасывается раз в минуту во время работы VPN.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                if (byProfile.isNotEmpty()) {
                    HorizontalDivider()
                    Text("По профилям", style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                    byProfile.take(15).forEach { (name, pair) ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = name.ifEmpty { "—" },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            Text(
                                text = "↓ ${fmtBytes(pair.first)} · ↑ ${fmtBytes(pair.second)}",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}

private fun fmtBytes(b: Long): String = when {
    b >= 1024L * 1024L * 1024L -> "%.2f ГБ".format(b / (1024.0 * 1024.0 * 1024.0))
    b >= 1024L * 1024L -> "%.1f МБ".format(b / (1024.0 * 1024.0))
    b >= 1024L -> "%.0f КБ".format(b / 1024.0)
    else -> "$b Б"
}
