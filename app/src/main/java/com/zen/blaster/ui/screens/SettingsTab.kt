package com.zen.blaster.ui.screens

import com.zen.blaster.ui.components.ZenChoices
import com.zen.blaster.ui.components.ZenChoice
import com.zen.blaster.ui.theme.ZenControlShape
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AltRoute
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zen.blaster.core.AmneziaCore
import com.zen.blaster.core.ByeDpi
import com.zen.blaster.core.CoreModules
import com.zen.blaster.core.DnsCacheManager
import com.zen.blaster.core.DnsChoice
import com.zen.blaster.core.LanInfo
import com.zen.blaster.core.MemTune
import com.zen.blaster.core.Prefs
import com.zen.blaster.core.Quotas
import com.zen.blaster.core.Shaper
import com.zen.blaster.core.Stats
import com.zen.blaster.core.Transfer
import com.zen.blaster.core.Updater
import com.zen.blaster.core.WatchBrain
import com.zen.blaster.model.Node
import com.zen.blaster.ui.components.ZenAccordionCard
import com.zen.blaster.ui.components.ZenChoiceRow
import com.zen.blaster.ui.components.ZenCopyRow
import com.zen.blaster.ui.components.ZenModeOption
import com.zen.blaster.ui.components.ZenQuotaText
import com.zen.blaster.ui.components.ZenSectionLabel
import com.zen.blaster.ui.components.ZenTextField
import com.zen.blaster.ui.components.ZenThemePicker
import com.zen.blaster.ui.components.ZenToggleRow
import com.zen.blaster.ui.setZenAmoled
import com.zen.blaster.ui.setZenDynamicColor
import com.zen.blaster.ui.setZenTheme
import com.zen.blaster.ui.setZenThemeMode
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.ui.state.ZenUiConstants
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZenThemeMode
import com.zen.blaster.ui.theme.tabular
import com.zen.blaster.ui.zenAmoled
import com.zen.blaster.ui.zenDynamicColor
import com.zen.blaster.ui.zenPalette
import com.zen.blaster.ui.zenThemeMode
import io.nekohasekai.libbox.Libbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.URLDecoder

