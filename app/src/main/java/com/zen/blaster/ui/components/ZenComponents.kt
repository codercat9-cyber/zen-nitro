package com.zen.blaster.ui.components

import com.zen.blaster.ui.theme.ZenControlShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZEN_THEMES
import com.zen.blaster.ui.theme.ZenCardShape
import com.zen.blaster.ui.theme.ZenThemeMode
import com.zen.blaster.ui.theme.tabular

/** Заголовок группы секций в настройках — помечен как semantics heading() для TalkBack. */
@Composable
fun ZenSectionLabel(label: String, modifier: Modifier = Modifier) {
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .padding(start = 4.dp, top = 20.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

/**
 * Секционная карточка-аккордеон на тональном расслоении surfaceContainerLow / surfaceContainer
 * без проволочных рамок, с spring-физикой M3 Expressive.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ZenAccordionCard(
    icon: ImageVector,
    title: String,
    summary: String,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val turn by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "accordionChevron",
    )

    Surface(
        color = if (open) cs.surfaceContainer else cs.surfaceContainerLow,
        shape = ZenCardShape,
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (open) "Свернуть раздел" else "Развернуть раздел",
                        onClick = onToggle,
                    )
                    .semantics {
                        stateDescription = if (open) "развёрнуто" else "свёрнуто"
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = if (open) cs.primaryContainer else cs.surfaceContainerHighest,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (open) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 14.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                    )
                    if (summary.isNotEmpty()) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.graphicsLayer { rotationZ = turn },
                )
            }
            AnimatedVisibility(
                visible = open,
                enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 4.dp),
                ) {
                    content()
                }
            }
        }
    }
}

/**
 * Переключатель в стиле M3 ListItem: единый touch-target >= 48dp с Role.Switch.
 * Строки вида «Название — пояснение» автоматически делятся на headline + supporting.
 */
@Composable
fun ZenToggleRow(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val title = label.substringBefore(" — ")
    val sub = if (label.contains(" — ")) label.substringAfter(" — ") else ""
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(MaterialTheme.shapes.medium)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurface,
            )
            if (sub.isNotEmpty()) {
                Text(
                    text = sub.replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        ZenSwitch(checked)
    }
}

/** Выбор одного варианта через официальные M3 FilterChip (минимум 48dp touch-target). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZenChoiceRow(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    modifier: Modifier = Modifier,
    wrap: Boolean = true,
    onSelect: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = cs.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        if (wrap) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                options.forEach { (k, v) ->
                    ZenFilterChipItem(label = v, selected = k == selected, onClick = { onSelect(k) })
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                options.forEach { (k, v) ->
                    ZenFilterChipItem(label = v, selected = k == selected, onClick = { onSelect(k) })
                }
            }
        }
    }
}

@Composable
private fun ZenFilterChipItem(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
            )
        },
        leadingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            }
        } else null,
    )
}

/** Плитка взаимоисключающего выбора режима с официальным RadioButton и Role.RadioButton. */
@Composable
fun ZenModeOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = if (selected) cs.secondaryContainer else cs.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 3.dp else 4.dp)
            .clip(MaterialTheme.shapes.medium)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = null, // обработка на всей строке
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) cs.onSecondaryContainer else cs.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                )
            }
        }
    }
}

/** Строка со значением и кнопками 48×48dp для показа секрета и копирования. */
@Composable
fun ZenCopyRow(
    label: String,
    value: String,
    secret: Boolean = false,
    onCopy: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var visible by remember { mutableStateOf(!secret) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurfaceVariant,
            modifier = Modifier.width(76.dp),
        )
        Text(
            text = if (visible) value else "•".repeat(12),
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace).tabular(),
            color = cs.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (secret) {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = if (visible) "Скрыть $label" else "Показать $label",
                    tint = cs.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onCopy) {
            Icon(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = "Копировать $label",
                tint = cs.primary,
            )
        }
    }
}

