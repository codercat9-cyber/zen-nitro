package com.zen.blaster.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.zen.blaster.ui.components.ZenToolAction
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.ui.state.ZenUiConstants
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.tabular

@Composable
fun LogsTab(
    bridge: ZenUiBridge,
    onShowSnack: (String, String?, (() -> Unit)?) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        val segments = listOf(
            Triple("log", "Журнал", Icons.Outlined.Description),
            Triple("cli", "Терминал", Icons.Outlined.Terminal),
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            segments.forEachIndexed { idx, (key, label, icon) ->
                val active = bridge.logTab.value == key
                SegmentedButton(
                    selected = active,
                    onClick = { bridge.logTab.value = key },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = segments.size),
                    icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text(label, maxLines = 1) },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (bridge.logTab.value == "log") {
            JournalPane(bridge = bridge, onShowSnack = onShowSnack)
        } else {
            TerminalPane(bridge = bridge)
        }
    }
}

@Composable
private fun JournalPane(
    bridge: ZenUiBridge,
    onShowSnack: (String, String?, (() -> Unit)?) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val list = rememberLazyListState()
    val filter = bridge.logFilter.value
    val q = bridge.logQuery.value.trim()
    val seq = bridge.logSeq.longValue
    val base = bridge.logBase.longValue
    val countsByKind = remember(seq) {
        val m = HashMap<String, Int>()
        for (line in bridge.logLines) {
            val k = bridge.logKind(line)
            m[k] = (m[k] ?: 0) + 1
        }
        m
    }
    val shown = remember(seq, filter, q) {
        bridge.logLines.withIndex().filter { (_, s) ->
            (filter == "all" || bridge.logKind(s) == filter) &&
                (q.isEmpty() || s.contains(q, ignoreCase = true))
        }
    }
    val lastKey = shown.lastOrNull()?.let { base + it.index } ?: -1L

    LaunchedEffect(lastKey, filter, q) {
        if (shown.isNotEmpty()) list.scrollToItem(shown.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${shown.size} из ${bridge.logLines.size} строк",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            AssistChip(
                onClick = { bridge.sniffRegime() },
                leadingIcon = { Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Сеть") },
            )
            AssistChip(
                onClick = { bridge.showLeaks.value = true },
                leadingIcon = { Icon(Icons.Outlined.Security, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Утечки") },
            )
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = bridge.logQuery.value,
            onValueChange = { bridge.logQuery.value = it },
            placeholder = { Text("Текст, IP или домен") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "all" to "Все",
                "err" to "Ошибки",
                "warn" to "Предупр.",
                "diag" to "Разбор",
                "core" to "Ядро",
                "info" to "События",
            ).forEach { (k, l) ->
                val n = if (k == "all") bridge.logLines.size else (countsByKind[k] ?: 0)
                FilterChip(
                    selected = filter == k,
                    onClick = { bridge.logFilter.value = k },
                    label = {
                        Text(
                            text = "$l $n",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            maxLines = 1,
                        )
                    },
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ZenToolAction(Icons.Outlined.ContentCopy, "Копия", cs.onSurface, Modifier.weight(1f)) {
                bridge.copyText("zen-log", shown.joinToString("\n") { it.value }, shown.size)
            }
            ZenToolAction(Icons.Outlined.Share, "Послать", cs.onSurface, Modifier.weight(1f)) {
                bridge.shareJournal()
            }
            ZenToolAction(Icons.Outlined.History, "Полный", cs.onSurface, Modifier.weight(1f)) {
                bridge.showJournal.value = true
            }
            ZenToolAction(Icons.Outlined.BugReport, "Падения", cs.onSurface, Modifier.weight(1f)) {
                bridge.dumpCrashLog()
            }
            ZenToolAction(Icons.Outlined.DeleteOutline, "Очистить", sem.danger, Modifier.weight(1f)) {
                val backup = bridge.logLines.toList()
                bridge.logLines.clear()
                bridge.logBase.longValue += backup.size
                bridge.logSeq.longValue++
                onShowSnack("Журнал очищен", "Отменить") {
                    bridge.onLogsRestored(backup)
                }
            }
        }
        Surface(
            color = sem.logBg,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                SelectionContainer {
                    LazyColumn(
                        state = list,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                    ) {
                        items(shown, key = { base + it.index }) { (i, s) ->
                            val kind = bridge.logKind(s)
                            val lineColor = when (kind) {
                                "err" -> sem.danger
                                "warn" -> sem.warn
                                "diag" -> sem.diag
                                "core" -> cs.onSurfaceVariant
                                else -> if (s.contains("✅") || s.contains("✔")) sem.ok else sem.logEvent
                            }
                            Row(modifier = Modifier.padding(vertical = 1.dp)) {
                                Text(
                                    text = "${i + 1}".padStart(3),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace).tabular(),
                                    color = sem.logLineNumber,
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                                Text(
                                    text = s,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = if (ZenUiConstants.HEX_ROW.containsMatchIn(s)) FontFamily.Monospace else null,
                                    ),
                                    color = lineColor,
                                )
                            }
                        }
                    }
                }
                if (shown.isEmpty()) {
                    Text(
                        text = if (bridge.logLines.isEmpty()) {
                            "Журнал пуст — подключитесь, и здесь пойдут события"
                        } else {
                            "Ничего не нашлось"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.TerminalPane(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val list = rememberLazyListState()
    val cmdState = rememberTextFieldState()
    var histPos by remember { mutableIntStateOf(-1) }
    val mono = FontFamily.Monospace

    LaunchedEffect(Unit) {
        if (bridge.cliLines.isEmpty()) {
            bridge.cliOut("ZEN NITRO · терминал управления клиентом")
            bridge.cliOut("help — коротко все команды · helpzen — подробно и простыми словами")
            bridge.cliOut("")
        }
    }
    LaunchedEffect(bridge.cliSeq.longValue) {
        if (bridge.cliLines.isNotEmpty()) list.scrollToItem(bridge.cliLines.size - 1)
    }

    fun send() {
        val c = cmdState.text.toString().trim()
        if (c.isEmpty()) return
        bridge.cliHistory.remove(c)
        bridge.cliHistory.add(c)
        while (bridge.cliHistory.size > 100) bridge.cliHistory.removeAt(0)
        histPos = -1
        cmdState.clearText()
        bridge.runCli(c)
    }

    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .imePadding(),
    ) {
        Surface(
            color = sem.terminalBg,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            SelectionContainer {
                LazyColumn(
                    state = list,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                ) {
                    items(bridge.cliLines.size) { i ->
                        val s = bridge.cliLines[i]
                        Text(
                            text = s,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = mono).tabular(),
                            color = when {
                                s.startsWith("zen>") -> sem.logText
                                s.startsWith("━") || s.startsWith("▌") -> sem.ok
                                s.startsWith("  ✗") || s.startsWith("✗") -> sem.terminalError
                                s.startsWith("    ") -> sem.terminalMuted
                                else -> sem.terminalText
                            },
                            modifier = Modifier.padding(vertical = 1.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(sem.terminalBg)
                .border(1.dp, cs.outline, MaterialTheme.shapes.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "zen>",
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = mono, fontWeight = FontWeight.Bold),
                color = sem.ok,
                modifier = Modifier.padding(start = 12.dp),
            )
            BasicTextField(
                state = cmdState,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = sem.logText, fontFamily = mono),
                cursorBrush = SolidColor(sem.ok),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false),
                onKeyboardAction = { send() },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 14.dp),
                decorator = { inner ->
                    if (cmdState.text.isEmpty()) {
                        Text(
                            text = "команда… (help)",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = mono),
                            color = sem.terminalPlaceholder,
                        )
                    }
                    inner()
                },
            )
            IconButton(
                onClick = {
                    if (bridge.cliHistory.isEmpty()) return@IconButton
                    histPos = if (histPos <= 0) bridge.cliHistory.size - 1 else histPos - 1
                    cmdState.setTextAndPlaceCursorAtEnd(bridge.cliHistory[histPos])
                },
            ) {
                Icon(
                    imageVector = Icons.Outlined.ArrowUpward,
                    contentDescription = "Предыдущая команда",
                    tint = sem.terminalMuted,
                )
            }
            IconButton(onClick = { send() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "Выполнить команду",
                    tint = sem.ok,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("status", "helpzen", "ping", "diag", "flow", "net", "wl", "proxy", "get", "tail").forEach { c ->
                AssistChip(
                    onClick = { bridge.runCli(c) },
                    label = { Text(c, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ZenToolAction(Icons.Outlined.ContentCopy, "Копировать", cs.onSurface) {
                bridge.copyText("zen-cli", bridge.cliLines.joinToString("\n"), bridge.cliLines.size)
            }
            ZenToolAction(Icons.Outlined.Description, "В журнал", cs.onSurface) {
                bridge.logTab.value = "log"
            }
            ZenToolAction(Icons.Outlined.DeleteOutline, "Очистить", sem.danger) {
                bridge.cliLines.clear()
                bridge.cliSeq.longValue++
            }
        }
    }
}