@Composable
fun SettingsTab(
    bridge: ZenUiBridge,
    onShowSnack: (String, String?, (() -> Unit)?) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    @Suppress("UNUSED_EXPRESSION") val pt = bridge.prefsTick.intValue

    LaunchedEffect(bridge.jumpToCores.value) {
        if (!bridge.jumpToCores.value) return@LaunchedEffect
        delay(300)
        scroll.animateScrollTo(bridge.coresTop.coerceIn(0, scroll.maxValue))
        bridge.jumpToCores.value = false
    }

    @Composable
    fun card(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        title: String,
        summary: String,
        startOpen: Boolean = false,
        content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
    ) {
        val open = bridge.cardOpen[title] ?: startOpen
        ZenAccordionCard(
            icon = icon,
            title = title,
            summary = summary,
            open = open,
            onToggle = { bridge.cardOpen[title] = !open },
            content = content,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = "Настройки",
            style = MaterialTheme.typography.headlineMedium,
            color = cs.onBackground,
            modifier = Modifier
                .padding(start = 4.dp, bottom = 4.dp)
                .semantics { heading() },
        )

        ZenSectionLabel("Ядро")
        card(Icons.Outlined.Bolt, "Ядро туннеля", "sing-box + Xray или Amnezia", startOpen = true) {
            EngineSection(bridge)
        }

        ZenSectionLabel("Серверы")
        card(
            Icons.Outlined.Hub,
            "Перенос в ${Transfer.targetName}",
            "подписки, профили Amnezia и настройки — одним нажатием",
        ) {
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = { bridge.sendTransfer() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Перенести всё в ${Transfer.targetName}")
            }
            Text(
                text = "Скопирует подписки и профили Amnezia в отдельное приложение с той же подписью.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        card(Icons.Outlined.Hub, "Выбор сервера", "ноды по подпискам, нажми — выбрать") {
            ServersInlineSection(bridge)
        }
        card(Icons.Outlined.AddLink, "Редактор ноды и QR", "форма, JSON и QR из галереи") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    shape = ZenControlShape,
                    onClick = { bridge.editNode.value = null; bridge.showNodeEditor.value = true },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Новая нода") }
                FilledTonalButton(
                    shape = ZenControlShape,
                    onClick = {
                        bridge.editNode.value = bridge.nodes.getOrNull(bridge.selected.intValue)
                        bridge.showNodeEditor.value = true
                    },
                    enabled = bridge.nodes.isNotEmpty(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Править") }
            }
        }
        card(Icons.AutoMirrored.Outlined.AltRoute, "Цепочки и AutoSelector", "мультихоп и свой автовыбор") {
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = { bridge.showChainsDlg.value = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    text = "Открыть (${bridge.prefs.chains().size} цепочек · ${bridge.prefs.autoSelectors().size} авто)",
                    style = MaterialTheme.typography.labelLarge.tabular(),
                )
            }
        }

        card(Icons.Outlined.CloudSync, "Подписки и конфиги", "добавить, обновить, убрать") {
            SubscriptionsSection(bridge, onShowSnack)
        }

        ZenSectionLabel("Данные")
        card(Icons.Outlined.Speed, "История трафика", "за день, неделю, месяц и квартал") {
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = { bridge.showTraffic.value = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("Открыть график трафика") }
        }
        card(Icons.Outlined.CloudSync, "Бэкап и WebDAV", "шифрование AES-256-GCM и облако") {
            com.zen.blaster.ui.dialogs.BackupAndWebDavSection(bridge)
        }

        ZenSectionLabel("Обход блокировок")
        card(Icons.Outlined.Layers, "Режим работы", "VPN, DPI-щит, прокси") {
            val vOn = remember(pt) { bridge.prefs.vpnEnabled }
            val dOn = remember(pt) { bridge.prefs.dpiEnabled }
            ZenToggleRow("VPN (сервер из списка, меняет IP)", vOn) {
                bridge.prefs.vpnEnabled = it
            }
            ZenToggleRow("DPI-щит Zen (обход без VPN)", dOn) {
                bridge.prefs.dpiEnabled = it
            }
            Text(
                text = "Оба сразу — двойной режим: VPN работает поверх локального DPI-щита без конфликта.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        card(Icons.Outlined.FilterAlt, "Стратегия обхода DPI", "как щит режет приветствие") {
            var stratSel by remember(pt) { mutableIntStateOf(bridge.prefs.dpiStrategy) }
            ByeDpi.STRATEGIES.forEachIndexed { i, s ->
                ZenModeOption(
                    title = s.name,
                    subtitle = "",
                    selected = i == stratSel,
                    compact = true,
                    onClick = {
                        stratSel = i
                        bridge.prefs.dpiStrategy = i
                    },
                )
            }
            Text(
                text = "Щит сам подбирает рабочий приём для каждого адреса.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            ZenToggleRow(
                "Старый движок ByeDPI — если с нашим щитом что-то не открывается",
                remember(pt) { bridge.prefs.dpiLegacy },
            ) { bridge.prefs.dpiLegacy = it }
        }

        card(Icons.Outlined.Shield, "Броня от детекта", "отпечаток, шум, ритм проверок") {
            ZenToggleRow("Маскировка туннеля под обычный HTTPS", remember(pt) { bridge.prefs.armor }) {
                bridge.prefs.armor = it
            }
            Text(
                text = "Постоянный TLS-отпечаток (edge по умолчанию), случайный keepalive, отсечение IPv6 при выключенной опции и фрагментация ClientHello.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        card(Icons.Outlined.AddLink, "Добавить сервер ссылкой", "vless://, hy2://, vpn:// и другие") {
            ManualLinksSection(bridge)
        }

        card(Icons.Outlined.Speed, "Разгон Hysteria2", "Brutal или BBR") {
            HysteriaBoostSection(bridge)
        }

        ZenSectionLabel("Белые списки")
        card(Icons.Outlined.VerifiedUser, "Аварийные серверы", "ноды на день белых списков") {
            EmergencyServersSection(bridge)
        }

        card(Icons.Outlined.Policy, "Обход белых списков", "прикрытие разрешённым доменом") {
            WhitelistDomainSection(bridge)
        }

        ZenSectionLabel("Сеть")
        card(Icons.Outlined.Router, "Режим туннеля", "TUN + прокси, только TUN или только прокси") {
            TunnelModeSection(bridge)
        }

        card(Icons.Outlined.Computer, "Раздача на компьютер", "прокси и туннель по USB-модему и Wi-Fi, с паролем") {
            LanShareSection(bridge)
        }

        card(Icons.Outlined.Dns, "Резолвер DNS", "кто превращает имена сайтов в адреса") {
            DnsResolverSection(bridge)
        }

        card(Icons.Outlined.Storage, "DNS-кеш", "запомненные адреса") {
            DnsCacheSection(bridge)
        }

        ZenSectionLabel("Защита")
        card(Icons.Outlined.Security, "Защита и роутинг", "обход РУ-приложений, утечки") {
            SecurityRoutingSection(bridge)
        }

        card(Icons.Outlined.Block, "Kill switch", "нет туннеля — нет интернета") {
            KillSwitchSection(bridge)
        }

        ZenSectionLabel("Соединение")
        card(
            Icons.Outlined.Tune,
            "Тонкая настройка VLESS и Reality",
            "IPv6, mux, нарезка, QUIC, отпечаток, стек TUN",
        ) {
            TuningSection(bridge)
        }
        card(
            Icons.AutoMirrored.Outlined.AltRoute,
            "Маршрутизация",
            "свои списки: напрямую, через туннель, блок; реклама",
        ) {
            RoutingSection(bridge)
        }
        card(
            Icons.Outlined.DeveloperBoard,
            "Память ядер",
            "предел, сборка мусора, сколько занято сейчас",
        ) {
            MemorySection(bridge)
        }

        ZenSectionLabel("Приложение")
        card(Icons.Outlined.Palette, "Внешний вид", "цветовая тема, светлый/AMOLED, Monet, надпись") {
            ZenThemePicker(
                currentThemeId = zenPalette.id,
                themeMode = zenThemeMode,
                amoled = zenAmoled,
                dynamicColor = zenDynamicColor,
                supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                onSelectMode = { mode ->
                    bridge.prefs.themeMode = mode.id
                    setZenThemeMode(mode.id)
                    bridge.log("🎨 Режим темы: ${mode.label}")
                },
                onToggleAmoled = { enabled ->
                    bridge.prefs.amoledMode = enabled
                    setZenAmoled(enabled)
                    bridge.log(if (enabled) "🎨 AMOLED: вкл" else "🎨 AMOLED: цвета выбранной темы")
                },
                onToggleDynamic = { enabled ->
                    bridge.prefs.dynamicColor = enabled
                    setZenDynamicColor(enabled)
                    bridge.log(if (enabled) "🎨 Dynamic Color (Monet): вкл" else "🎨 Dynamic Color: выкл")
                },
                onSelectTheme = { id ->
                    bridge.prefs.themeId = id
                    bridge.prefs.dynamicColor = false
                    setZenDynamicColor(false)
                    setZenTheme(id)
                    bridge.log("🎨 Тема: ${zenPalette.name}")
                },
            )
            Text(
                text = "Нажмите на заголовок сверху, чтобы сменить шрифт (включая Roboto), размер или текст.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = { bridge.showTitleDlg.value = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .heightIn(min = 48.dp),
            ) {
                Text("Настроить надпись")
            }
        }

        card(Icons.Outlined.SystemUpdate, "Обновления", "новая версия Zen Nitro") {
            UpdatesSection(bridge)
        }

        Box(Modifier.onGloballyPositioned { bridge.coresTop = it.positionInParent().y.toInt() }) {
            card(Icons.Outlined.Memory, ZenUiConstants.CORES_CARD, "Xray, Amnezia, sing-box — версии и обновления") {
                CoresSection(bridge)
            }
        }

        Text(
            text = "Обход DPI в режиме VPN дают протоколы, без VPN — DPI-щит Zen в разделе «Режим работы». Рут не нужен.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun EngineSection(bridge: ZenUiBridge) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val engines = listOf(0 to "sing-box и Xray", 1 to "Amnezia (AWG)")
    ZenChoices(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) {
        engines.forEachIndexed { idx, (id, label) ->
            ZenChoice(
                selected = bridge.engine.intValue == id,
                onClick = {
                    if (bridge.engine.intValue != id) {
                        bridge.engine.intValue = id
                        bridge.prefs.engine = id
                        if (bridge.connState.intValue != 0) {
                            bridge.reconnectAfterDelay("🔄 Смена ядра — переподключаюсь…")
                        }
                    }
                },
                label = { Text(label) },
            )
        }
    }

    val awgCoreVer = remember(bridge.engine.intValue) {
        CoreModules.active(ctx, CoreModules.AWG)?.version?.let { "$it (модуль)" } ?: AmneziaCore.BUILD
    }
    Text(
        text = if (bridge.engine.intValue == 1) {
            "WireGuard, AWG 1.5/2.0/3 · amneziawg-go $awgCoreVer"
        } else {
            "VLESS (Reality/Vision/WS/gRPC/XHTTP/mKCP), Hysteria2, TUIC, Trojan, Shadowsocks"
        },
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )

    if (bridge.engine.intValue == 1) {
        Spacer(Modifier.height(14.dp))
        Text(
            text = "Импорт конфига Amnezia",
            style = MaterialTheme.typography.titleSmall,
            color = cs.primary,
        )
        var text by remember { mutableStateOf("") }
        ZenTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text("Вставьте .conf или ссылку vpn://…") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .heightIn(min = 96.dp, max = 200.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                shape = ZenControlShape,
                onClick = {
                    if (text.isNotBlank()) {
                        bridge.importAwg(text)
                        text = ""
                    }
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Добавить") }
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = {
                    val s = bridge.clipboardText()
                    if (s.isNullOrBlank()) bridge.log("⚠️ Буфер обмена пуст") else bridge.importAwg(s)
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Из буфера") }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = { bridge.editAwg.value = null; bridge.showAwgEditor.value = true },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Создать AWG") }
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = {
                    bridge.editAwg.value = bridge.awgProfiles.getOrNull(bridge.selectedAwg.intValue)
                    bridge.showAwgEditor.value = true
                },
                enabled = bridge.awgProfiles.isNotEmpty(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Править AWG") }
        }
        val p = bridge.awgProfiles.getOrNull(bridge.selectedAwg.intValue)
        if (p != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Активный профиль",
                style = MaterialTheme.typography.titleSmall,
                color = cs.primary,
            )
            Text(
                text = "${p.name}\n${p.badge()} · ${p.endpoint}\n" +
                    "маскировка: " + (if (p.junk.isEmpty()) "нет (чистый WireGuard)" else p.junk.entries.joinToString(" ") { "${it.key}=${it.value}" }),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ServersInlineSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    bridge.nodes.withIndex()
        .groupBy { (_, n) -> n.sub.ifEmpty { "Свои ссылки" } }
        .forEach { (subName, rows) ->
            val live = rows.count { (_, n) ->
                n.ping in 1..899 || n.lastOkAt > 0L || (n.quic() && n.silentTries < Node.SILENT_LIMIT)
            }
            val hasSelected = rows.any { (i, _) -> i == bridge.selected.intValue }
            val open = bridge.subOpen[subName] ?: hasSelected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { bridge.subOpen[subName] = !open }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(
                        text = subName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = cs.primary,
                    )
                    val q = remember(subName, bridge.quotaTick.intValue) { Quotas.forSub(bridge.prefs, subName) }
                    if (q != null) ZenQuotaText(Quotas.text(q), Quotas.level(q))
                }
                if (!open && hasSelected) {
                    Text(
                        text = "выбран",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.secondary,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                Text(
                    text = "$live / ${rows.size}",
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = cs.onSurfaceVariant,
                )
            }
            if (open) {
                rows.forEach { (i, n) ->
                    val on = i == bridge.selected.intValue
                    Surface(
                        color = if (on) cs.secondaryContainer else cs.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable { bridge.switchServer(i) },
                    ) {
                        Text(
                            text = n.display(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (on) cs.onSecondaryContainer else cs.onSurface,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    Button(
        shape = ZenControlShape,
        onClick = { bridge.loadServers() },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .heightIn(min = 48.dp),
    ) { Text("Обновить и загрузить серверы") }
    FilledTonalButton(
        shape = ZenControlShape,
        onClick = { bridge.autoSelectBest() },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .heightIn(min = 48.dp),
    ) { Text("Найти лучший (по пингу)") }
}

@Composable
private fun SubscriptionsSection(
    bridge: ZenUiBridge,
    onShowSnack: (String, String?, (() -> Unit)?) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val pt = bridge.prefsTick.intValue
    val subs = remember(pt) { bridge.prefs.subscriptions() }

    com.zen.blaster.core.SubscriptionSources.groups(subs).forEach { group ->
        var expanded by remember(group) { mutableStateOf(false) }
        if (group.size > 1) TextButton(shape = ZenControlShape, onClick = { expanded = !expanded }) {
            Text(if (expanded) "Свернуть ссылки" else "Показать все ссылки (${group.size})")
        }
        for (s in if (expanded) group else group.take(1)) {
        Surface(
            color = cs.surfaceContainerHigh,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp),
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(s.name, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                    Text(
                        com.zen.blaster.core.SubscriptionSources.display(s.url),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                if (group.size == 1 || expanded) TextButton(
                    shape = ZenControlShape,
                    onClick = {
                        val removed = s
                        bridge.prefs.removeSubscription(s.url)
                        bridge.dropSubNodes(s.name, "Подписка «${s.name}»")
                        bridge.loadServers(force = true)
                        onShowSnack("Подписка «${removed.name}» удалена", "Отменить") {
                            bridge.prefs.addSubscription(removed.name, removed.url)
                            bridge.loadServers(force = true)
                        }
                    },
                ) { Text("Удалить", color = sem.danger) }
            }
        }
    }
    }
    if (subs.isEmpty()) {
        Text(
            text = "Пока пусто. Вставьте ссылку подписки или конфиг ниже.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
    }

    var input by remember { mutableStateOf("") }
    ZenTextField(
        value = input,
        onValueChange = { input = it },
        placeholder = { Text("https://… или vless:// hy2:// trojan:// ss:// tuic://") },
        maxLines = 4,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            shape = ZenControlShape,
            onClick = {
                val lines = input.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) return@Button
                var added = 0
                for (raw in lines) {
                    val name = when {
                        raw.contains('#') -> runCatching { URLDecoder.decode(raw.substringAfterLast('#'), "UTF-8") }.getOrDefault("Конфиг")
                        raw.startsWith("http") -> runCatching { URI(raw).host }.getOrNull() ?: "Подписка"
                        else -> "Конфиг"
                    }.take(40)
                    if (bridge.prefs.addSubscription(name, raw)) added++
                }
                input = ""
                bridge.log(if (added > 0) "➕ Добавлено записей: $added" else "• Эти ссылки уже есть в списке")
                bridge.loadServers(force = true)
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Добавить") }
        FilledTonalButton(
            shape = ZenControlShape,
            onClick = {
                val t = bridge.clipboardText().orEmpty()
                if (t.isNotBlank()) input = t.trim() else bridge.log("⚠️ Буфер обмена пуст")
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Из буфера") }
    }
    Text(
        text = "Поддерживаются ссылки подписок и прямые конфиги. Можно вставить несколько строк.",
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
    Spacer(Modifier.height(10.dp))
    val appCtx = LocalContext.current.applicationContext
    var autoHours by remember(pt) { mutableIntStateOf(bridge.prefs.subAutoUpdateHours) }
    var respectSrv by remember(pt) { mutableStateOf(bridge.prefs.subRespectServerInterval) }
    var wifiOnly by remember(pt) { mutableStateOf(bridge.prefs.subUpdateWifiOnly) }
    ZenChoiceRow(
        "Автообновление подписок",
        listOf("0" to "Выкл", "6" to "6 ч", "12" to "12 ч", "24" to "24 ч"),
        autoHours.toString(),
    ) {
        autoHours = it.toInt()
        bridge.prefs.subAutoUpdateHours = autoHours
        com.zen.blaster.vpn.SubUpdateJob.schedule(appCtx, bridge.prefs)
    }
    ZenToggleRow("Уважать интервал сервера (profile-update-interval)", respectSrv) {
        respectSrv = it
        bridge.prefs.subRespectServerInterval = it
        com.zen.blaster.vpn.SubUpdateJob.schedule(appCtx, bridge.prefs)
    }
    ZenToggleRow("Автообновление только по Wi-Fi", wifiOnly) {
        wifiOnly = it
        bridge.prefs.subUpdateWifiOnly = it
        com.zen.blaster.vpn.SubUpdateJob.schedule(appCtx, bridge.prefs)
    }
}

@Composable
private fun ManualLinksSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val pt = bridge.prefsTick.intValue
    var link by remember { mutableStateOf("") }
    val mine = remember(pt) { bridge.prefs.manualLinks() }

    ZenTextField(
        value = link,
        onValueChange = { link = it },
        placeholder = { Text("vless://…  hysteria2://…  ss://…") },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            shape = ZenControlShape,
            onClick = {
                val v = link.trim()
                if (v.contains("://")) {
                    bridge.prefs.addManualLink(v)
                    link = ""
                    bridge.log("➕ Ссылка добавлена, обновляю список")
                    bridge.loadServers(force = true)
                } else bridge.log("❌ Это не похоже на ссылку сервера")
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Добавить") }
        FilledTonalButton(
            shape = ZenControlShape,
            onClick = {
                val s = bridge.clipboardText()?.trim()
                if (s.isNullOrEmpty() || !s.contains("://")) bridge.log("⚠️ В буфере нет ссылки")
                else {
                    bridge.prefs.addManualLink(s)
                    bridge.log("➕ Из буфера добавлено")
                    bridge.loadServers(force = true)
                }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Из буфера") }
    }

    if (mine.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Свои ссылки: ${mine.size}",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                shape = ZenControlShape,
                onClick = {
                    mine.forEach { bridge.prefs.removeManualLink(it) }
                    bridge.dropSubNodes("Свои ссылки", "Вкладка «Свои ссылки»")
                    bridge.log("🗑 Вкладка «Свои ссылки» очищена")
                    bridge.loadServers(force = true)
                },
            ) { Text("Удалить все", color = sem.danger) }
        }
        mine.forEachIndexed { index, l ->
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = com.zen.blaster.core.SubscriptionSources.display(l) + " · " + (index + 1),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    shape = ZenControlShape,
                    onClick = {
                        bridge.prefs.removeManualLink(l)
                        if (bridge.prefs.manualLinks().isEmpty()) bridge.dropSubNodes("Свои ссылки", "Последняя своя ссылка")
                        bridge.log("🗑 Ссылка удалена")
                        bridge.loadServers(force = true)
                    },
                ) { Text("Удалить", color = sem.warn) }
            }
        }
    }
}

@Composable
private fun HysteriaBoostSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val pt = bridge.prefsTick.intValue
    val boost = bridge.prefs.hyBoost
    var hDown by remember { mutableStateOf(bridge.prefs.hyDownMbps.toString()) }
    var hUp by remember { mutableStateOf(bridge.prefs.hyUpMbps.toString()) }
    LaunchedEffect(pt) {
        val d = bridge.prefs.hyDownMbps.toString()
        val u = bridge.prefs.hyUpMbps.toString()
        if (hDown != d) hDown = d
        if (hUp != u) hUp = u
    }

    ZenToggleRow("Держать темп (режим Brutal)", boost) {
        bridge.prefs.hyBoost = it
    }
    if (boost) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ZenTextField(
                value = hDown,
                onValueChange = {
                    hDown = it.filter { c -> c.isDigit() }.take(5)
                    hDown.toIntOrNull()?.let { v -> bridge.prefs.hyDownMbps = v }
                },
                label = { Text("Приём, Мбит/с") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.tabular(),
                modifier = Modifier.weight(1f),
            )
            ZenTextField(
                value = hUp,
                onValueChange = {
                    hUp = it.filter { c -> c.isDigit() }.take(5)
                    hUp.toIntOrNull()?.let { v -> bridge.prefs.hyUpMbps = v }
                },
                label = { Text("Отдача, Мбит/с") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.tabular(),
                modifier = Modifier.weight(1f),
            )
        }
    }
    Text(
        text = "Без значений — BBR. Заданные скорости включают Brutal (укажите реальный канал или чуть ниже).",
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun EmergencyServersSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val pt = bridge.prefsTick.intValue
    var wlLink by remember { mutableStateOf("") }
    val links = remember(pt) { bridge.prefs.wlLinks() }

    Text(
        text = "Ноды для дня белых списков — идут первыми с консервативными параметрами.",
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
    )
    ZenTextField(
        value = wlLink,
        onValueChange = { wlLink = it },
        placeholder = { Text("Ссылка ноды или подписки для аварий") },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            shape = ZenControlShape,
            onClick = {
                val v = wlLink.trim()
                if (v.contains("://")) {
                    bridge.prefs.addWlLink(v)
                    wlLink = ""
                    bridge.log("⚪ Добавлено в аварийный арсенал")
                    bridge.loadServers(force = true)
                } else bridge.log("❌ Это не похоже на ссылку")
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("В аварийные") }
        FilledTonalButton(
            shape = ZenControlShape,
            onClick = {
                val s = bridge.clipboardText()?.trim()
                if (s.isNullOrEmpty() || !s.contains("://")) bridge.log("⚠️ В буфере нет ссылки")
                else {
                    bridge.prefs.addWlLink(s)
                    bridge.log("⚪ Из буфера в аварийные")
                    bridge.loadServers(force = true)
                }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Из буфера") }
    }
    links.forEachIndexed { index, l ->
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = com.zen.blaster.core.SubscriptionSources.display(l) + " · " + (index + 1),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                shape = ZenControlShape,
                onClick = {
                    bridge.prefs.removeWlLink(l)
                    if (bridge.prefs.wlLinks().isEmpty()) bridge.dropSubNodes(ZenUiConstants.WL_GROUP, "Белый список")
                    bridge.loadServers(force = true)
                },
            ) { Text("Удалить", color = sem.warn) }
        }
    }
    val wlNodes = bridge.nodes.filter { it.wl }
    if (wlNodes.isNotEmpty()) {
        val good = wlNodes.count { it.frontable() }
        Text(
            text = "В арсенале ${wlNodes.size}, прикрытие возможно у $good." +
                if (good < wlNodes.size) " Остальные — Reality или голый TCP." else "",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = if (good > 0) sem.ok else sem.warn,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhitelistDomainSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val pt = bridge.prefsTick.intValue
    val wl = bridge.prefs.whitelistMode
    var wlDomain by remember { mutableStateOf(bridge.prefs.whitelistDomain) }
    LaunchedEffect(pt) {
        val d = bridge.prefs.whitelistDomain
        if (wlDomain.trim() != d) wlDomain = d
    }

    ZenToggleRow("Прикрываться разрешённым доменом", wl) {
        bridge.prefs.whitelistMode = it
    }
    if (wl) {
        ZenTextField(
            value = wlDomain,
            onValueChange = {
                wlDomain = it
                bridge.prefs.whitelistDomain = it.trim()
            },
            placeholder = { Text("www.gosuslugi.ru") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
        Text("CDN VK", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("sun9-1.userapi.com", "vk.com", "vkvideo.ru").forEach { d ->
                AssistChip(
                    onClick = {
                        wlDomain = d
                        bridge.prefs.whitelistDomain = d
                    },
                    label = { Text(d) },
                )
            }
        }
        Text("CDN Яндекс", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("yastatic.net", "avatars.mds.yandex.net", "mc.yandex.ru").forEach { d ->
                AssistChip(
                    onClick = {
                        wlDomain = d
                        bridge.prefs.whitelistDomain = d
                    },
                    label = { Text(d) },
                )
            }
        }
    }
    Text(
        text = "Подмена SNI/Host для WS и XHTTP через CDN (Reality не подменяется).",
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun TunnelModeSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val mode = bridge.tunMode.value
    val pt = bridge.prefsTick.intValue
    val authOn = bridge.prefs.localAuth
    val creds = remember(pt) { bridge.prefs.localUser to bridge.prefs.localPass }

    ZenUiConstants.TUNNEL_MODES.forEach { (k, title, sub) ->
        ZenModeOption(title = title, subtitle = sub, selected = mode == k) {
            bridge.switchTunnelMode(k)
        }
    }
    if (mode != "tun") {
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Локальный прокси (SOCKS5 и HTTP)",
            style = MaterialTheme.typography.titleSmall,
            color = cs.primary,
        )
        ZenCopyRow("Адрес", "127.0.0.1") { bridge.copyValue("Адрес", "127.0.0.1") }
        ZenCopyRow("Порт", "${Prefs.PROXY_PORT}") { bridge.copyValue("Порт", "${Prefs.PROXY_PORT}") }
        ZenToggleRow(
            "SOCKS5 авторизация — логин и пароль защищают прокси от других приложений на телефоне",
            authOn,
        ) {
            bridge.prefs.localAuth = it
            if (bridge.connState.intValue != 0) bridge.reconnectAfterDelay("🔄 Режим прокси изменён — переподключаюсь…")
        }
        if (authOn) {
            ZenCopyRow("Логин", creds.first) { bridge.copyValue("Логин", creds.first) }
            ZenCopyRow("Пароль", creds.second, secret = true) { bridge.copyValue("Пароль", creds.second) }
            TextButton(
                shape = ZenControlShape,
                onClick = {
                    bridge.prefs.resetLocalCreds()
                    bridge.log("🔑 Новый логин и пароль локального прокси")
                    if (bridge.connState.intValue != 0) bridge.reconnectAfterDelay("🔄 Режим прокси изменён — переподключаюсь…")
                },
            ) { Text("Сбросить логин и пароль") }
        }
    }
}

@Composable
private fun LanShareSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val pt = bridge.prefsTick.intValue
    val lan = bridge.prefs.lanProxy

    ZenToggleRow("Пускать в прокси из локальной сети", lan) {
        bridge.prefs.lanProxy = it
        if (it) bridge.prefs.ensureLanPass()
        if (bridge.connState.intValue != 0) bridge.reconnectAfterDelay("🔄 Раздача изменилась — переподключаюсь…")
    }
    if (lan) {
        val addrs = remember(lan, bridge.connState.intValue) { LanInfo.addresses() }
        Text(
            text = "Пропишите на компьютере прокси SOCKS5 или HTTP:",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (addrs.isEmpty()) {
            Text(
                text = "Адрес появится, когда включите режим модема",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        addrs.forEach { a ->
            Text(
                text = "${a.ip}:${Prefs.PROXY_PORT} — ${a.kind}",
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = cs.primary,
            )
        }
        ZenCopyRow("Логин", bridge.prefs.lanUser) { bridge.copyValue("Логин", bridge.prefs.lanUser) }
        ZenCopyRow("Пароль", bridge.prefs.lanPass, secret = true) {
            bridge.copyValue("Пароль", bridge.prefs.lanPass)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                shape = ZenControlShape,
                onClick = {
                    bridge.prefs.lanPass = ""
                    bridge.prefs.ensureLanPass()
                    bridge.log("🔑 Пароль раздачи изменён — пропишите новый на компьютере")
                },
            ) { Text("Новый пароль") }
            TextButton(
                shape = ZenControlShape,
                onClick = {
                    val a = addrs.firstOrNull()?.ip ?: "127.0.0.1"
                    bridge.copyValue("Прокси ПК", "$a:${Prefs.PROXY_PORT} ${bridge.prefs.lanUser} ${bridge.prefs.lanPass}")
                },
            ) { Text("Скопировать всё") }
        }
        FilledTonalButton(
            shape = ZenControlShape,
            onClick = { bridge.sharePcConfig() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Конфиг туннеля для ПК (zen-pc.json)") }
        Text(
            text = "Запустите sing-box с zen-pc.json на компьютере — весь трафик пойдёт через туннель телефона.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun DnsResolverSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val pt = bridge.prefsTick.intValue
    var dnsSel by remember(pt) { mutableIntStateOf(bridge.prefs.dnsProvider) }
    var dnsOwn by remember { mutableStateOf(bridge.prefs.dnsCustom) }
    LaunchedEffect(pt) {
        val d = bridge.prefs.dnsCustom
        if (dnsOwn != d) dnsOwn = d
    }

    val autoName = DnsChoice.fromSub
    val said = autoName.removePrefix("https://").substringBefore('/')
    val real = DnsChoice.autoUrl().removePrefix("https://").substringBefore('/')
    ZenModeOption(
        title = "Авто — как советует подписка",
        subtitle = when {
            autoName.isEmpty() -> "подписка пока ничего не назвала — беру ${DnsChoice.LIST[DnsChoice.PREFERRED].name}"
            said != real -> "провайдер назвал $said — иду на $real"
            else -> "провайдер назвал $said"
        },
        selected = dnsSel == DnsChoice.AUTO,
        compact = true,
        onClick = {
            dnsSel = DnsChoice.AUTO
            bridge.applyDns(dnsSel, dnsOwn)
        },
    )
    DnsChoice.LIST.forEachIndexed { i, s ->
        ZenModeOption(
            title = s.name,
            subtitle = s.hint,
            selected = i == dnsSel,
            compact = true,
            onClick = {
                dnsSel = i
                bridge.applyDns(i, dnsOwn)
            },
        )
    }
    ZenModeOption(
        title = "Системный (оператора)",
        subtitle = "оператор видит имена, зато работает когда режут DoH",
        selected = dnsSel == DnsChoice.SYSTEM,
        compact = true,
        onClick = {
            dnsSel = DnsChoice.SYSTEM
            bridge.applyDns(dnsSel, dnsOwn)
        },
    )
    ZenModeOption(
        title = "Свой адрес",
        subtitle = "любой DoH — например свой сервер",
        selected = dnsSel == DnsChoice.CUSTOM,
        compact = true,
        onClick = {
            dnsSel = DnsChoice.CUSTOM
            bridge.applyDns(dnsSel, dnsOwn)
        },
    )
    if (dnsSel == DnsChoice.CUSTOM) {
        ZenTextField(
            value = dnsOwn,
            onValueChange = {
                dnsOwn = it
                bridge.applyDns(dnsSel, it)
            },
            placeholder = { Text("https://адрес/dns-query") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
    FilledTonalButton(
        shape = ZenControlShape,
        onClick = { bridge.checkDns() },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .heightIn(min = 48.dp),
    ) { Text("Проверить все резолверы") }
}

@Composable
private fun DnsCacheSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val scope = rememberCoroutineScope()
    val dnsHealth = remember { mutableIntStateOf(DnsCacheManager.healthStatus) }
    val lastFlush = remember { mutableLongStateOf(DnsCacheManager.lastFlushAt) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledTonalButton(
            shape = ZenControlShape,
            onClick = {
                DnsCacheManager.onLog = { msg -> bridge.log(msg) }
                DnsCacheManager.flush()
                lastFlush.longValue = DnsCacheManager.lastFlushAt
                if (bridge.connState.intValue != 0) {
                    bridge.reconnectAfterDelay("🔄 Переподнимаю ядро — у нового кеш имён пустой…", 600L)
                }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text("Сбросить кеш") }

        val (btnBg, btnFg, btnText) = when (dnsHealth.intValue) {
            1 -> Triple(sem.okContainer, sem.onOkContainer, "DNS здоров")
            2 -> Triple(sem.warnContainer, sem.onWarnContainer, "Медленный")
            3 -> Triple(sem.dangerContainer, sem.onDangerContainer, "Отравлен")
            else -> Triple(cs.surfaceContainerHighest, cs.onSurface, "Проверить DNS")
        }
        Button(
            shape = ZenControlShape,
            onClick = {
                DnsCacheManager.onLog = { msg -> bridge.log(msg) }
                bridge.log("🩺 Проверяю DNS…")
                scope.launch(Dispatchers.IO) {
                    val r = DnsCacheManager.checkHealth()
                    withContext(Dispatchers.Main.immediate) {
                        dnsHealth.intValue = r.status
                    }
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = btnBg, contentColor = btnFg),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text(btnText) }
    }

    if (lastFlush.longValue > 0) {
        val ago = (System.currentTimeMillis() - lastFlush.longValue) / 1000
        Text(
            text = "последний сброс: " + when {
                ago < 5 -> "только что"
                ago < 60 -> "${ago}с назад"
                ago < 3600 -> "${ago / 60} мин назад"
                else -> "${ago / 3600}ч назад"
            },
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }

    val pt = bridge.prefsTick.intValue
    val autoFlush = remember(pt) { bridge.prefs.autoFlushDns }
    ZenToggleRow("Авто-сброс при смене сети", autoFlush) {
        bridge.prefs.autoFlushDns = it
        DnsCacheManager.setAutoFlush(it)
        bridge.log(if (it) "🧹 Авто-сброс DNS при смене сети: включён" else "🧹 Авто-сброс DNS при смене сети: выключен")
    }
}

@Composable
private fun SecurityRoutingSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val pt = bridge.prefsTick.intValue
    val exit by Stats.exitPlace.collectAsState()
    val exitIp by Stats.exitIp.collectAsState()

    Surface(
        color = cs.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable(role = Role.Button) { bridge.showLeaks.value = true },
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("Проверить утечки", style = MaterialTheme.typography.titleSmall, color = cs.primary)
            Text(
                text = if (exit.isNotEmpty()) {
                    "фактический выход: $exit" + if (exitIp.isNotEmpty()) " ($exitIp)" else ""
                } else {
                    "нажмите, чтобы сверить адрес в туннеле и без него"
                },
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }

    val scope = rememberCoroutineScope()
    var stunText by remember { mutableStateOf("") }
    var stunBusy by remember { mutableStateOf(false) }
    FilledTonalButton(
        shape = ZenControlShape,
        onClick = {
            if (stunBusy) return@FilledTonalButton
            stunBusy = true
            stunText = "Проверяю STUN…"
            scope.launch {
                val res = withContext(Dispatchers.IO) { com.zen.blaster.core.StunProbe.probe() }
                stunText = if (res != null) "STUN: ${res.ip}:${res.port} (${res.rttMs} мс)" else "STUN: нет ответа"
                stunBusy = false
            }
        },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 48.dp),
    ) { Text(if (stunBusy) "STUN: проверка…" else "Проверить NAT (STUN)") }
    if (stunText.isNotEmpty()) {
        Text(
            text = stunText,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }

    ZenToggleRow("РУ-сайты и приложения мимо туннеля", bridge.splitRu.value) {
        bridge.toggleSplitRu(it)
    }
    if (bridge.splitRu.value) {
        FilledTonalButton(
            shape = ZenControlShape,
            onClick = { bridge.showAppPicker.value = true },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .heightIn(min = 48.dp),
        ) {
            Text(
                text = "Выбрать приложения (${remember(pt, bridge.showAppPicker.value) { bridge.prefs.splitApps().size }})",
                style = MaterialTheme.typography.labelLarge.tabular(),
            )
        }
    }
}

@Composable
private fun KillSwitchSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    @Suppress("UNUSED_EXPRESSION") val pt = bridge.prefsTick.intValue
    ZenToggleRow("Рвать трафик, если туннель упал", bridge.prefs.killSwitch) {
        bridge.prefs.killSwitch = it
    }
    Text(
        text = "Блокирует трафик при падении туннеля. Для полной защиты включите системную «Постоянную VPN».",
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp),
    )
    FilledTonalButton(
        shape = ZenControlShape,
        onClick = { bridge.openVpnSettings() },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .heightIn(min = 48.dp),
    ) { Text("Открыть системные настройки VPN") }
    ZenToggleRow("Авто-реконнект при обрыве", bridge.prefs.autoReconnect) { bridge.prefs.autoReconnect = it }
    ZenToggleRow("Автосмена ноды при сбое", bridge.prefs.autoSwitchNode) {
        bridge.prefs.autoSwitchNode = it
    }
    ZenToggleRow("Не усыплять телефон в туннеле", bridge.prefs.holdAwake) {
        bridge.prefs.holdAwake = it
    }
    ZenToggleRow("Запускать после перезагрузки", bridge.prefs.startOnBoot) {
        bridge.prefs.startOnBoot = it
    }
}

@Composable
private fun RoutingSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    @Suppress("UNUSED_EXPRESSION") val pt = bridge.prefsTick.intValue
    Text(
        text = "По одной записи в строке: домен (с поддоменами), IP или подсеть CIDR.",
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
    )
    ZenToggleRow("Блокировать рекламу и трекеры — по списку geosite-ads, и без обхода РУ", bridge.prefs.adBlock) {
        bridge.prefs.adBlock = it
    }

    @Composable
    fun ListBox(title: String, hint: String, initial: String, save: (String) -> Unit) {
        var t by remember { mutableStateOf(initial) }
        val n = t.lines().count { it.substringBefore('#').isNotBlank() }
        ZenTextField(
            value = t,
            onValueChange = { t = it; save(it) },
            label = { Text(title) },
            placeholder = { Text(hint) },
            supportingText = {
                Text(
                    text = if (n == 0) "Пусто" else "Правил: $n",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                )
            },
            minLines = 2,
            maxLines = 6,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
    }

    ListBox("Блокировать", "doubleclick.net\nads.example.com", bridge.prefs.routeBlock) { bridge.prefs.routeBlock = it }
    ListBox("Только через туннель", "chatgpt.com\nclaude.ai\ngemini.google.com", bridge.prefs.routeProxy) { bridge.prefs.routeProxy = it }
    ListBox("Напрямую (мимо туннеля)", "sberbank.ru\n192.168.0.0/16", bridge.prefs.routeDirect) { bridge.prefs.routeDirect = it }

    Spacer(Modifier.height(10.dp))
    var testInput by remember { mutableStateOf("") }
    var testVerdict by remember { mutableStateOf("") }
    ZenTextField(
        value = testInput,
        onValueChange = { testInput = it },
        label = { Text("Тестер правил (домен или IP)") },
        placeholder = { Text("example.com") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    FilledTonalButton(
        shape = ZenControlShape,
        onClick = {
            val q = testInput.trim()
            if (q.isEmpty()) return@FilledTonalButton
            val rules = com.zen.blaster.core.RouteRules.loadOrMigrate(bridge.prefs)
            val v = com.zen.blaster.core.RuleTester.evaluate(com.zen.blaster.core.RuleTester.Query(q), rules)
            testVerdict = "${v.reason}: выход ${v.outbound}, DNS ${v.dnsServer}"
        },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 48.dp),
    ) { Text("Проверить правило") }
    if (testVerdict.isNotEmpty()) {
        Text(
            text = testVerdict,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun MemorySection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    @Suppress("UNUSED_EXPRESSION") val pt = bridge.prefsTick.intValue
    var app by remember { mutableIntStateOf(-1) }
    var xray by remember { mutableIntStateOf(-1) }
    LaunchedEffect(Unit) {
        while (true) {
            val (a, x) = withContext(Dispatchers.IO) { MemTune.appMb() to MemTune.xrayMb() }
            app = a
            xray = x
            delay(2000)
        }
    }
    Text(
        text = "Сейчас: Zen и sing-box — ${if (app >= 0) "$app МБ" else "—"}" +
            if (xray >= 0) " · Xray — $xray МБ" else " · Xray не запущен",
        style = MaterialTheme.typography.bodyMedium.tabular(),
        color = cs.onSurface,
    )
    ZenChoiceRow(
        "Предел памяти ядра",
        listOf("0" to "Авто", "48" to "48 МБ", "64" to "64 МБ", "96" to "96 МБ", "128" to "128 МБ", "192" to "192 МБ", "256" to "256 МБ"),
        bridge.prefs.memLimitMb.toString(),
    ) { bridge.prefs.memLimitMb = it.toInt() }
    ZenChoiceRow(
        "Сборка мусора",
        listOf("eco" to "Экономно", "normal" to "Обычно", "fast" to "Быстрее"),
        bridge.prefs.gcMode,
    ) { bridge.prefs.gcMode = it }
    FilledTonalButton(
        shape = ZenControlShape,
        onClick = { bridge.respawnXrayOrGc() },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .heightIn(min = 48.dp),
    ) { Text("Освободить память сейчас") }
}

@Composable
private fun TuningSection(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    @Suppress("UNUSED_EXPRESSION") val pt = bridge.prefsTick.intValue
    Text(
        text = "Применяется при следующем подключении. Умолчания — по замерам на телефоне.",
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
    )
    ZenToggleRow(
        "IPv6 через туннель — нужен IPv6 у выхода ноды; выкл. оставляет только IPv4",
        bridge.prefs.ipv6,
    ) { bridge.prefs.ipv6 = it }
    ZenToggleRow(
        "Google, YouTube и Gemini через IPv6 выхода — если по IPv4 выход помечен как РФ",
        bridge.prefs.googleV6Auto,
    ) { bridge.prefs.googleV6Auto = it }
    ZenChoiceRow(
        "Режим DNS (как в Karing)",
        listOf("direct" to "Напрямую", "proxy" to "Текущий сервер", "fakeip" to "Fake-IP"),
        bridge.dnsModeState.value,
    ) { bridge.setDnsMode(it) }
    ZenChoiceRow(
        "Маршрут для ИИ",
        listOf("auto" to "Авто", "current" to "Текущий сервер", "direct" to "Напрямую", "fakeip" to "Fake-IP"),
        bridge.aiRouteState.value,
    ) { bridge.setAiRoute(it) }
    ZenToggleRow(
        "ИИ-выход — направлять Gemini и AI Studio через другую годную ноду без переподключения",
        bridge.prefs.aiExitAuto,
    ) { bridge.prefs.aiExitAuto = it }
    ZenToggleRow(
        "Турбо при плохой сети — закрывать зависшие потоки через 6 с",
        bridge.prefs.turbo,
    ) { bridge.prefs.turbo = it }
    if (bridge.isXiaomiFamily()) {
        FilledTonalButton(
            shape = ZenControlShape,
            onClick = { bridge.openAutoStartSettings() },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .heightIn(min = 48.dp),
        ) { Text("Xiaomi: открыть «Автозапуск»") }
    }
    ZenToggleRow("Быстрый DNS (Fake-IP) — новому сайту адрес сразу", bridge.prefs.fakeIp) {
        bridge.prefs.fakeIp = it
        bridge.dnsModeState.value = bridge.prefs.dnsMode
    }
    ZenToggleRow(
        "Маскировка от ИИ-фильтра — keepalive вразнобой, целое Reality-приветствие",
        bridge.prefs.antiMl,
    ) { bridge.prefs.antiMl = it }
    ZenChoiceRow(
        "Шейпер формы пакетов",
        listOf("off" to "Выкл", "advise" to "Советовать", "auto" to "Подбирать сам"),
        bridge.prefs.autoTune,
    ) {
        bridge.prefs.autoTune = it
        bridge.prefs.tuneMisses = 0
    }
    TextButton(
        shape = ZenControlShape,
        onClick = {
            bridge.prefs.tuneStats = "{}"
            Shaper.forget(bridge.prefs)
            bridge.toast("Шейпер начнёт с чистого листа")
        },
    ) { Text("Забыть опыт шейпера") }
    ZenToggleRow(
        "Умный сторож — учится, что возвращает канал на вашей сети",
        bridge.prefs.smartWatch,
    ) { bridge.prefs.smartWatch = it }
    TextButton(
        shape = ZenControlShape,
        onClick = {
            WatchBrain.forget(bridge.prefs)
            bridge.toast("Сторож сброшен к базе")
        },
    ) { Text("Забыть опыт умного сторожа") }
    ZenToggleRow("Мультиплексирование (Mux)", bridge.prefs.muxOn) { bridge.prefs.muxOn = it }
    ZenToggleRow("Нарезка TLS-приветствия (100–200 Б)", bridge.prefs.fragOn) { bridge.prefs.fragOn = it }
    ZenToggleRow("Блокировать QUIC на TCP-нодах", bridge.prefs.blockQuic) { bridge.prefs.blockQuic = it }
    ZenChoiceRow(
        "Отпечаток TLS",
        listOf("light" to "Chrome 120 (лёгкий)", "ios" to "iOS", "chrome" to "Chrome (тяжёлый)", "firefox" to "Firefox"),
        bridge.prefs.tlsFpChoice,
    ) { bridge.prefs.tlsFpChoice = it }
    ZenChoiceRow(
        "Стек TUN",
        listOf("auto" to "авто", "gvisor" to "gvisor", "system" to "system", "mixed" to "mixed"),
        bridge.prefs.tunStack,
    ) { bridge.prefs.tunStack = it }
}

@Composable
private fun UpdatesSection(bridge: ZenUiBridge) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Text(
        text = "Сейчас стоит ${Updater.myName(ctx)} (сборка ${Updater.myCode(ctx)})",
        style = MaterialTheme.typography.bodySmall.tabular(),
        color = cs.onSurfaceVariant,
    )
    val pt = bridge.prefsTick.intValue
    var updUrl by remember { mutableStateOf(bridge.prefs.updateUrl) }
    LaunchedEffect(pt) {
        val u = bridge.prefs.updateUrl
        if (updUrl != u) updUrl = u
    }
    ZenTextField(
        value = updUrl,
        onValueChange = {
            updUrl = it
            bridge.prefs.updateUrl = it
        },
        placeholder = { Text("https://…/update.json — пусто = не проверять") },
        maxLines = 2,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    FilledTonalButton(
        shape = ZenControlShape,
        onClick = { bridge.checkUpdate(force = true) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .heightIn(min = 48.dp),
    ) { Text("Проверить сейчас") }
}

@Composable
private fun CoresSection(bridge: ZenUiBridge) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var builtinXray by remember { mutableStateOf("…") }
    var tick by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var offers by remember { mutableStateOf<List<CoreModules.Module>>(emptyList()) }
    var catalog by remember { mutableStateOf<CoreModules.Catalog?>(null) }

    LaunchedEffect(Unit) {
        builtinXray = withContext(Dispatchers.IO) { bridge.builtinXrayVersion() }
    }

    fun line(name: String, slot: String, builtin: String): String {
        val a = CoreModules.active(ctx, slot)
        return "$name: встроенное $builtin" + (a?.let { " · модуль ${it.version} — в работе" } ?: "")
    }

    fun check() {
        if (busy) return
        busy = true
        status = "Проверяю…"
        scope.launch {
            val cat = withContext(Dispatchers.IO) { CoreModules.fetch(ctx) { m -> bridge.log(m) } }
            var w = 0
            while (builtinXray == "…" && w++ < 50) delay(100)
            busy = false
            catalog = cat
            if (cat == null) {
                status = "Источники модулей не ответили или подпись не сошлась"
                offers = emptyList()
                return@launch
            }
            offers = bridge.coreOffers(cat, builtinXray)
            bridge.prefs.lastCoreCheck = System.currentTimeMillis()
            bridge.prefs.coreOffer = bridge.offerText(offers)
            bridge.coreOffer.value = bridge.prefs.coreOffer
            status = if (offers.isEmpty()) {
                "Новее того, что стоит, ничего нет (${cat.modules.size} модулей под ${CoreModules.abi()})"
            } else {
                "Есть обновления: ${offers.size}"
            }
            bridge.log("🧩 Модули ядер: $status")
        }
    }

    LaunchedEffect(Unit) {
        if (bridge.coreOffer.value.isNotEmpty() && catalog == null) check()
    }

    key(tick) {
        Text(
            text = line("Xray", CoreModules.XRAY, builtinXray) + "\n" +
                line("Amnezia", CoreModules.AWG, AmneziaCore.BUILD) + "\n" +
                line("Amnezia 1.x", CoreModules.AWG_LEGACY, AmneziaCore.BUILD_LEGACY) + "\n" +
                "sing-box: ${Libbox.version()} — только с новой версией Zen",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = cs.onSurfaceVariant,
        )
    }
    FilledTonalButton(
        shape = ZenControlShape,
        onClick = { check() },
        enabled = !busy,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .heightIn(min = 48.dp),
    ) { Text(if (busy) "Проверяю…" else "Проверить обновления ядер") }
    if (status.isNotEmpty()) {
        Text(status, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
    for (m in offers) {
        Button(
            shape = ZenControlShape,
            onClick = {
                val cat = catalog ?: return@Button
                if (busy) return@Button
                busy = true
                status = "Ставлю ${m.core} ${m.version}…"
                scope.launch {
                    val err = withContext(Dispatchers.IO) { CoreModules.install(ctx, cat, m) }
                    busy = false
                    status = if (err == null) "Поставлен ${m.core} ${m.version} — заработает при следующем подключении"
                    else "Не поставился: $err"
                    bridge.log("🧩 $status")
                    if (err == null) {
                        offers = offers - m
                        bridge.recycleAwgIfIdle(m.slot)
                        tick++
                        bridge.prefs.coreOffer = bridge.offerText(offers)
                        bridge.coreOffer.value = bridge.prefs.coreOffer
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .heightIn(min = 48.dp),
        ) {
            val label = when (m.slot) {
                CoreModules.XRAY -> "Xray"
                CoreModules.AWG -> "Amnezia"
                else -> "Amnezia 1.x"
            }
            Text("Поставить $label ${m.version} (${m.size / 1048576} МБ)")
        }
        if (m.notes.isNotEmpty()) {
            Text(m.notes, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }
    key(tick) {
        for ((slot, name) in listOf(CoreModules.XRAY to "Xray", CoreModules.AWG to "Amnezia", CoreModules.AWG_LEGACY to "Amnezia 1.x")) {
            val a = CoreModules.active(ctx, slot) ?: continue
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = {
                    CoreModules.revert(ctx, slot, "вернули вручную")
                    bridge.log("↩️ $name: модуль ${a.version} снят — дальше встроенное ядро")
                    bridge.recycleAwgIfIdle(slot)
                    tick++
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .heightIn(min = 48.dp),
            ) { Text("Вернуть встроенное: $name") }
        }
    }
    val pt = bridge.prefsTick.intValue
    var src by remember { mutableStateOf(bridge.prefs.coresSource) }
    LaunchedEffect(pt) {
        val s = bridge.prefs.coresSource
        if (src != s) src = s
    }
    ZenTextField(
        value = src,
        onValueChange = {
            src = it
            bridge.prefs.coresSource = it
        },
        placeholder = { Text("второй источник обновлений (URL)") },
        maxLines = 2,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}
