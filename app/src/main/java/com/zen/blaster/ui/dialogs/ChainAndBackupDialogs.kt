package com.zen.blaster.ui.dialogs

import com.zen.blaster.ui.components.ZenChoices
import com.zen.blaster.ui.components.ZenChoice
import com.zen.blaster.ui.theme.ZenControlShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.zen.blaster.core.AutoSelector
import com.zen.blaster.core.AutoSelectorProfile
import com.zen.blaster.core.BackupCrypto
import com.zen.blaster.core.ChainProfile
import com.zen.blaster.core.Chains
import com.zen.blaster.core.LocalProbe
import com.zen.blaster.core.NodeConfig
import com.zen.blaster.core.Transfer
import com.zen.blaster.core.WebDavBackup
import com.zen.blaster.ui.components.ZenTextField
import com.zen.blaster.ui.components.ZenToggleRow
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZenSheetShape
import com.zen.blaster.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChainAndSelectorDialog(
    bridge: ZenUiBridge,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    var tab by remember { mutableIntStateOf(0) } // 0=Цепочки, 1=AutoSelector
    var chainName by remember { mutableStateOf("") }
    val pickedKeys = remember { mutableStateListOf<String>() }
    var selName by remember { mutableStateOf("") }
    var selCountries by remember { mutableStateOf("!RU") }
    var selMaxRtt by remember { mutableStateOf("250") }
    var selRegex by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val chains = remember { mutableStateListOf(*bridge.prefs.chains().toTypedArray()) }
    val selectors = remember { mutableStateListOf(*bridge.prefs.autoSelectors().toTypedArray()) }
    val snapshot = bridge.nodes.toList()
    val nodeMap = remember(snapshot) { Chains.index(snapshot) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = ZenSheetShape,
        containerColor = cs.surfaceContainer,
        scrimColor = sem.scrim,
        dragHandle = { BottomSheetDefaults.DragHandle(shape = ZenControlShape, color = sem.dragHandle) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp),
        ) {
            Text(
                text = "Цепочки и автовыбор",
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            ZenChoices(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 10.dp),
            ) {
                ZenChoice(
                    selected = tab == 0,
                    onClick = { tab = 0; status = "" },
                ) { Text("Цепочки") }
                ZenChoice(
                    selected = tab == 1,
                    onClick = { tab = 1; status = "" },
                ) { Text("AutoSelector") }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (tab == 0) {
                    chains.forEachIndexed { idx, ch ->
                        Surface(
                            color = cs.surfaceContainerHigh,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                            ) {
                                Text(
                                    text = "${ch.name} (${ch.nodeKeys.size} узлов)",
                                    style = MaterialTheme.typography.bodyMedium.tabular(),
                                    color = cs.onSurface,
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                )
                                TextButton(shape = ZenControlShape, onClick = {
                                    if (bridge.chooseProfile("chain:" + ch.id)) onDismiss()
                                }) { Text("Подключить") }
                                TextButton(shape = ZenControlShape, enabled = bridge.prefs.tunnelProfile != "chain:" + ch.id, onClick = {
                                    chains.removeAt(idx)
                                    bridge.prefs.saveChains(chains.toList())
                                }) { Text("Удалить", color = sem.danger) }
                            }
                        }
                    }
                    ZenTextField(
                        value = chainName,
                        onValueChange = { chainName = it },
                        label = { Text("Имя цепочки") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = if (pickedKeys.isEmpty()) {
                            "Выберите минимум 2 узла по порядку"
                        } else {
                            pickedKeys.mapIndexed { i, k -> "${i + 1}. ${nodeMap[k]?.name ?: k}" }.joinToString("  ·  ")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    bridge.nodes.filter { Chains.eligible(it) && Chains.key(it) in nodeMap }.forEach { n ->
                        val k = Chains.key(n)
                        val checked = k in pickedKeys
                        Surface(
                            color = if (checked) cs.secondaryContainer else cs.surfaceContainerHigh,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .toggleable(value = checked, role = Role.Checkbox) {
                                    if (checked) pickedKeys.remove(k) else pickedKeys.add(k)
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = checked, onCheckedChange = null)
                                Text(
                                    text = n.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (checked) cs.onSecondaryContainer else cs.onSurface,
                                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                                )
                            }
                        }
                    }
                } else {
                    selectors.forEachIndexed { idx, s ->
                        Surface(
                            color = cs.surfaceContainerHigh,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                            ) {
                                Text(
                                    text = "${s.name} · ${s.countries.joinToString(",")}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface,
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                )
                                TextButton(shape = ZenControlShape, onClick = {
                                    if (bridge.chooseProfile("auto:" + s.id)) onDismiss()
                                }) { Text("Подключить") }
                                TextButton(shape = ZenControlShape, enabled = bridge.prefs.tunnelProfile != "auto:" + s.id, onClick = {
                                    selectors.removeAt(idx)
                                    bridge.prefs.saveAutoSelectors(selectors.toList())
                                }) { Text("Удалить", color = sem.danger) }
                            }
                        }
                    }
                    ZenTextField(
                        value = selName,
                        onValueChange = { selName = it },
                        label = { Text("Имя автоселектора") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ZenTextField(
                        value = selCountries,
                        onValueChange = { selCountries = it },
                        label = { Text("Страны (например NL,DE,!RU)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ZenTextField(selRegex, { selRegex = it }, label = { Text("Фильтр имени") }, singleLine = true, modifier = Modifier.weight(2f))
                        ZenTextField(selMaxRtt, { selMaxRtt = it }, label = { Text("maxRTT") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                }

                if (status.isNotEmpty()) {
                    Text(status, style = MaterialTheme.typography.bodySmall, color = cs.primary)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(shape = ZenControlShape, onClick = onDismiss) { Text("Закрыть") }
                Spacer(Modifier.weight(1f))
                if (tab == 0) {
                    Button(
                        shape = ZenControlShape,
                        onClick = {
                            val cp = ChainProfile(UUID.randomUUID().toString(), chainName.trim().ifEmpty { "Цепочка" }, pickedKeys.toList())
                            val res = Chains.validate(cp, nodeMap)
                            if (!res.ok) {
                                status = res.error
                            } else {
                                chains.add(cp)
                                bridge.prefs.saveChains(chains.toList())
                                chainName = ""
                                pickedKeys.clear()
                                status = "Сохранено: ${cp.name}"
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Сохранить цепочку") }
                } else {
                    Button(
                        shape = ZenControlShape,
                        onClick = {
                            val sp = AutoSelectorProfile(
                                id = UUID.randomUUID().toString(),
                                name = selName.trim().ifEmpty { "Auto" },
                                includeRegex = selRegex.trim(),
                                countries = selCountries.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                                maxRttMs = selMaxRtt.trim().toIntOrNull() ?: 0,
                            )
                            val match = AutoSelector.select(sp, bridge.nodes.toList())
                            selectors.add(sp)
                            bridge.prefs.saveAutoSelectors(selectors.toList())
                            selName = ""
                            status = "Сохранено (подходит сейчас: ${match.members.size})"
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Сохранить") }
                }
            }
        }
    }
}

@Composable
fun BackupAndWebDavSection(bridge: ZenUiBridge) {
    val ctx = LocalContext.current.applicationContext
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) } // 0=Файл, 1=WebDAV
    var url by remember { mutableStateOf(bridge.prefs.webdavUrl) }
    var path by remember { mutableStateOf(bridge.prefs.webdavPath) }
    var user by remember { mutableStateOf(bridge.prefs.webdavUser) }
    var pass by remember { mutableStateOf("") }
    var encPass by remember { mutableStateOf("") }
    var viaTunnel by remember { mutableStateOf(bridge.prefs.webdavViaTunnel) }
    var status by remember { mutableStateOf("") }

    fun saveCreds() {
        bridge.prefs.webdavUrl = url.trim()
        bridge.prefs.webdavPath = path.trim().ifEmpty { "ZenNitro" }
        bridge.prefs.webdavUser = user.trim()
        bridge.prefs.webdavViaTunnel = viaTunnel
    }

    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = Transfer.export(bridge.prefs).toByteArray(Charsets.UTF_8)
                    val out = if (encPass.isNotEmpty()) BackupCrypto.encrypt(raw, encPass) else raw
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(out) }
                    if (encPass.isNotEmpty()) "Экспортирован шифрованный бэкап (${out.size} Б)" else "Экспортирован JSON (${out.size} Б)"
                }.getOrElse { "Ошибка экспорта: ${it.message}" }
            }
        }
    }

    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching "Пустой файл"
                    val plain = if (BackupCrypto.isEncrypted(bytes)) BackupCrypto.decrypt(bytes, encPass) else bytes
                    val (s, a) = Transfer.import(ctx, String(plain, Charsets.UTF_8))
                    "Импортировано: подписок +$s, AWG +$a"
                }.getOrElse { "Ошибка импорта: ${it.message}" }
            }
            status = msg
            bridge.loadServers(force = true)
        }
    }

    ZenChoices(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        ZenChoice(
            selected = mode == 0,
            onClick = { mode = 0; status = "" },
        ) { Text("Файл") }
        ZenChoice(
            selected = mode == 1,
            onClick = { mode = 1; status = "" },
        ) { Text("WebDAV") }
    }

    if (mode == 0) {
        ZenTextField(
            value = encPass,
            onValueChange = { encPass = it },
            label = { Text("Пароль шифрования (необязательно)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                shape = ZenControlShape,
                onClick = { exportFile.launch("zen-backup.znb") },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Экспорт") }
            FilledTonalButton(
                shape = ZenControlShape,
                onClick = { importFile.launch(arrayOf("*/*")) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Импорт") }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ZenTextField(url, { url = it }, label = { Text("Адрес WebDAV (https)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            ZenTextField(path, { path = it }, label = { Text("Папка") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ZenTextField(user, { user = it }, label = { Text("Логин") }, singleLine = true, modifier = Modifier.weight(1f))
                ZenTextField(pass, { pass = it }, label = { Text("Пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.weight(1f))
            }
            ZenTextField(encPass, { encPass = it }, label = { Text("Пароль шифрования копии (обязательно)") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Для восстановления понадобится этот пароль. Он не сохраняется.", style = MaterialTheme.typography.bodySmall)
            ZenToggleRow("Через туннель", viaTunnel) { viaTunnel = it }
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(shape = ZenControlShape, onClick = {
                    saveCreds()
                    scope.launch {
                        status = withContext(Dispatchers.IO) {
                            runCatching {
                                val dav = WebDavBackup(url, path, user, pass, if (viaTunnel) LocalProbe.through() else okhttp3.OkHttpClient())
                                val r = dav.propfind()
                                if (r.ok) "WebDAV доступен (HTTP ${r.code})" else "HTTP ${r.code} ${r.error}"
                            }.getOrElse { "Ошибка: ${it.message}" }
                        }
                    }
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Тест") }
                Button(shape = ZenControlShape, enabled = encPass.isNotBlank(), onClick = {
                    saveCreds()
                    scope.launch {
                        status = withContext(Dispatchers.IO) {
                            runCatching {
                                val raw = Transfer.export(bridge.prefs).toByteArray(Charsets.UTF_8)
                                val out = BackupCrypto.encrypt(raw, encPass)
                                val dav = WebDavBackup(url, path, user, pass, if (viaTunnel) LocalProbe.through() else okhttp3.OkHttpClient())
                                val folder = dav.ensureFolder()
                                if (!folder.ok) return@runCatching "Ошибка папки WebDAV (HTTP ${folder.code})"
                                val r = dav.upload("zen-backup.znb", out)
                                if (r.ok) "Отправлено (${out.size} Б)" else "HTTP ${r.code} ${r.error}"
                            }.getOrElse { "Ошибка: ${it.message}" }
                        }
                    }
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Загрузить") }
                FilledTonalButton(shape = ZenControlShape, enabled = encPass.isNotBlank(), onClick = {
                    saveCreds()
                    scope.launch {
                        val msg = withContext(Dispatchers.IO) {
                            runCatching {
                                val dav = WebDavBackup(url, path, user, pass, if (viaTunnel) LocalProbe.through() else okhttp3.OkHttpClient())
                                val r = dav.download("zen-backup.znb")
                                if (!r.ok) return@runCatching "HTTP ${r.code} ${r.error}"
                                val plain = BackupCrypto.decrypt(r.body, encPass)
                                val (s, a) = Transfer.import(ctx, String(plain, Charsets.UTF_8))
                                "Восстановлено: подписок +$s, AWG +$a"
                            }.getOrElse { "Ошибка: ${it.message}" }
                        }
                        status = msg
                        bridge.loadServers(force = true)
                    }
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Скачать") }
            }
        }
    }

    if (status.isNotEmpty()) {
        Text(status, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}
