package com.zen.blaster.ui.state

import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap
import com.zen.blaster.core.CoreModules
import com.zen.blaster.core.Prefs
import com.zen.blaster.core.Updater
import com.zen.blaster.model.AwgProfile
import com.zen.blaster.model.Node
import java.io.File

/** Общие константы UI, вынесенные из MainActivity. */
object ZenUiConstants {
    val NODE_LABEL_PRESETS = listOf(
        "AI" to "для нейросетей — чистый зарубежный выход",
        "Видео" to "YouTube и стримы",
        "Игры" to "низкий пинг",
    )

    val TUNNEL_MODES = listOf(
        Triple("tun_proxy", "TUN + прокси", "весь телефон через VPN и ещё SOCKS5/HTTP на 127.0.0.1:${Prefs.PROXY_PORT}"),
        Triple("tun", "Только TUN", "весь телефон через VPN, без локального прокси"),
        Triple("proxy", "Только прокси", "без VPN и значка ключа: только SOCKS5/HTTP, остальное напрямую"),
    )

    const val WL_GROUP = "⚪ Белый список (аварийные)"
    const val CORES_CARD = "Ядра"
    val HEX_ROW = Regex("\\b[0-9a-f]{4} {2}[0-9a-f]{2} [0-9a-f]{2} ")
}

/**
 * Контракт между MainActivity (ядро/сервисы/бизнес-логика) и Compose UI-экранами.
 * Не меняет пакет com.zen.blaster и не затрагивает JNI-контракты.
 */
interface ZenUiBridge {
    val prefs: Prefs
    val prefsTick: MutableIntState
    val nodes: SnapshotStateList<Node>
    val awgProfiles: SnapshotStateList<AwgProfile>
    fun awgDetails(p: AwgProfile): String
    val awgIp: SnapshotStateMap<String, String>
    val awgPing: SnapshotStateMap<String, Int>
    val logLines: SnapshotStateList<String>
    val logBase: MutableLongState
    val logSeq: MutableLongState
    val cliLines: SnapshotStateList<String>
    val cliSeq: MutableLongState
    val cliHistory: MutableList<String>
    val subStubs: SnapshotStateMap<String, String>
    val subOpen: SnapshotStateMap<String, Boolean>
    val cardOpen: SnapshotStateMap<String, Boolean>

    val connState: MutableIntState
    val selected: MutableIntState
    val selectedAwg: MutableIntState
    val engine: MutableIntState
    val tunEngine: MutableIntState
    val tunMode: MutableState<String>
    val useProxy: MutableState<Boolean>
    val splitRu: MutableState<Boolean>
    val dnsModeState: MutableState<String>
    val aiRouteState: MutableState<String>
    val pingTick: MutableIntState
    val pingDone: MutableIntState
    val pingTotal: MutableIntState
    val probing: MutableState<Boolean>
    val subsLoading: MutableState<Boolean>
    val pickerStatus: MutableState<String>
    val quotaTick: MutableIntState
    val nodeLabels: MutableState<Map<String, String>>
    val titleText: MutableState<String>
    val titleFont: MutableIntState
    val titleSize: MutableIntState
    val coreOffer: MutableState<String>
    val jumpToCores: MutableState<Boolean>
    var coresTop: Int
    val update: MutableState<Updater.Release?>
    val updProgress: MutableIntState
    val updReady: MutableState<File?>

    val showPicker: MutableState<Boolean>
    val showTitleDlg: MutableState<Boolean>
    val labelFor: MutableState<String?>
    val showAppPicker: MutableState<Boolean>
    val showModesDlg: MutableState<Boolean>
    val showJournal: MutableState<Boolean>
    val showLeaks: MutableState<Boolean>
    val showBattery: MutableState<Boolean>
    val showTraffic: MutableState<Boolean>
    val showChainsDlg: MutableState<Boolean>
    val showNodeEditor: MutableState<Boolean>
    val editNode: MutableState<Node?>
    val showAwgEditor: MutableState<Boolean>
    val editAwg: MutableState<AwgProfile?>
    val markNote: MutableState<String>

    val logTab: MutableState<String>
    val logFilter: MutableState<String>
    val logQuery: MutableState<String>

    fun toggle()
    fun switchServer(index: Int)
    fun chooseProfile(id: String): Boolean
    fun applyRouting(mode: String, apps: Set<String>)
    fun switchAwg(index: Int)
    fun switchEngine(v: Int)
    fun switchTunnelMode(mode: String)
    fun toggleSplitRu(on: Boolean)
    fun setDnsMode(mode: String)
    fun setAiRoute(mode: String)
    fun loadServers(force: Boolean = false)
    fun repingAll()
    fun probeActive()
    fun quickAddFromClipboard()
    fun dismissNodes(drop: List<Node>)
    fun restoreDismissed()
    fun autoSelectBest()
    fun dropSubNodes(subName: String, what: String)
    fun applyDns(sel: Int, custom: String)
    fun checkDns()
    fun sniffRegime()
    fun dumpJournal()
    fun shareJournal()
    fun dumpCrashLog()
    fun runCli(cmd: String)
    fun cliOut(s: String)
    fun log(s: String)
    fun onLogsRestored(backup: List<String>)
    fun toast(s: String)
    fun copyText(label: String, txt: String, count: Int)
    fun copyValue(label: String, value: String)
    fun clipboardText(): String?
    fun importAwg(text: String): Boolean
    fun saveManualNode(n: Node)
    fun sendTransfer()
    fun checkUpdate(force: Boolean)
    fun downloadUpdate()
    fun installUpdate()
    fun stopTunnel()
    fun reconnectAfterDelay(msg: String, delayMs: Long = 900L)
    fun removable(n: Node): Boolean
    fun traitKey(n: Node): String
    fun goneDate(ms: Long): String
    fun logKind(s: String): String
    fun builtinXrayVersion(): String
    fun coreOffers(cat: CoreModules.Catalog, builtinXray: String): List<CoreModules.Module>
    fun offerText(list: List<CoreModules.Module>): String
    fun recycleAwgIfIdle(slot: String)
    fun openVpnSettings()
    fun openBatterySettings()
    fun openAutoStartSettings()
    fun sharePcConfig()
    fun shareAppLogs()
    fun respawnXrayOrGc()
    fun isXiaomiFamily(): Boolean
}
