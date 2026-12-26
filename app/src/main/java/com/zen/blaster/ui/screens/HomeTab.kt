package com.zen.blaster.ui.screens

import com.zen.blaster.ui.theme.ZenControlShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.zen.blaster.core.Quotas
import com.zen.blaster.core.Resolver
import com.zen.blaster.core.Stats
import com.zen.blaster.ui.components.ZenLabelChip
import com.zen.blaster.ui.components.ZenQuotaText
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.ui.theme.LocalZenSemanticColors
import com.zen.blaster.ui.theme.ZenSheetShape
import com.zen.blaster.ui.theme.tabular

private val RingDiameter = 250.dp
private val RingPadding = 12.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeTab(
    bridge: ZenUiBridge,
    animatorsEnabled: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val n = bridge.nodes.getOrNull(bridge.selected.intValue)
    val awg = bridge.awgProfiles.getOrNull(bridge.selectedAwg.intValue)
    val isAwg = bridge.engine.intValue == 1
    val profile = remember(bridge.prefsTick.intValue, isAwg) {
        val id = bridge.prefs.tunnelProfile
        when {
            isAwg || id.isEmpty() -> null
            id.startsWith("chain:") -> bridge.prefs.chains().find { "chain:" + it.id == id }?.name to "Цепочка"
            else -> bridge.prefs.autoSelectors().find { "auto:" + it.id == id }?.name to "AutoSelector"
        }
    }
    val title = if (profile != null) profile.first ?: "Профиль недоступен" else if (isAwg) awg?.let { com.zen.blaster.model.ServerLabels.awgTitle(it) } ?: "Импортируйте конфиг"
        else n?.let { com.zen.blaster.model.ServerLabels.title(it.name, it.addr.ifBlank { "Сервер" }) } ?: "Выберите сервер"
    val subtitle = if (profile != null) profile.second else if (isAwg) {
        awg?.let { bridge.awgDetails(it) } ?: "нет профилей"
    } else {
        n?.let {
            "${it.badge()} · " + (Resolver.lastKnown(it.addr)?.let { ip -> "$ip · " } ?: "") + it.addr
        } ?: "нет данных"
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Anchor the ring to the viewport. A second line of connection details
        // or a new server name must only move the content below it.
        val ringTop = (maxHeight * 0.30f - RingDiameter / 2 - RingPadding).coerceAtLeast(0.dp)
        // Insets, long names and large type must not squeeze the ring or hide the server.
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
        ) {
            Spacer(Modifier.height(ringTop))
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = RingPadding),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    ConnectRing(bridge = bridge, animatorsEnabled = animatorsEnabled)
                    UpdateButton(bridge = bridge)
                }
            }

            Spacer(Modifier.weight(1f))
            StatusRow(bridge = bridge)
            Spacer(Modifier.height(10.dp))
            SplitRuRow(bridge = bridge)
            Spacer(Modifier.height(16.dp))

            Surface(
                color = cs.surfaceContainerLow,
                shape = ZenSheetShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ZenSheetShape)
                    .combinedClickable(
                        role = Role.Button,
                        onClickLabel = "Открыть список серверов",
                        onLongClickLabel = if (!isAwg && n != null) "Задать метку серверу" else null,
                        onLongClick = if (!isAwg && profile == null && n != null) {
                            { bridge.labelFor.value = n.name }
                        } else null,
                    ) { bridge.showPicker.value = true },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 22.dp, start = 20.dp, end = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .width(32.dp)
                            .height(4.dp)
                            .background(cs.onSurfaceVariant.copy(alpha = 0.42f), ZenControlShape),
                    )
                    Spacer(Modifier.height(16.dp))
                    if (!isAwg && profile == null) {
                        n?.let { bridge.nodeLabels.value[it.name] }?.let { lbl ->
                            ZenLabelChip(label = lbl)
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        val startSize = if (title.length > 18) 22 else 28
                        var fit by remember(title) { mutableIntStateOf(startSize) }
                        Text(
                            text = title,
                            color = cs.onSurface,
                            fontSize = fit.sp,
                            lineHeight = (fit + 5).sp,
                            textAlign = TextAlign.Center,
                            onTextLayout = { if (it.lineCount > 1 && fit > 14) fit -= 1 },
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Outlined.KeyboardArrowDown,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = subtitle,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = cs.onSurfaceVariant,
                    )
                    if (!isAwg && profile == null && n != null) {
                        val quota = remember(n.sub, bridge.quotaTick.intValue) {
                            Quotas.forSub(bridge.prefs, n.sub)
                        }
                        if (quota != null) {
                            Spacer(Modifier.height(4.dp))
                            ZenQuotaText(Quotas.text(quota), Quotas.level(quota), center = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusRow(bridge: ZenUiBridge) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val down by Stats.down.collectAsState()
    val up by Stats.up.collectAsState()
    val ping by Stats.shownPing.collectAsState()
    val stage by Stats.stage.collectAsState()
    val blocked by Stats.blocked.collectAsState()
    val connected = bridge.connState.intValue == 2
    val accent = if (bridge.connState.intValue == 0) cs.primary else cs.secondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            blocked -> {
                Icon(Icons.Outlined.Shield, contentDescription = null, tint = sem.danger, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Трафик заблокирован — туннель лежит",
                    style = MaterialTheme.typography.bodyMedium,
                    color = sem.danger,
                )
            }
            bridge.connState.intValue == 1 -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stage.ifEmpty { "Запускаю…" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "↓ ${Stats.fmtSpeed(down)}   ↑ ${Stats.fmtSpeed(up)}   " +
                            (if (ping >= 0) "$ping мс" else "— мс"),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            connected -> {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                ) {
                    for ((icon, speed) in listOf(Icons.Outlined.ArrowDownward to down, Icons.Outlined.ArrowUpward to up)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(Stats.fmtSpeed(speed), style = MaterialTheme.typography.bodyMedium.tabular(), color = cs.onSurface)
                        }
                    }
                    Text(if (ping >= 0) "$ping мс" else "— мс",
                        style = MaterialTheme.typography.bodyMedium.tabular(), color = cs.onSurfaceVariant)
                }
            }
            else -> {
                Icon(Icons.Outlined.Shield, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        bridge.prefs.vpnEnabled && bridge.prefs.dpiEnabled -> "VPN + DPI-щит"
                        bridge.prefs.vpnEnabled && bridge.tunMode.value == "proxy" -> "Режим прокси"
                        bridge.prefs.vpnEnabled && bridge.tunMode.value == "tun_proxy" -> "Режим VPN + прокси"
                        bridge.prefs.vpnEnabled -> "Режим VPN"
                        bridge.prefs.dpiEnabled -> "Режим DPI-щита"
                        else -> "Режим не выбран"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SplitRuRow(bridge: ZenUiBridge) {
    val on = bridge.splitRu.value
    val apps = remember(on, bridge.showAppPicker.value, bridge.prefsTick.intValue) { bridge.prefs.splitApps().size }
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        FilterChip(
            selected = on,
            shape = ZenControlShape,
            onClick = { bridge.toggleSplitRu(!on) },
            border = null,
            colors = FilterChipDefaults.filterChipColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                selectedLabelColor = MaterialTheme.colorScheme.primary,
                selectedLeadingIconColor = MaterialTheme.colorScheme.primary,
            ),
            leadingIcon = {
                Icon(
                    imageVector = if (on) Icons.Outlined.Check else Icons.Outlined.Public,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            },
            label = {
                Text(
                    text = "Мимо туннеля",
                )
            },
        )
        if (on || bridge.prefs.splitMode == "include") {
            AssistChip(
                onClick = { bridge.showAppPicker.value = true },
                shape = ZenControlShape,
                border = null,
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Apps,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                label = {
                    Text(
                        text = if (apps > 0) "$apps прил." else "Приложения",
                        style = MaterialTheme.typography.labelLarge.tabular(),
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectRing(
    bridge: ZenUiBridge,
    animatorsEnabled: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalZenSemanticColors.current
    val motion = MaterialTheme.motionScheme
    val haptic = LocalHapticFeedback.current
    val state = bridge.connState.intValue
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val pressScale by animateFloatAsState(
        targetValue = if (pressed && animatorsEnabled) 0.96f else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "ringScale",
    )

    val ringColor by animateColorAsState(
        targetValue = if (state == 0) cs.primary else cs.secondary,
        animationSpec = tween(if (!animatorsEnabled) 0 else if (state == 1) 5000 else 500),
        label = "ringColor",
    )

    val angle = if (state == 1 && animatorsEnabled) {
        val spin = rememberInfiniteTransition(label = "ringSpin")
        spin.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(450, easing = LinearEasing)),
            label = "ringAngle",
        ).value
    } else 0f

    val glowPulse = if (state == 2 && animatorsEnabled) {
        val pulse = rememberInfiniteTransition(label = "ringPulse")
        pulse.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "ringGlow",
        ).value
    } else 0.5f

    val stage by Stats.stage.collectAsState()
    val dead = state == 2 && stage.startsWith("Нода не принимает")
    val noNet = state == 2 && stage.startsWith("Нет сети")
    val silent = state == 2 && stage.startsWith("Канал молчит")
    val udpCut = state == 2 && stage.startsWith("Оператор режет UDP")
    val ipCut = state == 2 && stage.startsWith("Оператор режет адрес")
    val shaky = state == 2 && !dead && (
        stage.startsWith("Переподключаюсь") ||
            stage.startsWith("Поднимаю ядро") ||
            stage.startsWith("Проверяю канал") ||
            noNet ||
            silent
        )
    val status = when {
        dead -> RingStatus.Unreachable
        noNet -> RingStatus.Offline
        silent -> RingStatus.Silent
        udpCut -> RingStatus.UdpBlocked
        ipCut -> RingStatus.IpBlocked
        shaky -> RingStatus.Reconnecting
        state == 2 -> RingStatus.Connected
        state == 1 -> RingStatus.Connecting
        else -> RingStatus.Idle
    }

    val textColor = when {
        dead || shaky || udpCut || ipCut -> sem.warn
        state == 2 -> ringColor
        else -> cs.onSurface
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(RingDiameter)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = ringColor),
                role = Role.Button,
                onClickLabel = if (state == 0) "Подключить VPN" else "Отключить VPN",
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                bridge.toggle()
            }
            .semantics {
                stateDescription = status.title
            },
    ) {
        // Animate the stroke only. Keep the label and touch target stationary.
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
        }) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val w = 3.dp.toPx()
            val r = size.minDimension / 2f - 12.dp.toPx()
            // Защита от вылета RadialGradient при сжатии высоты экрана (< 28dp).
            if (r <= 1f) return@Canvas

            val glowAlpha = when (state) {
                2 -> glowPulse
                1 -> 0.45f
                else -> 0.35f
            }
            val gr = size.minDimension / 2f
            drawCircle(
                brush = Brush.radialGradient(
                    (r / gr - 0.09f).coerceAtLeast(0f) to Color.Transparent,
                    r / gr to ringColor.copy(alpha = glowAlpha),
                    1f to Color.Transparent,
                    center = center,
                    radius = gr,
                ),
                radius = gr,
                center = center,
            )

            if (state == 1) {
                drawCircle(ringColor.copy(alpha = 0.25f), r, center, style = Stroke(w))
                rotate(degrees = angle, pivot = center) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.00f to Color.Transparent,
                            0.25f to ringColor.copy(alpha = 0.55f),
                            0.38f to ringColor,
                            0.42f to Color.Transparent,
                            1.00f to Color.Transparent,
                            center = center,
                        ),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(center.x - r, center.y - r),
                        size = Size(r * 2, r * 2),
                        style = Stroke(width = w * 1.4f, cap = StrokeCap.Round),
                    )
                }
            } else {
                drawCircle(ringColor, r, center, style = Stroke(w))
            }
        }

        RingCaption(status, textColor)
    }
}

