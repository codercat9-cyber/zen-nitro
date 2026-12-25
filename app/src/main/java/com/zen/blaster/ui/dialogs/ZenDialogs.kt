package com.zen.blaster.ui.dialogs

import android.content.Context
import android.telephony.TelephonyManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zen.blaster.core.Blackbox
import com.zen.blaster.core.DnsChoice
import com.zen.blaster.core.LocalProbe
import com.zen.blaster.core.NetInfo
import com.zen.blaster.core.Prefs
import com.zen.blaster.ui.components.ZenLabelChip
import com.zen.blaster.ui.components.ZenModeOption
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.ui.state.ZenUiConstants
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZEN_TITLE_FONTS
import com.zen.blaster.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.TimeZone

@Composable
fun LeaksDialog(bridge: ZenUiBridge) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    var lines by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var busy by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        busy = true
        val out = mutableListOf<Pair<String, String>>()
        withContext(Dispatchers.IO) {
            val viaTun = if (bridge.connState.intValue == 2) LocalProbe.where(viaTunnel = true) else null
            val direct = LocalProbe.where(viaTunnel = false)
            out += "Через туннель" to (viaTun?.let { "${it.short()} · ${it.ip}" }
                ?: if (bridge.connState.intValue == 2) "не ответил" else "туннель не поднят")
            out += "Напрямую (без VPN)" to (direct?.let { "${it.short()} · ${it.ip}" } ?: "не ответил")
            if (viaTun != null && direct != null) {
                out += "Итог" to (if (viaTun.ip == direct.ip) {
                    "УТЕЧКА: адрес одинаковый, трафик идёт мимо туннеля"
                } else {
                    "Адреса разные — трафик идёт через туннель"
                })
            }
            val rIn = DnsChoice.tunnelName(bridge.prefs.dnsProvider, bridge.prefs.dnsCustom)
            val rPre = DnsChoice.preName(bridge.prefs.dnsProvider, bridge.prefs.dnsCustom)
            out += "Резолвер в туннеле" to rIn
            if (rIn != rPre) out += "Резолвер до туннеля" to rPre
            out += "Часовой пояс" to TimeZone.getDefault().id
            out += "Язык системы" to Locale.getDefault().toString()
            val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            out += "Страна SIM" to ((tm?.networkCountryIso ?: "").uppercase().ifEmpty { "нет SIM" })
        }
        lines = out
        busy = false
    }

    AlertDialog(
        onDismissRequest = { bridge.showLeaks.value = false },
        title = { Text("Что о вас видно снаружи", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (busy) {
                    Text(
                        text = "Спрашиваю у внешних служб…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
                lines.forEach { (k, v) ->
                    Text(
                        text = k,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    Text(
                        text = v,
                        style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = when {
                            v.startsWith("УТЕЧКА") -> sem.danger
                            v.startsWith("Адреса разные") -> sem.ok
                            else -> cs.onSurface
                        },
                    )
                }
                if (!busy) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "Часовой пояс, язык и SIM видит любой сайт напрямую из системы — " +
                            "им ваш адрес не нужен. Ни один VPN этого не скрывает: " +
                            "«Москва» на сайтах чаще всего именно отсюда, а не из утечки.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { bridge.showLeaks.value = false }) { Text("Закрыть") }
        },
    )
}

@Composable
fun JournalDialog(bridge: ZenUiBridge) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val scope = rememberCoroutineScope()
    var kb by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        kb = withContext(Dispatchers.IO) { Blackbox.size() / 1024 }
    }

    AlertDialog(
        onDismissRequest = { bridge.showJournal.value = false },
        title = { Text("Журнал отладки", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Приложение записывает каждую попытку подключения: сеть и оператора, " +
                        "ноду, ядро, режимы и исход. Запись переживает закрытие приложения.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Накоплено: $kb КБ",
                    style = MaterialTheme.typography.labelLarge.tabular(),
                    color = cs.primary,
                )
                Text(
                    text = Blackbox.path(),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = bridge.markNote.value,
                    onValueChange = { bridge.markNote.value = it.take(120) },
                    label = { Text("Что случилось (необязательно)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = {
                        Blackbox.mark(
                            bridge.markNote.value.trim().ifEmpty {
                                "${bridge.nodes.getOrNull(bridge.selected.intValue)?.name ?: "без сервера"} · " +
                                    NetInfo.line(ctx)
                            },
                        )
                        bridge.markNote.value = ""
                        bridge.showJournal.value = false
                        bridge.toast("Помечено — ищите ★★★ в журнале")
                        bridge.log("★ Момент помечен в журнале")
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Пометить этот момент") }
                TextButton(
                    onClick = {
                        bridge.showJournal.value = false
                        bridge.dumpJournal()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Показать здесь") }
                TextButton(
                    onClick = {
                        bridge.showJournal.value = false
                        bridge.shareJournal()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Отправить файлом") }
                TextButton(
                    onClick = {
                        bridge.showJournal.value = false
                        scope.launch(Dispatchers.IO) {
                            Blackbox.clear()
                            bridge.log("🧹 Журнал отладки стёрт — счётчики нод обнулены")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Стереть накопленное", color = sem.danger) }
            }
        },
        confirmButton = {
            TextButton(onClick = { bridge.showJournal.value = false }) { Text("Закрыть") }
        },
    )
}

@Composable
fun ModesDialog(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = { bridge.showModesDlg.value = false },
        title = { Text("Режимы", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Ядро туннеля",
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.primary,
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .semantics { heading() },
                )
                val engines = listOf(0 to "Авто", 1 to "sing-box", 2 to "Xray")
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    engines.forEachIndexed { idx, (v, label) ->
                        SegmentedButton(
                            selected = bridge.tunEngine.intValue == v,
                            onClick = { bridge.switchEngine(v) },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = engines.size),
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
                Text(
                    text = "Авто: XHTTP и kcp — через Xray, остальное — sing-box. " +
                        "Ручной — если нода встаёт лишь в одном ядре (откат на второе выключен).",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Как поднимать ноду",
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.primary,
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .semantics { heading() },
                )
                ZenUiConstants.TUNNEL_MODES.forEach { (k, title, sub) ->
                    ZenModeOption(
                        title = title,
                        subtitle = sub,
                        selected = bridge.tunMode.value == k,
                        compact = true,
                        onClick = { bridge.switchTunnelMode(k) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { bridge.showModesDlg.value = false }) { Text("Готово") }
        },
    )
}

@Composable
fun LabelDialog(name: String, bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val current = bridge.nodeLabels.value[name].orEmpty()
    var text by remember(name) { mutableStateOf(current) }

    fun save(v: String?) {
        val node = bridge.nodes.firstOrNull { it.name == name }
        bridge.prefs.setNodeLabel(name, v, node?.let { bridge.traitKey(it) } ?: "")
        bridge.nodeLabels.value = bridge.prefs.nodeLabels()
        bridge.labelFor.value = null
        val msg = if (v.isNullOrBlank()) "🏷 «$name»: метка снята" else "🏷 «$name» подписана: ${v.trim()}"
        bridge.log(msg)
        Blackbox.note(msg + (node?.let { " (${bridge.traitKey(it)})" } ?: ""))
    }

    AlertDialog(
        onDismissRequest = { bridge.labelFor.value = null },
        title = { Text("Метка сервера", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val ai = remember(name) { bridge.prefs.aiAccess(name) }
                Text(
                    text = ai?.let { "Проверено: ${it.first}" }
                        ?: "Нейросети с этой ноды ещё не проверялись — подключитесь к ней",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ai?.second == true) sem.ok else cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(10.dp))
                ZenUiConstants.NODE_LABEL_PRESETS.forEach { (label, hint) ->
                    val on = label == current
                    Surface(
                        color = if (on) cs.secondaryContainer else cs.surfaceContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(MaterialTheme.shapes.small)
                            .selectable(selected = on, role = Role.RadioButton) { save(label) },
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ZenLabelChip(label = label, modifier = Modifier.padding(end = 10.dp))
                            Text(
                                text = hint,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(24) },
                    singleLine = true,
                    label = { Text("Своя метка") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { save(text) }) { Text("Сохранить") }
        },
        dismissButton = {
            if (current.isNotEmpty()) {
                TextButton(onClick = { save(null) }) { Text("Снять метку", color = sem.danger) }
            } else {
                TextButton(onClick = { bridge.labelFor.value = null }) { Text("Отмена") }
            }
        },
    )
}

@Composable
fun BatteryDialog(bridge: ZenUiBridge) {
    AlertDialog(
        onDismissRequest = { bridge.showBattery.value = false },
        title = { Text("Разрешите работу в фоне", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Text(
                text = "Android сейчас может усыплять Zen ради экономии батареи — и туннель " +
                    "замирает в кармане, а потом рвётся. Особенно на Xiaomi/HyperOS. " +
                    "Разрешите Zen работать без ограничений — соединение будет держаться.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    bridge.showBattery.value = false
                    bridge.openBatterySettings()
                },
            ) { Text("Разрешить") }
        },
        dismissButton = {
            TextButton(onClick = { bridge.showBattery.value = false }) { Text("Не сейчас") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TitleDialog(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val sliderState = remember {
        SliderState(
            value = bridge.titleSize.intValue.toFloat(),
            trackRange = Prefs.TITLE_MIN.toFloat()..Prefs.TITLE_MAX.toFloat(),
        )
    }
    LaunchedEffect(bridge.titleSize.intValue) {
        val v = bridge.titleSize.intValue.toFloat()
        if (sliderState.value != v) {
            sliderState.value = v
        }
    }

    AlertDialog(
        onDismissRequest = { bridge.showTitleDlg.value = false },
        title = { Text("Надпись сверху", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Шрифт",
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.primary,
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .semantics { heading() },
                )
                ZEN_TITLE_FONTS.forEachIndexed { i, (name, family) ->
                    val on = i == bridge.titleFont.intValue
                    Surface(
                        color = if (on) cs.secondaryContainer else cs.surfaceContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(MaterialTheme.shapes.small)
                            .selectable(selected = on, role = Role.RadioButton) {
                                bridge.titleFont.intValue = i
                                bridge.prefs.titleFont = i
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = on, onClick = null)
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 4.dp),
                            ) {
                                Text(
                                    text = bridge.titleText.value.ifBlank { "ZEN NITRO" },
                                    color = if (on) cs.onSecondaryContainer else cs.onSurface,
                                    fontFamily = family,
                                    fontSize = 18.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Размер — ${sliderState.value.toInt()}",
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    color = cs.primary,
                )
                Slider(
                    state = sliderState,
                    onValueChange = {
                        sliderState.value = it
                        bridge.titleSize.intValue = it.toInt()
                    },
                    onValueChangeFinished = { bridge.prefs.titleSize = bridge.titleSize.intValue },
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = bridge.titleText.value,
                    onValueChange = {
                        val s = it.replace("\n", " ").take(24)
                        bridge.titleText.value = s
                        bridge.prefs.titleText = s
                    },
                    label = { Text("Свой текст") },
                    placeholder = { Text("ZEN NITRO") },
                    supportingText = { Text("Пусто — вернётся «ZEN NITRO». До 24 знаков.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { bridge.showTitleDlg.value = false }) { Text("Готово") }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    bridge.titleText.value = ""
                    bridge.prefs.titleText = ""
                    bridge.titleFont.intValue = 0
                    bridge.prefs.titleFont = 0
                    bridge.titleSize.intValue = 30
                    bridge.prefs.titleSize = 30
                },
            ) { Text("Сбросить") }
        },
    )
}
