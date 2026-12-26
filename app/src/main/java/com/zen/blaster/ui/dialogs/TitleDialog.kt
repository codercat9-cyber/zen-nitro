package com.zen.blaster.ui.dialogs

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zen.blaster.core.Prefs
import com.zen.blaster.core.TITLE_LIMIT
import com.zen.blaster.core.titleInput
import com.zen.blaster.ui.components.ZenChoice
import com.zen.blaster.ui.components.ZenTextField
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.ui.theme.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TitleDialog(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val close = { bridge.showTitleDlg.value = false }
    var text by rememberSaveable { mutableStateOf(bridge.titleText.value) }
    var fontId by rememberSaveable { mutableIntStateOf(titleFace(bridge.titleFont.intValue).id) }
    var size by rememberSaveable { mutableIntStateOf(bridge.titleSize.intValue) }
    var group by rememberSaveable { mutableStateOf<TitleGroup?>(null) }
    val selectedFace = titleFace(fontId)
    val sample = text.ifBlank { "ZEN NITRO" }
    val faces = remember(group) { titleFaces.filter { group == null || it.group == group } }
    val list = rememberLazyListState()
    val filters = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val slider = remember {
        SliderState(value = size.toFloat(), trackRange = Prefs.TITLE_MIN.toFloat()..Prefs.TITLE_MAX.toFloat())
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = LocalFocusManager.current
        BoxWithConstraints(Modifier.fillMaxWidth().imePadding(), contentAlignment = Alignment.Center) {
            val previewWidth = (maxWidth - TitleSideInset * 2 - 8.dp).coerceAtLeast(1.dp)
            val compact = maxHeight < 420.dp
            Surface(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    .widthIn(max = 480.dp).fillMaxWidth().heightIn(max = 760.dp).fillMaxHeight(),
                shape = MaterialTheme.shapes.extraLarge,
                color = cs.surfaceContainerLow,
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    if (!compact) {
                        Text(
                            "Надпись сверху",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(vertical = 10.dp).semantics { heading() },
                        )
                        Column(
                            Modifier.fillMaxWidth().background(cs.background, ZenCardShape)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.width(previewWidth).heightIn(min = 46.dp),
                                contentAlignment = Alignment.Center) {
                                ZenTitle(sample, selectedFace, size, cs.onSurface)
                            }
                            Text(selectedFace.name, style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center, color = cs.primary)
                        }
                    }
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxWidth().weight(1f).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        item(key = "editor") {
                            Column(Modifier.padding(top = 10.dp)) {
                                ZenTextField(
                                    value = text,
                                    onValueChange = { text = titleInput(it) },
                                    label = { Text("Свой текст") },
                                    placeholder = { Text("ZEN NITRO") },
                                    trailingIcon = {
                                        Text(
                                            "${text.codePointCount(0, text.length)}/$TITLE_LIMIT",
                                            style = MaterialTheme.typography.labelSmall.tabular(),
                                            modifier = Modifier.padding(end = 10.dp),
                                        )
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Размер $size", color = cs.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelLarge.tabular())
                                    Spacer(Modifier.width(14.dp))
                                    Slider(
                                        state = slider,
                                        onValueChange = { slider.value = it; size = it.toInt() },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                        stickyHeader(key = "groups") {
                            LazyRow(
                                state = filters,
                                modifier = Modifier.fillMaxWidth().background(cs.surfaceContainerLow),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(listOf(null) + TitleGroup.entries) { filter ->
                                    ZenChoice(selected = group == filter, onClick = {
                                        focus.clearFocus()
                                        group = filter
                                        if (list.firstVisibleItemIndex > 0) scope.launch { list.scrollToItem(1) }
                                    }) { Text(filter?.label ?: "Все · ${titleFaces.size}") }
                                }
                            }
                        }
                        items(faces, key = { it.id }) { face ->
                            val on = fontId == face.id
                            Row(
                                Modifier.fillMaxWidth().clip(ZenControlShape)
                                    .background(if (on) cs.primary.copy(alpha = 0.10f) else cs.surfaceContainer)
                                    .then(if (on) Modifier.border(1.dp, cs.primary, ZenControlShape) else Modifier)
                                    .selectable(selected = on, role = Role.RadioButton) {
                                        focus.clearFocus()
                                        fontId = face.id
                                    }
                                    .heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    ZenTitle(sample, face, 22, cs.onSurface, TextAlign.Start)
                                    Text(face.name, style = MaterialTheme.typography.labelMedium,
                                        color = if (on) cs.primary else cs.onSurfaceVariant)
                                }
                                Box(Modifier.width(28.dp), contentAlignment = Alignment.CenterEnd) {
                                    if (on) Icon(Icons.Outlined.Check, contentDescription = null,
                                        tint = cs.primary, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = {
                            focus.clearFocus()
                            text = ""
                            fontId = 0
                            size = 30
                            slider.value = size.toFloat()
                            group = null
                            scope.launch { list.scrollToItem(0); filters.scrollToItem(0) }
                        }) { Text("Сбросить") }
                        Button(shape = ZenControlShape, onClick = {
                            bridge.titleText.value = text
                            bridge.titleFont.intValue = fontId
                            bridge.titleSize.intValue = size
                            bridge.prefs.titleText = text
                            bridge.prefs.titleFont = fontId
                            bridge.prefs.titleSize = size
                            close()
                        }) { Text("Готово") }
                    }
                }
            }
        }
    }
}
