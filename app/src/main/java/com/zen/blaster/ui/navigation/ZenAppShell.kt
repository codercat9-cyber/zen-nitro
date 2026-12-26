package com.zen.blaster.ui.navigation

import android.app.Activity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zen.blaster.ui.dialogs.AppPickerSheet
import com.zen.blaster.ui.dialogs.AwgEditorDialog
import com.zen.blaster.ui.dialogs.BatteryDialog
import com.zen.blaster.ui.dialogs.ChainAndSelectorDialog
import com.zen.blaster.ui.dialogs.JournalDialog
import com.zen.blaster.ui.dialogs.LabelDialog
import com.zen.blaster.ui.dialogs.LeaksDialog
import com.zen.blaster.ui.dialogs.ModesDialog
import com.zen.blaster.ui.dialogs.NodeEditorDialog
import com.zen.blaster.ui.dialogs.ServerPickerSheet
import com.zen.blaster.ui.dialogs.TitleDialog
import com.zen.blaster.ui.dialogs.TrafficDialog
import com.zen.blaster.ui.screens.HomeTab
import com.zen.blaster.ui.screens.LogsTab
import com.zen.blaster.ui.screens.SettingsTab
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.ui.state.ZenUiConstants
import com.zen.blaster.ui.theme.zenTitleFont

