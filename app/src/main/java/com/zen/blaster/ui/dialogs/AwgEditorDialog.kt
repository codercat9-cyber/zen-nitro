package com.zen.blaster.ui.dialogs

import com.zen.blaster.ui.components.ZenChoices
import com.zen.blaster.ui.components.ZenChoice
import com.zen.blaster.ui.theme.ZenControlShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.zen.blaster.core.AwgValidator
import com.zen.blaster.model.AwgProfile
import com.zen.blaster.ui.components.ZenTextField
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZenSheetShape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AwgEditorDialog(
    initial: AwgProfile?,
    onSave: (AwgProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val base = initial ?: AwgProfile(name = "AWG", privateKey = "", addresses = listOf("10.8.0.2/32"))
    val j = base.junk.mapKeys { it.key.lowercase() }

    var section by remember { mutableIntStateOf(0) } // 0=Основное, 1=Заголовки, 2=Приманки
    var name by remember { mutableStateOf(base.name) }
    var endpoint by remember { mutableStateOf(base.endpoint) }
    var addresses by remember { mutableStateOf(base.addresses.joinToString(", ")) }
    var mtu by remember { mutableStateOf(base.mtu.toString()) }
    var privKey by remember { mutableStateOf(base.privateKey) }
    var pubKey by remember { mutableStateOf(base.peerPublicKey) }
    var jc by remember { mutableStateOf(j["jc"].orEmpty()) }
    var jmin by remember { mutableStateOf(j["jmin"].orEmpty()) }
    var jmax by remember { mutableStateOf(j["jmax"].orEmpty()) }
    var s1 by remember { mutableStateOf(j["s1"].orEmpty()) }
    var s2 by remember { mutableStateOf(j["s2"].orEmpty()) }
    var s3 by remember { mutableStateOf(j["s3"].orEmpty()) }
    var s4 by remember { mutableStateOf(j["s4"].orEmpty()) }
    var h1 by remember { mutableStateOf(j["h1"].orEmpty()) }
    var h2 by remember { mutableStateOf(j["h2"].orEmpty()) }
    var h3 by remember { mutableStateOf(j["h3"].orEmpty()) }
    var h4 by remember { mutableStateOf(j["h4"].orEmpty()) }
    var hpk by remember { mutableStateOf(j["headerprotectionkey"].orEmpty()) }
    var i1 by remember { mutableStateOf(j["i1"].orEmpty()) }
    var i2 by remember { mutableStateOf(j["i2"].orEmpty()) }
    var i3 by remember { mutableStateOf(j["i3"].orEmpty()) }

    fun buildCandidate(): AwgProfile {
        val junk = linkedMapOf<String, String>()
        listOf(
            "jc" to jc, "jmin" to jmin, "jmax" to jmax,
            "s1" to s1, "s2" to s2, "s3" to s3, "s4" to s4,
            "h1" to h1, "h2" to h2, "h3" to h3, "h4" to h4,
            "headerprotectionkey" to hpk,
            "i1" to i1, "i2" to i2, "i3" to i3,
        ).forEach { (k, v) -> if (v.isNotBlank()) junk[k] = v.trim() }
        // Сохраняем прочие неизвестные параметры AWG (например AWG 3/4).
        val known = setOf("jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "h1", "h2", "h3", "h4", "headerprotectionkey", "i1", "i2", "i3")
        j.forEach { (k, v) -> if (k !in known) junk[k] = v }
        return base.copy(
            name = name.trim(),
            endpoint = endpoint.trim(),
            addresses = addresses.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            mtu = mtu.trim().toIntOrNull() ?: 1280,
            privateKey = privKey.trim(),
            peerPublicKey = pubKey.trim(),
            junk = junk,
            raw = "",
        )
    }

    val issues = AwgValidator.validate(buildCandidate())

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
                .fillMaxHeight(0.86f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp),
        ) {
            Text(
                text = if (initial == null) "Новый профиль AmneziaWG" else "Редактор AmneziaWG",
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            ZenChoices(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 10.dp),
            ) {
                listOf("Основное", "Заголовки", "Приманки").forEachIndexed { idx, lbl ->
                    ZenChoice(
                        selected = section == idx,
                        onClick = { section = idx },
                        label = { Text(lbl) },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (section) {
                    0 -> {
                        ZenTextField(name, { name = it }, label = { Text("Имя") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        ZenTextField(endpoint, { endpoint = it }, label = { Text("Endpoint (host:port)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ZenTextField(addresses, { addresses = it }, label = { Text("Address CIDR") }, singleLine = true, modifier = Modifier.weight(2f))
                            ZenTextField(mtu, { mtu = it }, label = { Text("MTU") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        ZenTextField(privKey, { privKey = it }, label = { Text("PrivateKey (base64, 32 Б)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        ZenTextField(pubKey, { pubKey = it }, label = { Text("Peer PublicKey (base64, 32 Б)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    1 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ZenTextField(jc, { jc = it }, label = { Text("Jc") }, singleLine = true, modifier = Modifier.weight(1f))
                            ZenTextField(jmin, { jmin = it }, label = { Text("Jmin") }, singleLine = true, modifier = Modifier.weight(1f))
                            ZenTextField(jmax, { jmax = it }, label = { Text("Jmax") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ZenTextField(s1, { s1 = it }, label = { Text("S1") }, singleLine = true, modifier = Modifier.weight(1f))
                            ZenTextField(s2, { s2 = it }, label = { Text("S2") }, singleLine = true, modifier = Modifier.weight(1f))
                            ZenTextField(s3, { s3 = it }, label = { Text("S3") }, singleLine = true, modifier = Modifier.weight(1f))
                            ZenTextField(s4, { s4 = it }, label = { Text("S4") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ZenTextField(h1, { h1 = it }, label = { Text("H1") }, singleLine = true, modifier = Modifier.weight(1f))
                            ZenTextField(h2, { h2 = it }, label = { Text("H2") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ZenTextField(h3, { h3 = it }, label = { Text("H3") }, singleLine = true, modifier = Modifier.weight(1f))
                            ZenTextField(h4, { h4 = it }, label = { Text("H4") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        ZenTextField(hpk, { hpk = it }, label = { Text("HeaderProtectionKey (AWG 3)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    else -> {
                        FilledTonalButton(
                            shape = ZenControlShape,
                            onClick = {
                                val b = AwgValidator.generateBaits(3)
                                i1 = b["i1"].orEmpty()
                                i2 = b["i2"].orEmpty()
                                i3 = b["i3"].orEmpty()
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text("Сгенерировать I1–I3") }
                        val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        ZenTextField(i1, { i1 = it }, label = { Text("I1") }, textStyle = mono, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
                        ZenTextField(i2, { i2 = it }, label = { Text("I2") }, textStyle = mono, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
                        ZenTextField(i3, { i3 = it }, label = { Text("I3") }, textStyle = mono, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            if (issues.isNotEmpty()) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    issues.take(3).forEach { iss ->
                        Text(iss.message, style = MaterialTheme.typography.bodySmall, color = cs.error)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(shape = ZenControlShape, onClick = onDismiss) { Text("Отмена") }
                Spacer(Modifier.weight(1f))
                Button(
                    shape = ZenControlShape,
                    enabled = issues.isEmpty(),
                    onClick = { onSave(buildCandidate()) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Сохранить") }
            }
        }
    }
}
