package com.zen.blaster

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import com.zen.blaster.core.ConfigBuilder
import com.zen.blaster.core.AppRouting
import com.zen.blaster.core.TunnelProfile
import com.zen.blaster.core.CoreModules
import com.zen.blaster.core.MemTune
import com.zen.blaster.core.Prefs
import com.zen.blaster.core.Stats
import com.zen.blaster.core.Subscriptions
import com.zen.blaster.core.SubscriptionSources
import com.zen.blaster.core.SubscriptionCache
import com.zen.blaster.core.XrayEngine
import com.zen.blaster.model.Node
import com.zen.blaster.model.AwgProfile
import com.zen.blaster.model.ServerLabels
import com.zen.blaster.core.Resolver
import com.zen.blaster.model.Subscription
import com.zen.blaster.ui.ZEN_THEMES
import com.zen.blaster.ui.ZenTheme
import com.zen.blaster.ui.isZenDarkTheme
import com.zen.blaster.ui.navigation.ZenAppShell
import com.zen.blaster.ui.setZenAmoled
import com.zen.blaster.ui.setZenDynamicColor
import com.zen.blaster.ui.setZenTheme
import com.zen.blaster.ui.setZenThemeMode
import com.zen.blaster.ui.state.ZenUiBridge
import com.zen.blaster.vpn.ZenAwgService
import com.zen.blaster.vpn.ZenVpnService
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        @Volatile private var crashLoggerInstalled = false
        private val probeHttp by lazy {
            okhttp3.OkHttpClient.Builder()
                .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
                .callTimeout(14, java.util.concurrent.TimeUnit.SECONDS)
                .proxy(java.net.Proxy.NO_PROXY)
                .build()
        }
        private val UI_PREF_KEYS = setOf(
            "vpnOn", "dpiOn", "dpiStrat", "dpiByeDpi", "armor", "killSwitch",
            "autoRe", "autoSwitchNode", "holdAwake", "adBlock", "memLimitMb",
            "gcMode", "ipv6", "googleV6Auto", "aiExitAuto", "turbo", "fakeIp",
            "dnsMode", "aiRoute", "antiMl", "autoTune", "smartWatch", "muxOn",
            "fragOn", "blockQuic", "tlsFpChoice", "tunStack", "hyBoost", "hyDown",
            "hyUp", "wlMode", "wlDomain", "localAuth", "localUser", "localPass",
            "lanProxy", "lanUser", "lanPass", "dnsProv", "dnsCustom", "autoFlush",
            "subs", "manualLinks", "wlLinks", "splitApps", "routeBlock",
            "routeProxy", "routeDirect", "updUrl", "coresSource", "dismissedNodes",
        )
        private class WeakPrefsListener(
            host: MainActivity,
        ) : android.content.SharedPreferences.OnSharedPreferenceChangeListener {
            private val ref = java.lang.ref.WeakReference(host)
            override fun onSharedPreferenceChanged(sp: android.content.SharedPreferences?, key: String?) {
                val a = ref.get() ?: return
                if (key == null || key in UI_PREF_KEYS) {
                    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) a.prefsTick.intValue++
                    else a.runOnUiThread { a.prefsTick.intValue++ }
                }
            }
        }
    }

    private lateinit var prefs: Prefs
    private val prefsTick = mutableIntStateOf(0)
    private var spRef: android.content.SharedPreferences? = null
    private val prefsListener = WeakPrefsListener(this)
    private val nodes = mutableStateListOf<Node>()
    private val logLines = mutableStateListOf<String>()
    private val logBase = mutableLongStateOf(0L)
    private val logSeq = mutableLongStateOf(0L)
    private val cliSeq = mutableLongStateOf(0L)
    private var reconnectJob: Job? = null
    private var pendingConfig: String? = null
    private var pendingXray: String? = null      // конфиг Xray для текущего подключения

    // 0 — выкл, 1 — подключение, 2 — подключено
    private val connState = mutableIntStateOf(0)
    private val selected = mutableIntStateOf(0)
    private val showPicker = mutableStateOf(false)   // шторка выбора сервера

    // Идёт ли сейчас загрузка подписок — по этому флагу крутится значок
    // обновления в шапке. Без него кнопка выглядит мёртвой: нажал, а понять,
    // работает оно или нет, можно только уйдя в логи.
    private val subsLoading = mutableStateOf(false)
    private var retryMissing = false
    private var lastRetry = 0L
    private var subsReloadQueued = false
    // Идёт ли замер пинга / проверка канала — от двойных нажатий.
    @Volatile private var pingBusy = false
    @Volatile private var probeBusy = false
    // Итог «проверки» и «обновить» — строкой прямо под кнопками в списке.
    // Раньше он уходил только во вкладку «Журнал»: человек жал, в списке не
    // менялось ничего, и казалось, что кнопки не работают (09.11).
    private val pickerStatus = mutableStateOf("")
    private val probing = mutableStateOf(false)

    // Обновление приложения.
    //   update      — что лежит снаружи; null = всё свежее, кнопки нет вовсе
    //   updProgress — −2 покой, −1 качаю (размер неизвестен), 0..100 проценты
    //   updReady    — скачанный APK, ждёт нажатия «установить»
    private val update = mutableStateOf<com.zen.blaster.core.Updater.Release?>(null)
    private val updProgress = mutableIntStateOf(-2)
    private val updReady = mutableStateOf<java.io.File?>(null)

    // Вид надписи сверху. Держим в состоянии, а не читаем из настроек на
    // каждой отрисовке: правка должна быть видна сразу, прямо под пальцем.
    private val titleText = mutableStateOf("")
    private val titleFont = mutableIntStateOf(0)
    private val titleSize = mutableIntStateOf(30)
    private val showTitleDlg = mutableStateOf(false)

    // Метки нод от человека («🤖 AI» и т. п.) и нода, которой метку сейчас
    // ставят (долгое нажатие в списке).
    private val nodeLabels = mutableStateOf<Map<String, String>>(emptyMap())
    private val labelFor = mutableStateOf<String?>(null)

    // Раздельное туннелирование: РУ-сайты и РУ-приложения мимо туннеля.
    private val splitRu = mutableStateOf(false)
    private val dnsModeState = mutableStateOf("proxy")
    private val aiRouteState = mutableStateOf("auto")
    private val showAppPicker = mutableStateOf(false)
    private val showModesDlg = mutableStateOf(false)
    private val showJournal = mutableStateOf(false)
    private val showLeaks = mutableStateOf(false)
    private val showBattery = mutableStateOf(false)
    private val showTraffic = mutableStateOf(false)
    private val showChainsDlg = mutableStateOf(false)
    private val showNodeEditor = mutableStateOf(false)
    private val editNode = mutableStateOf<Node?>(null)
    private val showAwgEditor = mutableStateOf(false)
    private val editAwg = mutableStateOf<com.zen.blaster.model.AwgProfile?>(null)

    // Как часто перемерять пинг всего списка сам по себе.
    private val PING_EVERY = 30 * 60_000L

    // Какие полки с серверами человек открыл в настройках. Ключ — имя
    // подписки. Чего здесь нет, то закрыто (кроме полки с выбранным сервером).
    private val subOpen = mutableStateMapOf<String, Boolean>()
    private val markNote = mutableStateOf("")

    // Номер попытки подключения. По нему сторож отката понимает, что за время
    // ожидания человек уже начал другое подключение, и молча уходит.
    private var connectAttempt = 0
    // Тормоз шторма переподключений (см. toggleConnect).
    private var stormKey = ""
    private val stormTimes = mutableListOf<Long>()
    private var stormBackoff = 0L
    private var stormLastAt = 0L
    // Когда подборщик последний раз решал за эту ноду (см. tuneForConnect).
    private var tuneLastKey = ""
    private var tuneLastAt = 0L
    private var tuneLastShape = ""

    // Нода, которая только что отказалась подниматься с подменённым именем.
    // Если без подмены она встанет, человек должен об этом узнать: значит
    // режим подмены ей мешает, и держать его включённым незачем.
    private var frontFailedFor = ""
    // Текущая попытка идёт с подменой имени: (ключ ноды, её примета, номер попытки).
    @Volatile private var frontTry: Triple<String, String, Int>? = null
    // Нода, которую модуль Xray не поднял и которую мы уже пробуем встроенным.
    private var moduleFailedFor = ""

    // То же для связки с ByeDPI: нода не встала через щит, но встала напрямую.
    private var chainFailedFor = ""

    // Как использовать ноду: туннель на весь телефон или локальный прокси.
    // Имя НЕ proxyMode: внутри toggleConnect живёт одноимённая локальная
    // переменная, и перекрытие читалось бы как ошибка.
    private val useProxy = mutableStateOf(false)
    // Режим туннеля для экрана: tun_proxy / tun / proxy (Prefs.tunnelMode).
    private val tunMode = mutableStateOf("tun")

    // Чем поднимать ноду: 0 — авто, 1 — sing-box, 2 — Xray.
    private val tunEngine = mutableIntStateOf(0)

    // Ping лежит обычным полем внутри Node, а Compose такие изменения не видит.
    // Тик заставляет список перерисоваться после замера — иначе новые цифры
    // просто не появлялись.
    private val pingTick = mutableIntStateOf(0)

    // Подписка → что её панель отдала вместо нод (см. Subscriptions.stubs).
    private val subStubs = mutableStateMapOf<String, String>()

    // Удалённая подписка уходит из списка СРАЗУ, не дожидаясь сети. Раньше
    // её ноды держались до удачной загрузки, а при мёртвом туннеле загрузка
    // не проходила, и клиент «оставлял прошлый список» — вместе с удалённой
    // подпиской (01.11.2026: «кнопка удалить ничего не удаляет»).
    private fun dropSubNodes(subName: String, what: String) {
        val before = nodes.size
        nodes.removeAll { it.sub == subName }
        restoreSelection()
        if (nodes.isEmpty()) prefs.clearNodeCache() else prefs.cacheNodes(nodes.toList())
        subStubs.remove(subName)
        pingTick.intValue++
        val gone = before - nodes.size
        toast("$what удалена" + if (gone > 0) " — убрано нод: $gone" else "")
    }

    // Ход ручного замера: сколько нод уже померено из скольких; -1 — замер не
    // идёт. Видно на самой кнопке: «пинг 37/145». Раньше цифры появлялись
    // разом в самом конце, и до того кнопка выглядела мёртвой.
    private val pingDone = mutableIntStateOf(-1)
    private val pingTotal = mutableIntStateOf(0)
    @Volatile private var pingQueued = false

    // Примета ноды: по ней находим ту же самую после пересборки списка.
    private fun keyOf(n: com.zen.blaster.model.Node) = "${n.addr}:${n.port}|${n.name}"

    // Отказ Reality от sing-box на текущей попытке (см. ZenVpnService.onCoreReject)
    // и каким ядром она шла: откат true/false или null — выбор по умолчанию.
    @Volatile private var coreRejected = false
    // Xray получил от сервера настоящий сертификат вместо Reality (ключи не сходятся).
    @Volatile private var xrayRealCert = false
    // Эта попытка — гонка ядер (sing-box и Xray разом): второго ядра ждать
    // не из чего, отказ одного ядра — ещё не повод бросать попытку.
    @Volatile private var attemptRace = false
    // Проба той же ноды с полным Chrome (сервер REALITY ≥ 26.9 требует постквантовый
    // ключ, см. core/LightHello.pqNow). Запоминаем ноду, только если встала.
    private var pqAttemptFor = ""
    // Ноде уже давали полный Chrome на этом нажатии: второй раз в каскаде откатов не пробуем.
    private var pqTriedFor = ""
    private var attemptForceXray: Boolean? = null

    // Примета для ПОМЕТОК О ПОВЕДЕНИИ ноды — без имени.
    //
    // Имя провайдер меняет когда захочет: «ICEbreaker» 6 сентября 2026 разом
    // потеряла ведущий пробел, и все наши пометки о ней (подмена имени вредит,
    // сервер предъявляет чужой сертификат) перестали к ней относиться —
    // клиент заново наступал на те же грабли. Адрес и порт устойчивее.
    private fun traitKey(n: com.zen.blaster.model.Node) = "${n.addr}:${n.port}"

    // ------------------------------------------------------ крестик у ноды
    //
    //  Убрать можно то, от чего в списке нет толку: пропавшее из выдачи,
    //  неподдерживаемое ядром и молчащее. Молчащую, через которую туннель
    //  хоть раз поднимался (lastOkAt), крестом не метим: на сотовой связи
    //  пробы режутся у живых серверов, и «молчит» там не значит «мёртв».
    private fun dismissKey(n: Node) = "${n.sub}|${n.addr}:${n.port}"

    private fun removable(n: Node) = !n.supported() || n.gone ||
        (n.lastOkAt == 0L && (n.ping >= 900 || (n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT)))

    private fun dismissNodes(drop: List<Node>) {
        if (drop.isEmpty()) return
        val keys = drop.map { dismissKey(it) }.toSet()
        prefs.dismissNodes(keys)
        nodes.removeAll { dismissKey(it) in keys }
        restoreSelection()
        prefs.cacheNodes(nodes.toList())
        pingTick.intValue++
        toast(if (drop.size == 1) "Убрано: ${drop[0].name}" else "Убрано нод: ${drop.size}")
        com.zen.blaster.core.Blackbox.note("✕ убраны вручную: " +
            drop.joinToString(", ") { "«${it.name}» ${it.addr}" }.take(300))
    }

    // Вернуть всё убранное: забываем список и тянем подписки заново.
    private fun restoreDismissed() {
        val n = prefs.dismissedNodes().size
        prefs.clearDismissed()
        toast("Вернул убранные ($n) — обновляю подписки")
        loadServers()
    }

    // Дата пропажи ноды — коротко, «19.08». Год не пишем: нода, пропавшая
    // больше недели назад, до списка не доживает.
    private fun goneDate(ms: Long): String =
        if (ms <= 0) "?" else java.text.SimpleDateFormat("dd.MM", java.util.Locale.US)
            .format(java.util.Date(ms))

    // Найти выбранную ноду в новом списке.
    //
    // Три захода, от точного к терпимому:
    //   1) полная примета — адрес и имя совпали;
    //   2) тот же адрес, другое имя — провайдер переименовал ноду;
    //   3) то же имя, другой адрес — провайдер переехал на новый IP.
    //
    // Третьего захода тут не было, и это дорого стоило. Часть провайдеров
    // (fastlanehosting в журнале 4 сентября — прямо в замерах видно, как у
    // одной и той же ноды меняется адрес: 2.27.31.68 → 31.77.105.67) крутит
    // адреса при каждом обновлении подписки. Выбор человека при этом слетал
    // на первую ноду списка, а в журнал шло «прежний сервер пропал» — хотя
    // сервер никуда не девался. Отсюда и жалоба, что серверы сами сбиваются.
    // Метки переименованных провайдером нод — на новые имена (см. Prefs).
    private fun relabel() {
        val moved = prefs.migrateNodeLabels(nodes)
        moved.forEach { (old, new) ->
            log("🏷 метка переехала: «$old» → «$new» (тот же адрес)")
            com.zen.blaster.core.Blackbox.note("🏷 метка переехала: «$old» → «$new» (тот же адрес)")
        }
        nodeLabels.value = prefs.nodeLabels()
    }

    private fun restoreSelection() {
        // ПОКА ТУННЕЛЬ ЖИВ — ЭКРАН ПОКАЗЫВАЕТ ТУ НОДУ, ЧЕРЕЗ КОТОРУЮ ОН ИДЁТ.
        //
        // 06.11, Xiaomi: на главной «AI🤖», а туннель и шторка — «Lockpick〽».
        // Выбранной ноды не оказалось в кэше при запуске, выбор молча упал на
        // первую в списке (её и подключили), а ключ выбора остался старым —
        // догрузились подписки, и выбор по старому ключу вернулся на AI🤖.
        val live = connState.intValue != 0 && ZenVpnService.active
        val key = if (live && prefs.connectedKey.isNotEmpty()) prefs.connectedKey else prefs.selectedKey
        if (key.isEmpty()) { if (selected.intValue >= nodes.size) selected.intValue = 0; return }
        var i = nodes.indexOfFirst { keyOf(it) == key }
        if (i < 0) {
            val addr = key.substringBefore('|')
            i = nodes.indexOfFirst { "${it.addr}:${it.port}" == addr }
        }
        if (i < 0) {
            val name = key.substringAfter('|', "")
            if (name.isNotEmpty()) {
                i = nodes.indexOfFirst { it.name == name }
                if (i >= 0) {
                    log("↔️ «$name» переехала на ${nodes[i].addr}:${nodes[i].port} — выбор сохранён")
                    prefs.selectedKey = keyOf(nodes[i])
                }
            }
        }
        selected.intValue = if (i >= 0) i else 0
        if (i < 0 && nodes.isNotEmpty())
            log("⚠️ Прежнего сервера нет в свежей выдаче — выбран первый в списке")
    }

    // Название аварийной группы. Держится первой в списке: когда режут всё,
    // кроме белого списка, искать нужную ноду среди сотни некогда.
    private val WL_GROUP = "⚪ Белый список (аварийные)"

    // Режим Amnezia: отдельное ядро (AWG 1.5/2.0) и свой список профилей.
    private val awgProfiles = mutableStateListOf<com.zen.blaster.model.AwgProfile>()
    private val selectedAwg = mutableIntStateOf(0)
    // Ключом служит endpoint. Одно и то же имя бывает у разных серверов.
    private data class AwgPeer(val endpoint: String, val ip: String, val core: String)
    private val awgPeer = mutableStateOf<AwgPeer?>(null)
    private val awgIp = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private val awgPing = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    private val engine = mutableIntStateOf(0)        // 0 — sing-box/Xray, 1 — Amnezia
    private var pendingAwg: String? = null

    // Ядро Amnezia живёт в отдельном процессе, поэтому шлёт состояние
    // broadcast'ами — обычный колбэк через границу процесса не пролезет.
    private val serviceLog: (String) -> Unit = { message -> runOnUiThread { log(message) } }

    private val awgReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) {
            if (i == null) return
            // В журнал строку уже записала сама служба (процесс :awg) — здесь только экран.
            i.getStringExtra(ZenAwgService.B_LOG)?.let { log(it, journal = false) }
            if (engine.intValue != 1) {
                if (i.hasExtra(ZenAwgService.B_CONNECTED) && !i.getBooleanExtra(ZenAwgService.B_CONNECTED, false))
                    com.zen.blaster.vpn.AwgProtect.unbind(this@MainActivity)
                return
            }
            i.getStringExtra(ZenAwgService.B_STAGE)?.let { Stats.stage.value = it }
            if (i.hasExtra(ZenAwgService.B_UP)) Stats.up.value = i.getLongExtra(ZenAwgService.B_UP, 0)
            if (i.hasExtra(ZenAwgService.B_DOWN)) Stats.down.value = i.getLongExtra(ZenAwgService.B_DOWN, 0)
            if (i.hasExtra(ZenAwgService.B_PING)) {
                val ms = i.getIntExtra(ZenAwgService.B_PING, -1)
                Stats.ping.value = ms
                Stats.feedPing(ms)
            }
            i.getStringExtra(ZenAwgService.B_EXIT_PLACE)?.let { Stats.exitPlace.value = it }
            i.getStringExtra(ZenAwgService.B_EXIT_IP)?.let { Stats.exitIp.value = it }
            val endpoint = i.getStringExtra(ZenAwgService.B_ENDPOINT)
            val ip = i.getStringExtra(ZenAwgService.B_SERVER_IP)
            if (!endpoint.isNullOrBlank() && !ip.isNullOrBlank() && Resolver.isIpLiteral(ip)) {
                awgPeer.value = AwgPeer(endpoint, ip, i.getStringExtra(ZenAwgService.B_CORE).orEmpty())
            }
            if (i.hasExtra(ZenAwgService.B_CONNECTED)) {
                val on = i.getBooleanExtra(ZenAwgService.B_CONNECTED, false)
                if (!on) awgPeer.value = null
                connState.intValue = if (on) 2 else if (reconnectJob?.isActive == true) 1 else 0
                if (on) Stats.since.value = System.currentTimeMillis() else Stats.reset()
                // Пока Amnezia поднята — наши сокеты мимо её туннеля через её службу.
                if (on) com.zen.blaster.vpn.AwgProtect.bind(this@MainActivity)
                else com.zen.blaster.vpn.AwgProtect.unbind(this@MainActivity)
            }
        }
    }

    // Запрос разрешения VPN (VpnService.prepare).
    private var vpnAskedAt = 0L
    // Окно согласия открыто — сторож подключения не считает время (человек читает).
    @Volatile private var vpnAsking = false
    private fun askVpn(prep: Intent) {
        vpnAskedAt = android.os.SystemClock.elapsedRealtime()
        vpnAsking = true
        vpnPermission.launch(prep)
    }
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        vpnAsking = false
        if (res.resultCode == RESULT_OK) {
            pendingAwg?.let { startAwg(it); pendingAwg = null }
                ?: pendingConfig?.let { startTunnel(it) }
        } else {
            connState.intValue = 0; pendingAwg = null; log("❌ Разрешение VPN не выдано")
            ++connectAttempt   // сторож этой попытки — молча на покой: не «нода не поднялась»
            // Отказ быстрее, чем человек успел бы прочесть окно, — значит,
            // окна и не было (подсказка из INCY). На Xiaomi/HyperOS система
            // молча глушит его без «всплывающих окон в фоне»; везде — если
            // «Постоянная VPN» закреплена за другим приложением.
            if (android.os.SystemClock.elapsedRealtime() - vpnAskedAt < 800) {
                val xiaomi = Build.MANUFACTURER.lowercase().let { m ->
                    m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") }
                val hint = (if (xiaomi) "Окно запроса VPN не показалось. На Xiaomi/HyperOS: " +
                    "Настройки → Приложения → Zen Nitro → Другие разрешения → " +
                    "«Всплывающие окна при работе в фоне» — включите. " else
                    "Окно запроса VPN не показалось. ") +
                    "Проверьте ещё «Постоянную VPN» в настройках VPN: она не должна стоять у другого приложения."
                log("💡 $hint"); toast(hint)
            }
        }
    }

    // Android 13+ требует runtime-разрешение, иначе уведомление в шторке
    // (скорость/пинг/сервер) просто не покажется.
    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) log("⚠️ Без разрешения на уведомления не будет статистики в шторке")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        spRef = getSharedPreferences("zen", MODE_PRIVATE).also {
            it.registerOnSharedPreferenceChangeListener(prefsListener)
        }
        if (com.zen.blaster.core.Transfer.tryRestoreIfEmpty(this, prefs)) {
            com.zen.blaster.core.Blackbox.note("📦 подписки и профили автоматически восстановлены из zen-auto-backup.json")
        }
        com.zen.blaster.core.Transfer.autoBackup(this, prefs)
        com.zen.blaster.core.MemTune.applyEnv(this)   // до первой загрузки libbox (Go читает env раз)
        enableEdgeToEdge()
        setZenTheme(prefs.themeId)
        setZenThemeMode(prefs.themeMode)
        setZenAmoled(prefs.amoledMode)
        setZenDynamicColor(prefs.dynamicColor)
        selected.intValue = prefs.selectedServer
        selectedAwg.intValue = prefs.selectedAwg
        engine.intValue = prefs.engine
        awgProfiles.addAll(prefs.awgProfiles())
        // Номер выбранного профиля мог пережить его удаление — не даём ему
        // указывать в пустоту.
        if (selectedAwg.intValue !in awgProfiles.indices) {
            selectedAwg.intValue = 0; prefs.selectedAwg = 0
        }
        titleText.value = prefs.titleText
        nodeLabels.value = prefs.nodeLabels()
        titleFont.intValue = prefs.titleFont
        titleSize.intValue = prefs.titleSize
        splitRu.value = prefs.geoRouting
        dnsModeState.value = prefs.dnsMode
        aiRouteState.value = prefs.aiRoute
        useProxy.value = prefs.proxyMode
        tunMode.value = prefs.tunnelMode
        tunEngine.intValue = prefs.tunnelEngine
        // Совет подписки переживает перезапуск: иначе «Авто» до первой
        // загрузки подписок оставалось бы ни с чем.
        com.zen.blaster.core.DnsChoice.fromSub = prefs.autoDns
        com.zen.blaster.core.Resolver.preferred = prefs.preDnsUrl()
        com.zen.blaster.core.Resolver.attach(this)
        // Приложение открыли, а Amnezia уже работает — сразу выходим мимо её туннеля.
        if (prefs.awgRunning) com.zen.blaster.vpn.AwgProtect.bind(this)
        prefs.applyTuning()
        prefs.syncEngineFlag()        // выбор ядра — и для процесса :awg (см. Prefs.engineAwgFile)
        // Основа HWID для панелей с лимитом устройств (см. Subscriptions.device):
        // ANDROID_ID постоянен для пары «устройство + ключ подписи приложения».
        com.zen.blaster.core.Subscriptions.deviceId = try {
            android.provider.Settings.Secure.getString(contentResolver,
                android.provider.Settings.Secure.ANDROID_ID).orEmpty()
        } catch (_: Throwable) { "" }.ifEmpty { prefs.deviceFingerprint() + "-" + android.os.Build.MODEL }

        ZenVpnService.onLog = serviceLog
        ZenVpnService.onCoreReject = { k -> if (k == "reality-xray") xrayRealCert = true else coreRejected = true }
        // Служба сама ушла на другую ноду — показать это в списке и на главной.
        ZenVpnService.onNodeSwitch = { runOnUiThread { restoreSelection(); pingTick.intValue++ } }
        ZenVpnService.onState = { on -> runOnUiThread {
            // Callbacks posted by an older screen or tunnel can arrive after a switch.
            if (ZenVpnService.onLog !== serviceLog || engine.intValue == 1 ||
                on != ZenVpnService.isConnected) return@runOnUiThread
            // Служба погасла из-за сбоя подъёма (Xray не принял конфиг, ядро
            // упало на старте) посреди подключения — это провал попытки, а не
            // «выключили»: держим «Подключение…», сторож сам пойдёт дальше.
            val profileFailed = !on && ZenVpnService.failStop && prefs.tunnelProfile.isNotEmpty() && prefs.vpnEnabled
            connState.intValue = when {
                on -> 2
                reconnectJob?.isActive == true -> 1
                profileFailed -> {
                    toast("Профиль не подключился. Проверьте журнал")
                    0
                }
                ZenVpnService.failStop && connState.intValue == 1 -> 1
                else -> 0
            }
            // ТУННЕЛЬ ПОДНЯЛСЯ — ЗНАЧИТ НОДА ЖИВАЯ, ЧЕМ БЫ ОНА НИ ОТВЕЧАЛА
            // НА ПРОБЫ. У глухих Hysteria2 это единственное доказательство
            // жизни: пинга у них не будет никогда (открыт один UDP-порт, и
            // тот отвечает только на валидное рукопожатие), а работать они
            // могут прекрасно. Без этой отметки такая нода выглядела бы в
            // списке ровно как мёртвая.
            if (on && engine.intValue != 1) nodes.getOrNull(selected.intValue)?.let { n ->
                if (pqAttemptFor == keyOf(n)) {
                    prefs.rememberPqNode(traitKey(n))
                    prefs.rememberPqSub(n.sub)
                    log("🔑 «${n.name}» встала с полным Chrome — запомнил для ноды и подписки «${n.sub}»: постквантовое приветствие сразу")
                    com.zen.blaster.core.Blackbox.note("🔑 «${n.name}» («${n.sub}») встала только с постквантовым приветствием (сервер REALITY ≥ 26.9)")
                }
                pqAttemptFor = ""
                prefs.rememberCarrierWin(com.zen.blaster.core.NetInfo.carrierKey(this), traitKey(n))
                prefs.rememberCarrierLoss(com.zen.blaster.core.NetInfo.carrierKey(this), traitKey(n), lost = false)
                // Встала на встроенном Xray, а на модуле — нет: модулю провал.
                if (moduleFailedFor == keyOf(n) && !com.zen.blaster.core.XrayEngine.moduleInUse &&
                    com.zen.blaster.core.CoreModules.active(this, com.zen.blaster.core.CoreModules.XRAY) != null) {
                    val off = com.zen.blaster.core.CoreModules.report(this, com.zen.blaster.core.CoreModules.XRAY,
                        false, "«${n.name}» встала только на встроенном ядре")
                    com.zen.blaster.core.Blackbox.note("↩ «${n.name}» встала на встроенном Xray, на модуле — нет" +
                        (if (off) ": модуль снят после трёх таких провалов" else ": модулю засчитан провал"))
                }
                // Встала на самом модуле — вот это и есть его удача. running —
                // потому что moduleInUse помнит прошлый запуск Xray и после
                // перехода на sing-box.
                else if (com.zen.blaster.core.XrayEngine.moduleInUse && com.zen.blaster.core.XrayEngine.running)
                    com.zen.blaster.core.CoreModules.report(this, com.zen.blaster.core.CoreModules.XRAY, true)
                moduleFailedFor = ""
                // Встала откатом на Xray — запоминаем; встала откатом на
                // sing-box — значит, Xray ей больше не обязателен.
                when (attemptForceXray) {
                    true -> if (traitKey(n) !in prefs.xrayNodes() || traitKey(n) in prefs.singboxNodes()) {
                        prefs.forgetSingboxNode(traitKey(n))
                        prefs.rememberXrayNode(traitKey(n))
                        log("🧠 Запомнил: «${n.name}» — через Xray, в следующий раз сразу")
                    }
                    false -> { prefs.forgetXrayNode(traitKey(n)); prefs.rememberSingboxNode(traitKey(n)) }
                    null -> {}
                }
                // Гонка: урок сети служба уже записала (Prefs.coreWin); здесь —
                // общий, для сетей, где эта нода ещё не поднималась.
                if (attemptRace) when (ZenVpnService.raceWinner) {
                    ConfigBuilder.RACE_XRAY -> { prefs.forgetSingboxNode(traitKey(n)); prefs.rememberXrayNode(traitKey(n)) }
                    ConfigBuilder.RACE_BOX -> { prefs.forgetXrayNode(traitKey(n)); prefs.rememberSingboxNode(traitKey(n)) }
                }
                cascadeTried.clear(); cascadeIdle = 0; pqTriedFor = ""
                n.lastOkAt = System.currentTimeMillis()
                n.silentTries = 0
                prefs.cacheNodes(nodes)
                pingTick.intValue++
            }
            if (on) retryOnConnection()
            // Поднялось со второй попытки, после снятия подмены имени —
            // говорим прямо, в чём было дело.
            if (on && frontFailedFor.isNotEmpty()) {
                val n = nodes.getOrNull(selected.intValue)
                if (n != null && keyOf(n) == frontFailedFor) {
                    log("✅ Поднялось БЕЗ подмены имени — этой ноде подмена мешает.")
                    log("   Если так со всеми серверами, выключите «Режим белых списков»:")
                    log("   он нужен в дни, когда оператор рубит всё, кроме разрешённого.")
                    com.zen.blaster.core.Blackbox.note(
                        "✅ «${n.name}» поднялась ТОЛЬКО без подмены имени — " +
                        "режим подмены вредит этой ноде")
                    // Запоминаем НАВСЕГДА, а не до перезапуска. Иначе каждое
                    // следующее подключение начиналось бы с той же обречённой
                    // попытки: подмена → «peer cert is invalid» → откат.
                    prefs.rememberFrontHostile(traitKey(n))
                    log("   Запомнил: этой ноде подмену больше не предлагаю.")
                }
                frontFailedFor = ""
            }
            if (on && chainFailedFor.isNotEmpty()) {
                val n = nodes.getOrNull(selected.intValue)
                if (n != null && keyOf(n) == chainFailedFor) {
                    log("✅ Поднялось БЕЗ связки со щитом — щит мешал именно этой ноде.")
                    log("   Щит продолжает работать сам по себе. Если так со всеми")
                    log("   серверами — смените стратегию щита в настройках.")
                    com.zen.blaster.core.Blackbox.note(
                        "✅ «${n.name}» поднялась ТОЛЬКО без связки со щитом")
                    // Навсегда, а не до перезапуска: иначе каждое подключение
                    // к ней начиналось бы с тех же двадцати секунд впустую.
                    prefs.rememberChainHostile(traitKey(n))
                    log("   Запомнил: эту ноду больше через щит не гоню.")
                }
                chainFailedFor = ""
            }
        } }

        val f = android.content.IntentFilter(ZenAwgService.BROADCAST)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            registerReceiver(awgReceiver, f, RECEIVER_NOT_EXPORTED)
        else
            @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(awgReceiver, f)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }

        installCrashLogger()
        // Чёрный ящик открываем до всего остального: пусть застанет и загрузку
        // подписок, и первую попытку подключения.
        com.zen.blaster.core.Blackbox.init(this)
        // Почему умирали наши процессы с прошлого раза — словами системы (ExitLog).
        val appCtx = applicationContext
        kotlin.concurrent.thread(name = "zen-exitlog", isDaemon = true) { com.zen.blaster.core.ExitLog.record(appCtx) }
        com.zen.blaster.core.Blackbox.note(
            "▶ приложение открыто · ${com.zen.blaster.core.NetInfo.line(this)}")

        // Сначала показываем кэш — приложение открывается со списком серверов
        // сразу, даже если сеть лежит и подписки не ответят.
        val dismissed = prefs.dismissedNodes()
        nodes.addAll(prefs.cachedNodes().filterNot { dismissKey(it) in dismissed })
        restoreSelection()
        relabel()
        checkCoresQuietly()

        setContent {
            ZenTheme {
                val dark = isZenDarkTheme()
                LaunchedEffect(dark) {
                    val style = if (dark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }
                val snackHost = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                val animatorsEnabled = remember {
                    runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
                }
                val bridge = remember { buildUiBridge() }
                ZenAppShell(
                    activity = this@MainActivity,
                    bridge = bridge,
                    snackbarHostState = snackHost,
                    animatorsEnabled = animatorsEnabled,
                    onShowSnack = { msg, actionLabel, onAction ->
                        scope.launch {
                            val res = snackHost.showSnackbar(
                                message = msg,
                                actionLabel = actionLabel,
                                duration = SnackbarDuration.Short,
                            )
                            if (res == SnackbarResult.ActionPerformed) onAction?.invoke()
                        }
                    },
                )
            }
        }
        autoRefreshSubs()
        // Сначала показываем то, что уже знаем с прошлого раза, — кнопка
        // появляется мгновенно. Поход в сеть идёт следом и молча уточняет.
        update.value = com.zen.blaster.core.Updater.cached(this)
        checkUpdate(force = false)
        // Конфиг Amnezia могли открыть «поделиться» из файлового менеджера.
        installShortcuts()
        when (intent?.action) {
            "com.zen.blaster.SHORTCUT_TOGGLE" -> toggle()
            "com.zen.blaster.SHORTCUT_DISCONNECT" -> stopTunnel()
            else -> intent?.let { handleImportIntent(it) }
        }
    }

    private fun installShortcuts() {
        if (android.os.Build.VERSION.SDK_INT < 25) return
        runCatching {
            val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
            val icon = android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile)
            val toggle = android.content.pm.ShortcutInfo.Builder(this, "toggle_vpn")
                .setShortLabel(getString(R.string.shortcut_toggle))
                .setIcon(icon)
                .setIntent(Intent(this, MainActivity::class.java).setAction("com.zen.blaster.SHORTCUT_TOGGLE"))
                .build()
            val stop = android.content.pm.ShortcutInfo.Builder(this, "disconnect_vpn")
                .setShortLabel(getString(R.string.shortcut_disconnect))
                .setIcon(icon)
                .setIntent(Intent(this, MainActivity::class.java).setAction("com.zen.blaster.SHORTCUT_DISCONNECT"))
                .build()
            sm.dynamicShortcuts = listOf(toggle, stop)
        }
    }

    // ------------------------------------------------------------ обновления

    // Проверка молчаливая: если всё свежее, человек об этом не узнаёт и
    // не должен — никаких «у вас последняя версия».
    private fun checkUpdate(force: Boolean) {
        lifecycleScope.launch {
            val r = runCatching { com.zen.blaster.core.Updater.check(this@MainActivity, force) }
                .getOrNull()
            update.value = r
            if (r == null) {
                // Обновление могли уже поставить — тогда и скачанный файл,
                // и кнопка «установить» больше не нужны. Файл сносим сразу:
                // это 25 МБ, которые иначе лежали бы мёртвым грузом.
                updReady.value = null
                updProgress.intValue = -2
                runCatching { com.zen.blaster.core.Updater.apkFile(this@MainActivity).delete() }
                if (force) {
                    if (com.zen.blaster.core.Updater.incompatible(this@MainActivity, prefs.updateUrl))
                        log("Подпись этой установки отличается от подписи канала. Обновление поверх невозможно.")
                    else log("Новых версий не найдено")
                }
            } else log("⬆️ Есть версия ${r.name} (сборка ${r.code})")
        }
    }

    private fun downloadUpdate() {
        val rel = update.value ?: return
        if (updProgress.intValue != -2) return          // уже качаем
        updProgress.intValue = -1
        log("⬇️ Качаю обновление ${rel.name}…")
        lifecycleScope.launch {
            val f = com.zen.blaster.core.Updater.download(this@MainActivity, rel) { pct ->
                runOnUiThread { updProgress.intValue = pct }
            }
            updProgress.intValue = -2
            if (f == null) {
                // Самая частая причина — мёртвый туннель: обновление идёт через
                // него. Говорим прямо, что делать, а подробности — в журнал.
                log("❌ Обновление не скачалось. Отключите VPN и нажмите ещё раз — причина в журнале")
                toast("Не скачалось. Отключите VPN и нажмите ещё раз")
            }
            else { updReady.value = f; log("✔ Скачано, жду нажатия «установить»"); installUpdate() }
        }
    }

    // Отдаём файл штатному установщику. Сами ничего не ставим: тихая
    // установка требует прав владельца устройства, и это правильно —
    // подмена сборки должна упираться в живого человека.
    private fun installUpdate() {
        val f = updReady.value ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()) {
            // Разрешение «установка неизвестных приложений» даётся адресно
            // нашему пакету — ведём человека ровно на этот экран.
            log("⚠️ Разрешите установку из этого приложения и нажмите ещё раз")
            toast("Разрешите установку из этого приложения")
            runCatching {
                startActivity(Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:$packageName")))
            }
            return
        }
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.files", f)
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure { log("❌ Установщик не открылся: ${it.message}") }
    }

    // ------------------------------------------------- быстрое «+» из буфера
    //
    // Одно нажатие и никаких диалогов: скопировал ссылку в мессенджере —
    // вернулся — вставил. Разбираем сами, что именно лежит в буфере.
    private fun quickAddFromClipboard() {
        val cb = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val raw = cb.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) { toast("Буфер пуст"); log("⚠️ Буфер обмена пуст"); return }
        importText(raw, "Из буфера")
    }

    // Ссылки, подписки и профили Amnezia — из буфера и из «Поделиться».
    // 09.12.2026: «Поделиться» ссылкой vless:// в Zen отвечало «Не разобрал
    // конфиг Amnezia» — всё, что приходило так, считалось профилем Amnezia.
    private fun importText(raw: String, src: String) {
        // Конфиг Amnezia узнаётся по заголовку секции или своей схеме.
        if (raw.startsWith("vpn://") || raw.contains("[Interface]")) {
            if (importAwg(raw)) toast("Профиль Amnezia добавлен"); return
        }

        val lines = raw.split('\n', '\r').map { it.trim() }.filter { it.contains("://") }
        if (lines.isEmpty()) {
            // Без ссылок — может быть JSON-профиль Amnezia.
            if (com.zen.blaster.core.AwgParser.parseAny(raw) != null) {
                if (importAwg(raw)) toast("Профиль Amnezia добавлен"); return
            }
            toast("Здесь нет ссылки"); log("⚠️ $src: нет ни ссылки, ни профиля Amnezia"); return
        }

        val have = prefs.subscriptions().map { it.url }.toHashSet()
        var added = 0
        var dup = 0
        for (u in lines) {
            if (!have.add(u)) { dup++; continue }        // повтор — молча мимо
            val name = when {
                u.contains('#') ->
                    runCatching { java.net.URLDecoder.decode(u.substringAfterLast('#'), "UTF-8") }
                        .getOrDefault("Конфиг")
                u.startsWith("http") ->
                    runCatching { java.net.URI(u).host }.getOrNull() ?: "Подписка"
                else -> "Конфиг"
            }.take(40)
            if (prefs.addSubscription(name, u)) added++ else dup++
        }
        if (added == 0) { toast("Это уже добавлено"); log("• $src: $dup уже известных ссылок"); return }
        toast(if (added == 1) "Добавлено" else "Добавлено: $added")
        log("➕ $src: $added" + if (dup > 0) " (повторов: $dup)" else "")
        loadServers()
    }

    // Короткое подтверждение действия. Логи — на своей вкладке, а человек,
    // нажавший кнопку в шапке, должен видеть ответ сразу и на месте.
    private fun toast(s: String) =
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()


        override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        when (i.action) {
            "com.zen.blaster.SHORTCUT_TOGGLE" -> { toggle(); return }
            "com.zen.blaster.SHORTCUT_DISCONNECT" -> { stopTunnel(); return }
        }
        // Перенос из второй версии Zen: перечитать подписки и профили Amnezia.
        if (i.getBooleanExtra(TransferActivity.RELOAD, false)) {
            awgProfiles.clear(); awgProfiles.addAll(prefs.awgProfiles())
            nodeLabels.value = prefs.nodeLabels()
            splitRu.value = prefs.geoRouting
            dnsModeState.value = prefs.dnsMode
            aiRouteState.value = prefs.aiRoute
            tunMode.value = prefs.tunnelMode
            useProxy.value = prefs.proxyMode
            engine.intValue = prefs.engine
            tunEngine.intValue = prefs.tunnelEngine
            setZenTheme(prefs.themeId)
            prefsTick.intValue++
            loadServers(force = true); return
        }
        handleImportIntent(i)
    }

    // Возврат в приложение (из шторки, из недавних, после сворачивания) должен
    // показывать РЕАЛЬНОЕ состояние туннеля, а не то, что осталось в памяти.
    override fun onResume() {
        super.onResume()
        if (update.value != null && com.zen.blaster.core.Updater.cached(this) == null) {
            update.value = null
            updReady.value = null
        }
        val on = if (engine.intValue == 1) prefs.awgRunning && vpnActive() else ZenVpnService.isConnected
        if (!on) awgPeer.value = null
        when {
            on && connState.intValue != 2 -> {
                connState.intValue = 2
                if (Stats.since.value == 0L) Stats.since.value = System.currentTimeMillis()
                if (Stats.server.value.isEmpty()) Stats.server.value =
                    if (engine.intValue == 1) awgProfiles.getOrNull(selectedAwg.intValue)?.name.orEmpty()
                    else nodes.getOrNull(selected.intValue)?.name.orEmpty()
            }
            !on && engine.intValue != 1 && (ZenVpnService.active || ZenVpnService.running) && !ZenVpnService.blocked -> {
                if (!ZenVpnService.failStop || connState.intValue == 2) connState.intValue = 1
            }
            // «Подключение…» не трогаем: туннель может как раз подниматься.
            !on && connState.intValue == 2 -> { connState.intValue = 0; Stats.reset() }
        }
    }

    // Есть ли вообще активный VPN у системы — нужно для ядра Amnezia,
    // которое живёт в отдельном процессе и статикой не поделится.
    private fun vpnActive(): Boolean = try {
        val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
            as android.net.ConnectivityManager
        cm.allNetworks.any {
            cm.getNetworkCapabilities(it)
                ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
        }
    } catch (_: Throwable) { false }

    override fun onDestroy() {
        reconnectJob?.cancel(); reconnectJob = null
        awgWatch?.cancel(); awgWatch = null
        spRef?.unregisterOnSharedPreferenceChangeListener(prefsListener)
        spRef = null
        if (ZenVpnService.onLog === serviceLog) {
            ZenVpnService.onLog = null
            ZenVpnService.onCoreReject = null
            ZenVpnService.onNodeSwitch = null
            ZenVpnService.onState = null
            if (!ZenVpnService.active) com.zen.blaster.core.DnsCacheManager.onLog = null
        }
        try { unregisterReceiver(awgReceiver) } catch (_: Throwable) {}
        super.onDestroy()
    }

    // Приём .conf/vpn:// из «Открыть с помощью» и «Поделиться».
    private fun handleImportIntent(i: Intent) {
        val text = when {
            i.data != null -> try {
                if (i.data!!.scheme == "vpn") i.dataString
                else contentResolver.openInputStream(i.data!!)?.bufferedReader()?.use { it.readText() }
            } catch (t: Throwable) { null }
            i.hasExtra(Intent.EXTRA_TEXT) -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        importText(text.trim(), "Поделиться")
    }

    // Импорт профиля Amnezia: .conf, vpn://-ссылка или JSON.
    private fun importAwg(text: String): Boolean {
        var p = com.zen.blaster.core.AwgParser.parseAny(text)
        if (p == null) { log("❌ Не разобрал конфиг Amnezia (ждал .conf, vpn:// или JSON)"); return false }
        // У голого .conf имени нет, и все такие профили звались «Amnezia» —
        // второй молча затирал первый (14.10.2026: из двух импортированных
        // серверов в списке остался один). Тот же сервер — обновляем, другой —
        // добавляем рядом под именем с адресом.
        val same = prefs.awgProfiles().firstOrNull { it.name == p!!.name }
        if (same != null && same.endpoint != p.endpoint) p = p.copy(name = "${p.name} · ${p.host}")
        prefs.addAwgProfile(p)
        awgProfiles.clear(); awgProfiles.addAll(prefs.awgProfiles())
        selectedAwg.intValue = awgProfiles.indexOfFirst { it.name == p.name }.coerceAtLeast(0)
        prefs.selectedAwg = selectedAwg.intValue
        log("✅ Профиль «${p.name}» добавлен · ${p.badge()} · ${p.host}")
        return true
    }

    // ------------------------------------------------------------- логика

    // Падения кладём в файл рядом с настройками. Системный logcat живёт часы,
    // а жалоба «падает» приходит через дни — без этого стек не достать.
    private fun installCrashLogger() {
        if (crashLoggerInstalled) return
        crashLoggerInstalled = true
        val dir = applicationContext.filesDir
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val f = java.io.File(dir, "crash.log")
                // Держим только последние падения, файл не должен пухнуть.
                val old = if (f.exists()) f.readText().takeLast(40_000) else ""
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    java.util.Locale.US).format(java.util.Date())
                f.writeText(old + "\n=== $stamp · поток ${t.name} ===\n" +
                    android.util.Log.getStackTraceString(e))
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    // Показать сохранённые падения во вкладке логов.
    private fun dumpCrashLog() {
        lifecycleScope.launch {
            val f = java.io.File(filesDir, "crash.log")
            val payload = withContext(Dispatchers.IO) {
                if (!f.exists()) null else f.length() to f.readText().takeLast(4000)
            }
            if (payload == null) { log("✅ Файл падений пуст — с момента установки не падало"); return@launch }
            log("=== журнал падений (${payload.first} байт) ===")
            payload.second.lines().forEach { if (it.isNotBlank()) log(it) }
        }
    }

    private fun addLogLine(line: String) {
        logLines.add(line)
        if (logLines.size > 300) {
            logLines.removeAt(0)
            logBase.longValue++
        }
        logSeq.longValue++
    }

    private fun onLogsRestored(backup: List<String>) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runOnUiThread { onLogsRestored(backup) }
            return
        }
        val combined = backup + logLines
        val drop = (combined.size - 300).coerceAtLeast(0)
        logLines.clear()
        logLines.addAll(combined.drop(drop))
        logBase.longValue = (logBase.longValue - backup.size + drop).coerceAtLeast(0L)
        logSeq.longValue++
    }

    // Список на вкладке LOGS живёт в памяти и умирает вместе с приложением.
    // Всё то же самое зеркалим в чёрный ящик: во время сеанса — целиком,
    // вне его — только жалобы (см. Blackbox).
    private fun log(msg: String, journal: Boolean = true) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runOnUiThread { log(msg, journal) }
            return
        }
        addLogLine(msg)
        if (!journal) return
        // ПОДМЕНА ИМЕНИ НЕ ПРИНЯТА — СРАЗУ, А НЕ С ТРЕТЬЕЙ ПОПЫТКИ (26.11.2026).
        // 24.11 XHTTP-нода «AI🤖» дважды падала с подменой на sun9-1.userapi.com
        // («peer cert is invalid»: сервер показал свой сертификат, а не VK) и
        // встала только третьей попыткой, без подмены. Ядро говорит это в первую
        // же секунду — запоминаем ноду и сразу пробуем с её собственным именем.
        frontTry?.let { (key, trait, gen) ->
            if (gen == connectAttempt && connState.intValue != 2 &&
                (msg.contains("peer cert is invalid") || msg.contains("certificate is valid for"))) {
                frontTry = null
                prefs.rememberFrontHostile(trait)
                frontFailedFor = key
                addLogLine("⚡ Сервер не принимает подменённое имя (сертификат свой) — сразу пробую с родным именем, подмену этой ноде больше не предлагаю")
                com.zen.blaster.core.Blackbox.note("⚡ подмена имени отвергнута сервером (peer cert) — сразу без подмены, нода запомнена")
                stopTunnel()
                scheduleReconnect(900L, noFront = true)
            }
        }
        // Вывод ядер сюда тоже приходит, но в журнал его пишет сам сервис —
        // отфильтрованным и без терминальной раскраски. Иначе каждая строка
        // ложилась бы в файл дважды.
        if (!com.zen.blaster.core.Blackbox.looksLikeCore(msg))
            com.zen.blaster.core.Blackbox.event(msg)
    }

    // ПОДПИСКИ ПРИ ОТКРЫТИИ — НЕ ПОВЕРХ ПОДЪЁМА ТУННЕЛЯ.
    //
    // Открыл приложение и сразу нажал «подключиться» — обычный жест. А
    // загрузка подписок стартовала в момент открытия, и 15.10.2026 в журнале
    // она снова и снова шла внутри попытки (+2 с, +7 с от начала): веер
    // запросов к шести источникам и замер сотни серверов поверх рукопожатия,
    // на узком канале. Список и так показан из кеша — свежесть подождёт.
    // На сотовой даём пару секунд на нажатие; если подъём начался, ждём
    // его исхода (не дольше полутора минут) и ещё немного — пусть канал
    // разгонится.
    private fun autoRefreshSubs() {
        val mobile = com.zen.blaster.core.NetInfo.snapshot(this).mobile
        lifecycleScope.launch {
            if (mobile) kotlinx.coroutines.delay(6_000)
            var waited = 0
            while (connState.intValue == 1 && waited < 90) { kotlinx.coroutines.delay(1_000); waited++ }
            if (waited > 0) {
                log("📥 Подписки обновлю после подключения — не отнимаю канал у рукопожатия")
                kotlinx.coroutines.delay(5_000)
            }
            loadServers()
        }
    }

    private fun savedSources(): List<List<Subscription>> {
        val all = prefs.wlLinks().map { Subscription(WL_GROUP, it) } +
            prefs.subscriptions() + prefs.manualLinks().map { Subscription("Свои ссылки", it) }
        return SubscriptionSources.groups(all)
    }

    private fun retryOnConnection() {
        if (!retryMissing || subsLoading.value || connState.intValue != 2) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastRetry != 0L && now - lastRetry < 90_000L) return
        lastRetry = now
        retryMissing = false
        lifecycleScope.launch {
            kotlinx.coroutines.delay(2500)
            if (connState.intValue == 2 && !subsLoading.value) loadServers()
        }
    }

    private fun loadServers(force: Boolean = false) {
        if (subsLoading.value) {
            if (force) subsReloadQueued = true
            return
        }
        val groups = savedSources()
        val sources = groups.map { it.first() }
        val startedConnected = connState.intValue == 2
        val started = android.os.SystemClock.elapsedRealtime()
        log("Загружаю подписки…")
        pickerStatus.value = "обновляю подписки…"
        subsLoading.value = true
        lifecycleScope.launch {
            var reload = false
            var measureAfter = false
            try {
            val pingDue = System.currentTimeMillis() - prefs.lastPingAll >= PING_EVERY
            val result = Subscriptions.refresh(sources,
                gentle = com.zen.blaster.core.NetInfo.snapshot(this@MainActivity).mobile,
                measure = false, alternatives = SubscriptionSources.alternatives(groups))
            val fresh = result.nodes
            // An import or removal during a refresh supersedes this snapshot.
            if (groups != savedSources()) {
                reload = true
                return@launch
            }
            com.zen.blaster.core.Blackbox.note("📥 Загрузка источников: ${sources.size}, получено нод: ${fresh.size}, " +
                "${android.os.SystemClock.elapsedRealtime() - started} мс")
            if (prefs.subServerHours != result.intervalHours && fresh.isNotEmpty()) {
                prefs.subServerHours = result.intervalHours
                if (prefs.subAutoUpdateHours > 0) com.zen.blaster.vpn.SubUpdateJob.schedule(this@MainActivity, prefs)
            }
            // Подписки, получившие имя от своей панели, — запоминаем навсегда.
            for ((url, name) in result.renamed) prefs.renameSubscription(url, name)
            // Дальше сверка ответов идёт по ИМЕНАМ подписок — берём новые.
            // Прошлые ноды переименованной подписки переводим под новое имя,
            // если оно однозначно: иначе они ушли бы в «промолчала» и встали
            // в список второй копией рядом со свежими.
            val srcs = sources.map { s -> result.renamed[s.url]?.let { Subscription(it, s.url) } ?: s }
            val byOld = sources.zip(srcs).filter { it.first.name != it.second.name }
                .groupBy({ it.first.name }, { it.second.name })
            for (n in nodes) byOld[n.sub]?.distinct()?.singleOrNull()?.let { n.sub = it }
            // Что панели сказали вместо нод — «лимит устройств», «подписка
            // закончилась». На заголовок подписки и всплывашкой: человек должен
            // видеть, что ноды этой подписки — старые и могут не работать.
            val gotNames = fresh.map { it.sub }.toSet()
            val stubbed = srcs.filter { it.name !in gotNames }
                .mapNotNull { src -> result.stubs[src.url]?.let { src.name to it } }
            retryMissing = srcs.any { it.name !in gotNames && it.url.startsWith("http") && it.url !in result.stubs.keys }
            subStubs.clear(); stubbed.forEach { (n, t) -> subStubs[n] = t }
            if (stubbed.isNotEmpty()) toast(stubbed.joinToString("\n") { "«${it.first}»: ${it.second}" }.take(200))
            if (fresh.isEmpty()) {
                // ПУСТОЙ ответ — это почти всегда лежащая сеть, а не «серверов
                // не стало». Затирать список нельзя: без нод не подключиться
                // даже туда, где всё работало минуту назад.
                log("⚠️ Подписки не ответили — оставляю прошлый список (${nodes.size})")
                return@launch
            }

            // ОТДЕЛЬНО НЕ ОТВЕТИВШИЙ ИСТОЧНИК ТОЖЕ НЕ ЗАТИРАЕМ.
            //
            // Защита выше срабатывала, только когда молчали ВСЕ разом. Стоило
            // одной подписке не ответить в конкретную секунду — её ноды молча
            // выпадали из списка и, что хуже, из кэша на диске: перезапуск их
            // уже не возвращал. Именно так 10.08.2026 разом исчезла вся
            // основная подписка (97 нод → 76), хотя ссылка была на месте и
            // через минуту отдала всё обратно.
            //
            // Причина одиночного молчания почти всегда снаружи: подписка
            // тянется через поднятый туннель, и восьми секунд на мобильной
            // сети хватает не всегда. Это не повод терять сервера.
            val gotBySub = fresh.groupBy { it.sub }
            val list = SubscriptionCache.merge(nodes, fresh, srcs, prefs.dismissedNodes(), log = { log(it) })
            val keep = nodes.getOrNull(selected.intValue)
            nodes.clear(); nodes.addAll(list)
            // Полный замер не подошёл по времени — но новые ноды, которых в
            // прошлом списке не было, цифры не имеют вовсе. Их меряем сразу:
            // ждать полчаса, чтобы узнать пинг только что добавленного
            // сервера, — нелепо. Это единицы, а не весь веер.
            if (!pingDue) {
                val unmeasured = list.filter { it.pingAt == 0L && it.ping < 0 }
                if (unmeasured.isNotEmpty())
                    Subscriptions.reping(unmeasured,
                        gentle = com.zen.blaster.core.NetInfo.snapshot(this@MainActivity).mobile)
            }
            // Отчёт по каждому источнику.
            //
            // Раньше мёртвая подписка проваливалась молча: добавил — нод нет,
            // причины не видно. Теперь сразу видно, кто сколько дал и кто
            // не дал ничего.
            // Считаем по ТОМУ, ЧТО ПРИШЛО СЕЙЧАС, а не по итоговому списку:
            // иначе спасённые ноды маскировали бы мёртвую ссылку — источник
            // годами показывал бы «20 серверов», не отдавая ни одного.
            val rescuedSubs = list.map { it.sub }.toSet() - gotNames
            sources.forEach { src ->
                if (src.name in rescuedSubs) return@forEach   // уже сказали выше
                val cnt = gotBySub[src.name]?.size ?: 0
                if (cnt == 0) {
                    // Показываем ДЛИНУ и хвост ссылки: почти всегда виновата
                    // обрезанная при копировании ссылка, и по длине это видно
                    // сразу, не гадая.
                    val u = src.url
                    log("⚠️ «${src.name}» — ни одного сервера.")
                    when {
                        // Собственный шифроконтейнер Happ. Внутри не адрес, а
                        // шифротекст: разобрать его, не зная ключа Happ, нельзя
                        // никаким парсером. Говорим это прямо, а не «формат не
                        // поддерживается» — человек должен понимать, что делать.
                        u.startsWith("happ://") -> {
                            log("   Это зашифрованная ссылка Happ (happ://crypt…).")
                            log("   Внутри не адрес, а шифротекст — вскрыть без ключа Happ нельзя.")
                            log("   Возьмите у провайдера ОБЫЧНУЮ ссылку подписки (https://…):")
                            log("   она есть всегда, happ:// — лишь обёртка для одного клиента.")
                        }
                        u.startsWith("http") -> {
                            log("   ссылка: ${u.length} символов")
                            log("   " + (subStubs[src.name] ?: "Источник не ответил или не вернул конфиги. Сохранённые ноды остаются в списке."))
                        }
                        else ->
                            log("   Формат не распознан. Нужны vless://, hysteria2://, trojan://, ss://, tuic:// или https://")
                    }
                } else log("   ${src.name}: $cnt")
            }
            prefs.cacheNodes(list)
            measureAfter = pingDue && list.isNotEmpty()
            // Выбор держится за САМУ НОДУ, а не за её номер: список только что
            // пересобрался, и номер почти наверняка указывает на другую.
            if (prefs.selectedKey.isEmpty()) keep?.let { prefs.selectedKey = keyOf(it) }
            restoreSelection()
            relabel()
            pingTick.intValue++
            log("Загружено серверов: ${nodes.size}")
            pickerStatus.value = "обновлено: ${nodes.size} серверов · " +
                java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date())
            toast("Подписки обновлены: ${nodes.size} серверов")
            // Разбивка по протоколам. Без неё пропажу целого протокола не
            // заметить: «85 серверов» выглядит прилично и тогда, когда все
            // ноды Hysteria2 из подписки потерялись по дороге.
            nodes.groupingBy { it.type }.eachCount().entries
                .sortedByDescending { it.value }
                .joinToString(", ") { "${it.key}: ${it.value}" }
                .let { if (it.isNotEmpty()) log("   по протоколам — $it") }
            // Кто из панелей что отдал. Строка на каждое имя клиента: код
            // ответа, размер, сколько нод. По ней сразу видно и «панель нас
            // не пустила», и «под этим именем нод вдвое меньше».
            result.report.toList()
                .forEach { com.zen.blaster.core.Blackbox.note("   $it") }
            // Резолвер, который назвала подписка. Запоминаем всегда — даже
            // если человек сейчас выбрал другой: передумает, и «Авто» уже
            // будет знать, что подставить.
            // Лимиты подписок (сколько ГБ и дней осталось) — запомнить и показать.
            com.zen.blaster.core.Quotas.merge(prefs, result.quotas)
            quotaTick.intValue++
            val advised = result.subDns
            if (advised.isNotEmpty() && advised != prefs.autoDns) {
                prefs.autoDns = advised
                com.zen.blaster.core.DnsChoice.fromSub = advised
                log("🌐 Подписка советует резолвер: " +
                    advised.removePrefix("https://").substringBefore('/'))
                // Если человек уже сидит на «Авто» — резолвер сменился прямо
                // сейчас, и клиент должен начать им пользоваться.
                if (prefs.dnsProvider == com.zen.blaster.core.DnsChoice.AUTO)
                    com.zen.blaster.core.Resolver.preferred = prefs.preDnsUrl()
            }

            // Ссылки, которые пришли, но не разобрались. Раньше они исчезали
            // молча, и потерянная нода выглядела как «её нет у провайдера».
            val lost = result.unparsed.toList()
            if (lost.isNotEmpty()) {
                log("⚠️ Не разобрано ссылок: ${lost.size} — эти серверы потеряны")
                lost.take(5).forEach { log("   $it") }
                if (lost.size > 5) log("   …и ещё ${lost.size - 5}")
            }
            } finally {
                subsLoading.value = false
                if (pickerStatus.value == "обновляю подписки…")
                    pickerStatus.value = "обновить не вышло — подробности во вкладке «Журнал»"
                if (reload || subsReloadQueued) {
                    subsReloadQueued = false
                    loadServers()
                }
                else {
                    if (measureAfter && !pingBusy) repingAll()
                    if (!startedConnected && retryMissing) retryOnConnection()
                }
            }
        }
    }

    private fun toggle() {
        if (connState.intValue != 0) { stopTunnel(); return }
        // ЭКОНОМИЯ БАТАРЕИ УСЫПЛЯЕТ ТУННЕЛЬ. 08–09.11: «3 замера подряд мимо
        // за 1466 с» — телефон спал, сторож почти не просыпался, QUIC-сессия
        // за это время умирала, а утром туннель рвали. Zen только писал об
        // этом в журнал; INCY прямо просит разрешить работу в фоне. Просим и
        // мы — не чаще раза в неделю, подключение от ответа не зависит.
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName) &&
            System.currentTimeMillis() - prefs.batteryAskedAt > 7 * 24 * 3600_000L) {
            prefs.batteryAskedAt = System.currentTimeMillis()
            showBattery.value = true
        }
        // Нажатие человека — новый каскад с чистого листа.
        cascadeTried.clear(); cascadeIdle = 0; pqTriedFor = ""
        toggleConnect(force = false)
    }

    // ---------------------------------------------------------- умный каскад
    //
    //  Что уже пробовали в этом каскаде (адрес:порт) и сколько кругов подряд
    //  сеть сама была мертва. Сбрасывается нажатием и успешным подъёмом.
    private val cascadeTried = mutableSetOf<String>()
    private var cascadeIdle = 0

    // Следующая нода для каскада, когда сеть жива, а выбранная не встаёт.
    //
    //  Порядок: (1) поднималась на ЭТОМ операторе — свежие первыми; (2) жила
    //  недавно где угодно; (3) по свежему пингу. В режиме белых списков —
    //  только аварийные. Уже пробованные в этом каскаде пропускаем, пока
    //  не кончатся все.
    private fun nextCascadeNode(whitelist: Boolean): Int? {
        val wins = prefs.carrierWins(com.zen.blaster.core.NetInfo.carrierKey(this))
        val losses = prefs.carrierLosses(com.zen.blaster.core.NetInfo.carrierKey(this))
        // Оператор гасит сессию данных (почерк PdpGuard) — ровный UDP-поток
        // QUIC-нод виден в соте сильнее всего, поэтому такие ноды ниже.
        // Раньше это было только советом в журнале.
        val pdp = com.zen.blaster.core.PdpGuard.lastVerdict.isNotEmpty()
        val now = System.currentTimeMillis()
        fun pool(skipTried: Boolean) = nodes.withIndex().filter { (_, n) ->
            n.supported() && (!whitelist || n.wlCapable()) &&
                (!skipTried || traitKey(n) !in cascadeTried)
        }
        var cand = pool(true)
        if (cand.isEmpty()) {
            // Обошли всё — начинаем обход заново, но с той же очерёдностью.
            val cur = nodes.getOrNull(selected.intValue)?.let { traitKey(it) }
            cascadeTried.clear(); cur?.let { cascadeTried += it }
            cand = pool(true)
        }
        return cand.sortedWith(
            compareBy<IndexedValue<com.zen.blaster.model.Node>> { if (pdp && it.value.quic()) 1 else 0 }
                // Три провала подряд на этом операторе — в конец очереди,
                // пока не поднимется хоть раз.
                .thenBy { if ((losses[traitKey(it.value)] ?: 0) >= 3) 1 else 0 }
                .thenByDescending { wins[traitKey(it.value)] ?: 0L }
                .thenByDescending { if (now - it.value.lastOkAt < 24 * 3600_000L) it.value.lastOkAt else 0L }
                .thenBy { if (it.value.ping > 0) it.value.ping else Int.MAX_VALUE }
        ).firstOrNull()?.index
    }

    // «пинг» — перемерить задержку до всех серверов, не дёргая подписки.
    private fun repingAll() {
        // Во время подъёма туннеля замер запрещён.
        //
        // Веер из двух сотен коннектов идёт ровно поверх рукопожатия — а на
        // узком канале рукопожатию и так тесно. Так терялись QUIC-ноды: они
        // не успевали встать, потому что мы сами же и забирали у них полосу.
        //
        // Отказ раньше уходил только в журнал, а журнал на другой вкладке:
        // человек жал «пинг», не видел ничего и решал, что кнопка зависла.
        // Теперь замер встаёт в очередь и запускается сам после подъёма.
        if (connState.intValue == 1) {
            if (pingQueued) { toast("Замер уже в очереди — после подключения"); return }
            pingQueued = true
            toast("Идёт подключение — замерю, как только поднимется")
            log("⏳ Идёт подключение — замер отложен до подъёма, он отнимает канал")
            lifecycleScope.launch {
                kotlinx.coroutines.withTimeoutOrNull(90_000) {
                    snapshotFlow { connState.intValue }.first { it != 1 }
                }
                pingQueued = false
                if (connState.intValue != 1) repingAll()
            }
            return
        }
        if (pingBusy) { toast("Замер уже идёт: ${pingDone.intValue} из ${pingTotal.intValue}"); return }
        if (subsLoading.value) { toast("Обновляются подписки — они перемерят сами"); return }
        pingBusy = true
        log("📡 Меряю задержку до серверов…")
        // Ручной замер — тоже замер: следующий сам по себе через полчаса.
        prefs.lastPingAll = System.currentTimeMillis()
        // Какой список мерили. Если за время замера его заменило «обновить»,
        // пересортировывать нельзя: раньше замер в конце записывал поверх
        // свежих подписок СТАРЫЙ список — обновление молча пропадало.
        val snap = nodes.toList()
        // Очерёдность замера: выбранная нода, потом её подписка, потом прочие.
        // На сотовой связи меряем по восемь за раз, и сотня нод — это десятки
        // секунд; первыми должны появиться цифры там, куда человек смотрит.
        val cur = nodes.getOrNull(selected.intValue)
        val order = snap.sortedByDescending {
            (if (it === cur) 2 else 0) + (if (cur != null && it.sub == cur.sub) 1 else 0)
        }
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        pingTotal.intValue = order.size
        pingDone.intValue = 0
        lifecycleScope.launch {
            // Цифры по мере замера. Перерисовка не чаще трёх раз в секунду:
            // дёргать список на каждую из двухсот нод незачем.
            val ticker = launch {
                while (true) {
                    kotlinx.coroutines.delay(300)
                    val d = done.get()
                    if (d != pingDone.intValue) { pingDone.intValue = d; pingTick.intValue++ }
                }
            }
            try {
            val t = System.currentTimeMillis()
            Subscriptions.reping(order,
                gentle = com.zen.blaster.core.NetInfo.snapshot(this@MainActivity).mobile,
                onEach = { done.incrementAndGet() })
            ticker.cancel()
            if (nodes.size != snap.size || nodes.indices.any { nodes[it] !== snap[it] }) {
                pingTick.intValue++
                log("📡 Замер закончен, но список уже обновился — перемерю при следующем замере")
                return@launch
            }
            val alive = nodes.count { it.ping in 1..899 }
            val quic = nodes.count { it.ping < 0 && it.quic() }
            // Глухие уходят в журнал поимённо: по ним потом видно, лежит ли
            // сервер вторую неделю или молчал один раз на плохой связи.
            val deaf = nodes.filter { it.ping < 0 && it.silentTries >= Node.SILENT_LIMIT }
            val revived = nodes.filter { it.ping > 0 && it.pingExact.not() && it.silentTries == 0 }
            // Пересортировка заодно поднимает быстрые наверх.
            val sorted = nodes.sortedWith(compareBy({ it.sub }, { it.badge() },
                { if (it.ping in 1..899) it.ping else 100000 }))
            nodes.clear(); nodes.addAll(sorted)
            restoreSelection()
            prefs.cacheNodes(sorted)
            pingTick.intValue++
            log("📡 Готово за ${System.currentTimeMillis() - t} мс: " +
                "отвечают $alive, молчат $quic, мертвы ${nodes.size - alive - quic}")
            com.zen.blaster.core.Blackbox.note(
                "📡 замер задержки: отвечают $alive из ${nodes.size}" +
                (if (revived.isNotEmpty()) ", по соседнему порту ${revived.size}" else "") +
                (if (deaf.isNotEmpty())
                    ", глухих ${deaf.size}: " + deaf.take(8).joinToString(", ") {
                        "«${it.name}» ${it.addr} (${it.silentTries}-й раз" +
                        (if (it.lastOkAt > 0L) ", но работала" else "") + ")"
                    } else ""))
            } finally { ticker.cancel(); pingBusy = false; pingDone.intValue = -1 }
        }
    }

    // Проверка линии до ноды: мимо туннеля, по ступеням, с hex-дампом в журнал.
    // Сама — после КАЖДОГО «не поднялось», но не чаще раза в 2 минуты на ноду:
    // откат на второе ядро и повтор той же ноды второго разбора не требуют.
    // (Было раз в 10 минут и только когда оба ядра сдались — и на вопрос
    // «почему не открылось» в журнале чаще всего не было ответа.)
    private val lineProbedAt = HashMap<String, Long>()

    private fun probeLine(n: Node, manual: Boolean) {
        val k = traitKey(n)
        val now = System.currentTimeMillis()
        if (lineProbedAt.size > 100) lineProbedAt.entries.removeIf { now - it.value > 10 * 60_000L }
        if (lineProbedAt.size > 100) lineProbedAt.clear()
        if (!manual && now - (lineProbedAt[k] ?: 0L) < 2 * 60_000L) return
        lineProbedAt[k] = now
        if (manual) { probing.value = true; pickerStatus.value = "" }
        log("🩺 Проверка линии до «${n.name}»…")
        // След ядра — сейчас: следующая попытка его обнулит.
        val trail = com.zen.blaster.core.CoreTrail.lines()
        val trailCode = com.zen.blaster.core.CoreTrail.code()
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val r = com.zen.blaster.core.LineProbe.run(n, trail, trailCode)
            com.zen.blaster.core.Blackbox.note("🩺 проверка линии до «${n.name}» ${n.addr}:${n.port} · " +
                com.zen.blaster.core.NetInfo.line(this@MainActivity))
            r.lines.forEach { com.zen.blaster.core.Blackbox.note("   $it") }
            com.zen.blaster.core.Blackbox.note("   ⇒ ${r.verdict}")
            // Режут адрес, порт, имя, TLS или морозят объём — на этом операторе
            // нода «сгорела»: сразу в конец каскада (три провала разом).
            if (r.kind.name in setOf("IP", "PORT", "SNI", "TLS", "VOLUME")) {
                val ck = com.zen.blaster.core.NetInfo.carrierKey(this@MainActivity)
                repeat(3) { prefs.rememberCarrierLoss(ck, traitKey(n), lost = true) }
                com.zen.blaster.core.Blackbox.note("   🔥 «${n.name}» сгорела на этом операторе (${r.kind}) — в конец каскада")
            }
            runOnUiThread {
                r.lines.forEach { log("   $it") }
                log("🩺 ${r.verdict}")
                // На экране — ничего, кроме «проверяю…» на кнопке: и абзац
                // вердикта, и короткий итог только мешали (09.11: «спрячь»,
                // «тоже в журнал»). Весь разбор с байтами — в журнале.
                if (manual) probing.value = false
            }
        }
    }

    // «проверка» — настоящий тест ЧЕРЕЗ поднятый туннель силами самого ядра:
    // не «открыт ли порт», а «доходит ли трафик до заблокированных сайтов».
    private fun probeActive() {
        // Без туннеля «проверка» — это проверка линии до выбранной ноды:
        // где именно умирает трафик (LineProbe). Раньше здесь был отказ.
        if (connState.intValue != 2) {
            nodes.getOrNull(selected.intValue)?.let { probeLine(it, manual = true) }
                ?: toast("Сервер не выбран")
            return
        }
        if (probeBusy) { toast("Проверка уже идёт"); return }
        probeBusy = true; probing.value = true
        pickerStatus.value = "проверяю канал через «${Stats.server.value}»…"
        log("🔎 Проверяю ответ сервера…")
        val awg = engine.intValue == 1
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
            val targets = listOf(
                "Cloudflare" to "http://cp.cloudflare.com/generate_204",
                "Google" to "https://www.gstatic.com/generate_204",
                "YouTube" to "https://www.youtube.com/generate_204"
            )
            val http = probeHttp
            // У Amnezia нет управляющего порта sing-box: раньше проверка
            // спрашивала его и рапортовала «нет ответа» по всем четырём при
            // живом туннеле. Наш собственный трафик Amnezia и так ведёт через
            // туннель — меряем прямым запросом.
            fun viaCore(url: String): Int = try {
                val enc = java.net.URLEncoder.encode(url, "UTF-8")
                val r = com.zen.blaster.core.ClashApi.req("/proxies/proxy/delay?url=$enc&timeout=8000").build()
                val body = http.newCall(r).execute().use { it.body?.string().orEmpty() }
                org.json.JSONObject(body).optInt("delay", -1)
            } catch (t: Throwable) { if (t is java.net.ConnectException) -2 else -1 }
            fun direct(url: String): Int = try {
                val t0 = System.currentTimeMillis()
                http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { it.code }
                (System.currentTimeMillis() - t0).toInt()
            } catch (_: Throwable) { -1 }
            // Все четыре РАЗОМ: по очереди с таймаутами это до 48 секунд,
            // человек успевал решить, что кнопка зависла, и нажать ещё раз.
            // DNS — у DNS самого туннеля (clash_api /dns/query), а не стуком
            // на dns.google: его ТСПУ режет всегда, и там был вечный ✖.
            fun dnsViaCore(): Int = try {
                val t0 = System.currentTimeMillis()
                val r = com.zen.blaster.core.ClashApi.req("/dns/query?name=www.wikipedia.org&type=A").build()
                val body = http.newCall(r).execute().use { it.body?.string().orEmpty() }
                if ((org.json.JSONObject(body).optJSONArray("Answer")?.length() ?: 0) > 0)
                    (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1) else -1
            } catch (t: Throwable) { if (t is java.net.ConnectException) -2 else -1 }
            val res = kotlinx.coroutines.coroutineScope {
                (targets.map { (name, url) ->
                    async { name to (if (awg) direct(url) else viaCore(url)) }
                } + (if (awg) emptyList() else listOf(async { "DNS" to dnsViaCore() }))).map { it.await() }
            }
            runOnUiThread {
                val summary = if (res.all { it.second == -2 }) {
                    log("   ❌ Ядро не отвечает на управляющий порт — переподключитесь")
                    "ядро не отвечает — переподключитесь"
                } else {
                    for ((name, ms) in res) {
                        log(if (ms > 0) "   ✅ $name: $ms мс" else "   ❌ $name: нет ответа")
                        if (name == "Cloudflare" && ms > 0) Stats.feedPing(ms)
                    }
                    res.joinToString(" · ") { (name, ms) -> if (ms > 0) "$name $ms мс" else "$name ✖" }
                }
                pickerStatus.value = "проверка: $summary"
                toast(summary)
                // Что-то не открылось — сразу ответ «почему» по байтам: линия до
                // текущей ноды мимо туннеля, с дампом и следом ядра.
                if (!awg && res.any { it.second <= 0 })
                    (nodes.firstOrNull { keyOf(it) == prefs.connectedKey } ?: nodes.getOrNull(selected.intValue))
                        ?.let { probeLine(it, manual = true) }
            }
            } finally { probeBusy = false; runOnUiThread { probing.value = false } }
        }
    }

    // Обстановка на момент попытки — то, чего через час не восстановит никто.
    //
    // Половина разборов упирается не в «что было в логе», а в «а с какими
    // настройками это было»: с бронёй или без, через ByeDPI или мимо, на
    // Tele2 или на домашнем Wi-Fi. Пишем всё разом и заранее, до первой
    // строчки лога, — потом настройки успеют смениться.
    //
    // Ключей и UUID здесь нет намеренно: журнал уходит наружу, ноду опознаём
    // именем, адресом и подпиской.
    private fun openBlackboxSession(
        n: com.zen.blaster.model.Node?, vpnOn: Boolean, dpiOn: Boolean, forceXray: Boolean?,
        // Фактические значения этой попытки, а не то, что стоит в настройках:
        // на втором круге отката они как раз и отличаются, и записать надо то,
        // с чем реально пошли к серверу.
        chainOn: Boolean, frontOn: Boolean
    ) {
        val engineName = when {
            forceXray == true -> "Xray (откат со второго ядра)"
            forceXray == false -> "sing-box (откат со второго ядра)"
            prefs.tunnelEngine == 1 -> "sing-box (выбрано вручную)"
            prefs.tunnelEngine == 2 -> "Xray (выбрано вручную)"
            else -> "авто"
        }
        val header = mutableListOf(
            "сеть: ${com.zen.blaster.core.NetInfo.line(this)}"
        )
        if (n != null) header.add(
            "нода: «${n.name}» [${n.badge()}] ${n.addr}:${n.port}" +
                (if (n.wl) " · АВАРИЙНАЯ (белый список)" else "") +
                (if (n.sni.isNotEmpty() || n.host.isNotEmpty())
                    " · имя ${n.sni.ifEmpty { n.host }}" else "") +
                (if (n.sub.isNotEmpty()) " · из «${n.sub}»" else "") +
                (if (n.ping in 1..899) " · пинг ${n.ping} мс" else "")
        )
        else header.add("нода: не нужна, поднимаем только DPI-щит")
        header.add("ядро: $engineName · VPN ${if (vpnOn) "вкл" else "выкл"} · " +
            "DPI-щит ${if (dpiOn) "вкл" else "выкл"}" +
            (if (chainOn) " · нода идёт ЧЕРЕЗ DPI-щит"
             else if (dpiOn && prefs.chainVpnViaDpi) " · связка со щитом СНЯТА (откат)" else ""))
        header.add("режимы: броня ${if (prefs.armor) "вкл" else "выкл"} · " +
            "kill switch ${if (prefs.killSwitch) "вкл" else "выкл"} · " +
            "обход РУ ${if (prefs.geoRouting) "вкл (${prefs.splitApps().size} прил.)" else "выкл"} · " +
            "прокси ${if (prefs.proxyMode) "вкл" else "выкл"}")
        val dnsIn = com.zen.blaster.core.DnsChoice.tunnelName(prefs.dnsProvider, prefs.dnsCustom)
        val dnsPre = com.zen.blaster.core.DnsChoice.preName(prefs.dnsProvider, prefs.dnsCustom)
        header.add("DNS: $dnsIn" + (if (dnsIn != dnsPre) " · до туннеля $dnsPre" else "") +
            (if (frontOn) " · подмена имени на ${prefs.whitelistDomain}"
             else if (prefs.whitelistMode) " · подмена имени СНЯТА (откат либо ноде она не годится)"
             else ""))
        // ЧТО ПРОШИВКА ДЕЛАЕТ С НАМИ В ФОНЕ.
        //
        // Телефон оператора — Redmi, а MIUI поверх штатного Doze морозит
        // фоновые приложения целиком, вместе с ядром. Тогда рвётся не сторож,
        // а сама сессия туннеля — и в журнале это неотличимо от отказа ноды.
        // Happ на этот случай прямо просит поставить фону «Без ограничений»;
        // мы хотя бы записываем, в каких условиях работали.
        powerNote()?.let { header.add(it) }
        com.zen.blaster.core.Blackbox.session(
            n?.let { "«${it.name}» [${it.badge()}] ${it.addr}:${it.port}" } ?: "DPI-щит", header)
    }

    // Душит ли нас система в фоне. null — всё в порядке, писать нечего.
    private fun powerNote(): String? = try {
        val pm = getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        val am = getSystemService(android.content.Context.ACTIVITY_SERVICE)
                as android.app.ActivityManager
        val dozed = !pm.isIgnoringBatteryOptimizations(packageName)
        val restricted = android.os.Build.VERSION.SDK_INT >= 28 && am.isBackgroundRestricted
        when {
            restricted -> "ФОН ОГРАНИЧЕН прошивкой — система вправе заморозить ядро в любой момент"
            dozed -> "экономия батареи для нас включена — в глубоком сне туннель может замереть"
            else -> null
        }
    } catch (_: Throwable) { null }

    // ------------------------------------------------- разгон Hysteria2
    //
    //  Заявленные скорости переключают Hysteria2 с BBR на Brutal: ядро держит
    //  темп и не сбавляет его на каждой потере пакета. На нормальном канале
    //  это и есть разница между «еле ползёт» и настоящей скоростью.
    //
    //  Но заявлять надо ПРАВДУ. В настройках стоит 100↓/20↑ и стоит у всех по
    //  умолчанию, а на EDGE реальный канал — сотни килобит. Brutal в этом
    //  случае честно пытается держать сто мегабит: шлёт вслепую, теряет почти
    //  всё, шлёт заново — и топит сам себя. Именно это и значит жалоба
    //  «hysteria-ноды подыхают на H, H+ и E, а в Happ и Karing работают»:
    //  у них Brutal по умолчанию не включён вовсе.
    //
    //  Поэтому: на медленном мобильном канале Brutal не заявляем совсем —
    //  BBR сам нащупает потолок. На обычной сотовой связи заявляем не больше
    //  того, что система намерила. На Wi-Fi и хорошем LTE — как настроено.
    private fun brutal(): Pair<Int, Int> = com.zen.blaster.core.NodeConfig.brutal(this, prefs)

    // forceXray: null — выбрать ядро самим, true/false — поднимать заданным.
    // Второе нужно откату: когда одно ядро не справилось, вторую попытку
    // делаем ЯВНО другим, а не гадаем заново по тем же признакам.
    // noFront: не подменять имя, даже если режим подмены включён. Это второй
    // вид отката — см. сторож в конце функции.
    private fun toggleConnect(force: Boolean, forceXray: Boolean? = null,
                              noFront: Boolean = false, noChain: Boolean = false) {
        if (engine.intValue == 1) { connectAwg(); return }
        if (prefs.tunnelProfile.isNotEmpty() && prefs.vpnEnabled) {
            connectProfile()
            return
        }

        val vpnOn = prefs.vpnEnabled
        val dpiOn = prefs.dpiEnabled
        if (!vpnOn && !dpiOn) { log("❌ Включите VPN или DPI-щит в настройках"); return }

        // Сервер нужен только для VPN-режима; «только DPI» работает без него.
        //
        // Ноду, у которой сервер предъявляет чужое имя, отдаём ядру со снятой
        // проверкой внешнего TLS: иначе она не встанет никогда. Выяснили это
        // на прошлой попытке — по жалобе ядра «certificate is valid for …», —
        // и человеку тогда же объяснили. Здесь просто применяем.
        val n = nodes.getOrNull(selected.intValue)?.let { node ->
            if (traitKey(node) in prefs.certMismatch() && !node.insecure)
                node.copy(insecure = true) else node
        }
        if (vpnOn && n == null) { log("❌ Сервер не выбран"); return }
        // ТОРМОЗ ОТ ШТОРМА ПЕРЕПОДКЛЮЧЕНИЙ (06.12.2026).
        //
        // 02.12 11:05 «Каскад Sweden» — 25 попыток за 14 с, каждая «прервано».
        // ТСПУ за такое наказывает: больше трёх рукопожатий к одному имени
        // подряд — заморозка ~120 с, а смена отпечатка во время заморозки —
        // до 600 с на весь узел (Хабр 1047442, net4people #490). Кто бы ни звал
        // переподключение (откат ядра, подмена имени, выбор ноды, сторож),
        // одна и та же нода не чаще трёх раз за 10 с; дальше пауза растёт
        // 2 → 4 → 8 → … → 30 с.
        if (force && n != null) {
            val key = keyOf(n)
            val now = System.currentTimeMillis()
            if (key != stormKey) { stormKey = key; stormTimes.clear() }
            stormTimes.removeAll { now - it > 10_000L }
            if (stormTimes.size >= 3) {
                stormBackoff = (stormBackoff * 2).coerceIn(2_000L, 30_000L)
                val wait = stormBackoff
                log("🧯 «${n.name}»: ${stormTimes.size} попытки за 10 с — пауза ${wait / 1000} с, " +
                    "чтобы ТСПУ не заморозил узел за шторм рукопожатий")
                com.zen.blaster.core.Blackbox.note("🧯 тормоз шторма: «${n.name}» пауза ${wait / 1000} с")
                stormTimes.clear()
                connState.intValue = 1
                val gen = ++connectAttempt
                lifecycleScope.launch {
                    kotlinx.coroutines.delay(wait)
                    if (gen == connectAttempt && connState.intValue == 1)
                        toggleConnect(force = true, forceXray = forceXray, noFront = noFront, noChain = noChain)
                }
                return
            }
            if (stormTimes.isEmpty() && now - stormLastAt > 60_000L) stormBackoff = 0L
            stormTimes.add(now); stormLastAt = now
        }
        // Подключаем ровно эту ноду — она и есть выбор, и она же в туннеле.
        if (vpnOn && n != null) { prefs.selectedKey = keyOf(n); prefs.connectedKey = keyOf(n) }
        if (vpnOn && n != null && !n.supported()) {
            log("❌ ${n.badge()}: транспорт ${n.transport} не поддерживается ни одним из ядер.")
            connState.intValue = 0
            return
        }

        connState.intValue = 1
        // Данные для уведомления в шторке.
        Stats.server.value = if (vpnOn && n != null) n.name else "DPI-щит"
        Stats.mode.value = when {
            vpnOn && dpiOn -> "VPN + DPI"
            vpnOn -> n?.badge() ?: "VPN"
            else -> "DPI-щит"
        }
        // Транспорты, которые sing-box не умеет (XHTTP, kcp) → поднимаем Xray,
        // а sing-box ходит к нему через локальный SOCKS. Выбор ядра автоматический.
        // Кто поднимает ноду в режиме «Авто».
        //
        // Раньше: только те транспорты, что sing-box вовсе не умеет (XHTTP,
        // kcp). Остальное шло в sing-box — а у него на ClientHello нет ничего,
        // кроме отпечатка uTLS. Обход в такой связке целиком лежал на ByeDPI,
        // и стоило его выключить, как VPN переставал работать. Зависимость,
        // которой быть не должно: это две независимые функции.
        //
        // Теперь при включённой «Броне» ноду, которую умеют оба ядра, отдаём
        // Xray: у него есть нарезка приветствия и шум перед рукопожатием, то
        // есть VPN обходит блокировку САМ, без чужой помощи.
        // Ядро выбираем ПО ВОЗМОЖНОСТЯМ ТРАНСПОРТА, и только по ним.
        //
        // Была попытка переводить на Xray все ноды при включённой «Броне» —
        // чтобы VPN обходил блокировку сам, своей нарезкой приветствия, а не
        // чужим щитом. Замысел верный, исполнение — нет: на живой сети
        // 14.08.2026 это сменило ядро у нод, которые прекрасно работали через
        // sing-box, и перестали работать ВСЕ разом. Менять рабочее ради
        // красивой идеи нельзя, поэтому откат к прежнему правилу.
        // ГОНКА ЯДЕР ВМЕСТО ДОГАДКИ (3.9.9).
        //
        // Здесь жила память «в прошлый раз встала через Xray — сразу им» и
        // урок «соседей по входу». 08.12.2026 она подвела: «ОБХОД № 3»
        // (Hysteria2) висел на Xray «по памяти», а sing-box в этой сети
        // поднимал его сразу. Ноду, которую умеют оба ядра, при ядре «Авто»
        // теперь поднимают оба разом (ZenVpnService.raceCores); память —
        // только кого ждать первым, и своя для каждой сети (Prefs.coreWin).
        val autoXray = vpnOn && n != null && com.zen.blaster.core.NodeConfig.prefersXray(this, prefs, n)
        coreRejected = false
        xrayRealCert = false
        attemptForceXray = forceXray
        val pinned = prefs.tunnelEngine          // 0 авто, 1 sing-box, 2 Xray
        val race = vpnOn && n != null && forceXray == null && pinned == 0 &&
            com.zen.blaster.core.NodeConfig.raceable(this, prefs, n)
        val raceXFirst = race && com.zen.blaster.core.NodeConfig.xrayFirst(this, prefs, n!!)
        attemptRace = race
        if (race) {
            val lesson = prefs.coreWin(com.zen.blaster.core.NetInfo.carrierKey(this), traitKey(n!!))
            log("🏁 «${n.name}» умеют оба ядра — поднимаю sing-box и Xray наперегонки, первым жду " +
                (if (raceXFirst) "Xray" else "sing-box") +
                (if (lesson.isNotEmpty()) " (в этой сети в прошлый раз ответил он)" else ""))
        }
        val viaXray = when {
            race -> true                         // Xray тоже поднимается — за SOCKS «proxy-x»
            forceXray != null -> forceXray && XrayEngine.available(this)  // это откат
            // sing-box выбран руками, а транспорт ему не по силам (XHTTP, …):
            // 21.11 на Tele2 «Обход-6» с XHTTP так упала 10 раз за 3 с
            // («unknown transport type: xhttp») — ядро падало, каскад повторял.
            // Такой ноде — Xray, ручной выбор действует на остальные.
            pinned == 1 -> n != null && XrayEngine.handles(n) && XrayEngine.available(this)
            pinned == 2 -> XrayEngine.available(this)
            else -> autoXray
        }
        // Выбранное руками ядро может просто не уметь эту ноду. Молчать об
        // этом нельзя: со стороны будет «нода не поднимается», и человек
        // пойдёт менять сервер вместо того, чтобы вернуть «Авто».
        if (pinned == 1 && n != null && viaXray)
            log("⚠️ Выбран sing-box, но транспорт ${n.transport.uppercase()} умеет только Xray — " +
                "эту ноду веду через Xray, остальные — через sing-box, как выбрано")
        else if (pinned == 1 && n != null && XrayEngine.handles(n))
            log("⚠️ Выбран sing-box, но транспорт ${n.transport.uppercase()} умеет только Xray, а Xray недоступен — " +
                "не поднимется. Верните «Авто».")
        if (pinned == 2 && !XrayEngine.available(this))
            log("⚠️ Выбран Xray, но его бинарник недоступен — иду через sing-box")
        prefs.applyTuning()     // переключатели настроек — в ядра, до сборки конфига
        com.zen.blaster.core.LightHello.pqNow = n != null && (n.pbk.isNotEmpty() || n.raw.isNotEmpty()) &&
            (n.pqv.isNotEmpty() || traitKey(n) in prefs.pqNodes() || n.sub in prefs.pqSubs() || pqAttemptFor == keyOf(n))
        if (com.zen.blaster.core.LightHello.pqNow) log(if (pqAttemptFor == keyOf(n!!)) "🔑 Пробую ту же ноду с полным Chrome (X25519MLKEM768)"
            else "🔑 Сервер «${n.name}» требует постквантовое приветствие (REALITY ≥ 26.9) — полный Chrome с X25519MLKEM768")
        // В гонке форма — под того, кого ждём первым; взял другой — служба
        // снимет сеанс без награды (Shaper.drop).
        if (n != null) tuneForConnect(n, if (race) raceXFirst else viaXray)   // шейпер: форма пакетов — не ноды
        // Разбор ошибок ядра (CoreAutopsy) узнаёт адрес ноды и шлёт ей её же имя.
        if (n != null) { com.zen.blaster.core.CoreAutopsy.nodeHost = n.addr
            com.zen.blaster.core.CoreAutopsy.nodeSniName = n.sni.ifEmpty { n.host } }
        val fp = if (prefs.armor) ConfigBuilder.pickFingerprint() else ""
        // Режим белых списков: прикрываемся разрешённым доменом.
        // У аварийной ноды прикрытие включается САМО: она для того и заведена,
        // держать ради неё ещё и глобальный переключатель — лишний шаг в момент,
        // когда всё уже горит.
        // Нода, которая УЖЕ маскируется под разрешённый домен, — лучший случай:
        // её нельзя отличить от похода на VK в принципе. Такую не трогаем вовсе.
        // Подменяем имя ТОЛЬКО по явной галке.
        //
        // Раньше это включалось само на всей аварийной группе — и ломало ноды,
        // которые и без того настроены правильно: чужое имя в SNI сервер
        // попросту не обслуживает, и туннель молча не отвечал. Подмена работает
        // лишь там, где сервер согласен на любое имя; это редкость и требует
        // осознанного решения, а не режима по умолчанию.
        val front = when {
            n?.whitelistNative() == true -> ""      // уже маскируется, трогать нечего
            // АВАРИЙНЫМ НОДАМ ИМЯ НЕ ПОДМЕНЯЕМ. НИКОГДА.
            //
            // Они уже настроены провайдером под обход: живут за российским CDN
            // и ходят на СВОЙ домен, под который выписан сертификат. Подмена
            // на наш «разрешённый» домен ломает их наглухо — Xray идёт на
            // sun9-1.userapi.com, получает сертификат VK и падает с
            // «peer cert is invalid». Именно это и уронило разом все три
            // обходные ноды 14.08.2026.
            //
            // Наш список прикрытия (VK, Яндекс) — для нод, у которых своего
            // прикрытия НЕТ. У аварийных оно есть, и оно лучше нашего.
            n?.wlLike() == true -> ""
            // Вторая попытка после отказа: идём к серверу с его собственным
            // именем. Подмена работает только там, где сервер согласен на
            // любое имя, а это редкость — см. сторож ниже.
            noFront -> ""
            // Эта нода уже показала, что подмена ей вредит. Не наступаем
            // второй раз: сервер ходит на своё имя и наше отвергает.
            n != null && traitKey(n) in prefs.frontHostile() -> ""
            prefs.whitelistMode -> prefs.whitelistDomain.trim()
            else -> ""
        }
        // Попытка с подменой имени: по ней сторож ядра (log) ловит «peer cert is invalid».
        frontTry = if (front.isNotEmpty() && n != null) Triple(keyOf(n), traitKey(n), connectAttempt + 1) else null
        // Пускать ли ноду через ByeDPI. Это две независимые функции, и связка
        // помогает не всем: ByeDPI режет приветствие на куски, а часть серверов
        // (и почти всё, что стоит за CDN) на такое приветствие просто не
        // отвечает. Поэтому при отказе пробуем ещё раз напрямую — см. сторож.
        val chainOn = prefs.chainVpnViaDpi && dpiOn && !noChain &&
            // Эта нода уже показала, что через щит не встаёт.
            !(n != null && traitKey(n) in prefs.chainHostile())
        // Запись в журнал открываем здесь: теперь известны ВСЕ решения этой
        // попытки — ядро, подмена имени, связка со щитом.
        openBlackboxSession(n, vpnOn, dpiOn, forceXray, chainOn, front.isNotEmpty())
        when {
            n?.whitelistNative() == true ->
                log("⚪ Нода уже маскируется под ${n.sni.ifEmpty { n.host }} — беру как есть")
            n?.wlLike() == true && front.isEmpty() ->
                log(if (n.wl) "⚪ Аварийная нода: консервативный профиль, имя не подменяю"
                    else "⚪ Белосписочная нода: имя разрешённое — не подменяю и не режу приветствие")
            front.isEmpty() -> {}
            n?.frontable() != true ->
                log("⚠️ ${n?.badge()}: имя подменить нельзя (Reality или без TLS) — иду как есть")
            else -> log("⚪ Подменяю имя на $front — сработает, если сервер принимает любое")
        }
        pendingXray = if (viaXray) {
            val bait = com.zen.blaster.core.AwgBait.fromProfiles(prefs.awgProfiles())
            if (n!!.raw.isNotEmpty())
                log("⚖ Группа провайдера целиком: ${com.zen.blaster.core.XrayEngine.groupSize(n)} серверов " +
                    "с балансировщиком → ядро Xray: зависнет один — Xray сам уйдёт на другой (как у INCY)")
            else if (n.type == "Hysteria2" && !race)
                log("🧩 Hysteria2 → ядро Xray" + (if (prefs.armor && !n.wl)
                    " · шум перед рукопожатием как у Amnezia" +
                        (if (bait.isNotEmpty()) " (приманки I1–I5 из AWG-профиля: ${bait.size})" else "")
                    else ""))
            else if (!race) log("🧩 Транспорт ${n.transport.uppercase()} → ядро Xray")
            // Аварийную ноду через ByeDPI не пускаем: он корёжит то самое
            // приветствие, которое мы делаем похожим на обычный поход на сайт.
            // На стороне sing-box это уже так — приводим Xray к тому же.
            XrayEngine.buildConfig(n, prefs.armor, fp,
                viaDpi = chainOn && !n.wlLike(), frontDomain = front, bait = bait).also { o ->
                    // Форма от шейпера (tuneForConnect) — поверх собранного.
                    com.zen.blaster.core.Shaper.live?.let { l -> com.zen.blaster.core.Shaper.applyXray(o, l.shape, l.space) }
                }.toString()
        } else null

        val proxyMode = prefs.proxyMode
        if (proxyMode) Stats.mode.value = "Прокси 127.0.0.1:${Prefs.PROXY_PORT}"
        // ИИ-выход: запасные ноды для Gemini — в конфиг заранее, включит служба
        // по замеру (см. ConfigBuilder.AI_GOOGLE).
        val aiExitNodes = if (vpnOn) com.zen.blaster.core.NodeConfig.aiExits(this, prefs, n) else emptyList()
        if (aiExitNodes.isNotEmpty()) log("🤖 ИИ-выход наготове: " + aiExitNodes.joinToString(", ") { a ->
            "«${a.name}» (Google видит ${prefs.googleExit(traitKey(a))?.v4?.ifEmpty { "?" } ?: "резерв"})" } +
            " — включу, если для Google выход «${n?.name}» окажется в России или другой стране без Gemini")
        val apps = AppRouting.from(prefs)
        val config = ConfigBuilder.build(
            n, prefs.geoRouting, prefs.ipv6, vpnOn, dpiOn, prefs.geoDir(), prefs.armor, viaXray,
            proxyMode, front,
            hyDown = brutal().first,
            hyUp = brutal().second,
            slowLink = com.zen.blaster.core.NetInfo.slowMobile(this),
            bypassApps = apps.bypass, includeApps = apps.include,
            lanProxy = prefs.lanProxy, lanUser = prefs.lanUser,
            // Раздача на 0.0.0.0 без пароля — открытый прокси для всей сети (спецификация, п. 2.2).
            lanPass = if (prefs.lanProxy) prefs.ensureLanPass() else prefs.lanPass,
            localProxy = prefs.tunnelMode == "tun_proxy", localUser = prefs.localUser,
            localPass = if (prefs.localAuth) prefs.localPass else "",
            dohUrl = prefs.dnsUrl(), directDohUrl = prefs.preDnsUrl(), chainViaDpi = chainOn,
            race = race, xrayFirst = raceXFirst,
            aiExits = aiExitNodes,
            aiPqKeys = com.zen.blaster.core.NodeConfig.aiPqKeys(prefs, aiExitNodes)
        ).toString()
        // Hysteria2 через Xray: заявленных скоростей Xray не берёт (у него свой
        // контроль перегрузки), отпечатка TLS у QUIC нет — и в журнале этого
        // не пишем. Было «Brutal 6↓ / 1↑» и «отпечаток chrome, padding, xudp»
        // при подъёме через Xray — неправда (07.11, Bypass-hy2-AT).
        // В гонке журнал говорит о том ядре, которое ждём первым.
        val shownXray = if (race) raceXFirst else viaXray
        val hyViaXray = n?.type == "Hysteria2" && shownXray
        if (n?.type == "Hysteria2" && !hyViaXray) {
            val (bd, bu) = brutal()
            if (bd > 0) log("⚡ Hysteria2 в режиме Brutal: $bd↓ / $bu↑ Мбит/с")
            else log(if (prefs.antiMl) "🌊 Hysteria2 на BBR — маскировка от ИИ: без ровного темпа Brutal, поток дышит как обычная загрузка"
                     else "🌊 Hysteria2 на BBR — сам найдёт потолок канала (оценка сотовой ненадёжна, Brutal зажал бы скорость)")
        }
        // У группы провайдера конфиг его — нашей брони там нет, и врать о ней незачем.
        // Журнал называет то, что реально уходит в провод: отпечаток (edge —
        // приветствие в один пакет) и нарезку приветствия у Xray (выход frag).
        val shownFp = if (shownXray) com.zen.blaster.core.XrayEngine.xrayFp(fp, n?.pbk?.isNotEmpty() == true) else ConfigBuilder.lastFingerprint
        val heavyShown = n?.pbk?.isNotEmpty() == true && shownFp in ConfigBuilder.HEAVY_FP
        if (prefs.armor) log(
            if (hyViaXray) "🛡 Броня: шум перед рукопожатием (как у Amnezia)" + (if (prefs.ipv6) ", IPv6 вкл" else ", IPv6 off")
            else if (n?.raw?.isNotEmpty() == true && n?.wlLike() != true) "🛡 Броня группы: отпечаток → ${com.zen.blaster.core.XrayEngine.LIGHT_FP} (Chrome 120 без постквантового ключа)" + (if (prefs.fragOn) ", нарезка приветствия по 100–200 Б" else "")
            else if (n?.raw?.isNotEmpty() == true) "🛡 Белосписочная группа — конфиг провайдера как есть, приветствие целиком"
            else "🛡 Броня: отпечаток $shownFp" +
                (if (shownXray && dpiOn && prefs.chainVpnViaDpi) ", через DPI-щит"
                 else if (shownXray && heavyShown && prefs.fragOn) ", нарезка приветствия по 100–200 Б"
                 else if (shownXray && prefs.antiMl && n?.pbk?.isNotEmpty() == true) ", Reality целым приветствием (маскировка от ИИ)"
                 else if (shownXray && n?.wlLike() != true && prefs.fragOn) ", нарезка приветствия по 100–200 Б"
                 else if (shownXray && n?.wlLike() == true) ", приветствие целиком (имя разрешённое)" else "") +
                (if (shownXray && prefs.muxOn && n?.flow.isNullOrEmpty() && n?.transport?.lowercase() !in setOf("xhttp", "splithttp")) ", mux" else "") +
                (if (prefs.antiMl) ", keepalive вразнобой" else "") +
                (if (prefs.ipv6) ", IPv6 вкл" else ", IPv6 off") + (if (prefs.blockQuic && n?.quic() != true) ", QUIC → TCP" else "") +
                if (dpiOn) ", фрагментация TLS (DPI-щит)" else "")
        // В режиме прокси системный VPN не поднимается — согласие не нужно.
        val prep = if (proxyMode) null else VpnService.prepare(this)
        if (prep != null) { pendingConfig = config; askVpn(prep) }
        else startTunnel(config)

        // Откат на второе ядро — в ОБЕ стороны.
        //
        // Нода, которую умеют оба ядра, не обязана подняться у обоих: они
        // расходятся в мелочах TLS-приветствия, и сервер бывает согласен
        // ровно с одним. Раньше отказ выбранного ядра выглядел как «нода
        // мёртвая», хотя вторым она поднималась без вопросов.
        //
        // Пробуем один раз и молча: forceXray != null означает, что это уже
        // и есть вторая попытка — по кругу не ходим.
        // Сторож подключения: откат на второе ядро и разбор, почему не вышло.
        if (vpnOn && n != null) {
            // В гонке второе ядро уже было — оно поднималось вместе с первым.
            val canFallback = !race && forceXray == null && pinned == 0 &&
                XrayEngine.bothPossible(n) && XrayEngine.available(this)
            val gen = ++connectAttempt
            ZenVpnService.failStop = false     // флаг прошлой попытки этой не касается
            // СКОЛЬКО ЖДАТЬ, ПРЕЖДЕ ЧЕМ РЕШИТЬ, ЧТО НЕ ВЫШЛО.
            //
            // Раньше стояло 18 секунд на всё подряд — и это убивало ровно те
            // ноды, ради которых всё затевалось. Обходные ноды (XHTTP через
            // CDN, «Обход LTE» у Capybara) поднимаются медленно по своей
            // природе: сессия через CDN плюс шум перед рукопожатием. Сам
            // провайдер честно пишет в подписке: «АВТО ОБХОД подключается за
            // 15-30 секунд». Мы обрывали такую ноду на 18-й секунде и
            // начинали заново — то есть не давали подняться вообще никогда.
            //
            // Поэтому ждём по типу транспорта, а не одинаково.
            //
            // И растягиваем по каналу. Двадцать секунд — это про домашний
            // Wi-Fi; на сотовой связи столько уходит на одно рукопожатие
            // QUIC с полной цепочкой сертификатов, а на узком канале и того
            // больше. За день живых тестов «не поднялось за 20 с» набралось
            // тринадцать штук — и это не ноды не поднимались, это мы не
            // дожидались.
            val pat = com.zen.blaster.core.NetInfo.patience(this@MainActivity)
            val waitMs = when {
                n.transport.lowercase() in setOf("xhttp", "splithttp") -> 45_000L
                n.wl -> 40_000L          // аварийные — тоже через прикрытие
                else -> 20_000L
            } * (if (pat > 2) 2 else 1)  // на заведомо медленном канале — вдвое
            lifecycleScope.launch {
                // Ждём таймаут, но просыпаемся раньше, если sing-box получил от
                // сервера отказ Reality: этот сервер его не пустит, сколько ни
                // жди, — а Xray с теми же ключами проходит за доли секунды.
                var waited = 0L
                // Пока ищется адрес ноды, отсчёт стоит: в журнале 20.10 поиск
                // съел 10.6 с из 20, ядру осталось девять, и рабочую ноду
                // записали в «не отозвался». Пауза — не больше 12 с.
                var paused = 0L
                val pqEligible = (n.pbk.isNotEmpty() || n.raw.isNotEmpty()) &&
                    !com.zen.blaster.core.LightHello.pqNow && pqTriedFor != keyOf(n)
                // В гонке рано сдаёмся, если отказали ОБА ядра — либо если нода
                // шла с лёгким (не-PQ) приветствием и хотя бы одно ядро уже
                // получило отказ REALITY: тогда сразу перезапускаем с полным Chrome.
                val doomed = {
                    if (pqEligible && (coreRejected || xrayRealCert)) true
                    else if (race) coreRejected && xrayRealCert
                    else (coreRejected && canFallback && !viaXray) || (xrayRealCert && viaXray)
                }
                // Окно согласия VPN (первое подключение) — отсчёт стоит, до 5 мин.
                // 09.12.2026 эмулятор: пока окно висело, сторож дважды записал «не
                // поднялось ни через sing-box, ни через Xray» и начал заново.
                var asking = 0L
                while (waited < waitMs && !doomed()) {
                    kotlinx.coroutines.delay(250)
                    if (gen != connectAttempt || connState.intValue == 2) break
                    // Служба уже сдалась на этой попытке — ждать нечего.
                    if (ZenVpnService.failStop && !ZenVpnService.running) break
                    if (vpnAsking && asking < 300_000L) { asking += 250; continue }
                    if (com.zen.blaster.core.Resolver.busy() && paused < 12_000L) paused += 250
                    else waited += 250
                }
                // КАНАЛ УЖЕ ЖИВОЙ — ДАЁМ ПРОВЕРКАМ ДОЙТИ.
                //
                // 18.10.2026 «Белые списки #1» через sing-box: канал живой на
                // 3-й секунде, YouTube ответил на 10-й, а проверка DNS через
                // туннель не уложилась в окно — и на 20-й таймер объявил
                // «sing-box не поднял ноду» и порвал рабочий туннель ради
                // Xray. Замер через ядро уже прошёл — значит, ждём исхода
                // остальных проверок, ещё до 25 секунд.
                var extra = 0L
                while (gen == connectAttempt && connState.intValue != 2 &&
                       ZenVpnService.channelProven && extra < 25_000L) {
                    kotlinx.coroutines.delay(250); extra += 250
                }
                if (gen != connectAttempt) return@launch      // уже другое подключение
                if (connState.intValue == 2) return@launch    // поднялось, всё хорошо
                val rejected = coreRejected && canFallback && !viaXray
                // КЛЮЧИ REALITY НЕ СХОДЯТСЯ — ПЕРЕСАДКИ НЕ ПОМОГУТ.
                //
                // 28.11 «ОБХОД № 11» (Пантера): Xray 9 с и 206 строк «REALITY:
                // received real certificate», потом sing-box — «reality
                // verification failed» на тех же ключах. Ни второе ядро, ни
                // встроенное вместо модуля, ни повтор без ByeDPI ключей не
                // исправят — сразу дальше, как если бы второго ядра не было.
                val deadKeys = if (race) xrayRealCert && coreRejected else xrayRealCert && viaXray
                // НУЛЕВОЙ ОТКАТ — ПОСТКВАНТОВОЕ ПРИВЕТСТВИЕ (07.12.2026).
                //
                // «Настоящий сертификат» / «reality verification failed» бывают не
                // только от сменившихся ключей: сервер REALITY с версии 08.09.2026
                // (Xray ≥ 26.9) не узнаёт приветствие без X25519MLKEM768 — а оба наших
                // лёгких (hellochrome_120, edge) без него. «ОБХОД № 11» 28.11 — ровно
                // такой случай. Та же нода с полным Chrome различит: встала — запомним.
                val pqTry = (deadKeys || coreRejected || xrayRealCert) && !com.zen.blaster.core.LightHello.pqNow &&
                    (n.pbk.isNotEmpty() || n.raw.isNotEmpty()) && pqTriedFor != keyOf(n)
                if (pqTry) {
                    log("🔑 Сервер REALITY не узнал лёгкое приветствие — новые серверы (Xray ≥ 26.9) требуют " +
                        "постквантовый ключ. Та же нода, полный Chrome")
                    com.zen.blaster.core.Blackbox.outcome(false,
                        "сервер REALITY подставил настоящий сайт на лёгкое приветствие — повторяю ту же ноду с постквантовым")
                    stopTunnel()
                    kotlinx.coroutines.delay(900)
                    connState.intValue = 1
                    pqAttemptFor = keyOf(n); pqTriedFor = keyOf(n)
                    toggleConnect(force = true, forceXray = forceXray,
                        noFront = noFront, noChain = noChain)
                    return@launch
                }
                if (pqAttemptFor == keyOf(n)) pqAttemptFor = ""
                if (rejected) log("⚡ Сервер не пустил sing-box (Reality) — сразу пробую Xray")
                if (deadKeys) log("⚡ Сервер ответил Xray настоящим сертификатом, а не Reality: ключи этой ноды " +
                    "не сходятся (сменились у провайдера или соединение увели) — второе ядро с теми же ключами не пробую")

                // ПЕРВЫЙ ОТКАТ — СНЯТЬ ПОДМЕНУ ИМЕНИ.
                //
                // Подмена помогает ровно в одном случае: сервер согласен
                // обслуживать любое имя. Таких мало. У всех остальных чужое
                // имя в приветствии ломает рукопожатие наглухо: сервер либо
                // не отдаёт нужный сертификат, либо просто не отвечает — а со
                // стороны это выглядит как «сервер сдох». Именно так глобально
                // включённый режим белых списков положил разом десятки живых
                // нод: TCP до них доходил за 50 мс, сеть пропускала всё, а
                // туннель не вставал ни одним ядром.
                //
                // Поэтому первым делом пробуем то же самое, но с родным именем
                // сервера, и только потом идём менять ядро.
                if (!rejected && !deadKeys && front.isNotEmpty() && n.frontable()) {
                    log("⚠️ Серверу, похоже, не нравится подменённое имя — пробую с его собственным")
                    com.zen.blaster.core.Blackbox.outcome(false,
                        "не поднялось за ${waitMs / 1000} с с подменой имени на $front — " +
                        "повторяю без подмены")
                    stopTunnel()
                    kotlinx.coroutines.delay(900)
                    connState.intValue = 1
                    frontFailedFor = keyOf(n)
                    toggleConnect(force = true, forceXray = forceXray,
                        noFront = true, noChain = noChain)
                } else if (!rejected && !deadKeys && chainOn && !n.wl && n.type != "Hysteria2" && n.type != "TUIC") {
                    // ВТОРОЙ ОТКАТ — УБРАТЬ ByeDPI ИЗ ЦЕПОЧКИ.
                    //
                    // Щит и VPN — две независимые функции, и сцепка их в одну
                    // трубу помогает не всегда: ByeDPI нарезает приветствие, а
                    // серверы за CDN и часть панелей на такое не отвечают
                    // вовсе. Симптом обманчив — «не поднимается ни одна нода»,
                    // хотя каждая из них прекрасно встаёт напрямую. Сам щит
                    // при этом остаётся включённым и продолжает работать для
                    // обычного трафика: мы убираем не его, а только связку.
                    log("⚠️ Через щит нода не встала — пробую напрямую (щит остаётся включённым)")
                    com.zen.blaster.core.Blackbox.outcome(false,
                        "не поднялось за ${waitMs / 1000} с в связке со щитом — " +
                        "повторяю без связки")
                    stopTunnel()
                    kotlinx.coroutines.delay(900)
                    connState.intValue = 1
                    chainFailedFor = keyOf(n)
                    toggleConnect(force = true, forceXray = forceXray,
                        noFront = noFront, noChain = true)
                } else if (!deadKeys && viaXray && com.zen.blaster.core.XrayEngine.moduleInUse && moduleFailedFor != keyOf(n)) {
                    // ОТКАТ МОДУЛЯ XRAY НА ВСТРОЕННОЕ ЯДРО.
                    //
                    // Новое ядро ставится модулем (26.10.31 — строже к нодам без
                    // TLS). Нода на нём не встала — та же нода сначала на
                    // встроенном, проверенном ядре, и только потом дальше по
                    // каскаду. Встанет там — модулю засчитывается провал, и
                    // после трёх таких он снимается сам (CoreModules.report).
                    moduleFailedFor = keyOf(n)
                    val mv = com.zen.blaster.core.CoreModules.active(this@MainActivity,
                        com.zen.blaster.core.CoreModules.XRAY)?.version ?: "?"
                    log("↩ Модуль Xray $mv не поднял ноду — пробую встроенное ядро")
                    com.zen.blaster.core.Blackbox.outcome(false,
                        "модуль Xray $mv не поднял ноду за ${waitMs / 1000} с — пробую встроенное ядро")
                    probeLine(n, manual = false)          // разбор по байтам — пока след ядра свежий
                    com.zen.blaster.core.XrayEngine.builtinNext = true
                    stopTunnel()
                    kotlinx.coroutines.delay(900)
                    connState.intValue = 1
                    toggleConnect(force = true, forceXray = true, noFront = noFront, noChain = noChain)
                } else if (canFallback && ZenVpnService.channelProven && !rejected) {
                    // КАНАЛ ЧЕРЕЗ НОДУ ЖИВ — ВТОРОЕ ЯДРО НЕ ПОМОЖЕТ.
                    //
                    // Журнал 31.10, «Белые списки #3» (Sirius): Xray поднял
                    // туннель (прогрев 204 за 320 мс, «канал живой»), но
                    // YouTube через ноду не ответил — сломан выход сервера, а
                    // не ядро. Мы всё равно пересаживались на sing-box (его
                    // сервер вообще не пустил: reality verification failed) и
                    // теряли ещё полминуты. Сразу к другой ноде.
                    log("↪ Канал через ноду есть, но сайты через неё не открываются — дело в выходе сервера, беру другую ноду")
                    com.zen.blaster.core.Blackbox.outcome(false,
                        "канал через ноду живой, но сайты не отвечают — выход сервера; второе ядро не пробую")
                    prefs.rememberCarrierLoss(com.zen.blaster.core.NetInfo.carrierKey(this@MainActivity), traitKey(n), lost = true)
                    sniffRegime()
                } else if (canFallback && !deadKeys) {
                    val other = !viaXray
                    log("↔ ${if (viaXray) "Xray" else "sing-box"} не поднял ноду — пробую " +
                        (if (other) "Xray" else "sing-box"))
                    // Записываем исход ДО stopTunnel: иначе остановка закроет
                    // сеанс как «прервано» и в журнале пропадёт причина отката.
                    com.zen.blaster.core.Blackbox.outcome(false,
                        if (rejected) "sing-box: сервер отказал в рукопожатии Reality — перехожу на Xray"
                        else "${if (viaXray) "Xray" else "sing-box"} не отозвался за " +
                        "${waitMs / 1000} с — перехожу на второе ядро")
                    probeLine(n, manual = false)          // разбор по байтам — пока след ядра свежий
                    stopTunnel()
                    kotlinx.coroutines.delay(900)
                    connState.intValue = 1
                    toggleConnect(force = true, forceXray = other,
                        noFront = noFront, noChain = noChain)
                } else {
                    // Второе ядро уже пробовали (или пробовать нечем) — значит
                    // дело может быть не в ноде. Спрашиваем саму сеть.
                    com.zen.blaster.core.Blackbox.outcome(false,
                        if (deadKeys) "Reality: сервер отдал настоящий сертификат — ключи ноды не сходятся, второе ядро не пробую"
                        else if (race) "не поднялось за ${waitMs / 1000} с ни через sing-box, ни через Xray (гонка ядер)"
                        else "не поднялось за ${waitMs / 1000} с, второго ядра для этой ноды нет")
                    prefs.rememberCarrierLoss(com.zen.blaster.core.NetInfo.carrierKey(this@MainActivity), traitKey(n), lost = true)
                    sniffRegime()
                    // И где именно гибнет трафик до этой ноды — по фактам.
                    probeLine(n, manual = false)
                }
            }
        }
    }

    private fun scheduleReconnect(delayMs: Long = 900L, noFront: Boolean = false, awg: Boolean = false) {
        reconnectJob?.cancel()
        val gen = ++connectAttempt
        connState.intValue = 1
        reconnectJob = lifecycleScope.launch {
            delay(delayMs)
            if (gen != connectAttempt) return@launch
            connState.intValue = 1
            if (awg) connectAwg()
            else toggleConnect(force = true, noFront = noFront)
        }
    }

    private fun applyDns(sel: Int, custom: String) {
        prefs.dnsProvider = sel
        prefs.dnsCustom = custom
        com.zen.blaster.core.Resolver.preferred = prefs.preDnsUrl()
        // Показываем оба: они теперь могут отличаться, и человек должен
        // видеть, чем именно разрешается адрес ноды, а чем — сайты.
        val inTun = com.zen.blaster.core.DnsChoice.tunnelName(sel, custom)
        val preTun = com.zen.blaster.core.DnsChoice.preName(sel, custom)
        log(if (inTun == preTun) "🌐 Резолвер: $inTun"
            else "🌐 Резолвер: в туннеле $inTun · до туннеля $preTun")
        if (connState.intValue != 0) {
            log("🔄 Смена DNS — переподключаюсь…")
            stopTunnel()
            scheduleReconnect(900L)
        }
    }

    // Кто из резолверов сегодня жив. Меряем реальным DNS-запросом, а не
    // пингом: пинг может проходить там, где DoH уже прикрыт.
    private fun checkDns() {
        lifecycleScope.launch {
            log("🌐 Проверяю резолверы…")
            val all = com.zen.blaster.core.DnsChoice.LIST.map { it.name to it.url } +
                (if (prefs.dnsCustom.isNotBlank()) listOf("свой" to prefs.dnsCustom) else emptyList())
            for ((name, url) in all) {
                val ms = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    val ok = runCatching {
                        com.zen.blaster.core.Resolver.probe(url)
                    }.getOrDefault(false)
                    if (ok) System.currentTimeMillis() - t else -1L
                }
                log(if (ms >= 0) "   ✔ $name — $ms мс" else "   ✖ $name — не отвечает")
            }
        }
    }

    // Разбор: сегодня вообще можно наружу или включили белые списки?
    //
    // Вопрос не праздный. В такой день не поднимается НИ ОДНА обычная нода, и
    // человек уходит менять серверы по кругу, хотя менять надо не сервер, а
    // способ. Не гадаем по симптомам — стучимся напрямую в разрешённые адреса
    // и в заграничные и смотрим, что открылось.
    private fun sniffRegime() {
        val gen = connectAttempt
        lifecycleScope.launch {
            log("🔎 Проверяю, что сегодня пропускает сеть…")
            val v = runCatching { com.zen.blaster.core.WhitelistSniff.probe() }.getOrNull()
            if (v == null) { log("… проверку сети выполнить не удалось"); return@launch }
            val wl = nodes.filter { it.wlCapable() }
            // Вердикт кладём в журнал отдельной строкой и всегда, даже когда
            // человеку показывать нечего: «в тот вечер сеть пропускала всё» —
            // это ответ на вопрос, виновата нода или оператор.
            com.zen.blaster.core.Blackbox.note(
                "🧾 опрос сети: разрешённые ${v.allowedOk}/3, заграничные ${v.neutralOk}/3 → " +
                v.verdictText() + " · " + com.zen.blaster.core.NetInfo.line(this@MainActivity))
            val lines = com.zen.blaster.core.WhitelistSniff.explain(
                v, wl.size, wl.count { it.frontable() || !it.wl }, wl.take(3).map { it.name })
            if (lines.isEmpty()) {
                log("   Сеть пропускает и разрешённое, и заграничное " +
                    "(${v.allowedOk}/${v.neutralOk}) — дело в самой ноде, попробуйте другую.")
            } else lines.forEach { log(it) }

            // ПЕРЕБОР НЕ КОНЧАЕТСЯ, ПОКА ЧЕЛОВЕК НЕ СКАЗАЛ «ХВАТИТ».
            //
            // Опрос сети был последним шагом каскада: дальше клиент просто
            // замолкал, и человек оставался с закрытым трафиком и без связи,
            // гадая, чего ждать. Ждать было нечего — никто больше не пробовал.
            // Теперь после паузы заходим на новый круг: сеть за это время
            // могла отпустить, оператор — снять глушение, сервер — вернуться.
            //
            // Раньше каждый новый круг брал ТУ ЖЕ ноду через 8 секунд — и так
            // по 38 кругов за день (14.10.2026), пока рядом стояла нода, которая
            // на этом же операторе поднималась. Теперь круг зависит от вердикта:
            //  • сети нет / рывками — нода ни при чём: не перебираем, а ждём
            //    с растущей паузой и встряхиваем радио (приём из keepmts.sh);
            //  • сеть живая — переходим на следующую ноду, сначала на те, что
            //    поднимались на этом операторе.
            if (connState.intValue != 0) {
                nodes.getOrNull(selected.intValue)?.let { cascadeTried += traitKey(it) }
                if (v.noNetwork || v.spotty) {
                    cascadeIdle++
                    val pause = (8_000L shl cascadeIdle.coerceAtMost(3)).coerceAtMost(60_000L)
                    log("↻ Сеть сама не держит — жду ${pause / 1000} с и пробую снова (остановить — кнопкой).")
                    com.zen.blaster.core.RadioKick.kick(this@MainActivity, "сеть молчит") { m -> runOnUiThread { log(m) } }
                    com.zen.blaster.core.Blackbox.note("↻ каскад: сеть не держит, пауза ${pause / 1000} с")
                    kotlinx.coroutines.delay(pause)
                } else if (!prefs.autoSwitchNode && !(v.whitelist && wl.isNotEmpty() &&
                        nodes.getOrNull(selected.intValue)?.wlCapable() != true)) {
                    // Белые списки — исключение из «куда просили»: обычная нода
                    // за границей в такой день не встанет ни с какой попытки
                    // (11.11.2026: 106 попыток «ОБХОД № 3» за утро). Туда, где
                    // есть шанс, — к белосписочной; сама нода в списке остаётся.
                    // Куда просили: та же нода, ядра она уже пробовала; ждём и
                    // повторяем, как INCY. На другую — только если включено.
                    cascadeIdle++
                    val pause = (8_000L shl cascadeIdle.coerceAtMost(2)).coerceAtMost(30_000L)
                    log("↻ «${nodes.getOrNull(selected.intValue)?.name}» пока не встаёт — пробую её же через ${pause / 1000} с " +
                        "(сам на другие ноды не перехожу — это в настройках)")
                    kotlinx.coroutines.delay(pause)
                } else {
                    cascadeIdle = 0
                    val next = nextCascadeNode(v.whitelist)
                    val cur = nodes.getOrNull(selected.intValue)
                    if (next != null && next != selected.intValue) {
                        val nn = nodes[next]
                        val why = if (prefs.carrierWins(com.zen.blaster.core.NetInfo.carrierKey(this@MainActivity))
                                .containsKey(traitKey(nn))) "она поднималась на этом операторе"
                            else if (nn.ping > 0) "пинг ${nn.ping} мс" else "следующая по списку"
                        val wlWhy = if (v.whitelist && cur?.wlCapable() != true) "белые списки, " else ""
                        log("↪ «${cur?.name}» не встаёт при живой сети — перехожу на «${nn.name}» ($wlWhy$why)")
                        com.zen.blaster.core.Blackbox.note("↪ каскад: «${cur?.name}» → «${nn.name}» ($why)")
                        selected.intValue = next
                        prefs.selectedServer = next
                        // И ключ: по нему выбор восстанавливается после
                        // «обновить» и по нему сторож службы знает, какая нода
                        // сейчас в туннеле. Без него выбор прыгал назад.
                        prefs.selectedKey = keyOf(nn)
                    } else {
                        log("↻ Захожу на новый круг — остановить можно кнопкой.")
                        com.zen.blaster.core.Blackbox.note("↻ каскад пройден, начинаю заново")
                    }
                    kotlinx.coroutines.delay(3_000)
                }
                if (gen == connectAttempt && connState.intValue != 0) toggleConnect(force = true)
            }
        }
    }

    // ------------------------------------------------------- режим Amnezia

    private fun connectAwg() {
        val p = awgProfiles.getOrNull(selectedAwg.intValue)
        if (p == null) { log("❌ Нет профилей Amnezia — импортируйте .conf или vpn://"); return }
        connState.intValue = 1
        Stats.server.value = p.name
        Stats.mode.value = p.badge()
        val json = p.toJson().toString()
        val prep = VpnService.prepare(this)
        if (prep != null) { pendingAwg = json; pendingConfig = null; askVpn(prep) }
        else startAwg(json)
    }

    private fun startAwg(json: String) {
        prefs.lastAwg = json
        prefs.syncEngineFlag()
        // Вместе с профилем — настройки Zen, которые касаются туннеля (AwgOpts).
        ZenAwgService.start(this, json)
        watchAwgStart(json)
    }

    // ПРОЦЕСС AMNEZIA УМЕР, НЕ УСПЕВ НИЧЕГО СКАЗАТЬ (3.9.9).
    //
    // 08.12.2026 на телефоне :awg прибило через секунду после старта
    // (SIGKILL), и кнопка навсегда осталась на «Устанавливаю соединение…» —
    // сказать «не вышло» было уже некому. Пока идёт подъём, проверяем, жив
    // ли процесс: умер — причину в журнал (ExitLog) и ещё одна попытка;
    // умер снова — честно «не поднялось».
    private var awgWatch: kotlinx.coroutines.Job? = null
    private fun watchAwgStart(json: String, retry: Boolean = true) {
        awgWatch?.cancel()
        awgWatch = lifecycleScope.launch {
            var gone = 0
            repeat(45) {
                kotlinx.coroutines.delay(2000)
                if (connState.intValue != 1 || engine.intValue != 1) return@launch
                if (awgProcessAlive()) { gone = 0; return@repeat }
                if (++gone < 2) return@repeat
                kotlin.concurrent.thread(isDaemon = true) { com.zen.blaster.core.ExitLog.record(applicationContext) }
                if (retry) {
                    log("⚠️ Процесс Amnezia умер посреди подключения — поднимаю ещё раз (причина — в журнале, 💀)")
                    prefs.lastAwg = json
                    ZenAwgService.start(this@MainActivity, json)
                    watchAwgStart(json, retry = false)
                } else {
                    log("❌ Процесс Amnezia снова умер посреди подключения — не поднялось (причина — в журнале, 💀)")
                    com.zen.blaster.core.Blackbox.note("❌ Amnezia: процесс :awg дважды умер посреди подключения")
                    connState.intValue = 0
                    Stats.stage.value = ""
                }
                return@launch
            }
        }
    }

    private fun awgProcessAlive(): Boolean = try {
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).runningAppProcesses
            ?.any { it.processName.endsWith(":awg") || it.processName.endsWith(":awg1") } == true
    } catch (_: Throwable) { true }

    private fun stopAwg() {
        reconnectJob?.cancel(); reconnectJob = null
        ++connectAttempt
        ZenAwgService.stopAll(this)
        connState.intValue = 0
    }

    // Смена профиля Amnezia на лету.
    private fun switchAwg(index: Int) {
        selectedAwg.intValue = index
        prefs.selectedAwg = index
        if (connState.intValue == 0) return
        log("🔄 Переключаюсь на ${awgProfiles.getOrNull(index)?.name ?: "профиль"}…")
        connState.intValue = 1
        stopAwg()
        scheduleReconnect(900L, awg = true)
    }

    private fun connectProfile() {
        val route = try { TunnelProfile.prepare(prefs.tunnelProfile, prefs, nodes.toList()) }
        catch (e: Exception) {
            connState.intValue = 0
            prefs.lastConfig = ""
            toast(e.message ?: "Профиль недоступен")
            return
        }
        ++connectAttempt
        pendingAwg = null
        pendingXray = null
        attemptRace = false
        prefs.connectedKey = ""
        connState.intValue = 1
        Stats.server.value = route.name
        Stats.mode.value = if (prefs.tunnelProfile.startsWith("chain:")) "Цепочка" else "AutoSelector"
        val config = route.config.toString()
        val prep = VpnService.prepare(this)
        if (prep != null) { pendingConfig = config; askVpn(prep) } else startTunnel(config)
    }

    private fun startTunnel(config: String) {
        // Сохраняем, чтобы система могла поднять туннель сама (always-on).
        prefs.lastConfig = config
        prefs.lastDpi = prefs.dpiEnabled
        prefs.lastXray = pendingXray ?: ""
        prefs.lastServerName = Stats.server.value
        val i = Intent(this, ZenVpnService::class.java).apply {
            action = ZenVpnService.ACTION_START
            putExtra(ZenVpnService.EXTRA_CONFIG, config)
            putExtra(ZenVpnService.EXTRA_DPI, prefs.dpiEnabled)
            putExtra(ZenVpnService.EXTRA_DPI_STRATEGY, prefs.dpiStrategy)
            pendingXray?.let { putExtra(ZenVpnService.EXTRA_XRAY, it) }
        }
        androidx.core.content.ContextCompat.startForegroundService(this, i)
    }

    // Держим lastConfig в согласии с текущим выбором.
    //
    // Плитка в шторке поднимает туннель по prefs.lastConfig, а он записывался
    // ТОЛЬКО в момент подключения из приложения. Стоило выбрать другой сервер
    // и не нажать «подключить» — и плитка молча уводила на прежнюю ноду.
    // Со стороны это выглядело так: жмёшь плитку, а сервер «вообще другой».
    // Пересобираем конфиг сразу при смене выбора, не дожидаясь подключения.
    private fun refreshLastConfig() {
        if (prefs.tunnelProfile.isNotEmpty()) {
            val route = runCatching { TunnelProfile.prepare(prefs.tunnelProfile, prefs, nodes.toList()) }.getOrNull()
            prefs.lastConfig = route?.config?.toString().orEmpty()
            prefs.lastXray = ""
            prefs.lastServerName = route?.name.orEmpty()
            prefs.lastDpi = prefs.dpiEnabled
            return
        }
        val n = nodes.getOrNull(selected.intValue) ?: return
        if (!n.supported() || !prefs.vpnEnabled) return
        try {
            val (box, xray) = com.zen.blaster.core.NodeConfig.build(this, prefs, n)
            prefs.lastXray = xray
            prefs.lastConfig = box
            prefs.lastDpi = prefs.dpiEnabled
            prefs.lastServerName = n.name
        } catch (t: Throwable) {
            // Не смогли — оставляем прежний конфиг: он хотя бы рабочий.
            log("⚠️ Не удалось заранее собрать конфиг для плитки: ${t.message}")
        }
    }

    // Смена сервера на лету: гасим туннель и поднимаем заново на новой ноде.
    private fun switchServer(index: Int) {
        if (nodes.getOrNull(index)?.supported() != true) { toast("Выберите доступный сервер"); return }
        prefs.tunnelProfile = ""
        prefsTick.intValue++
        selected.intValue = index
        prefs.selectedServer = index
        nodes.getOrNull(index)?.let { prefs.selectedKey = keyOf(it) }
        val n = nodes.getOrNull(index)
        if (n != null && !n.supported()) {
            log("⚠️ ${n.badge()} не поддерживается ядром — выберите другой сервер")
            return
        }
        if (connState.intValue == 0) {
            refreshLastConfig()      // чтобы плитка подняла ИМЕННО этот сервер
            return                   // просто выбор, не подключены
        }
        log("🔄 Переключаюсь на ${n?.name ?: "сервер"}…")
        connState.intValue = 1
        stopTunnel()
        // даём сервису корректно закрыться, затем поднимаем заново
        scheduleReconnect(900L)
    }

    // Гасим ядро sing-box всегда, а ядро Amnezia — только если оно вообще
    // запускалось: startService в чужой процесс поднимает его на ровном месте.
    private fun stopTunnel() {
        reconnectJob?.cancel(); reconnectJob = null
        ++connectAttempt
        startService(Intent(this, ZenVpnService::class.java).apply { action = ZenVpnService.ACTION_STOP })
        if (engine.intValue == 1 || prefs.lastAwg.isNotEmpty())
            ZenAwgService.stopAll(this)
        connState.intValue = 0
    }

    private fun dumpJournal() {
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { com.zen.blaster.core.Blackbox.report(this@MainActivity) }
            val lines = r.lines()
            val head = lines.takeWhile { !it.startsWith("── как оно шло") }
            val tail = lines.drop(head.size).takeLast(150)
            (head + tail).forEach { if (it.isNotBlank()) log(it) }
        }
    }

    // Отдать отчёт наружу — в мессенджер, почтой, куда угодно.
    private fun shareJournal() {
        lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) { com.zen.blaster.core.Blackbox.export(this@MainActivity) }
            if (f == null) { toast("Не смог собрать отчёт"); return@launch }
            try {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this@MainActivity, "$packageName.files", f)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "ZEN NITRO — журнал отладки")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(send, "Отправить журнал"))
            } catch (t: Throwable) {
                log("❌ Не удалось отправить журнал: ${t.message}")
            }
        }
    }

    // Шапка: название по центру готикой, справа две рабочие кнопки.

    private fun switchEngine(v: Int) {
        if (tunEngine.intValue == v) return
        tunEngine.intValue = v
        prefs.tunnelEngine = v
        log(when (v) {
            1 -> "🧩 Ядро туннеля: только sing-box"
            2 -> "🧩 Ядро туннеля: только Xray"
            else -> "🧩 Ядро туннеля: выбираю сам по транспорту ноды"
        })
        if (connState.intValue != 0) {
            log("🔄 Смена ядра — переподключаюсь…")
            stopTunnel()
            scheduleReconnect(900L)
        }
    }
    // Смена режима туннеля из любого места (окно «Режимы», настройки, терминал):
    // одно состояние на экране и переподъём, если уже подключены.
    // ШЕЙПЕР при подключении (core/Shaper, с 3.9.8 вместо подборщика AutoTune):
    // решаем, в какой форме пойдут пакеты — нарезка, переброс, mux/xmux,
    // прыжки UDP, лёгкий отпечаток, — и запоминаем; исход запишет служба.
    // Форму на конфиг Xray кладёт сборка (Shaper.live), ноды не трогаем.
    private fun tuneForConnect(n: Node, viaXray: Boolean) {
        val sh = com.zen.blaster.core.Shaper
        sh.live = null
        val userHeavy = prefs.tlsFpChoice in setOf("chrome", "firefox") || com.zen.blaster.core.LightHello.pqNow
        val sp = sh.space(n, prefs.antiMl, userHeavy, viaXray) ?: run {
            // Не наша нода — прошлый сеанс закрываем, новый не открываем.
            sh.end(prefs, sh.bytesNow()); return }
        val base = sh.base(prefs.tlsFpChoice, prefs.fragOn, prefs.muxOn, userHeavy)
        val carrier = com.zen.blaster.core.NetInfo.carrierKey(this)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val ctx = sh.context(carrier, sp.cls, hour)
        // ОТПЕЧАТОК НЕ МЕНЯЕМ ВО ВРЕМЯ ЗАМОРОЗКИ (06.12.2026). Смена отпечатка,
        // пока ТСПУ держит узел замороженным, продлевает штраф до 600 с на ВЕСЬ
        // узел (Хабр 1047442). Ту же ноду поднимали меньше 10 минут назад —
        // отпечаток прежний, менять можно остальное.
        val key = keyOf(n)
        val lockFp = key == tuneLastKey && System.currentTimeMillis() - tuneLastAt < 10 * 60_000L
        val last = if (lockFp) sh.shapeOf(tuneLastShape) else null
        val pick = if (prefs.autoTune == "off") null else try {
            sh.pickFrom(sh.load(prefs), ctx, sp, base, last, lockFp, force = false, rnd = java.util.Random())
        } catch (t: Throwable) { log("🧬 Шейпер споткнулся: ${t.message} — иду с твоими настройками"); null }
        var shape = sh.clamp(if (lockFp && last != null) base.copy(fp = last.fp) else base, sp, base)
        if (pick != null) {
            if (prefs.autoTune == "auto") {
                shape = pick.shape
                log("🧬 Шейпер: ${shape.text(sp)} — ${pick.why}")
            } else log("🧬 Шейпер советует: ${pick.shape.text(sp)} — ${pick.why}. Подбирать сам — Настройки → Соединение")
        }
        if (sp.fp) when (shape.fp) {
            "ios" -> { ConfigBuilder.deviceFp = "ios"; XrayEngine.allowHeavy = false }
            "light" -> { ConfigBuilder.deviceFp = "edge"; XrayEngine.allowHeavy = false }
        }
        tuneLastKey = key; tuneLastAt = System.currentTimeMillis(); tuneLastShape = shape.key
        val addr = "${n.addr}:${n.port}"
        // begin закрывает прошлый сеанс (и его живую форму) — живую ставим после.
        sh.begin(prefs, ctx, shape, byShaper = shape != base, bytes = sh.bytesNow(), sp = sp, base = base, node = addr)?.let { log(it) }
        sh.live = com.zen.blaster.core.Shaper.Live(ctx, shape, sp, base, addr)
    }

    // ЛИМИТЫ ПОДПИСКИ маленькими цифрами (core/Quotas): «💾 37,6 из 50 ГБ · 📅 ещё
    // 34 дн.». Оранжевым — меньше 10 % или 3 дней, красным — кончилось.
    private val quotaTick = mutableIntStateOf(0)


    private fun sendTransfer() {
        try {
            startActivity(Intent().setClassName(com.zen.blaster.core.Transfer.target, "com.zen.blaster.TransferActivity")
                .putExtra(com.zen.blaster.core.Transfer.EXTRA, com.zen.blaster.core.Transfer.export(prefs)))
            log("📦 Отправил подписки и профили в ${com.zen.blaster.core.Transfer.targetName}")
        } catch (_: android.content.ActivityNotFoundException) {
            toast("${com.zen.blaster.core.Transfer.targetName.replaceFirstChar { it.uppercase() }} не установлена")
        } catch (t: SecurityException) {
            toast("Перенос не разрешён: другая подпись приложения")
        }
    }

    private fun switchTunnelMode(k: String) {
        if (tunMode.value == k && prefs.tunnelMode == k) return
        tunMode.value = k; prefs.tunnelMode = k; useProxy.value = k == "proxy"
        log("🔀 Режим туннеля: " + TUNNEL_MODES.first { it.first == k }.second)
        if (connState.intValue != 0) {
            log("🔄 Смена режима — переподключаюсь…")
            stopTunnel()
            scheduleReconnect(900L)
        }
    }

    private fun setDnsMode(mode: String) {
        if (dnsModeState.value == mode) return
        dnsModeState.value = mode
        prefs.dnsMode = mode
        val label = when (mode) {
            "direct" -> "Напрямую (DNS мимо туннеля)"
            "fakeip" -> "Fake-IP (имя домена прямо на сервер)"
            else -> "Текущий сервер (remote DNS через туннель)"
        }
        log("🧭 Режим DNS: $label")
        if (connState.intValue != 0) {
            log("🔄 Меняю режим DNS — переподключаюсь…")
            stopTunnel()
            scheduleReconnect(900L)
        }
    }

    private fun setAiRoute(mode: String) {
        if (aiRouteState.value == mode) return
        aiRouteState.value = mode
        prefs.aiRoute = mode
        val label = when (mode) {
            "direct" -> "Напрямую (AI/Gemini мимо туннеля)"
            "current" -> "Текущий сервер (строго через выбранную ноду)"
            "fakeip" -> "Fake-IP (домен Gemini прямо на текущий сервер)"
            else -> "Авто (IPv6 → ИИ-выход при RU)"
        }
        log("🤖 Маршрут ИИ/Gemini: $label")
        if (connState.intValue != 0) {
            log("🔄 Меняю маршрут ИИ — переподключаюсь…")
            stopTunnel()
            scheduleReconnect(900L)
        }
    }

    // Переключение маршрутизации на живую.
    //
    // Правила зашиты в конфиг ядра, поэтому «на лету» их не поменять —
    // поднятый туннель надо пересобрать. Делаем это сами, чтобы человек не
    // гадал, почему переключатель щёлкнул, а ничего не изменилось.
    private fun toggleSplitRu(on: Boolean) {
        splitRu.value = on
        prefs.geoRouting = on
        if (on && prefs.splitMode != "include" && prefs.splitApps().isEmpty()) {
            // Первое включение: предлагаем то, что похоже на наше, но список
            // сразу показываем — решает человек, а не догадка по имени пакета.
            lifecycleScope.launch {
                val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.zen.blaster.core.RuApps.suggest(this@MainActivity)
                }
                if (found.isNotEmpty()) {
                    prefs.setSplitApps(found)
                    log("🇷🇺 Нашёл российских приложений: ${found.size} — проверьте список")
                    toast("Отобрано приложений: ${found.size}")
                }
                showAppPicker.value = true
            }
        }
        log(if (on) "🇷🇺 РУ-сайты и выбранные приложения идут мимо туннеля"
            else "🌍 Весь трафик идёт в туннель")
        if (connState.intValue != 0) {
            log("🔄 Меняю маршрутизацию — переподключаюсь…")
            stopTunnel()
            scheduleReconnect(900L)
        }
    }

    // Выбор приложений, которые ходят мимо туннеля.

    private val coreOffer = mutableStateOf("")
    private val jumpToCores = mutableStateOf(false)
    private var coresTop = 0

    // Версия ВСТРОЕННОГО Xray — спрашиваем сам бинарник из APK.
    private fun builtinXrayVersion(): String = com.zen.blaster.core.CoreAuto.builtinXray(this)

    private fun coreOffers(cat: com.zen.blaster.core.CoreModules.Catalog,
                           builtinXray: String) = com.zen.blaster.core.CoreAuto.offers(this, cat, builtinXray)

    private fun offerText(l: List<com.zen.blaster.core.CoreModules.Module>) =
        com.zen.blaster.core.CoreAuto.offerText(l)

    // Ядра — сами, как облачное обновление (см. CoreAuto): проверить сервер
    // не чаще раза в три часа и поставить, что можно; на экране остаётся
    // только то, что ждёт Wi-Fi или было снято.
    private fun checkCoresQuietly() {
        coreOffer.value = prefs.coreOffer
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val left = com.zen.blaster.core.CoreAuto.run(this@MainActivity) { m -> runOnUiThread { log(m) } }
                ?: return@launch
            runOnUiThread { coreOffer.value = prefs.coreOffer }
            if (left.isNotEmpty()) com.zen.blaster.core.Blackbox.note(
                "🧩 доступно обновление ядер: ${offerText(left)}")
        }
    }

    private val cardOpen = mutableStateMapOf<String, Boolean>()

    private val TUNNEL_MODES = listOf(
        Triple("tun_proxy", "TUN + прокси",
            "весь телефон через VPN и ещё SOCKS5/HTTP на 127.0.0.1:${Prefs.PROXY_PORT}"),
        Triple("tun", "Только TUN", "весь телефон через VPN, без локального прокси"),
        Triple("proxy", "Только прокси", "без VPN и значка ключа: только SOCKS5/HTTP, остальное напрямую"),
    )


    private val logTab = mutableStateOf("log")
    private val logFilter = mutableStateOf("all")
    private val logQuery = mutableStateOf("")
    private val cliLines = mutableStateListOf<String>()
    private val cliHistory = mutableListOf<String>()

    private fun cliOut(s: String) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runOnUiThread { cliOut(s) }
            return
        }
        cliLines.add(s); if (cliLines.size > 600) cliLines.removeAt(0)
        cliSeq.longValue++
    }

    private fun logKind(s: String): String = when {
        // Безвредный шум ядра (CoreNoise) — серым «ядро», а не красной ошибкой.
        com.zen.blaster.core.CoreNoise.benign(s) -> "core"
        s.contains("❌") || s.contains("✖") || s.contains("⛔") || s.contains("💔") ||
            s.contains("ERROR") || s.contains("[Error]") -> "err"
        s.contains("⚠️") || s.contains("[Warning]") -> "warn"
        s.contains("🩺") || s.contains("🧪") || s.contains("#DIAG") || s.contains("#FLOW") ||
            s.contains("🧾") || s.contains("⇒") -> "diag"
        s.contains("⟨ядро⟩") || s.contains("[Xray]") -> "core"
        else -> "info"
    }

    private fun copyText(label: String, txt: String, n: Int) {
        val cb = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cb.setPrimaryClip(android.content.ClipData.newPlainText(label, txt))
        toast("Скопировано строк: $n")
    }


    // --------------------------------------------------------- UI Bridge (M3E)

    private fun buildUiBridge(): ZenUiBridge = object : ZenUiBridge {
        override val prefs get() = this@MainActivity.prefs
        override val prefsTick get() = this@MainActivity.prefsTick
        override val nodes get() = this@MainActivity.nodes
        override val awgProfiles get() = this@MainActivity.awgProfiles
        override fun awgDetails(p: com.zen.blaster.model.AwgProfile): String {
            val peer = awgPeer.value?.takeIf { it.endpoint == p.endpoint }
            val core = peer?.core ?: com.zen.blaster.core.CoreModules.active(this@MainActivity,
                com.zen.blaster.core.CoreModules.AWG)?.version ?: com.zen.blaster.core.AmneziaCore.BUILD
            val ip = peer?.ip ?: p.host.takeIf { Resolver.isIpLiteral(it) } ?: awgIp[p.endpoint]
            return com.zen.blaster.model.ServerLabels.awgDetails(p, core) + "\n" +
                com.zen.blaster.model.ServerLabels.address(p, ip)
        }
        override val awgIp get() = this@MainActivity.awgIp
        override val awgPing get() = this@MainActivity.awgPing
        override val logLines get() = this@MainActivity.logLines
        override val logBase get() = this@MainActivity.logBase
        override val logSeq get() = this@MainActivity.logSeq
        override val cliLines get() = this@MainActivity.cliLines
        override val cliSeq get() = this@MainActivity.cliSeq
        override val cliHistory get() = this@MainActivity.cliHistory
        override val subStubs get() = this@MainActivity.subStubs
        override val subOpen get() = this@MainActivity.subOpen
        override val cardOpen get() = this@MainActivity.cardOpen

        override val connState get() = this@MainActivity.connState
        override val selected get() = this@MainActivity.selected
        override val selectedAwg get() = this@MainActivity.selectedAwg
        override val engine get() = this@MainActivity.engine
        override val tunEngine get() = this@MainActivity.tunEngine
        override val tunMode get() = this@MainActivity.tunMode
        override val useProxy get() = this@MainActivity.useProxy
        override val splitRu get() = this@MainActivity.splitRu
        override val dnsModeState get() = this@MainActivity.dnsModeState
        override val aiRouteState get() = this@MainActivity.aiRouteState
        override val pingTick get() = this@MainActivity.pingTick
        override val pingDone get() = this@MainActivity.pingDone
        override val pingTotal get() = this@MainActivity.pingTotal
        override val probing get() = this@MainActivity.probing
        override val subsLoading get() = this@MainActivity.subsLoading
        override val pickerStatus get() = this@MainActivity.pickerStatus
        override val quotaTick get() = this@MainActivity.quotaTick
        override val nodeLabels get() = this@MainActivity.nodeLabels
        override val titleText get() = this@MainActivity.titleText
        override val titleFont get() = this@MainActivity.titleFont
        override val titleSize get() = this@MainActivity.titleSize
        override val coreOffer get() = this@MainActivity.coreOffer
        override val jumpToCores get() = this@MainActivity.jumpToCores
        override var coresTop: Int
            get() = this@MainActivity.coresTop
            set(value) { this@MainActivity.coresTop = value }
        override val update get() = this@MainActivity.update
        override val updProgress get() = this@MainActivity.updProgress
        override val updReady get() = this@MainActivity.updReady

        override val showPicker get() = this@MainActivity.showPicker
        override val showTitleDlg get() = this@MainActivity.showTitleDlg
        override val labelFor get() = this@MainActivity.labelFor
        override val showAppPicker get() = this@MainActivity.showAppPicker
        override val showModesDlg get() = this@MainActivity.showModesDlg
        override val showJournal get() = this@MainActivity.showJournal
        override val showLeaks get() = this@MainActivity.showLeaks
        override val showBattery get() = this@MainActivity.showBattery
        override val showTraffic get() = this@MainActivity.showTraffic
        override val showChainsDlg get() = this@MainActivity.showChainsDlg
        override val showNodeEditor get() = this@MainActivity.showNodeEditor
        override val editNode get() = this@MainActivity.editNode
        override val showAwgEditor get() = this@MainActivity.showAwgEditor
        override val editAwg get() = this@MainActivity.editAwg
        override val markNote get() = this@MainActivity.markNote

        override val logTab get() = this@MainActivity.logTab
        override val logFilter get() = this@MainActivity.logFilter
        override val logQuery get() = this@MainActivity.logQuery

        override fun toggle() = this@MainActivity.toggle()
        override fun switchServer(index: Int) = this@MainActivity.switchServer(index)
        override fun chooseProfile(id: String): Boolean {
            try { TunnelProfile.prepare(id, prefs, nodes.toList()) }
            catch (e: Exception) { toast(e.message ?: "Профиль недоступен"); return false }
            val restart = connState.intValue != 0
            if (restart) stopTunnel()
            prefs.tunnelProfile = id
            prefsTick.intValue++
            refreshLastConfig()
            if (restart) scheduleReconnect() else this@MainActivity.toggle()
            return true
        }
        override fun applyRouting(mode: String, apps: Set<String>) {
            if (prefs.splitMode == mode && prefs.splitApps() == apps) return
            prefs.saveRouting(mode, apps)
            prefsTick.intValue++
            refreshLastConfig()
            if (connState.intValue != 0) {
                this@MainActivity.stopTunnel()
                scheduleReconnect(awg = engine.intValue == 1)
            }
        }
        override fun switchAwg(index: Int) = this@MainActivity.switchAwg(index)
        override fun switchEngine(v: Int) = this@MainActivity.switchEngine(v)
        override fun switchTunnelMode(mode: String) = this@MainActivity.switchTunnelMode(mode)
        override fun toggleSplitRu(on: Boolean) = this@MainActivity.toggleSplitRu(on)
        override fun setDnsMode(mode: String) = this@MainActivity.setDnsMode(mode)
        override fun setAiRoute(mode: String) = this@MainActivity.setAiRoute(mode)
        override fun loadServers(force: Boolean) = this@MainActivity.loadServers(force)
        override fun repingAll() = this@MainActivity.repingAll()
        override fun probeActive() = this@MainActivity.probeActive()
        override fun quickAddFromClipboard() = this@MainActivity.quickAddFromClipboard()
        override fun dismissNodes(drop: List<Node>) = this@MainActivity.dismissNodes(drop)
        override fun restoreDismissed() = this@MainActivity.restoreDismissed()
        override fun autoSelectBest() = this@MainActivity.autoSelectBest()
        override fun dropSubNodes(subName: String, what: String) = this@MainActivity.dropSubNodes(subName, what)
        override fun applyDns(sel: Int, custom: String) = this@MainActivity.applyDns(sel, custom)
        override fun checkDns() = this@MainActivity.checkDns()
        override fun sniffRegime() = this@MainActivity.sniffRegime()
        override fun dumpJournal() = this@MainActivity.dumpJournal()
        override fun shareJournal() = this@MainActivity.shareJournal()
        override fun dumpCrashLog() = this@MainActivity.dumpCrashLog()
        override fun runCli(cmd: String) = this@MainActivity.runCli(cmd)
        override fun cliOut(s: String) = this@MainActivity.cliOut(s)
        override fun log(s: String) = this@MainActivity.log(s)
        override fun onLogsRestored(backup: List<String>) = this@MainActivity.onLogsRestored(backup)
        override fun toast(s: String) = this@MainActivity.toast(s)
        override fun copyText(label: String, txt: String, count: Int) = this@MainActivity.copyText(label, txt, count)
        override fun copyValue(label: String, value: String) {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("zen-$label", value))
            toast("$label скопирован")
        }
        override fun clipboardText(): String? {
            val cb = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            return cb.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()
        }
        override fun importAwg(text: String) = this@MainActivity.importAwg(text)
        override fun saveManualNode(n: Node) {
            val saved = runCatching {
                val arr = org.json.JSONArray(prefs.manualNodesJson)
                val out = org.json.JSONArray()
                val k = traitKey(n)
                var replaced = false
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val old = Node.fromJson(o)
                    if (traitKey(old) == k && old.name == n.name) {
                        out.put(n.toJson()); replaced = true
                    } else out.put(o)
                }
                if (!replaced) out.put(n.toJson())
                prefs.manualNodesJson = out.toString()
            }
            val idx = nodes.indexOfFirst { traitKey(it) == traitKey(n) && it.name == n.name }
            if (idx >= 0) nodes[idx] = n else nodes.add(0, n)
            prefs.cacheNodes(nodes.toList())
            if (saved.isSuccess) toast("Нода сохранена: ${n.name}") else log("⚠️ Ошибка сохранения ноды")
        }
        override fun sendTransfer() = this@MainActivity.sendTransfer()
        override fun checkUpdate(force: Boolean) = this@MainActivity.checkUpdate(force)
        override fun downloadUpdate() = this@MainActivity.downloadUpdate()
        override fun installUpdate() = this@MainActivity.installUpdate()
        override fun stopTunnel() = this@MainActivity.stopTunnel()
        override fun reconnectAfterDelay(msg: String, delayMs: Long) {
            log(msg)
            stopTunnel()
            scheduleReconnect(delayMs)
        }
        override fun removable(n: Node) = this@MainActivity.removable(n)
        override fun traitKey(n: Node) = this@MainActivity.traitKey(n)
        override fun goneDate(ms: Long) = this@MainActivity.goneDate(ms)
        override fun logKind(s: String) = this@MainActivity.logKind(s)
        override fun builtinXrayVersion() = this@MainActivity.builtinXrayVersion()
        override fun coreOffers(cat: CoreModules.Catalog, builtinXray: String) = this@MainActivity.coreOffers(cat, builtinXray)
        override fun offerText(list: List<CoreModules.Module>) = this@MainActivity.offerText(list)
        override fun recycleAwgIfIdle(slot: String) {
            if (slot != CoreModules.XRAY && !(prefs.awgRunning || prefs.awgLegacyRunning)) {
                ZenAwgService.stopAll(this@MainActivity)
            }
        }
        override fun openVpnSettings() {
            runCatching { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                .onFailure { log("⚠️ Не открылись настройки VPN: ${it.message}") }
        }
        override fun openBatterySettings() {
            runCatching {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }.onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
        }
        override fun openAutoStartSettings() {
            runCatching {
                startActivity(Intent().setComponent(ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity",
                )))
            }.onFailure {
                runCatching {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            }
        }
        override fun sharePcConfig() {
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    val ip = com.zen.blaster.core.PcTunnel.phoneIp()
                    if (ip.isEmpty()) return@withContext null
                    val cfg = com.zen.blaster.core.PcTunnel.config(ip, Prefs.PROXY_PORT, prefs.lanUser, prefs.ensureLanPass())
                    runCatching { java.io.File(getExternalFilesDir(null), "zen-pc.json").writeText(cfg) }
                    ip to cfg
                }
                if (res == null) {
                    toast("Включите режим модема (USB или Wi-Fi)")
                    return@launch
                }
                val (ip, cfg) = res
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "zen-pc.json")
                    .putExtra(Intent.EXTRA_TEXT, cfg), "Конфиг туннеля для ПК"))
                log("🖥 Конфиг туннеля для ПК: прокси $ip:${Prefs.PROXY_PORT}, файл zen-pc.json в папке приложения")
            }
        }
        override fun shareAppLogs() = this@MainActivity.shareJournal()
        override fun respawnXrayOrGc() {
            System.gc()
            if (connState.intValue != 0) {
                startService(Intent(this@MainActivity, ZenVpnService::class.java)
                    .apply { action = ZenVpnService.ACTION_XRAY_RESPAWN })
            } else {
                toast("Память приложения почищена")
            }
        }
        override fun isXiaomiFamily(): Boolean =
            Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")
    }


    // ---------------------------------------------------------- терминал
    //
    // Управление клиентом командами — то же, что кнопки, плюс то, до чего
    // кнопками долго: переключатели «Соединения», список нод с фильтром,
    // разбор линии и соединений. Ответ — в экран терминала; действия,
    // которые что-то меняют, ещё и строкой «⌨️ терминал: …» в журнал.
    private class CliCmd(val name: String, val alias: String, val short: String,
                         val what: String, val helps: String, val example: String)

    private val CLI = listOf(
        CliCmd("status", "st, статус", "как дела у туннеля",
            "Показывает, подключено ли сейчас, к какой ноде, какой пинг, сколько идёт " +
                "скорости вниз и вверх, в какой стране выход и что за сеть у телефона.",
            "Первая команда, когда «что-то не так»: сразу видно — туннель лежит, " +
                "нода не та или просто сеть плохая.",
            "status"),
        CliCmd("connect", "on, up", "подключиться",
            "То же, что нажать на большое кольцо: поднимает туннель к выбранной ноде.",
            "Если руки уже в терминале — не надо возвращаться на главный экран.",
            "connect"),
        CliCmd("disconnect", "off, down", "отключиться",
            "Гасит туннель. Интернет пойдёт напрямую, без VPN.",
            "Когда нужно быстро выключить VPN, например для банка.",
            "disconnect"),
        CliCmd("reconnect", "re", "переподключиться",
            "Опускает туннель и сразу поднимает заново на той же ноде.",
            "Если после смены настроек (set …) нужно применить их прямо сейчас.",
            "reconnect"),
        CliCmd("nodes", "ls, ноды", "список нод",
            "Показывает ноды с номерами: имя, протокол, пинг; «БС» — годится для белых " +
                "списков. Можно дописать слово, и останутся только подходящие.",
            "Найти ноду по стране или протоколу, не листая длинный список.",
            "nodes reality   ·   nodes 🇫🇮"),
        CliCmd("wl", "бс", "ноды для белых списков",
            "Показывает только ноды, которые годятся, когда оператор включил белые списки " +
                "(пускает лишь на разрешённые сайты).",
            "В день белых списков обычные ноды не работают — эта команда сразу покажет, на что переключиться.",
            "wl"),
        CliCmd("use", "node, выбрать", "выбрать ноду",
            "Выбирает ноду по номеру из nodes или по кусочку имени. Если туннель уже " +
                "поднят — переключится на неё на ходу.",
            "Быстро пересесть на другую ноду одной строкой.",
            "use #12   ·   use Finland"),
        CliCmd("ping", "пинг", "перемерить ноды",
            "Заново проверяет, какие ноды отвечают и насколько быстро. Результат — в списке нод и в журнале.",
            "Понять, какие ноды живые прямо сейчас, а какие молчат.",
            "ping"),
        CliCmd("diag", "probe, разбор", "разбор линии по байтам",
            "Проверяет дорогу до выбранной ноды по шагам: адрес, TCP, приветствие TLS или QUIC — " +
                "и показывает, на каком шаге всё оборвалось, с дампом байтов. Итог — в журнале (🩺).",
            "Отвечает на главный вопрос «почему не открылось»: сервер выключен, адрес заблокирован, " +
                "имя режут или сеть сама не работает.",
            "diag"),
        CliCmd("flow", "поток", "кто из соединений молчит",
            "Смотрит все соединения через туннель прямо сейчас: какие отдают и получают байты, " +
                "а какие «немые» (ушло — и ни байта в ответ). Итог — в журнале (🧪).",
            "Когда «подключено, а не грузит»: видно, режут всё или только отдельные сайты.",
            "flow"),
        CliCmd("net", "сеть", "опрос сети",
            "Стучится на разрешённые российские сайты и на заграничные и говорит, что сегодня " +
                "пропускает оператор: всё, только белые списки или ничего.",
            "Сразу понятно, виновата нода или оператор включил белые списки.",
            "net"),
        CliCmd("dns", "", "проверить DNS",
            "Проверяет, превращаются ли имена сайтов в адреса через туннель.",
            "Если «канал есть, а сайты не открываются» — часто виноват именно DNS.",
            "dns"),
        CliCmd("leaks", "утечки", "проверка утечек",
            "Открывает проверку: какой IP и DNS видят сайты снаружи.",
            "Убедиться, что трафик правда идёт через VPN и настоящий адрес не светится.",
            "leaks"),
        CliCmd("subs", "update, подписки", "обновить подписки",
            "Заново скачивает ноды из всех подписок.",
            "Провайдер добавил новые сервера или поменял адреса — подтянуть их.",
            "subs"),
        CliCmd("cores", "ядра", "обновления ядер",
            "Спрашивает сервер, нет ли свежих ядер Xray и Amnezia, и ставит их, если можно.",
            "Новые ядра чинят обход и скорость. Xray весит ~31 МБ, поэтому по мобильной сети сам не качается.",
            "cores"),
        CliCmd("get", "", "показать настройки соединения",
            "Показывает mux, нарезку, блок QUIC, отпечаток TLS, стек TUN, автопереход и kill switch.",
            "Перед тем как что-то менять — посмотреть, что стоит сейчас.",
            "get"),
        CliCmd("set", "", "поменять настройку",
            "Меняет настройку соединения. Включить — on, выключить — off.\n" +
                "    mux — несколько потоков в одном соединении (обычно лучше off)\n" +
                "    frag — резать TLS-приветствие на куски против DPI (обычно on)\n" +
                "    quic — запрещать QUIC на TCP-нодах, чтобы YouTube шёл по TCP (обычно on)\n" +
                "    autoswitch — самому переходить на другую ноду, если своя не встаёт\n" +
                "    killswitch — без туннеля интернет закрыт совсем\n" +
                "    armor — броня от распознавания (отпечаток, нарезка)\n" +
                "    fp light|ios|chrome|firefox — под какой браузер притворяться\n" +
                "    stack auto|gvisor|system|mixed — как телефон отдаёт трафик в туннель\n" +
                "    mode tun|tun+proxy|proxy — только VPN, VPN и локальный прокси, или только прокси\n" +
                "    auth on|off — логин и пароль на локальном прокси\n" +
                "    theme neon|forest|lavender|ocean|peach|sakura|moss|graphite — цветовая тема (сразу)\n" +
                "    antiml on|off — маскировка от ИИ-фильтра ТСПУ (убирает приметы туннеля)\n" +
                "    tune off|advise|auto — шейпер: выключен, советует или подбирает сам\n" +
                "    brain on|off — умный сторож: сам выбирает, ждать, сбросить, встряхнуть или переподнять\n" +
                "    fakeip on|off — быстрый DNS: новое имя сразу, без круга через туннель (~180 мс)\n" +
                "    adblock on|off — блокировать рекламу и трекеры\n" +
                "    ipv6 on|off — IPv6 через туннель · google6 on|off — Google и Gemini через IPv6 выхода, если по IPv4 Google видит Россию\n" +
                "    mem 0|64|96|128… — предел памяти ядра в МБ (0 — авто) · gc eco|normal|fast — сборка мусора",
            "Покрутить настройки без лазанья по меню. Применится при следующем подключении " +
                "(или сразу — командой reconnect).",
            "set mux off   ·   set fp ios   ·   set stack gvisor"),
        CliCmd("proxy", "прокси", "локальный прокси",
            "Показывает режим туннеля и данные локального прокси: адрес, порт, логин. " +
                "proxy show — показать и пароль.",
            "Прописать прокси в Telegram или браузере: всё нужное — в одном месте, " +
                "логин и пароль можно скопировать в настройках (Режим туннеля).",
            "proxy   ·   proxy show"),
        CliCmd("mem", "память", "сколько памяти занято",
            "Показывает, сколько памяти сейчас держат Zen с sing-box и отдельно Xray, и какой стоит предел.",
            "Если телефон выгружает VPN или Xray вылетает — видно, не в памяти ли дело. Предел: set mem 96.",
            "mem   ·   set mem 96   ·   set gc eco"),
        CliCmd("hello", "привет", "поздороваться с ИИ РКН",
            "Опыт: через туннель к одному адресу два прогона — «как браузер» (пачки с паузами) и «как туннель» " +
                "(ровная непрерывная загрузка). По секундам пишет скорость и ищет почерк классификатора: душит или рвёт " +
                "ровный поток после окна наблюдения, а пачки не трогает. Тратит 50–200 МБ трафика.",
            "Понять, есть ли в ТСПУ поведенческий ИИ-фильтр — или режут просто адрес и сеть. Гонять в разное время и на разных нодах.",
            "hello   ·   hello 90"),
        CliCmd("shaper", "шейпер", "что выучил шейпер",
            "Показывает режим шейпера, опыт и спасения канала на лету, лучшие формы пакетов (нарезка, паузы, " +
                "переброс, mux/xmux, прыжки UDP, отпечаток) для вашего оператора, вида ноды и времени суток — " +
                "со средней наградой и числом сеансов. shaper now — пересобрать форму сейчас (Xray на том же " +
                "порту, нода и отпечаток те же); shaper forget — забыть опыт.",
            "Понять, почему шейпер выбрал то, что выбрал. Ноды он не трогает. Режим: set tune auto|advise|off.",
            "shaper   ·   shaper now   ·   set tune advise"),
        CliCmd("audit", "аудит", "самопроверка на утечки",
            "Стучится в локальные порты клиента без пароля, как чужое приложение (банк, MAX, телеметрия); " +
                "проверяет, что в конфиге нет запасного выхода напрямую, IPv6 режется, окно переподъёма закрыто, " +
                "а имя сервера ноды разрешается шифрованно.",
            "Убедиться, что клиент ничего не выдаёт приложениям на телефоне.",
            "audit"),
        CliCmd("brain", "мозг", "что выучил умный сторож",
            "Показывает, что помогает вернуть канал в каждой ситуации (сеть мертва, адрес режут, UDP режут…): " +
                "ждать, сбросить соединения, встряхнуть Xray или переподнять туннель — с числом удач и попыток.",
            "Понять, почему сторож сделал то, что сделал. Ноды он не трогает. Забыть — brain forget, выключить — set brain off.",
            "brain   ·   brain forget   ·   set brain off"),
        CliCmd("route", "маршруты", "свои правила маршрутизации",
            "Показывает, сколько правил в списках «блок», «через туннель», «напрямую» и блокируется ли реклама.",
            "Проверить, что нужные сайты идут куда надо. Сами списки — в Настройки → Маршрутизация.",
            "route"),
        CliCmd("themes", "темы", "список цветовых тем",
            "Показывает все темы: короткое имя для set theme и пару слов о цветах. Галочка — текущая.",
            "Выбрать тему, не листая настройки: themes, потом set theme lavender.",
            "themes"),
        CliCmd("tail", "", "последние строки журнала",
            "Показывает здесь последние строки живого журнала (по умолчанию 20).",
            "Посмотреть, что ответили diag, flow или net, не уходя из терминала.",
            "tail   ·   tail 50"),
        CliCmd("report", "journal, журнал", "журнал отладки",
            "Кладёт в живой журнал отчёт: обстановка, последние подключения и чем они кончились.",
            "Собрать картину за последние часы в одном месте.",
            "report"),
        CliCmd("share", "отправить", "отправить журнал",
            "Собирает файл журнала и открывает «Поделиться» — в Telegram, почту, куда угодно.",
            "Отправить журнал разработчику, чтобы разобрал проблему.",
            "share"),
        CliCmd("ver", "version, версия", "версии",
            "Показывает версию Zen Nitro и ядер sing-box и Xray.",
            "Понять, обновилось ли приложение и ядра.",
            "ver"),
        CliCmd("clear", "cls", "очистить экран",
            "Стирает вывод терминала (живой журнал не трогает).",
            "Когда экран забит и хочется начать с чистого листа.",
            "clear"),
        CliCmd("help", "?", "краткий список", "Показывает все команды одной строкой каждая.",
            "Вспомнить, как называется нужная команда.", "help"),
        CliCmd("helpzen", "", "подробная справка",
            "Подробно и простыми словами о каждой команде: что делает, чем помогает, пример. " +
                "Можно спросить про одну: helpzen diag.",
            "Разобраться с терминалом с нуля.", "helpzen   ·   helpzen set")
    )

    private fun helpZen(about: String) {
        fun one(c: CliCmd) {
            cliOut("▌ ${c.name}" + (if (c.alias.isNotEmpty()) "   (или: ${c.alias})" else "") + " — ${c.short}")
            cliOut("    Что делает: ${c.what}")
            cliOut("    Чем помогает: ${c.helps}")
            cliOut("    Пример: ${c.example}")
            cliOut("")
        }
        if (about.isNotEmpty()) {
            val c = CLI.firstOrNull { it.name == about || it.alias.split(", ").contains(about) }
            if (c == null) cliOut("  ✗ нет такой команды: $about — helpzen без слов покажет все") else one(c)
            return
        }
        cliOut("━━━━━━━━━━ HELPZEN — как пользоваться терминалом ━━━━━━━━━━")
        cliOut("Терминал — это пульт управления Zen Nitro словами.")
        cliOut("Пишешь команду в строку внизу после «zen>» и жмёшь ⏎ (или «Отправить» на клавиатуре).")
        cliOut("Стрелка ↑ возвращает прошлые команды. Кнопки под строкой — самые нужные, жми прямо их.")
        cliOut("Большие буквы не важны: STATUS = status. Многие команды понимают и по-русски.")
        cliOut("Ответы пишутся сюда. Подробные разборы (diag, flow, net) — во вкладку «Журнал».")
        cliOut("")
        cliOut("━━ Если интернет не работает — по порядку:")
        cliOut("    1) status — туннель вообще поднят? какая нода?")
        cliOut("    2) net — может, оператор включил белые списки или сеть сама лежит")
        cliOut("    3) diag — где именно рвётся дорога до ноды")
        cliOut("    4) flow — если «подключено, а не грузит»: какие соединения немые")
        cliOut("    5) wl / nodes — выбрать другую ноду, потом use #номер")
        cliOut("    6) share — отправить журнал, если не помогло")
        cliOut("")
        cliOut("━━ Все команды:")
        CLI.forEach { one(it) }
        cliOut("━━━━━━━━━━ конец справки · helpzen <команда> — про одну ━━━━━━━━━━")
    }

    private fun runCli(line: String) {
        cliOut("zen> $line")
        fun out(s: String) = cliOut("  $s")
        fun toJournal(s: String) { out(s); log("⌨️ терминал: $s") }
        val parts = line.trim().split(Regex("\\s+"))
        val c = parts[0].lowercase()
        val arg = parts.drop(1).joinToString(" ")
        fun onOff(v: String): Boolean? = when (v.lowercase()) {
            "on", "1", "вкл", "да", "true" -> true
            "off", "0", "выкл", "нет", "false" -> false
            else -> null
        }
        fun nodeLine(i: Int, n: Node) = "#$i ${n.name} [${n.badge()}] " +
            (if (n.ping in 1..899) "${n.ping} мс" else "—") + (if (n.wlCapable()) " · БС" else "")
        val toLog = "  → ответ придёт во вкладку «Журнал» (или: tail)"
        when (c) {
            "help", "?", "помощь", "h" -> {
                CLI.forEach { out("${it.name.padEnd(11)} ${it.short}") }
                out("подробно и простыми словами: helpzen   ·   про одну: helpzen <команда>")
            }
            "helpzen", "хелп" -> helpZen(arg.lowercase())
            "status", "st", "статус" -> {
                val st = when (connState.intValue) { 0 -> "отключено"; 1 -> "подключаюсь…"; else -> "подключено" }
                out("туннель: $st" + Stats.stage.value.let { if (it.isNotEmpty()) " · $it" else "" })
                nodes.getOrNull(selected.intValue)?.let { out("нода: ${nodeLine(selected.intValue, it)}") }
                nodes.getOrNull(selected.intValue)?.let { cur -> com.zen.blaster.core.Quotas.forSub(prefs, cur.sub)?.let {
                    out("подписка: " + com.zen.blaster.core.Quotas.text(it)) } }
                if (connState.intValue == 2) {
                    out("ядро: ${Stats.mode.value} · пинг ${Stats.ping.value} мс · " +
                        "↓ ${Stats.down.value / 1024} КБ/с ↑ ${Stats.up.value / 1024} КБ/с")
                    if (Stats.exitPlace.value.isNotEmpty()) out("выход: ${Stats.exitPlace.value} ${Stats.exitIp.value}")
                }
                out("сеть: ${com.zen.blaster.core.NetInfo.line(this)}")
            }
            "connect", "on", "up", "подключить" ->
                if (connState.intValue != 0) out("уже ${if (connState.intValue == 1) "подключаюсь" else "подключено"}")
                else { toJournal("подключаю"); toggle() }
            "disconnect", "off", "down", "отключить" ->
                if (connState.intValue == 0) out("и так отключено") else { toJournal("отключаю"); stopTunnel() }
            "reconnect", "re" ->
                if (connState.intValue == 0) { toJournal("подключаю"); toggle() }
                else { toJournal("переподключаю"); switchServer(selected.intValue) }
            "nodes", "ls", "ноды" -> {
                val f = nodes.withIndex().filter { (_, n) -> arg.isEmpty() ||
                    n.name.contains(arg, true) || n.sub.contains(arg, true) || n.badge().contains(arg, true) }
                f.take(40).forEach { (i, n) -> out(nodeLine(i, n)) }
                out("всего ${f.size}" + (if (f.size > 40) ", показал 40 — уточни: nodes <слово>" else "") +
                    " · выбрать: use #номер")
            }
            "wl", "бс" -> {
                val f = nodes.withIndex().filter { it.value.wlCapable() }
                f.take(40).forEach { (i, n) -> out(nodeLine(i, n)) }
                out("нод для белых списков: ${f.size}" + (if (f.isNotEmpty()) " · выбрать: use #номер" else ""))
            }
            "use", "node", "select", "выбрать" -> {
                if (arg.isEmpty()) { out("✗ напиши, какую: use #12 или use Finland"); return }
                val idx = arg.removePrefix("#").toIntOrNull()?.takeIf { it in nodes.indices }
                    ?: nodes.indexOfFirst { it.name.contains(arg, true) }.takeIf { it >= 0 }
                if (idx == null) { out("✗ нода «$arg» не найдена — поищи: nodes $arg"); return }
                toJournal("выбрана ${nodeLine(idx, nodes[idx])}")
                switchServer(idx)
            }
            "ping", "пинг" -> { out("меряю ноды…$toLog"); repingAll() }
            "diag", "probe", "разбор" -> { out("разбираю линию до ноды…$toLog"); probeActive() }
            "flow", "поток" ->
                if (connState.intValue != 2) out("✗ туннель не поднят — разбирать нечего (connect)")
                else {
                    out("смотрю соединения…$toLog")
                    startService(Intent(this, ZenVpnService::class.java).apply { action = ZenVpnService.ACTION_FLOW })
                }
            "net", "сеть" -> { out("опрашиваю сеть…$toLog"); sniffRegime() }
            "dns" -> { out("проверяю DNS…$toLog"); checkDns() }
            "leaks", "утечки" -> showLeaks.value = true
            "subs", "update", "подписки" -> { out("обновляю подписки…$toLog"); loadServers() }
            "cores", "ядра" -> {
                out("спрашиваю сервер ядер…")
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val left = com.zen.blaster.core.CoreAuto.run(this@MainActivity, force = true) { m -> runOnUiThread { log(m); out(m) } }
                    runOnUiThread {
                        when {
                            left == null -> out("✗ сервер ядер не ответил (storage-mess.online) — попробуй позже")
                            left.isEmpty() -> out("ядра свежие — ставить нечего")
                            else -> out("ждут: ${com.zen.blaster.core.CoreAuto.offerText(left)} " +
                                "(Xray по мобильной сети сам не качаем — Настройки → Ядра)")
                        }
                    }
                }
            }
            "tail", "хвост" -> {
                val n = arg.toIntOrNull()?.coerceIn(1, 200) ?: 20
                logLines.takeLast(n).forEach { cliOut("    $it") }
                if (logLines.isEmpty()) out("журнал пуст")
            }
            "report", "journal", "журнал" -> { out("кладу отчёт в журнал…$toLog"); dumpJournal() }
            "share", "отправить" -> shareJournal()
            "clear", "cls" -> cliLines.clear()
            "ver", "version", "версия" -> {
                out("Zen Nitro ${packageManager.getPackageInfo(packageName, 0).versionName}")
                out("sing-box ${io.nekohasekai.libbox.Libbox.version()} · Xray ${XrayEngine.version(this, builtin = false)}")
            }
            "proxy", "прокси" -> {
                val m = prefs.tunnelMode
                out("режим: " + TUNNEL_MODES.first { it.first == m }.second)
                if (m == "tun") out("локального прокси нет — включить: set mode tun+proxy")
                else {
                    out("адрес 127.0.0.1 · порт ${Prefs.PROXY_PORT} · SOCKS5 и HTTP")
                    if (prefs.localAuth) out("логин ${prefs.localUser} · пароль " +
                        (if (arg == "show") prefs.localPass else "скрыт (proxy show — показать)"))
                    else out("без пароля — включить: set auth on")
                }
            }
            "mem", "память" -> {
                val x = MemTune.xrayMb()
                out("Zen и sing-box: ${MemTune.appMb()} МБ · Xray: " + (if (x >= 0) "$x МБ" else "не запущен"))
                out("предел: " + (if (prefs.memLimitMb > 0) "${prefs.memLimitMb} МБ" else "авто") + " · сборка мусора: ${prefs.gcMode}")
            }
            "hello", "привет" -> {
                if (connState.intValue != 2) { out("✗ сначала подключись — опыт идёт через туннель (connect)"); return }
                val sec = arg.toIntOrNull()?.coerceIn(20, 180) ?: 60
                out("здороваюсь с ИИ РКН: два прогона по $sec с (≈${sec * 2 / 60 + 1} мин, ~50–200 МБ трафика)…")
                val actRef = java.lang.ref.WeakReference(this)
                kotlin.concurrent.thread(name = "zen-aiprobe", isDaemon = true) {
                    com.zen.blaster.core.AiProbe.run(sec, say = { m ->
                        actRef.get()?.let { a -> a.runOnUiThread { a.cliOut("  $m"); a.log(m) } }
                    })
                }
            }
            "shaper", "шейпер", "tune", "подборщик" -> {
                if (arg.lowercase() == "forget") { com.zen.blaster.core.Shaper.forget(prefs); out("🧬 опыт шейпера забыт"); return }
                if (arg.lowercase() == "now") {
                    if (connState.intValue != 2) { out("✗ туннель не поднят — пересобирать нечего (connect)"); return }
                    out("🧬 пересобираю форму пакетов на этой ноде…$toLog")
                    startService(Intent(this, ZenVpnService::class.java).apply { action = ZenVpnService.ACTION_RESHAPE })
                    return
                }
                out("🧬 шейпер: " + mapOf("off" to "выключен", "advise" to "советует", "auto" to "подбирает сам")[prefs.autoTune] +
                    " · промахов подряд ${prefs.tuneMisses}/6")
                com.zen.blaster.core.Shaper.live?.let { l ->
                    out("сейчас: ${l.shape.text(l.space)}" +
                        if (l.shape != l.base) " (твоё: ${l.base.text(l.space)})" else " — твои настройки")
                }
                val s = com.zen.blaster.core.Shaper.summary(prefs)
                if (s.isEmpty()) out("пока ничего не выучил — нужны подключения к Reality/TLS/XHTTP/Hysteria2-нодам через Xray")
                else { out("лучшие формы (средняя награда 0–1 × сеансов):"); s.forEach { out(it) } }
                out("награда: 0 — не встала; 0,3+ — встала и замёрзла (чем позже, тем больше); 0,7+ — дожила без заморозки")
            }
            "audit", "аудит" -> {
                out("проверяю…")
                val actRef = java.lang.ref.WeakReference(this)
                val prefsSnap = prefs
                val up = connState.intValue == 2
                kotlin.concurrent.thread(name = "zen-audit", isDaemon = true) {
                    val r = com.zen.blaster.core.SelfAudit.run(prefsSnap, up)
                    actRef.get()?.let { a -> a.runOnUiThread { r.forEach { a.cliOut("  $it") } } }
                }
            }
            "brain", "мозг" -> {
                if (arg.lowercase() == "forget") { com.zen.blaster.core.WatchBrain.forget(prefs); out("🧠 опыт сторожа забыт — снова решаю по журналу 15–22.11"); return }
                com.zen.blaster.core.WatchBrain.summary(prefs).forEach { out(it) }
                out("действия: wait — жду · reset — сброс соединений · respawn — встряска с Xray · rebuild — переподъём; ноды не трогаю")
                out("забыть опыт — brain forget · выключить — set brain off")
            }
            "route", "маршруты" -> {
                fun c(s: String) = s.lines().count { it.substringBefore('#').isNotBlank() }
                out("блок: ${c(prefs.routeBlock)} · через туннель: ${c(prefs.routeProxy)} · напрямую: ${c(prefs.routeDirect)} · реклама: " +
                    (if (prefs.adBlock) "блок" else "пропускать"))
                out("списки — Настройки → Маршрутизация")
            }
            "themes", "темы" -> ZEN_THEMES.forEach {
                out("${it.id.padEnd(9)} ${it.name} — ${it.about}" + (if (it.id == prefs.themeId) "  ✓" else ""))
            }
            "get" -> {
                fun f(b: Boolean) = if (b) "on" else "off"
                out("mux ${f(prefs.muxOn)} · frag ${f(prefs.fragOn)} · quic ${f(prefs.blockQuic)} · armor ${f(prefs.armor)}")
                out("fp ${prefs.tlsFpChoice} · stack ${prefs.tunStack} · autoswitch ${f(prefs.autoSwitchNode)} · " +
                    "killswitch ${f(prefs.killSwitch)}")
                out("mode ${prefs.tunnelMode} · auth ${f(prefs.localAuth)} · theme ${prefs.themeId}")
                out("antiml ${f(prefs.antiMl)} · adblock ${f(prefs.adBlock)} · mem ${prefs.memLimitMb} · gc ${prefs.gcMode}")
                out("ipv6 ${f(prefs.ipv6)} · google6 ${f(prefs.googleV6Auto)}" + prefs.googleExit(Stats.server.value)?.let {
                    " · Google видит «${Stats.server.value}»: IPv4 ${it.v4.ifEmpty { "?" }}, IPv6 ${it.v6.ifEmpty { "нет" }}" }.orEmpty())
            }
            "set" -> {
                val k = parts.getOrNull(1)?.lowercase().orEmpty()
                val v = parts.getOrNull(2).orEmpty()
                val b = onOff(v)
                val done = when (k) {
                    "mux" -> b?.let { prefs.muxOn = it }
                    "frag" -> b?.let { prefs.fragOn = it }
                    "quic" -> b?.let { prefs.blockQuic = it }
                    "ipv6" -> b?.let { prefs.ipv6 = it }
                    "google6" -> b?.let { prefs.googleV6Auto = it }
                    "autoswitch" -> b?.let { prefs.autoSwitchNode = it }
                    "mode" -> when (v.lowercase()) {
                        "tun" -> "tun"; "tun+proxy", "tun_proxy", "tunproxy", "both" -> "tun_proxy"
                        "proxy" -> "proxy"; else -> null
                    }?.let { switchTunnelMode(it) }
                    "auth" -> b?.let { prefs.localAuth = it }
                    "antiml" -> b?.let { prefs.antiMl = it }
                    "tune" -> v.lowercase().takeIf { it in setOf("off", "advise", "auto") }?.let { prefs.autoTune = it; prefs.tuneMisses = 0 }
                    "adblock" -> b?.let { prefs.adBlock = it }
                    "brain" -> b?.let { prefs.smartWatch = it }
                    "fakeip" -> b?.let { prefs.fakeIp = it; dnsModeState.value = prefs.dnsMode }
                    "mem" -> v.toIntOrNull()?.takeIf { it == 0 || it in 32..1024 }?.let { prefs.memLimitMb = it }
                    "gc" -> v.lowercase().takeIf { it in setOf("eco", "normal", "fast") }?.let { prefs.gcMode = it }
                    "theme" -> ZEN_THEMES.firstOrNull { it.id == v.lowercase() }
                        ?.let { prefs.themeId = it.id; setZenTheme(it.id) }
                    "killswitch" -> b?.let { prefs.killSwitch = it }
                    "armor" -> b?.let { prefs.armor = it }
                    "fp" -> v.lowercase().takeIf { it in setOf("light", "ios", "chrome", "firefox") }
                        ?.let { prefs.tlsFpChoice = it }
                    "stack" -> v.lowercase().takeIf { it in setOf("auto", "gvisor", "system", "mixed") }
                        ?.let { prefs.tunStack = it }
                    else -> null
                }
                if (done == null) out("✗ не понял «set $k $v» — подробно: helpzen set")
                else {
                    prefs.applyTuning()
                    toJournal("$k = ${v.lowercase()} — " + when (k) {
                        "theme" -> "тема включена"
                        "mode" -> if (connState.intValue != 0) "переподключаюсь в новом режиме" else "режим выбран"
                        else -> "применится при следующем подключении (сейчас: reconnect)"
                    })
                }
            }
            else -> out("✗ нет такой команды: $c — список: help, подробно: helpzen")
        }
    }

    private fun autoSelectBest() {
        val best = nodes.withIndex()
            .filter { it.value.ping in 1..899 && it.value.supported() }
            .minByOrNull { it.value.ping }
        if (best != null) { switchServer(best.index)
            log("🚀 Авто-выбор: ${best.value.name} (${best.value.ping} ms)") }
        else log("⚠️ Нет живых нод")
    }
}