// Метки вкладок — точные строки, завязаны на TalkBack и автотесты tools/zen-cores.sh.
private data class ZenNavItem(
    val index: Int,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val NAV_ITEMS = listOf(
    ZenNavItem(0, "Главная", Icons.Filled.Home, Icons.Outlined.Home),
    ZenNavItem(1, "Настройки", Icons.Filled.Settings, Icons.Outlined.Settings),
    ZenNavItem(2, "Журнал", Icons.Filled.Description, Icons.Outlined.Description),
)

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3WindowSizeClassApi::class,
)
@Composable
fun ZenAppShell(
    activity: Activity,
    bridge: ZenUiBridge,
    snackbarHostState: SnackbarHostState,
    animatorsEnabled: Boolean,
    onShowSnack: (String, String?, (() -> Unit)?) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    val windowSizeClass = calculateWindowSizeClass(activity)
    val useRail = windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val cs = MaterialTheme.colorScheme

    Row(modifier = Modifier.fillMaxSize()) {
        if (useRail) {
            NavigationRail(
                containerColor = cs.surfaceContainerLow,
                modifier = Modifier.fillMaxHeight(),
            ) {
                Spacer(Modifier.weight(0.15f))
                NAV_ITEMS.forEach { item ->
                    val active = tab == item.index
                    NavigationRailItem(
                        selected = active,
                        onClick = { tab = item.index },
                        icon = {
                            Icon(
                                imageVector = if (active) item.selectedIcon else item.unselectedIcon,
                                contentDescription = item.label,
                            )
                        },
                        label = { Text(item.label, maxLines = 1) },
                    )
                }
                Spacer(Modifier.weight(1f))
            }
        }

        Scaffold(
            modifier = Modifier
                .weight(1f)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = cs.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                ZenTopBar(
                    title = bridge.titleText.value.ifBlank { "ZEN NITRO" },
                    titleFont = bridge.titleFont.intValue,
                    titleSizeSp = bridge.titleSize.intValue,
                    modesActive = bridge.tunEngine.intValue != 0 || bridge.useProxy.value,
                    subsLoading = bridge.subsLoading.value,
                    animatorsEnabled = animatorsEnabled,
                    scrollBehavior = scrollBehavior,
                    onTitleClick = { bridge.showTitleDlg.value = true },
                    onModesClick = { bridge.showModesDlg.value = true },
                    onRefreshClick = { bridge.loadServers() },
                    onAddClick = { bridge.quickAddFromClipboard() },
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = cs.surfaceContainer) {
                        NAV_ITEMS.forEach { item ->
                            val active = tab == item.index
                            NavigationBarItem(
                                selected = active,
                                onClick = { tab = item.index },
                                icon = {
                                    Icon(
                                        imageVector = if (active) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label,
                                    )
                                },
                                label = {
                                    Text(
                                        text = item.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }
            },
        ) { pad ->
            Column(
                modifier = Modifier
                    .padding(pad)
                    .fillMaxSize(),
            ) {
                val offer = bridge.coreOffer.value
                if (tab == 0 && offer.isNotEmpty()) {
                    Surface(
                        color = cs.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) {
                                bridge.cardOpen[ZenUiConstants.CORES_CARD] = true
                                bridge.jumpToCores.value = true
                                tab = 1
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = null,
                                tint = cs.onPrimaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Доступно обновление ядер: $offer — нажмите, чтобы поставить",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onPrimaryContainer,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val contentMod = if (useRail) Modifier.widthIn(max = 840.dp).fillMaxSize() else Modifier.fillMaxSize()
                    Box(modifier = contentMod) {
                        when (tab) {
                            0 -> HomeTab(bridge = bridge, animatorsEnabled = animatorsEnabled)
                            1 -> SettingsTab(bridge = bridge, onShowSnack = onShowSnack)
                            2 -> LogsTab(bridge = bridge, onShowSnack = onShowSnack)
                        }
                    }
                }
            }
        }
    }

    // Модальные шторки и диалоги (все поддерживают Back и TalkBack focus trap).
    if (bridge.showPicker.value) {
        ServerPickerSheet(bridge = bridge, onShowSnack = onShowSnack)
    }
    if (bridge.showAppPicker.value) {
        AppPickerSheet(bridge = bridge)
    }
    if (bridge.showTitleDlg.value) {
        TitleDialog(bridge = bridge)
    }
    bridge.labelFor.value?.let { name ->
        LabelDialog(name = name, bridge = bridge)
    }
    if (bridge.showModesDlg.value) {
        ModesDialog(bridge = bridge)
    }
    if (bridge.showJournal.value) {
        JournalDialog(bridge = bridge)
    }
    if (bridge.showLeaks.value) {
        LeaksDialog(bridge = bridge)
    }
    if (bridge.showBattery.value) {
        BatteryDialog(bridge = bridge)
    }
    if (bridge.showTraffic.value) {
        TrafficDialog(onDismiss = { bridge.showTraffic.value = false })
    }
    if (bridge.showChainsDlg.value) {
        ChainAndSelectorDialog(bridge = bridge, onDismiss = { bridge.showChainsDlg.value = false })
    }
    if (bridge.showNodeEditor.value) {
        NodeEditorDialog(
            initial = bridge.editNode.value,
            onSave = { n ->
                bridge.saveManualNode(n)
                bridge.showNodeEditor.value = false
                bridge.editNode.value = null
            },
            onShare = { uri -> bridge.copyValue("Ссылка", uri) },
            onDismiss = {
                bridge.showNodeEditor.value = false
                bridge.editNode.value = null
            },
        )
    }
    if (bridge.showAwgEditor.value) {
        AwgEditorDialog(
            initial = bridge.editAwg.value,
            onSave = { p ->
                bridge.prefs.addAwgProfile(p)
                bridge.awgProfiles.clear()
                bridge.awgProfiles.addAll(bridge.prefs.awgProfiles())
                bridge.showAwgEditor.value = false
                bridge.editAwg.value = null
                bridge.toast("Профиль AmneziaWG сохранён")
            },
            onDismiss = {
                bridge.showAwgEditor.value = false
                bridge.editAwg.value = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ZenTopBar(
    title: String,
    titleFont: Int,
    titleSizeSp: Int,
    modesActive: Boolean,
    subsLoading: Boolean,
    animatorsEnabled: Boolean,
    scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior,
    onTitleClick: () -> Unit,
    onModesClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onAddClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    CenterAlignedTopAppBar(
        scrollBehavior = scrollBehavior,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = cs.surface,
            scrolledContainerColor = cs.surfaceContainer,
        ),
        navigationIcon = {
            IconButton(onClick = onModesClick) {
                BadgedBox(
                    badge = {
                        if (modesActive) {
                            Badge(containerColor = cs.primary)
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Режимы",
                        tint = if (modesActive) cs.primary else cs.onSurface,
                    )
                }
            }
        },
        title = {
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Настроить надпись сверху",
                        onClick = onTitleClick,
                    )
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title,
                    color = cs.onSurface,
                    fontFamily = zenTitleFont(titleFont),
                    fontSize = titleSizeSp.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    letterSpacing = if (titleFont == 0 || titleFont == 1) (-0.5).sp else 0.sp,
                )
            }
        },
        actions = {
            IconButton(onClick = onRefreshClick, enabled = !subsLoading) {
                if (subsLoading && !animatorsEnabled) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    val angle = if (subsLoading && animatorsEnabled) {
                        val spin = rememberInfiniteTransition(label = "subsSpin")
                        spin.animateFloat(
                            initialValue = 0f,
                            targetValue = 360f,
                            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
                            label = "subsAngle",
                        ).value
                    } else 0f
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Обновить подписки",
                        tint = if (subsLoading) cs.primary else cs.onSurface,
                        modifier = Modifier.graphicsLayer { rotationZ = angle },
                    )
                }
            }
            IconButton(onClick = onAddClick) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "Добавить из буфера",
                    tint = cs.onSurface,
                )
            }
        },
    )
}
