package com.zen.blaster.ui.dialogs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import com.zen.blaster.ui.components.ZenToggleRow
import com.zen.blaster.ui.state.ZenUiBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun ChainAndSelectorDialog(
    bridge: ZenUiBridge,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var chainName by remember { mutableStateOf("") }
    val pickedKeys = remember { mutableStateListOf<String>() }
    var selName by remember { mutableStateOf("") }
    var selCountries by remember { mutableStateOf("!RU") }
    var selMaxRtt by remember { mutableStateOf("250") }
    var selRegex by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val chains = remember { mutableStateListOf(*bridge.prefs.chains().toTypedArray()) }
    val selectors = remember { mutableStateListOf(*bridge.prefs.autoSelectors().toTypedArray()) }
    val nodeMap = remember(bridge.nodes.size) { bridge.nodes.associateBy { NodeConfig.traitKey(it) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Цепочки и AutoSelector") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Цепочки (Нода A → Нода B)", style = MaterialTheme.typography.titleSmall)
                chains.forEachIndexed { idx, ch ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${ch.name} (${ch.nodeKeys.size})", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            chains.removeAt(idx)
                            bridge.prefs.saveChains(chains.toList())
                        }) { Text("Удалить") }
                    }
                }
                OutlinedTextField(chainName, { chainName = it }, label = { Text("Имя цепочки") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Нажимайте ноды (мин. 2): ${pickedKeys.joinToString(" → ") { nodeMap[it]?.name ?: it }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                bridge.nodes.filter { it.supported() && it.raw.isEmpty() }.take(8).forEach { n ->
                    val k = NodeConfig.traitKey(n)
                    OutlinedButton(
                        onClick = { if (k in pickedKeys) pickedKeys.remove(k) else pickedKeys.add(k) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                    ) { Text((if (k in pickedKeys) "✓ " else "+ ") + n.name) }
                }
                Button(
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
                            status = "Цепочка сохранена: ${cp.name}"
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Сохранить цепочку") }

                HorizontalDivider()
                Text("AutoSelector (urltest + фильтры)", style = MaterialTheme.typography.titleSmall)
                selectors.forEachIndexed { idx, s ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${s.name} (${s.countries.joinToString(",")})", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            selectors.removeAt(idx)
                            bridge.prefs.saveAutoSelectors(selectors.toList())
                        }) { Text("Удалить") }
                    }
                }
                OutlinedTextField(selName, { selName = it }, label = { Text("Имя автоселектора") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(selCountries, { selCountries = it }, label = { Text("Страны (напр. NL,DE,!RU)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(selRegex, { selRegex = it }, label = { Text("Regex имени") }, singleLine = true, modifier = Modifier.weight(2f))
                    OutlinedTextField(selMaxRtt, { selMaxRtt = it }, label = { Text("maxRTT") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Button(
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
                        status = "AutoSelector сохранён (подходящих нод сейчас: ${match.members.size})"
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Сохранить AutoSelector") }
                if (status.isNotEmpty()) {
                    Text(status, style = MaterialTheme.typography.bodySmall, color = cs.primary)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
fun BackupAndWebDavSection(bridge: ZenUiBridge) {
    val ctx = LocalContext.current.applicationContext
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(bridge.prefs.webdavUrl) }
    var path by remember { mutableStateOf(bridge.prefs.webdavPath) }
    var user by remember { mutableStateOf(bridge.prefs.webdavUser) }
    var pass by remember { mutableStateOf(bridge.prefs.webdavPass) }
    var encPass by remember { mutableStateOf("") }
    var viaTunnel by remember { mutableStateOf(bridge.prefs.webdavViaTunnel) }
    var status by remember { mutableStateOf("") }

    fun saveCreds() {
        bridge.prefs.webdavUrl = url.trim()
        bridge.prefs.webdavPath = path.trim().ifEmpty { "ZenNitro" }
        bridge.prefs.webdavUser = user.trim()
        bridge.prefs.webdavPass = pass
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
                    if (encPass.isNotEmpty()) "Экспортирован зашифрованный бэкап (${out.size} Б)" else "Экспортирован JSON бэкап (${out.size} Б)"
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

    OutlinedTextField(
        value = encPass,
        onValueChange = { encPass = it },
        label = { Text("Пароль архива (AES-256-GCM, опционально)") },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { exportFile.launch("zen-backup.znb") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text("Экспорт")
        }
        OutlinedButton(onClick = { importFile.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text("Импорт")
        }
    }

    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    OutlinedTextField(url, { url = it }, label = { Text("WebDAV URL (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(path, { path = it }, label = { Text("Папка WebDAV") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        OutlinedTextField(user, { user = it }, label = { Text("Логин") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(pass, { pass = it }, label = { Text("Пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.weight(1f))
    }
    ZenToggleRow("Ходить к WebDAV через туннель", viaTunnel) { viaTunnel = it }
    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = {
            saveCreds()
            scope.launch {
                status = withContext(Dispatchers.IO) {
                    runCatching {
                        val dav = WebDavBackup(url, path, user, pass, if (viaTunnel) LocalProbe.through() else okhttp3.OkHttpClient())
                        val r = dav.propfind()
                        if (r.ok) "WebDAV доступен (HTTP ${r.code})" else "WebDAV: HTTP ${r.code} ${r.error}"
                    }.getOrElse { "WebDAV ошибка: ${it.message}" }
                }
            }
        }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Тест") }
        Button(onClick = {
            saveCreds()
            scope.launch {
                status = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = Transfer.export(bridge.prefs).toByteArray(Charsets.UTF_8)
                        val out = if (encPass.isNotEmpty()) BackupCrypto.encrypt(raw, encPass) else raw
                        val dav = WebDavBackup(url, path, user, pass, if (viaTunnel) LocalProbe.through() else okhttp3.OkHttpClient())
                        dav.ensureFolder()
                        val r = dav.upload("zen-backup.znb", out)
                        if (r.ok) "Бэкап отправлен (${out.size} Б)" else "Ошибка PUT: HTTP ${r.code} ${r.error}"
                    }.getOrElse { "WebDAV ошибка: ${it.message}" }
                }
            }
        }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Загрузить") }
        OutlinedButton(onClick = {
            saveCreds()
            scope.launch {
                val msg = withContext(Dispatchers.IO) {
                    runCatching {
                        val dav = WebDavBackup(url, path, user, pass, if (viaTunnel) LocalProbe.through() else okhttp3.OkHttpClient())
                        val r = dav.download("zen-backup.znb")
                        if (!r.ok) return@runCatching "Ошибка GET: HTTP ${r.code} ${r.error}"
                        val plain = if (BackupCrypto.isEncrypted(r.body)) BackupCrypto.decrypt(r.body, encPass) else r.body
                        val (s, a) = Transfer.import(ctx, String(plain, Charsets.UTF_8))
                        "Восстановлено из WebDAV: подписок +$s, AWG +$a"
                    }.getOrElse { "WebDAV ошибка: ${it.message}" }
                }
                status = msg
                bridge.loadServers(force = true)
            }
        }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Скачать") }
    }
    if (status.isNotEmpty()) {
        Text(status, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }
}