private enum class RingStatus(val title: String) {
    Idle("Подключиться"), Connecting("Подключаюсь…"), Connected("Подключено"),
    Reconnecting("Переподключаюсь…"), Unreachable("Нет связи"), Offline("Нет сети"),
    Silent("Связь пропала…"), UdpBlocked("UDP режут"), IpBlocked("Адрес режут"),
}

@Composable
private fun RingCaption(status: RingStatus, color: Color) {
    val measurer = rememberTextMeasurer()
    val base = MaterialTheme.typography.headlineSmall.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.25).sp,
        lineHeight = 1.25.em,
        textAlign = TextAlign.Center,
    )
    BoxWithConstraints(Modifier.fillMaxWidth(0.80f), contentAlignment = Alignment.Center) {
        val widthPx = constraints.maxWidth
        // Measure once before drawing. The current state is intentionally not a key.
        val style = remember(measurer, base, widthPx) {
            var low = 1
            var high = 24
            while (low < high) {
                val mid = (low + high + 1) / 2
                val candidate = base.copy(fontSize = mid.sp)
                val fits = RingStatus.entries.all {
                    measurer.measure(it.title, style = candidate, softWrap = false, maxLines = 1)
                        .size.width <= widthPx
                }
                if (fits) low = mid else high = mid - 1
            }
            base.copy(fontSize = low.sp)
        }
        Text(
            text = status.title,
            color = color,
            modifier = Modifier.fillMaxWidth(),
            style = style,
            softWrap = false,
            maxLines = 1,
        )
    }
}

@Composable
private fun UpdateButton(bridge: ZenUiBridge) {
    val rel = bridge.update.value ?: return
    val pct = bridge.updProgress.intValue
    val ready = bridge.updReady.value != null
    val busy = pct != -2
    val cs = MaterialTheme.colorScheme

    FilledTonalButton(
        shape = ZenControlShape,
        onClick = { if (ready) bridge.installUpdate() else bridge.downloadUpdate() },
        enabled = !busy,
        modifier = Modifier
            .padding(top = 12.dp)
            .heightIn(min = 48.dp),
    ) {
        Icon(
            imageVector = if (ready) Icons.Outlined.Download else Icons.Outlined.FileDownload,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                busy && pct >= 0 -> "Качаю… $pct%"
                busy -> "Качаю…"
                ready -> "Установить ${rel.name}"
                else -> "Доступно обновление ${rel.name}"
            },
            style = MaterialTheme.typography.labelLarge.tabular(),
        )
    }
    if (rel.notes.isNotBlank() && !busy) {
        Text(
            text = rel.notes,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, start = 24.dp, end = 24.dp),
        )
    }
}
