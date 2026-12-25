package com.zen.trap

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.zen.trap.ui.TrapTheme
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val tick = mutableIntStateOf(0)
    private val lastJournalState = androidx.compose.runtime.mutableStateOf("ещё не было")
    private val eventsState = androidx.compose.runtime.mutableStateOf("")
    private val refreshRunnable = Runnable { tick.intValue++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        }
        HuntService.onUpdate = { runOnUiThread { tick.intValue++ } }
        if (HuntService.prefs(this).getBoolean("on", false) && !HuntService.running) {
            startHunt(null)
        }

        setContent {
            TrapTheme {
                androidx.compose.runtime.LaunchedEffect(tick.intValue) {
                    val (jText, evText) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        lastFromJournal() to Hunt.tailLines(Hunt.events(this@MainActivity), 120).reversed().joinToString("\n")
                    }
                    lastJournalState.value = jText
                    eventsState.value = evText
                }
                TrapScreen(
                    tick = tick.intValue,
                    onToggle = {
                        if (HuntService.running) startHunt(HuntService.ACTION_STOP) else startHunt(null)
                        window.decorView.removeCallbacks(refreshRunnable)
                        window.decorView.postDelayed(refreshRunnable, 300)
                    },
                    onRunNow = { startHunt(HuntService.ACTION_NOW) },
                    onSelectInterval = { m ->
                        HuntService.prefs(this).edit().putInt("min", m).apply()
                        tick.intValue++
                    },
                    onShare = { share() },
                    lastFromJournal = { lastJournalState.value },
                    netLine = { Hunt.netLine(this) },
                    eventsText = { eventsState.value },
                    currentInterval = { HuntService.interval(this) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        tick.intValue++
    }

    override fun onDestroy() {
        window.decorView.removeCallbacks(refreshRunnable)
        HuntService.onUpdate = null
        super.onDestroy()
    }

    private fun startHunt(action: String?) {
        val i = Intent(this, HuntService::class.java).setAction(action)
        if (action == HuntService.ACTION_STOP) startService(i) else startForegroundService(i)
    }

    private fun lastFromJournal(): String {
        val f = Hunt.journal(this)
        if (!f.exists()) return "ещё не было"
        val last = Hunt.tailLines(f, 1, 64 * 1024).lastOrNull() ?: return "ещё не было"
        val o = try { JSONObject(last) } catch (_: Throwable) { return "ещё не было" }
        val r = o.optJSONObject("res") ?: return "ещё не было"
        return r.keys().asSequence().joinToString("\n") { k ->
            val x = r.getJSONObject(k)
            "$k: ${x.optString("out", "")} ${x.optString("note", "")}".trim() +
                if (x.optBoolean("flaky")) " 🎲" else ""
        }
    }

    private fun share() {
        Thread({
            val ev = Hunt.events(this).let { if (it.exists()) it.readText() else "" }
            val j = Hunt.tailLines(Hunt.journal(this), 48).joinToString("\n")
            val body = "Zen Охотник — находки\n\n$ev\n\n— последние круги (JSONL) —\n$j"
            runOnUiThread {
                startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, body.takeLast(90_000)),
                        "Отправить журнал",
                    ),
                )
            }
        }, "trap-share").apply { isDaemon = true }.start()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrapScreen(
    tick: Int,
    onToggle: () -> Unit,
    onRunNow: () -> Unit,
    onSelectInterval: (Int) -> Unit,
    onShare: () -> Unit,
    lastFromJournal: () -> String,
    netLine: () -> Pair<String, Boolean>,
    eventsText: () -> String,
    currentInterval: () -> Int,
) {
    val cs = MaterialTheme.colorScheme
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    @Suppress("UNUSED_EXPRESSION") tick
    val (net, insideVpn) = remember(tick) { netLine() }
    val running = HuntService.running
    val busy = HuntService.busy
    val interval = remember(tick) { currentInterval() }
    val roundText = remember(tick) {
        HuntService.lastRound.joinToString("\n").ifEmpty { lastFromJournal() }
    }
    val feedText = remember(tick) {
        eventsText().ifEmpty { "пока пусто — находки появятся здесь" }
    }
    val statusText = remember(tick) {
        buildString {
            append(if (running) (if (busy) "Круг идёт…" else "Охота активна") else "Выключен")
            append("\nСеть: $net")
            append(
                if (insideVpn) "\n⚠ Внутри VPN — добавьте «Охотник» в «мимо туннеля»"
                else "\nВидит сеть оператора напрямую",
            )
            if (HuntService.lastAt > 0) {
                append(
                    "\nПоследний круг: " +
                        SimpleDateFormat("dd.MM HH:mm", Locale.US).format(Date(HuntService.lastAt)),
                )
            }
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = cs.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = cs.surface,
                    scrolledContainerColor = cs.surfaceContainer,
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Radar,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Zen Охотник")
                    }
                },
                actions = {
                    IconButton(onClick = onShare) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Поделиться журналом",
                        )
                    }
                },
            )
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(
                text = "Ловит почерк ТСПУ мимо туннеля: сбросы, тишину, заморозку 16 КБ и подмену DNS.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (insideVpn) cs.error else cs.onSurface,
                    modifier = Modifier.padding(16.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onToggle,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = if (running) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (running) "Остановить" else "Начать")
                }
                FilledTonalButton(
                    onClick = onRunNow,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Круг сейчас")
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Интервал проверок",
                style = MaterialTheme.typography.titleSmall,
                color = cs.primary,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            val intervals = listOf(5, 15, 30, 60)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                intervals.forEachIndexed { idx, m ->
                    SegmentedButton(
                        selected = interval == m,
                        onClick = { onSelectInterval(m) },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = intervals.size),
                        label = {
                            Text(
                                text = "$m мин",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                            )
                        },
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Последний круг",
                style = MaterialTheme.typography.titleMedium,
                color = cs.primary,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainer),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = roundText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum",
                        ),
                        color = cs.onSurface,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Находки",
                style = MaterialTheme.typography.titleMedium,
                color = cs.primary,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainer),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = feedText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum",
                        ),
                        color = cs.onSurface,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "✅ ответ · ✋ сброс · 🔇 тишина · 🧊 заморозка · 🎲 нестабильно · ⚡ сдвиг · ⚪ БС · 🪤 DNS",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}
