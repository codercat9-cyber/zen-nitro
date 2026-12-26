package com.zen.blaster.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.zen.blaster.core.AwgValidator
import com.zen.blaster.model.AwgProfile

@Composable
fun AwgEditorDialog(
    initial: AwgProfile?,
    onSave: (AwgProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val base = initial ?: AwgProfile(name = "AWG", privateKey = "", addresses = listOf("10.8.0.2/32"))
    val j = base.junk.mapKeys { it.key.lowercase() }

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
        j.forEach { (k, v) ->
            if (k !in setOf("jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "h1", "h2", "h3", "h4", "headerprotectionkey", "i1", "i2", "i3")) {
                junk[k] = v
            }
        }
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Новый профиль AmneziaWG" else "Редактор AmneziaWG") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(name, { name = it }, label = { Text("Имя") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(endpoint, { endpoint = it }, label = { Text("Endpoint (host:port)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(addresses, { addresses = it }, label = { Text("Address CIDR") }, singleLine = true, modifier = Modifier.weight(2f))
                    OutlinedTextField(mtu, { mtu = it }, label = { Text("MTU") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(privKey, { privKey = it }, label = { Text("PrivateKey (base64, 32 Б)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pubKey, { pubKey = it }, label = { Text("Peer PublicKey (base64, 32 Б)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(jc, { jc = it }, label = { Text("Jc") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(jmin, { jmin = it }, label = { Text("Jmin") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(jmax, { jmax = it }, label = { Text("Jmax") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(s1, { s1 = it }, label = { Text("S1") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(s2, { s2 = it }, label = { Text("S2") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(s3, { s3 = it }, label = { Text("S3") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(s4, { s4 = it }, label = { Text("S4") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(h1, { h1 = it }, label = { Text("H1") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(h2, { h2 = it }, label = { Text("H2") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(h3, { h3 = it }, label = { Text("H3") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(h4, { h4 = it }, label = { Text("H4") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(hpk, { hpk = it }, label = { Text("HeaderProtectionKey (AWG 3)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(
                    onClick = {
                        val b = AwgValidator.generateBaits(3)
                        i1 = b["i1"].orEmpty()
                        i2 = b["i2"].orEmpty()
                        i3 = b["i3"].orEmpty()
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Сгенерировать приманки I1–I3") }
                OutlinedTextField(i1, { i1 = it }, label = { Text("I1") }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(i2, { i2 = it }, label = { Text("I2") }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(i3, { i3 = it }, label = { Text("I3") }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth())
                if (issues.isNotEmpty()) {
                    issues.take(5).forEach { iss ->
                        Text("• ${iss.message}", style = MaterialTheme.typography.bodySmall, color = cs.error)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
        confirmButton = {
            Button(enabled = issues.isEmpty(), onClick = { onSave(buildCandidate()) }) { Text("Сохранить") }
        },
    )
}