/** Выбор темы оформления: Тёмная/Светлая/Системная, AMOLED, Dynamic Color (Monet) и 8 палитр. */
@Composable
fun ZenThemePicker(
    currentThemeId: String,
    themeMode: ZenThemeMode,
    amoled: Boolean,
    dynamicColor: Boolean,
    supportsDynamicColor: Boolean,
    onSelectMode: (ZenThemeMode) -> Unit,
    onToggleAmoled: (Boolean) -> Unit,
    onToggleDynamic: (Boolean) -> Unit,
    onSelectTheme: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Режим яркости",
            style = MaterialTheme.typography.titleSmall,
            color = cs.primary,
            modifier = Modifier
                .padding(bottom = 8.dp)
                .semantics { heading() },
        )
        ZenChoices(modifier = Modifier.fillMaxWidth()) {
            ZenThemeMode.entries.forEachIndexed { idx, mode ->
                ZenChoice(
                    selected = themeMode == mode,
                    onClick = { onSelectMode(mode) },
                    label = {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        ZenToggleRow(
            label = "AMOLED чёрный — чисто #000000 фон в тёмном режиме",
            checked = amoled,
            onCheckedChange = onToggleAmoled,
        )
        if (supportsDynamicColor) {
            ZenToggleRow(
                label = "Динамический цвет (Monet) — палитра из обоев системы (Android 12+)",
                checked = dynamicColor,
                onCheckedChange = onToggleDynamic,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (dynamicColor && supportsDynamicColor) "Запасные палитры" else "Цветовая тема",
            style = MaterialTheme.typography.titleSmall,
            color = cs.primary,
            modifier = Modifier
                .padding(bottom = 8.dp)
                .semantics { heading() },
        )
        ZEN_THEMES.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pair.forEach { t ->
                    val on = t.id == currentThemeId && !(dynamicColor && supportsDynamicColor)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = t.card),
                        shape = MaterialTheme.shapes.large,
                        border = if (on) BorderStroke(2.dp, t.accent) else null,
                        modifier = Modifier
                            .weight(1f)
                            .padding(bottom = 8.dp)
                            .clip(MaterialTheme.shapes.large)
                            .selectable(
                                selected = on,
                                role = Role.RadioButton,
                                onClick = { onSelectTheme(t.id) },
                            ),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = t.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color(0xFFEAE6EE),
                                    modifier = Modifier.weight(1f),
                                )
                                if (on) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Выбрана",
                                        tint = t.accent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            Text(
                                text = t.about,
                                style = MaterialTheme.typography.labelSmall,
                                color = t.gray,
                                minLines = 2,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            Row(
                                modifier = Modifier.padding(top = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(t.bg, t.accent, t.accent2).forEach { swatch ->
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(ZenControlShape)
                                            .background(swatch)
                                            .border(1.dp, t.outline, ZenControlShape),
                                    )
                                }
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Тональное поле ввода M3 без проволочной рамки со всех 4 сторон, но с чёткой границей фокуса. */
@Composable
fun ZenTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
    readOnly: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
) {
    val cs = MaterialTheme.colorScheme
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        supportingText = supportingText,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = cs.surfaceContainerHighest,
            unfocusedContainerColor = cs.surfaceContainerHigh,
            disabledContainerColor = cs.surfaceContainer,
            focusedIndicatorColor = cs.primary,
            unfocusedIndicatorColor = cs.outlineVariant,
            disabledIndicatorColor = Color.Transparent,
        ),
    )
}

/** Тональный бейдж пользовательской метки ноды (AI / Видео / Игры). Пол шрифта >= 12.sp. */
@Composable
fun ZenLabelChip(label: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.primaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = cs.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Компактная строка лимита трафика подписки с табличными цифрами (tnum). */
@Composable
fun ZenQuotaText(text: String, level: Int, center: Boolean = false) {
    if (text.isEmpty()) return
    val sem = LocalZenSemanticColors.current
    val cs = MaterialTheme.colorScheme
    val color = when (level) {
        2 -> sem.danger
        1 -> sem.warn
        else -> cs.onSurfaceVariant
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.tabular(),
        color = color,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        modifier = if (center) Modifier.fillMaxWidth().padding(top = 2.dp) else Modifier,
    )
}

/** Кнопка действия в журнале / терминале с векторной иконкой и тач-таргетом >= 48dp. */
@Composable
fun ZenToolAction(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
        )
    }
}

// Labels use their intrinsic width. Narrow screens wrap choices to a new line.
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZenChoices(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
fun ZenChoice(
    selected: Boolean,
    onClick: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
    label: @Composable () -> Unit,
) {
    FilterChip(
        selected = selected,
        shape = ZenControlShape,
        onClick = onClick,
        leadingIcon = icon ?: if (selected) {
            { Icon(Icons.Outlined.Check, null, modifier = Modifier.size(16.dp)) }
        } else null,
        label = label,
    )
}

// A single accessible switch is provided by the toggleable parent row.
@Composable
fun ZenSwitch(checked: Boolean) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.size(44.dp, 24.dp)
            .background(if (checked) cs.primary else cs.surfaceContainerHigh, ZenControlShape)
            .border(1.dp, if (checked) cs.primary else cs.outline, ZenControlShape)
            .padding(4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(16.dp).background(if (checked) cs.onPrimary else cs.onSurfaceVariant, MaterialTheme.shapes.extraSmall))
    }
}
