package com.zen.blaster.ui.dialogs

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zen.blaster.core.NetInfo
import com.zen.blaster.core.Quotas
import com.zen.blaster.core.Resolver
import com.zen.blaster.core.RuApps
import com.zen.blaster.core.Subscriptions
import com.zen.blaster.model.Node
import com.zen.blaster.ui.components.ZenLabelChip
import com.zen.blaster.ui.components.ZenQuotaText
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.ui.state.ZenUiConstants
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZenSheetShape
import com.zen.blaster.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Выбор сервера на официальном M3 ModalBottomSheet:
 * - системная кнопка Back закрывает шторку автоматически;
 * - фокус TalkBack изолирован внутри шторки;
 * - skipPartiallyExpanded = true исключает конфликт half-open с LazyColumn.
 */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun ServerPickerSheet(
    bridge: ZenUiBridge,
    onShowSnack: (String, String?, (() -> Unit)?) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetSnack = remember { SnackbarHostState() }
    val sheetScope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = { bridge.showPicker.value = false },
        sheetState = sheetState,
        shape = ZenSheetShape,
        containerColor = cs.surfaceContainerHigh,
        scrimColor = sem.scrim,
        dragHandle = { BottomSheetDefaults.DragHandle(color = sem.dragHandle) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .navigationBarsPadding(),
        ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            if (bridge.engine.intValue == 1) {
                AwgPickerBody(bridge = bridge)
                return@Column
            }

            var showAll by remember { mutableStateOf(true) }
            @Suppress("UNUSED_EXPRESSION") bridge.pingTick.intValue
            val visible = bridge.nodes.mapIndexed { i, n -> i to n }
                .filter { (_, n) -> showAll || (n.supported() && n.ping < 900 && !n.gone) }
            val hidden = bridge.nodes.size - visible.size

            Text(
                text = "Серверы",
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                maxLines = 1,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .semantics { heading() },
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val pd = bridge.pingDone.intValue
                AssistChip(
                    onClick = { bridge.repingAll() },
                    leadingIcon = { Icon(Icons.Outlined.Speed, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = {
                        Text(
                            text = if (pd >= 0) "Пинг $pd/${bridge.pingTotal.intValue}" else "Пинг",
                            style = MaterialTheme.typography.labelLarge.tabular(),
                        )
                    },
                )
                AssistChip(
                    onClick = { bridge.probeActive() },
                    leadingIcon = { Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (bridge.probing.value) "Проверяю…" else "Проверка") },
                )
                AssistChip(
                    onClick = { bridge.loadServers() },
                    leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (bridge.subsLoading.value) "Обновляю…" else "Обновить") },
                )
            }

            if (bridge.pickerStatus.value.isNotEmpty()) {
                var full by remember(bridge.pickerStatus.value) { mutableStateOf(false) }
                Text(
                    text = bridge.pickerStatus.value,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = if (full) 12 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { full = !full }
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }

            val dead = bridge.nodes.filterIndexed { i, n -> i != bridge.selected.intValue && bridge.removable(n) }
            val dismissedCount = remember(bridge.pingTick.intValue, bridge.prefsTick.intValue) {
                bridge.prefs.dismissedNodes().size
            }
            var confirmDead by remember { mutableStateOf(false) }
            LaunchedEffect(confirmDead) {
                if (confirmDead) {
                    delay(4000)
                    confirmDead = false
                }
            }

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = { showAll = !showAll }) {
                    Text(
                        text = buildString {
                            append("Всего ${visible.size}")
                            if (hidden > 0 && !showAll) append(" · скрыто: $hidden")
                            if (showAll) append(" · только рабочие")
                        },
                        style = MaterialTheme.typography.labelMedium.tabular(),
                        color = cs.onSurfaceVariant,
                    )
                }
                if (dead.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            if (confirmDead) {
                                confirmDead = false
                                bridge.dismissNodes(dead)
                                sheetScope.launch {
                                    val res = sheetSnack.showSnackbar(
                                        message = "Убрано нод: ${dead.size}",
                                        actionLabel = "Вернуть",
                                        duration = SnackbarDuration.Short,
                                    )
                                    if (res == SnackbarResult.ActionPerformed) {
                                        bridge.restoreDismissed()
                                    }
                                }
                            } else {
                                confirmDead = true
                            }
                        },
                    ) {
                        Text(
                            text = if (confirmDead) "Точно убрать ${dead.size}?" else "Убрать мёртвые: ${dead.size}",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = sem.danger,
                        )
                    }
                }
                if (dismissedCount > 0) {
                    TextButton(onClick = { bridge.restoreDismissed() }) {
                        Text(
                            text = "Вернуть убранные: $dismissedCount",
                            style = MaterialTheme.typography.labelMedium.tabular(),
                            color = cs.primary,
                        )
                    }
                }
            }

            if (bridge.nodes.isEmpty()) {
                Text(
                    text = "Список пуст. Добавьте подписку или конфиг в Настройках.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }

            val groups = visible.groupBy { (_, n) -> n.sub.ifEmpty { "Свои ссылки" } }
                .toList()
                .sortedByDescending { it.first == ZenUiConstants.WL_GROUP }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                groups.forEach { (subName, rows) ->
                    val isWl = subName == ZenUiConstants.WL_GROUP
                    val hasSelected = rows.any { (i, _) -> i == bridge.selected.intValue }
                    val open = bridge.subOpen[subName] ?: hasSelected
                    item(key = "hdr:$subName") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .background(if (isWl) cs.primaryContainer else cs.surfaceContainer)
                                .clickable(role = Role.Button) { bridge.subOpen[subName] = !open }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp),
                            ) {
                                Text(
                                    text = subName,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (isWl) cs.onPrimaryContainer else cs.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                bridge.subStubs[subName]?.let { stub ->
                                    Text(
                                        text = "⚠ $stub — ноды ниже старые",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = sem.warn,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                val q = remember(subName, bridge.quotaTick.intValue) {
                                    Quotas.forSub(bridge.prefs, subName)
                                }
                                if (q != null) {
                                    ZenQuotaText(text = Quotas.text(q), level = Quotas.level(q))
                                }
                            }
                            if (!open && hasSelected) {
                                Text(
                                    text = "выбран",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.primary,
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                            val live = rows.count { (_, n) ->
                                n.ping in 1..899 || n.lastOkAt > 0L ||
                                    (!n.gone && n.quic() && n.silentTries < Node.SILENT_LIMIT)
                            }
                            Text(
                                text = "$live / ${rows.size}",
                                style = MaterialTheme.typography.labelMedium.tabular(),
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }

                    if (open) {
                        items(rows, key = { (i, n) -> "$i|${n.addr}:${n.port}" }) { (i, n) ->
                            val active = i == bridge.selected.intValue
                            val ok = n.supported()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .combinedClickable(
                                        onLongClick = { bridge.labelFor.value = n.name },
                                        onClick = {
                                            bridge.showPicker.value = false
                                            bridge.switchServer(i)
                                        },
                                    )
                                    .background(if (active) cs.secondaryContainer else Color.Transparent)
                                    .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = n.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = when {
                                            !ok -> cs.onSurfaceVariant
                                            n.gone && !(n.ping in 1..899 || n.lastOkAt > 0L) -> cs.onSurfaceVariant
                                            active -> cs.onSecondaryContainer
                                            else -> cs.onSurface
                                        },
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(top = 2.dp),
                                    ) {
                                        bridge.nodeLabels.value[n.name]?.let { lbl ->
                                            ZenLabelChip(label = lbl, modifier = Modifier.padding(end = 6.dp))
                                        }
                                        Text(
                                            text = when {
                                                n.gone && (n.ping in 1..899 || n.lastOkAt > 0L) ->
                                                    "${n.badge()} · нет в свежей выдаче, но отвечает"
                                                n.gone -> "${n.badge()} · нет ответа · с ${bridge.goneDate(n.goneAt)}"
                                                !ok -> "${n.badge()} · не поддерживается ядром"
                                                n.whitelistNative() -> "маскируется под ${n.sni.ifEmpty { n.host }}"
                                                n.wl && n.frontable() -> "${n.badge()} · прикрытие возможно"
                                                n.wl -> "${n.badge()} · ПРИКРЫТИЕ НЕВОЗМОЖНО"
                                                n.ping < 0 && n.lastOkAt > 0L ->
                                                    "${n.badge()} · работала ${bridge.goneDate(n.lastOkAt)}"
                                                n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT ->
                                                    "${n.badge()} · молчит ${n.silentTries}-й замер подряд"
                                                else -> "${n.badge()} · " +
                                                    (Resolver.lastKnown(n.addr)?.let { ip -> "$ip · " } ?: "") +
                                                    n.addr
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = when {
                                                n.gone || !ok -> sem.warn
                                                n.ping < 0 && n.lastOkAt > 0L -> cs.onSurfaceVariant
                                                n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT -> sem.danger
                                                n.whitelistNative() || (n.wl && n.frontable()) -> sem.ok
                                                n.wl -> sem.warn
                                                else -> cs.onSurfaceVariant
                                            },
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                Text(
                                    text = when {
                                        !ok -> "—"
                                        n.ping in 1..899 -> if (n.pingExact) "${n.ping} мс" else "~${n.ping} мс"
                                        n.ping < 0 && n.lastOkAt > 0L -> "✓ была"
                                        n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT -> "нет"
                                        n.ping < 0 && n.quic() -> "…"
                                        else -> "—"
                                    },
                                    style = MaterialTheme.typography.labelLarge.tabular(),
                                    color = when {
                                        !ok -> sem.warn
                                        n.ping in 1..150 -> sem.ok
                                        n.ping in 151..399 -> sem.pingMid
                                        n.ping in 400..899 -> sem.warn
                                        n.ping < 0 && n.lastOkAt > 0L -> sem.ok
                                        n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT -> sem.danger
                                        else -> cs.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(start = 8.dp, end = if (!active && bridge.removable(n)) 0.dp else 12.dp),
                                )
                                if (!active && bridge.removable(n)) {
                                    IconButton(onClick = { bridge.dismissNodes(listOf(n)) }) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Убрать сервер ${n.name}",
                                            tint = sem.danger,
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
        SnackbarHost(
            hostState = sheetSnack,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        }
    }
}

@Composable
private fun ColumnScope.AwgPickerBody(bridge: ZenUiBridge) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current

    Text(
        text = "Профили Amnezia (${bridge.awgProfiles.size})",
        style = MaterialTheme.typography.headlineSmall.tabular(),
        color = cs.onSurface,
        modifier = Modifier
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .semantics { heading() },
    )
    if (bridge.awgProfiles.isEmpty()) {
        Text(
            text = "Пусто. Настройки → «Ядро туннеля»: вставьте .conf или ссылку vpn://.",
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
    val awgKey = bridge.awgProfiles.map { "${it.name}|${it.endpoint}" }
    LaunchedEffect(awgKey) {
        val gentle = bridge.prefs.awgRunning || NetInfo.snapshot(ctx).mobile
        bridge.awgProfiles.toList().forEach { p ->
            launch(Dispatchers.IO) {
                val ip = if (Resolver.isIpLiteral(p.host)) p.host else Resolver.resolve(p.host).orEmpty()
                val ping = Subscriptions.estimatePing(ip.ifEmpty { p.host }, p.port, gentle)
                withContext(Dispatchers.Main.immediate) {
                    if (ip.isNotEmpty() && ip != p.host) bridge.awgIp[p.name] = ip
                    bridge.awgPing[p.name] = ping
                }
            }
        }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false),
    ) {
        itemsIndexed(bridge.awgProfiles) { i, p ->
            val active = i == bridge.selectedAwg.intValue
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable {
                        bridge.showPicker.value = false
                        bridge.switchAwg(i)
                    }
                    .background(if (active) cs.secondaryContainer else Color.Transparent)
                    .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ip = bridge.awgIp[p.name]
                val ms = bridge.awgPing[p.name]
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = p.name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (active) cs.onSecondaryContainer else cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${p.badge()} · ${p.host}" + (if (ip != null) " · $ip" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = when {
                        ms == null -> "…"
                        ms > 0 -> "~$ms мс"
                        else -> "—"
                    },
                    style = MaterialTheme.typography.labelLarge.tabular(),
                    color = when {
                        ms == null || ms <= 0 -> cs.onSurfaceVariant
                        ms < 150 -> sem.ok
                        else -> sem.pingMid
                    },
                    modifier = Modifier.padding(end = 4.dp),
                )
                TextButton(
                    onClick = {
                        bridge.showPicker.value = false
                        bridge.editAwg.value = p
                        bridge.showAwgEditor.value = true
                    },
                ) { Text("Изм.") }
                TextButton(
                    onClick = {
                        val keep = bridge.awgProfiles.getOrNull(bridge.selectedAwg.intValue)?.name
                        bridge.prefs.removeAwgProfile(i)
                        bridge.awgProfiles.clear()
                        bridge.awgProfiles.addAll(bridge.prefs.awgProfiles())
                        bridge.selectedAwg.intValue = bridge.awgProfiles.indexOfFirst { it.name == keep }
                            .let { if (it < 0) 0 else it }
                        bridge.prefs.selectedAwg = bridge.selectedAwg.intValue
                    },
                ) {
                    Text("Удалить", color = sem.warn)
                }
            }
            HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerSheet(bridge: ZenUiBridge) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    var query by remember { mutableStateOf("") }
    var splitMode by remember { mutableStateOf(bridge.prefs.splitMode) }
    var chosen by remember { mutableStateOf(bridge.prefs.splitApps()) }
    var all by remember { mutableStateOf<List<RuApps.Entry>?>(null) }

    LaunchedEffect(Unit) {
        all = withContext(Dispatchers.IO) { RuApps.installed(ctx) }
    }
    fun save(s: Set<String>) {
        chosen = s
        bridge.prefs.setSplitApps(s)
    }

    ModalBottomSheet(
        onDismissRequest = { bridge.showAppPicker.value = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = ZenSheetShape,
        containerColor = cs.surfaceContainerHigh,
        scrimColor = sem.scrim,
        dragHandle = { BottomSheetDefaults.DragHandle(color = sem.dragHandle) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding(),
        ) {
            Text(
                text = if (splitMode == "include") "Только через туннель" else "Мимо туннеля",
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .semantics { heading() },
            )
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                SegmentedButton(
                    selected = splitMode != "include",
                    onClick = { splitMode = "exclude"; bridge.prefs.splitMode = "exclude" },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) { Text("Исключить") }
                SegmentedButton(
                    selected = splitMode == "include",
                    onClick = { splitMode = "include"; bridge.prefs.splitMode = "include" },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) { Text("Только эти") }
            }
            Text(
                text = if (splitMode == "include") {
                    "Через туннель пойдут только отмеченные приложения. Отмечено: ${chosen.size}"
                } else {
                    "Эти приложения не заходят в туннель вовсе: видят настоящий адрес. Отмечено: ${chosen.size}"
                },
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Row(modifier = Modifier.padding(horizontal = 12.dp)) {
                TextButton(
                    onClick = {
                        save(chosen + all.orEmpty().filter { it.ru }.map { it.pkg })
                    },
                ) { Text("Все российские") }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = { save(emptySet()) }) {
                    Text("Снять все", color = cs.onSurfaceVariant)
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Поиск приложения") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            )

            val list = all
            if (list == null) {
                Text(
                    text = "Читаю список приложений…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp),
                )
                Spacer(Modifier.weight(1f))
            } else {
                val q = query.trim().lowercase()
                val shown = if (q.isEmpty()) list else list.filter {
                    it.label.lowercase().contains(q) || it.pkg.contains(q)
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    items(shown, key = { it.pkg }) { e ->
                        val on = e.pkg in chosen
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .toggleable(value = on, role = Role.Switch) {
                                    save(if (on) chosen - e.pkg else chosen + e.pkg)
                                }
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = e.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (on) cs.primary else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = e.pkg + if (e.ru) " · российское" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Switch(checked = on, onCheckedChange = null)
                        }
                    }
                }
            }

            Button(
                onClick = {
                    bridge.showAppPicker.value = false
                    if (bridge.connState.intValue != 0) {
                        bridge.reconnectAfterDelay("🔄 Список изменился — переподключаюсь…")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .heightIn(min = 48.dp),
            ) {
                Text("Готово")
            }
        }
    }
}
