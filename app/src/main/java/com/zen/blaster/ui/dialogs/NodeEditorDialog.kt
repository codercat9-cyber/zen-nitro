package com.zen.blaster.ui.dialogs

import com.zen.blaster.ui.components.ZenChoices
import com.zen.blaster.ui.components.ZenChoice
import com.zen.blaster.ui.theme.ZenControlShape
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.zen.blaster.core.QrTools
import com.zen.blaster.core.ShareLink
import com.zen.blaster.core.SingBoxConfigParser
import com.zen.blaster.core.Subscriptions
import com.zen.blaster.model.Node
import com.zen.blaster.ui.components.ZenTextField
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZenSheetShape
import org.json.JSONObject

private val NODE_TYPES = listOf(
    "VLESS", "VMess", "Trojan", "Hysteria2", "TUIC", "Shadowsocks",
    "AnyTLS", "ShadowTLS", "SOCKS", "HTTP", "SSH", "Snell", "Naive",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeEditorDialog(
    initial: Node?,
    onSave: (Node) -> Unit,
    onShare: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val base = initial ?: Node("VLESS", "Новая нода", "", 443)

    var tab by remember { mutableIntStateOf(0) } // 0=Форма, 1=JSON
    var advancedOpen by remember {
        mutableStateOf(
            base.sni.isNotEmpty() || base.pbk.isNotEmpty() || base.echConfig.isNotEmpty() ||
                base.echQueryServer.isNotEmpty() || base.path.isNotEmpty() || base.host.isNotEmpty(),
        )
    }
    var type by remember { mutableStateOf(base.type) }
    var typeExpanded by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(base.name) }
    var addr by remember { mutableStateOf(base.addr) }
    var port by remember { mutableStateOf(base.port.toString()) }
    var authField by remember {
        mutableStateOf(
            when (base.type) {
                "VLESS", "VMess" -> base.uuid
                "Hysteria2", "Hysteria" -> base.auth
                else -> base.password
            },
        )
    }
    var username by remember { mutableStateOf(base.username) }
    var method by remember { mutableStateOf(base.method) }
    var sni by remember { mutableStateOf(base.sni) }
    var fp by remember { mutableStateOf(base.fp) }
    var pbk by remember { mutableStateOf(base.pbk) }
    var sid by remember { mutableStateOf(base.sid) }
    var flow by remember { mutableStateOf(base.flow) }
    var transport by remember { mutableStateOf(base.transport) }
    var path by remember { mutableStateOf(base.path) }
    var host by remember { mutableStateOf(base.host) }
    var echConfig by remember { mutableStateOf(base.echConfig) }
    var echQuery by remember { mutableStateOf(base.echQueryServer) }
    var rawJson by remember { mutableStateOf(runCatching { ShareLink.toSingBoxJson(base) }.getOrDefault("{}")) }
    var error by remember { mutableStateOf("") }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }

    fun buildNodeFromForm(): Node? {
        val p = port.trim().toIntOrNull()
        if (addr.isBlank() || p == null || p !in 1..65535) {
            error = "Укажите корректный адрес и порт (1–65535)"
            return null
        }
        return base.copy(
            type = type,
            name = name.trim().ifEmpty { addr.trim() },
            addr = addr.trim(),
            port = p,
            uuid = if (type in setOf("VLESS", "VMess", "TUIC")) authField.trim() else base.uuid,
            auth = if (type in setOf("Hysteria2", "Hysteria")) authField.trim() else base.auth,
            password = if (type !in setOf("VLESS", "VMess", "Hysteria2", "Hysteria")) authField.trim() else base.password,
            username = username.trim(),
            method = method.trim(),
            sni = sni.trim(),
            fp = fp.trim(),
            pbk = pbk.trim(),
            sid = sid.trim(),
            flow = flow.trim(),
            transport = transport.trim().ifEmpty { "tcp" },
            path = path.trim(),
            host = host.trim(),
            echConfig = echConfig.trim(),
            echQueryServer = echQuery.trim(),
            sub = "Ручные",
        )
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val bmp = if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, _, _ ->
                    d.isMutableRequired = false
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(ctx.contentResolver, uri)
            }
            val text = QrTools.decodeBitmap(bmp)
            bmp.recycle()
            if (text.isNullOrBlank()) {
                error = "QR-код на картинке не найден"
            } else {
                val parsed = Subscriptions.parseLine(text.trim())
                if (parsed == null) {
                    error = "Формат ссылки из QR не поддержан"
                } else {
                    type = parsed.type
                    name = parsed.name
                    addr = parsed.addr
                    port = parsed.port.toString()
                    authField = when (parsed.type) {
                        "VLESS", "VMess" -> parsed.uuid
                        "Hysteria2", "Hysteria" -> parsed.auth
                        else -> parsed.password
                    }
                    username = parsed.username
                    method = parsed.method
                    sni = parsed.sni
                    fp = parsed.fp
                    pbk = parsed.pbk
                    sid = parsed.sid
                    flow = parsed.flow
                    transport = parsed.transport
                    path = parsed.path
                    host = parsed.host
                    echConfig = parsed.echConfig
                    echQuery = parsed.echQueryServer
                    rawJson = runCatching { ShareLink.toSingBoxJson(parsed) }.getOrDefault("{}")
                    error = ""
                }
            }
        }.onFailure { error = "Ошибка чтения картинки: ${it.message}" }
    }

    qrBitmap?.let { bmp ->
        AlertDialog(
            onDismissRequest = { qrBitmap = null; bmp.recycle() },
            title = { Text(name.ifBlank { "QR-код ноды" }) },
            text = {
                Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "QR-код",
                        modifier = Modifier.size(240.dp).padding(4.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(shape = ZenControlShape, onClick = { qrBitmap = null; bmp.recycle() }) { Text("Закрыть") }
            },
        )
    }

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
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp),
        ) {
            Text(
                text = if (initial == null) "Новая нода" else "Редактор ноды",
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            ZenChoices(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 8.dp),
            ) {
                ZenChoice(
                    selected = tab == 0,
                    onClick = { tab = 0; error = "" },
                ) { Text("Форма") }
                ZenChoice(
                    selected = tab == 1,
                    onClick = {
                        buildNodeFromForm()?.let { rawJson = runCatching { ShareLink.toSingBoxJson(it) }.getOrDefault(rawJson) }
                        tab = 1
                        error = ""
                    },
                ) { Text("JSON") }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    shape = ZenControlShape,
                    onClick = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("QR из галереи") }
                FilledTonalButton(
                    shape = ZenControlShape,
                    onClick = {
                        val n = buildNodeFromForm() ?: return@FilledTonalButton
                        val uri = ShareLink.toUri(n)
                        qrBitmap = QrTools.encodeBitmap(uri, 512)
                        if (qrBitmap == null) error = "Не удалось собрать QR"
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Показать QR") }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (tab == 0) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        ZenTextField(
                            value = type,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Протокол") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Box(modifier = Modifier.matchParentSize().clickable { typeExpanded = true })
                        DropdownMenu(expanded = typeExpanded, onDismissRequest = { typeExpanded = false }) {
                            NODE_TYPES.forEach { t ->
                                DropdownMenuItem(text = { Text(t) }, onClick = { type = t; typeExpanded = false })
                            }
                        }
                    }
                    ZenTextField(name, { name = it }, label = { Text("Имя") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ZenTextField(addr, { addr = it }, label = { Text("Адрес") }, singleLine = true, modifier = Modifier.weight(2f))
                        ZenTextField(port, { port = it }, label = { Text("Порт") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    if (type in setOf("SOCKS", "HTTP", "SSH", "Naive")) {
                        ZenTextField(username, { username = it }, label = { Text("Логин") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    ZenTextField(
                        value = authField,
                        onValueChange = { authField = it },
                        label = { Text(if (type in setOf("VLESS", "VMess", "TUIC")) "UUID" else "Пароль") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (type == "Shadowsocks") {
                        ZenTextField(method, { method = it }, label = { Text("Метод шифрования") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }

                    // Редко используемые поля TLS, транспорта и ECH свёрнуты по умолчанию.
                    Surface(
                        color = cs.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(role = Role.Button) { advancedOpen = !advancedOpen },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Расширенные параметры",
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = if (advancedOpen) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                            )
                        }
                    }

                    AnimatedVisibility(visible = advancedOpen) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ZenTextField(sni, { sni = it }, label = { Text("SNI") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            ZenTextField(fp, { fp = it }, label = { Text("Отпечаток uTLS") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            if (type in setOf("VLESS", "AnyTLS")) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    ZenTextField(pbk, { pbk = it }, label = { Text("Reality PBK") }, singleLine = true, modifier = Modifier.weight(2f))
                                    ZenTextField(sid, { sid = it }, label = { Text("SID") }, singleLine = true, modifier = Modifier.weight(1f))
                                }
                            }
                            if (type == "VLESS") {
                                ZenTextField(flow, { flow = it }, label = { Text("Flow") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                ZenTextField(transport, { transport = it }, label = { Text("Транспорт") }, singleLine = true, modifier = Modifier.weight(1f))
                                ZenTextField(path, { path = it }, label = { Text("Path") }, singleLine = true, modifier = Modifier.weight(1f))
                            }
                            ZenTextField(host, { host = it }, label = { Text("Host header") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            ZenTextField(echQuery, { echQuery = it }, label = { Text("ECH query_server_name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            ZenTextField(echConfig, { echConfig = it }, label = { Text("ECH config (PEM или base64)") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
                        }
                    }
                } else {
                    ZenTextField(
                        value = rawJson,
                        onValueChange = { rawJson = it },
                        label = { Text("sing-box JSON") },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        minLines = 10,
                        maxLines = 20,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (error.isNotEmpty()) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = cs.error)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(shape = ZenControlShape, onClick = {
                    val n = buildNodeFromForm() ?: return@TextButton
                    onShare(ShareLink.toUri(n))
                }) { Text("Ссылка") }
                TextButton(shape = ZenControlShape, onClick = onDismiss) { Text("Отмена") }
                Spacer(Modifier.weight(1f))
                Button(
                    shape = ZenControlShape,
                    onClick = {
                        val out = if (tab == 1) {
                            runCatching {
                                val obj = JSONObject(rawJson.trim())
                                if (obj.optJSONObject("route")?.optString("final") == "direct") {
                                    error = "route.final = direct направляет трафик мимо туннеля"
                                    return@Button
                                }
                                SingBoxConfigParser.parse(rawJson.trim()).firstOrNull()
                            }.getOrNull() ?: run {
                                error = "Не удалось разобрать sing-box JSON в ноду"
                                return@Button
                            }
                        } else {
                            buildNodeFromForm() ?: return@Button
                        }
                        onSave(out)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Сохранить") }
            }
        }
    }
}
