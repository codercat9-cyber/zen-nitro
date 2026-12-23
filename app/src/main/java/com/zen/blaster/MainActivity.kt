package com.zen.blaster

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.AltRoute
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.zen.blaster.core.ConfigBuilder
import com.zen.blaster.core.Prefs
import com.zen.blaster.core.MemTune
import com.zen.blaster.core.Stats
import com.zen.blaster.core.Subscriptions
import com.zen.blaster.core.XrayEngine
import com.zen.blaster.model.Node
import com.zen.blaster.model.Subscription
import com.zen.blaster.ui.*
import com.zen.blaster.vpn.ZenAwgService
import com.zen.blaster.vpn.ZenVpnService
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Готовые метки для нод: метка — подсказка человеку, куда эта нода годится.
private val NODE_LABEL_PRESETS = listOf(
    "🤖 AI" to "для нейросетей — чистый зарубежный выход",
    "🎬 Видео" to "YouTube и стримы",
    "🎮 Игры" to "низкий пинг",
)

class MainActivity : ComponentActivity() {

    private lateinit var prefs: Prefs
    private val nodes = mutableStateListOf<Node>()
    private val logLines = mutableStateListOf<String>()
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
    private var subsLoadingAt = 0L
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

    // ПРИМЕТА НОДЫ — по ней сводим повторы и узнаём ноду после обновления.
    //
    // Раньше приметой были только подписка, адрес с портом и имя. На одном
    // хосте провайдер держит несколько разных серверов — например Reality
    // поверх XHTTP и обычный VLESS-TLS, — и у них совпадает всё, кроме
    // протокола с транспортом. Такие ноды считались одной и той же, и при
    // сведении повторов лишние молча выбрасывались: подписка Sirius отдавала
    // 15 серверов, а в списке оставалось 8.
    //
    // Протокол и транспорт в примету входят, а вот путь, SNI и ключи — нет:
    // одну и ту же ноду разные клиенты подписки отдают то ссылкой, то JSON'ом,
    // и мелкие расхождения разбора раздвоили бы её на пустом месте.
    private fun nodeKey(n: Node): String =
        "${n.sub}|${n.type}|${n.transport}|${n.addr}:${n.port}|${n.name}"

    // Та же примета, но БЕЗ адреса: по ней узнаём ноду, которая просто
    // переехала на другой IP. Для сведения повторов такой ключ не годится
    // (у одного провайдера бывают тёзки — «🇧🇪Belgium [Hysteria2]» в списке
    // fastlanehosting встречается дважды), но чтобы отличить переезд от
    // исчезновения — ровно то, что нужно.
    // Паспорт сервера без имени и подписки — по нему сводятся зеркала.
    // ВСЕ параметры подключения: провайдеры отдают варианты одного сервера,
    // отличающиеся только режимом XHTTP, flow или отпечатком, — это разные
    // ноды, склеивать можно лишь точные копии (первая версия ключа на живых
    // подписках 31.10 склеила 22 ноды из 144 — слишком жадно).
    private fun serverKey(n: Node): String = listOf(
        n.type, n.transport, "${n.addr}:${n.port}", n.uuid, n.auth, n.password, n.method,
        n.encryption, n.sni, n.pbk, n.sid, n.spx, n.pqv, n.flow, n.path, n.host, n.serviceName, n.alpn,
        n.security, n.fp, n.obfs, n.obfsPw, n.mode, n.extra, n.fm, n.hopPorts, n.seed, n.headerType,
        n.alterId.toString(), n.insecure.toString(), n.cc
    ).joinToString("|")

    private fun movedKey(n: Node): String =
        "${n.sub}|${n.type}|${n.transport}|${n.name}"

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
    // Список профилей Amnezia: адрес сервера и оценка пинга (по имени профиля).
    private val awgIp = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private val awgPing = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    private val engine = mutableIntStateOf(0)        // 0 — sing-box/Xray, 1 — Amnezia
    private var pendingAwg: String? = null

    // Ядро Amnezia живёт в отдельном процессе, поэтому шлёт состояние
    // broadcast'ами — обычный колбэк через границу процесса не пролезет.
    private val awgReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) {
            if (i == null) return
            // В журнал строку уже записала сама служба (процесс :awg) — здесь только экран.
            i.getStringExtra(ZenAwgService.B_LOG)?.let { log(it, journal = false) }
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
            if (i.hasExtra(ZenAwgService.B_CONNECTED)) {
                val on = i.getBooleanExtra(ZenAwgService.B_CONNECTED, false)
                connState.intValue = if (on) 2 else 0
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
        if (com.zen.blaster.core.Transfer.tryRestoreIfEmpty(this, prefs)) {
            com.zen.blaster.core.Blackbox.note("📦 подписки и профили автоматически восстановлены из zen-auto-backup.json")
        }
        com.zen.blaster.core.Transfer.autoBackup(this, prefs)
        com.zen.blaster.core.MemTune.applyEnv(this)   // до первой загрузки libbox (Go читает env раз)
        setZenTheme(prefs.themeId)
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

        ZenVpnService.onLog = { runOnUiThread { log(it) } }
        ZenVpnService.onCoreReject = { k -> if (k == "reality-xray") xrayRealCert = true else coreRejected = true }
        // Служба сама ушла на другую ноду — показать это в списке и на главной.
        ZenVpnService.onNodeSwitch = { runOnUiThread { restoreSelection(); pingTick.intValue++ } }
        ZenVpnService.onState = { on -> runOnUiThread {
            // Служба погасла из-за сбоя подъёма (Xray не принял конфиг, ядро
            // упало на старте) посреди подключения — это провал попытки, а не
            // «выключили»: держим «Подключение…», сторож сам пойдёт дальше.
            connState.intValue = if (on) 2
                else if (ZenVpnService.failStop && connState.intValue == 1) 1 else 0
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
        kotlin.concurrent.thread(name = "zen-exitlog", isDaemon = true) { com.zen.blaster.core.ExitLog.record(this) }
        com.zen.blaster.core.Blackbox.note(
            "▶ приложение открыто · ${com.zen.blaster.core.NetInfo.line(this)}")

        // Сначала показываем кэш — приложение открывается со списком серверов
        // сразу, даже если сеть лежит и подписки не ответят.
        val dismissed = prefs.dismissedNodes()
        nodes.addAll(prefs.cachedNodes().filterNot { dismissKey(it) in dismissed })
        restoreSelection()
        relabel()
        checkCoresQuietly()

        setContent { ZenTheme { HomeScreen() } }
        autoRefreshSubs()
        // Сначала показываем то, что уже знаем с прошлого раза, — кнопка
        // появляется мгновенно. Поход в сеть идёт следом и молча уточняет.
        update.value = com.zen.blaster.core.Updater.cached(this)
        checkUpdate(force = false)
        // Конфиг Amnezia могли открыть «поделиться» из файлового менеджера.
        intent?.let { handleImportIntent(it) }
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
                if (force) log("✔ Обновлений нет, стоит свежая версия")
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
            prefs.addSubscription(name, u)
            added++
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

    // Кнопка-действие в шапке списка. Рамка вместо голого слова: видно, что
    // это кнопка, и в неё проще попасть пальцем.
    @Composable
    private fun ActionChip(label: String, onClick: () -> Unit) {
        val shape = RoundedCornerShape(50)
        Text(label, color = ZenCyan, fontSize = 13.sp, maxLines = 1,
            modifier = Modifier
                .clip(shape)
                .border(1.dp, ZenCyan.copy(alpha = 0.45f), shape)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp))
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        // Перенос из второй версии Zen: перечитать подписки и профили Amnezia.
        if (i.getBooleanExtra(TransferActivity.RELOAD, false)) {
            awgProfiles.clear(); awgProfiles.addAll(prefs.awgProfiles())
            loadServers(); return
        }
        handleImportIntent(i)
    }

    // Возврат в приложение (из шторки, из недавних, после сворачивания) должен
    // показывать РЕАЛЬНОЕ состояние туннеля, а не то, что осталось в памяти.
    override fun onResume() {
        super.onResume()
        val on = if (engine.intValue == 1) prefs.awgRunning && vpnActive() else ZenVpnService.isConnected
        when {
            on && connState.intValue != 2 -> {
                connState.intValue = 2
                if (Stats.since.value == 0L) Stats.since.value = System.currentTimeMillis()
                if (Stats.server.value.isEmpty()) Stats.server.value =
                    if (engine.intValue == 1) awgProfiles.getOrNull(selectedAwg.intValue)?.name.orEmpty()
                    else nodes.getOrNull(selected.intValue)?.name.orEmpty()
            }
            !on && engine.intValue != 1 && (ZenVpnService.active || ZenVpnService.running) && !ZenVpnService.blocked -> {
                if (connState.intValue == 2) connState.intValue = 1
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
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val f = java.io.File(filesDir, "crash.log")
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
        val f = java.io.File(filesDir, "crash.log")
        if (!f.exists()) { log("✅ Файл падений пуст — с момента установки не падало"); return }
        log("=== журнал падений (${f.length()} байт) ===")
        f.readText().takeLast(4000).lines().forEach { if (it.isNotBlank()) log(it) }
    }

    // Список на вкладке LOGS живёт в памяти и умирает вместе с приложением.
    // Всё то же самое зеркалим в чёрный ящик: во время сеанса — целиком,
    // вне его — только жалобы (см. Blackbox).
    private fun log(msg: String, journal: Boolean = true) {
        logLines.add(msg); if (logLines.size > 300) logLines.removeAt(0)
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
                logLines.add("⚡ Сервер не принимает подменённое имя (сертификат свой) — сразу пробую с родным именем, подмену этой ноде больше не предлагаю")
                com.zen.blaster.core.Blackbox.note("⚡ подмена имени отвергнута сервером (peer cert) — сразу без подмены, нода запомнена")
                lifecycleScope.launch {
                    stopTunnel(); kotlinx.coroutines.delay(900)
                    connState.intValue = 1
                    toggleConnect(force = true, noFront = true)
                }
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

    private fun loadServers() {
        // Двойное нажатие — не два похода в сеть. Но и не тишина: раньше
        // кнопка в этот момент молча ничего не делала, и выглядело это как
        // «обновить сломалась». А если прошлая загрузка почему-то повисла
        // дольше двух минут — не держим кнопку мёртвой, начинаем заново.
        if (subsLoading.value && System.currentTimeMillis() - subsLoadingAt < 120_000) {
            log("⏳ Подписки уже обновляются — дождитесь")
            // Видно на месте, а не только во вкладке логов: иначе кнопка
            // выглядит сломанной (жалоба 01.11.2026).
            toast("Подписки уже обновляются — подожди немного")
            return
        }
        log("Загружаю подписки…")
        pickerStatus.value = "обновляю подписки…"
        subsLoading.value = true
        subsLoadingAt = System.currentTimeMillis()
        lifecycleScope.launch {
            // Флаг снимаем в любом случае: иначе одна упавшая подписка
            // оставила бы значок крутиться навсегда.
            try {
            // Ручные ссылки идут теми же путями, что и подписки: парсер
            // Subscriptions понимает и голый vless://, и адрес подписки.
            val allSources = prefs.wlLinks().map { Subscription(WL_GROUP, it) } +
                prefs.subscriptions() +
                prefs.manualLinks().map { Subscription("Свои ссылки", it) }
            // ОДНА ССЫЛКА — ОДИН ИСТОЧНИК.
            //
            // 31.10: ссылка «Rem-iCDN» стояла и в белом списке, и в подписках.
            // Её тянули дважды и показывали одну ноду в двух группах. Тянем
            // один раз; первым в списке идёт белый список — он и остаётся:
            // аварийная пометка даёт ноде больше, чем обычная подписка.
            val seenUrls = HashSet<String>()
            val sources = allSources.filter { seenUrls.add(it.url.trim().trimEnd('/')) }
            if (sources.size < allSources.size) {
                val twice = (allSources - sources.toSet()).joinToString(", ") { "«${it.name}»" }
                log("♊ Одна и та же ссылка добавлена дважды: $twice — тяну один раз")
                com.zen.blaster.core.Blackbox.note("♊ повтор ссылки подписки: $twice — тяну один раз")
            }
            // На сотовой связи замер идёт щадящим шагом: полный веер по всему
            // списку отнимает у туннеля минуту эфира.
            // Пинг всего списка — не чаще раза в полчаса. Подписки тянутся при
            // каждом открытии приложения, и раньше вместе с ними каждый раз
            // шёл полный замер двухсот серверов: отсюда и нагрузка, и список,
            // который перерисовывался всякий раз, как его откроешь.
            val pingDue = System.currentTimeMillis() - prefs.lastPingAll >= PING_EVERY
            val fresh = Subscriptions.loadAll(sources,
                gentle = com.zen.blaster.core.NetInfo.snapshot(this@MainActivity).mobile,
                measure = pingDue)
            // Подписки, получившие имя от своей панели, — запоминаем навсегда.
            for ((url, name) in Subscriptions.renamed) prefs.renameSubscription(url, name)
            // Дальше сверка ответов идёт по ИМЕНАМ подписок — берём новые.
            // Прошлые ноды переименованной подписки переводим под новое имя,
            // если оно однозначно: иначе они ушли бы в «промолчала» и встали
            // в список второй копией рядом со свежими.
            val srcs = sources.map { s -> Subscriptions.renamed[s.url]?.let { Subscription(it, s.url) } ?: s }
            val byOld = sources.zip(srcs).filter { it.first.name != it.second.name }
                .groupBy({ it.first.name }, { it.second.name })
            for (n in nodes) byOld[n.sub]?.distinct()?.singleOrNull()?.let { n.sub = it }
            if (pingDue && fresh.isNotEmpty()) prefs.lastPingAll = System.currentTimeMillis()
            com.zen.blaster.core.Blackbox.note(
                if (pingDue) "📡 пинги серверов перемерены"
                else "📡 пинги свежие (${(System.currentTimeMillis() - prefs.lastPingAll) / 60_000} мин) — не перемеряю")
            // Что панели сказали вместо нод — «лимит устройств», «подписка
            // закончилась». На заголовок подписки и всплывашкой: человек должен
            // видеть, что ноды этой подписки — старые и могут не работать.
            val gotNames = fresh.map { it.sub }.toSet()
            val stubbed = srcs.filter { it.name !in gotNames }
                .mapNotNull { src -> Subscriptions.stubs[src.url]?.let { src.name to it } }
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
            val rescued = mutableListOf<Node>()
            // Спасаем ГРУППУ, а не каждую ссылку.
            //
            // Аварийные ссылки все носят одно имя группы. Раньше цикл шёл по
            // источникам и на каждой ссылке добавлял ВЕСЬ прошлый список этой
            // группы заново: четыре ссылки — четыре копии. Список удваивался
            // с каждым обновлением (12 → 48 → 96), одни и те же ноды стояли
            // подряд по пять раз.
            val handled = mutableSetOf<String>()
            for (src in srcs) {
                if (!handled.add(src.name)) continue
                if ((gotBySub[src.name]?.size ?: 0) > 0) continue
                val prev = nodes.filter { it.sub == src.name }
                if (prev.isEmpty()) continue
                rescued += prev
                log("⚠️ «${src.name}» промолчала — оставляю прошлые ${prev.size}")
            }
            // НОДЫ, КОТОРЫЕ ПРОПАЛИ ИЗ ПОДПИСКИ, НЕ УДАЛЯЕМ СРАЗУ.
            //
            // Провайдер убирает сервер из выдачи, когда тот лёг: авария в
            // ЦОДе, переезд, блокировка. Со стороны это выглядит так, будто
            // сервер испарился — был вчера и нет сегодня, а вернётся ли он и
            // когда, узнать неоткуда: в подписке его просто нет.
            //
            // Держим такие ноды в списке с датой пропажи. Вернёт провайдер —
            // пометка снимется сама на ближайшем обновлении. Не вернёт за
            // неделю — уберём совсем, чтобы список не превращался в архив.
            //
            // Спасённые (из молчавшей подписки) сюда НЕ попадают: там источник
            // вообще не ответил, и делать вывод о судьбе конкретной ноды
            // нельзя. Пропажа считается только по подпискам, которые ответили.
            val answered = srcs.map { it.name }.filter { (gotBySub[it]?.size ?: 0) > 0 }.toSet()
            val freshKeys = fresh.map { nodeKey(it) }.toSet()
            // Примета БЕЗ адреса. Нода, у которой сменился только IP, — это та
            // же нода, а не пропавшая плюс новая. Провайдеры с ротацией адресов
            // иначе каждый раз «теряют» половину списка: в журнале 4 сентября
            // одиннадцать нод fastlanehosting уходили в пропавшие и тут же
            // возвращались, и так по кругу весь день.
            val freshMoved = fresh.map { movedKey(it) }.toSet()
            val now = System.currentTimeMillis()
            val GONE_TTL = 7L * 24 * 60 * 60 * 1000      // неделя
            val vanished = mutableListOf<Node>()
            // Адреса, которые ЕСТЬ в свежей выдаче. По ним узнаём ноду,
            // которую провайдер переименовал: адрес и порт те же, имя другое.
            val freshAddrs = fresh.map { "${it.sub}|${it.addr}:${it.port}" }.toSet()
            for (n in nodes) {
                if (n.sub !in answered) continue          // источник промолчал
                val key = nodeKey(n)
                if (key in freshKeys) continue            // на месте
                if (movedKey(n) in freshMoved) continue   // на месте, сменила адрес
                // ПЕРЕИМЕНОВАННАЯ — ЭТО НЕ ВТОРАЯ НОДА, А ТА ЖЕ САМАЯ.
                //
                // Провайдер переименовывает ноды когда захочет: у Сириуса
                // «ICEbreaker» разом потеряла ведущий пробел и заодно сменила
                // тип на Reality-XHTTP. Старая запись оставалась в списке
                // призраком — тот же адрес, то же имя с точностью до пробела,
                // но помеченная «нет ответа». Человек видел в списке два
                // одинаковых сервера и не понимал, который живой. Свежая
                // версия уже в списке, призрак выбрасываем.
                if ("${n.sub}|${n.addr}:${n.port}" in freshAddrs) continue
                if (n.gone && now - n.goneAt > GONE_TTL) continue   // ждали неделю, хватит
                if (!n.gone) { n.gone = true; n.goneAt = now }
                vanished += n
            }
            if (vanished.isNotEmpty()) {
                log("🕳 Не пришло в выдаче: ${vanished.size} — из списка НЕ убираю")
                vanished.take(5).forEach { log("   ${it.name} (${it.sub})") }
                com.zen.blaster.core.Blackbox.note(
                    "🕳 не пришли в выдаче: " + vanished.joinToString(", ") { "«${it.name}»" }.take(300))
            }
            // Вернувшиеся — снимаем пометку молча.
            fresh.forEach { it.gone = false; it.goneAt = 0L }

            // И на всякий случай убираем повторы вообще: одна и та же нода
            // может прийти из двух источников сразу.
            val beforeDedup = fresh.size + rescued.size + vanished.size
            val sameSub = (fresh + rescued + vanished).distinctBy { nodeKey(it) }
            // ЗЕРКАЛА: ОДИН СЕРВЕР ИЗ РАЗНЫХ ПОДПИСОК — ОДНА СТРОКА.
            //
            // Ключ nodeKey начинается с имени подписки, и одна и та же нода из
            // двух источников (зеркальные адреса одной панели, белый список и
            // подписка) не сводилась никогда — в списке стояли близнецы.
            // Сводим по «паспорту» сервера: тип, транспорт, адрес, порт, ключ
            // доступа, имя для TLS и путь. Разные ключи доступа к одному
            // серверу — разные ноды, их не трогаем. Оставляем живую копию,
            // а из живых — аварийную, потом подписку, потом ручную ссылку.
            // Конфиг-группа (raw) при сведении не теряется: какая бы копия ни
            // осталась, запасные серверы провайдера едут с ней.
            val rawOf = (fresh + rescued + vanished).filter { it.raw.isNotEmpty() }
                .associate { serverKey(it) to it.raw }
            val deduped = sameSub
                .sortedWith(compareBy({ it.gone },
                    { when (it.sub) { WL_GROUP -> 0; "Свои ссылки" -> 2; else -> 1 } }))
                .distinctBy { serverKey(it) }
                .map { n -> if (n.raw.isEmpty()) rawOf[serverKey(n)]?.let { n.copy(raw = it) } ?: n else n }
            if (deduped.size < sameSub.size)
                com.zen.blaster.core.Blackbox.note(
                    "♊ один сервер в нескольких подписках: ${sameSub.size} → ${deduped.size}")
            // Убранные крестиком не возвращаем, даже если панель их отдаёт.
            val dismissed = prefs.dismissedNodes()
            val list = deduped
                .filterNot { dismissKey(it) in dismissed }
                .sortedWith(compareBy(
                { it.sub },
                { it.badge() },
                { if (it.ping in 1..899) it.ping else 100000 }
            ))
            // Сколько срезало сведение повторов. Строка нужна, чтобы такую
            // пропажу было видно сразу: подписка отдаёт 15 нод, в списке 8 —
            // и без этой цифры непонятно, потерялись они при разборе или при
            // сведении.
            if (beforeDedup > deduped.size)
                com.zen.blaster.core.Blackbox.note(
                    "♊ повторы сведены: $beforeDedup → ${deduped.size}")
            // Помечаем аварийные ноды: по этому флагу к ним применяется
            // отдельный, консервативный набор параметров.
            list.forEach { it.wl = it.sub == WL_GROUP }
            // Переносим уже измеренные пинги на совпадающие ноды, чтобы список
            // не «моргал» в «—» после каждого обновления.
            //
            // По адресу, а не по имени: пинг — это время до адреса, и имя тут
            // ни при чём. А имена провайдеры меняют — у переименованной ноды
            // цифра пропадала бы до следующего замера.
            //
            // Удачную свежую цифру держим и тогда, когда свежий замер дал
            // осечку: «999» или «-1» после одной осечки — это морось, а не
            // новость. Час без удачного ответа — тогда уже говорим как есть.
            val old = nodes.associateBy { traitKey(it) }
            val nowMs = System.currentTimeMillis()
            list.forEach { n ->
                old[traitKey(n)]?.let { prev ->
                    val prevFresh = prev.pingAt > 0L &&
                        nowMs - prev.pingAt <= com.zen.blaster.core.Subscriptions.PING_HOLD
                    if (n.ping !in 1..899 && (prevFresh || n.ping < 0)) {
                        n.ping = prev.ping; n.pingExact = prev.pingExact; n.pingAt = prev.pingAt
                    }
                    // История молчания и отметка «через неё поднимался туннель»
                    // живут в старом объекте: при обновлении подписки ноды
                    // пересоздаются с нуля, и без переноса счётчик обнулялся бы
                    // каждый раз — глухую было бы не отличить от той, что
                    // промолчала впервые.
                    if (n.silentTries == 0) n.silentTries = prev.silentTries
                    if (n.lastOkAt == 0L) n.lastOkAt = prev.lastOkAt
                }
            }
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
            val rescuedSubs = rescued.map { it.sub }.toSet()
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
                            log("   ссылка: ${u.length} символов, хвост …${u.takeLast(14)}")
                            log("   Пробовал представиться: Happ, v2rayNG, Streisand, Shadowrocket,")
                            log("   sing-box, NekoBox, браузером — панель не дала ни одной ноды.")
                            log("   Скорее всего подписка кончилась, либо адрес обрезан при копировании.")
                        }
                        else ->
                            log("   Формат не распознан. Нужны vless://, hysteria2://, trojan://, ss://, tuic:// или https://")
                    }
                } else log("   ${src.name}: $cnt")
            }
            prefs.cacheNodes(list)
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
            com.zen.blaster.core.Subscriptions.report.toList()
                .forEach { com.zen.blaster.core.Blackbox.note("   $it") }
            // Резолвер, который назвала подписка. Запоминаем всегда — даже
            // если человек сейчас выбрал другой: передумает, и «Авто» уже
            // будет знать, что подставить.
            // Лимиты подписок (сколько ГБ и дней осталось) — запомнить и показать.
            com.zen.blaster.core.Quotas.merge(prefs, com.zen.blaster.core.Subscriptions.quotas)
            quotaTick.intValue++
            val advised = com.zen.blaster.core.Subscriptions.subDns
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
            val lost = com.zen.blaster.core.Subscriptions.unparsed.toList()
            if (lost.isNotEmpty()) {
                log("⚠️ Не разобрано ссылок: ${lost.size} — эти серверы потеряны")
                lost.take(5).forEach { log("   $it") }
                if (lost.size > 5) log("   …и ещё ${lost.size - 5}")
            }
            } finally {
                subsLoading.value = false
                if (pickerStatus.value == "обновляю подписки…")
                    pickerStatus.value = "обновить не вышло — подробности во вкладке «Журнал»"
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
            val sorted = nodes.sortedWith(compareBy({ it.badge() },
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
        if (!manual && System.currentTimeMillis() - (lineProbedAt[k] ?: 0L) < 2 * 60_000L) return
        lineProbedAt[k] = System.currentTimeMillis()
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
            val http = okhttp3.OkHttpClient.Builder()
                .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
                .callTimeout(14, java.util.concurrent.TimeUnit.SECONDS)
                .proxy(java.net.Proxy.NO_PROXY).build()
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
        val config = ConfigBuilder.build(
            n, prefs.geoRouting, prefs.ipv6, vpnOn, dpiOn, prefs.geoDir(), prefs.armor, viaXray,
            proxyMode, front,
            hyDown = brutal().first,
            hyUp = brutal().second,
            slowLink = com.zen.blaster.core.NetInfo.slowMobile(this),
            // Приложения мимо туннеля — только при включённом обходе РУ:
            // один переключатель на обе половины, сайты и приложения.
            bypassApps = if (prefs.geoRouting) prefs.splitApps() else emptySet(),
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
            lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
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
                if (connState.intValue != 0) toggleConnect(force = true)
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
        lifecycleScope.launch {
            kotlinx.coroutines.delay(900)
            connState.intValue = 1
            connectAwg()
        }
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
        lifecycleScope.launch {
            kotlinx.coroutines.delay(900)
            connState.intValue = 1
            toggleConnect(force = true)
        }
    }

    // Гасим ядро sing-box всегда, а ядро Amnezia — только если оно вообще
    // запускалось: startService в чужой процесс поднимает его на ровном месте.
    private fun stopTunnel() {
        startService(Intent(this, ZenVpnService::class.java).apply { action = ZenVpnService.ACTION_STOP })
        if (engine.intValue == 1 || prefs.lastAwg.isNotEmpty())
            ZenAwgService.stopAll(this)
        connState.intValue = 0
    }

    // ------------------------------------------------------------- UI

    @Composable
    private fun HomeScreen() {
        var tab by remember { mutableIntStateOf(0) }
        Scaffold(
            containerColor = ZenBg,
            topBar = { TopBar() },
            bottomBar = {
                // Навбар как у Amnezia: только иконки, без подписей, тонкая линия сверху.
                Column {
                    HorizontalDivider(color = ZenDivider, thickness = 0.5.dp)
                    Row(
                        Modifier.fillMaxWidth().background(ZenBg).padding(vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NavIcon(Icons.Outlined.Home, "Главная", tab == 0) { tab = 0 }
                        NavIcon(Icons.Outlined.Settings, "Настройки", tab == 1) { tab = 1 }
                        NavIcon(Icons.Outlined.Description, "Журнал", tab == 2) { tab = 2 }
                    }
                }
            }
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize().background(ZenBg)) {
                // «Доступно обновление ядер» — на главной, ведёт в Настройки.
                val offer = coreOffer.value
                if (tab == 0 && offer.isNotEmpty())
                    Text("🧩 Доступно обновление ядер: $offer — нажмите, чтобы поставить",
                        color = ZenCyan, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth()
                            .background(ZenCyan.copy(alpha = 0.10f))
                            .clickable { cardOpen[CORES_CARD] = true; jumpToCores.value = true; tab = 1 }
                            .padding(horizontal = 20.dp, vertical = 10.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) { 0 -> HomeTab(); 1 -> SettingsTab(); 2 -> LogsTab() }
                }
            }
        }
        if (showPicker.value) ServerPicker()
        if (showTitleDlg.value) TitleDialog()
        labelFor.value?.let { LabelDialog(it) }
        if (showAppPicker.value) AppPicker()
        if (showModesDlg.value) ModesDialog()
        if (showJournal.value) JournalDialog()
        if (showLeaks.value) LeaksDialog()
        if (showBattery.value) BatteryDialog()
    }

    // ПРОВЕРКА УТЕЧЕК: что о вас видно снаружи.
    //
    // Люди справедливо не верят на слово: выбрал Финляндию, а сайты пишут
    // «Москва». Разбираться приходилось вслепую, потому что источников у
    // такой надписи несколько, и только часть из них вообще связана с VPN.
    // Этот экран показывает все разом и честно говорит, что чинится, а что
    // нет.
    @Composable
    private fun LeaksDialog() {
        var lines by remember { mutableStateOf(listOf<Pair<String, String>>()) }
        var busy by remember { mutableStateOf(true) }

        LaunchedEffect(Unit) {
            busy = true
            val out = mutableListOf<Pair<String, String>>()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val viaTun = if (connState.intValue == 2)
                    com.zen.blaster.core.LocalProbe.where(viaTunnel = true) else null
                val direct = com.zen.blaster.core.LocalProbe.where(viaTunnel = false)

                out += "Через туннель" to (viaTun?.let { "${it.short()} · ${it.ip}" }
                    ?: if (connState.intValue == 2) "не ответил" else "туннель не поднят")
                out += "Напрямую (без VPN)" to (direct?.let { "${it.short()} · ${it.ip}" }
                    ?: "не ответил")

                // Совпадение адресов означает, что трафик идёт мимо туннеля —
                // это и есть настоящая утечка, всё остальное ниже к VPN
                // отношения не имеет.
                if (viaTun != null && direct != null)
                    out += "Итог" to (if (viaTun.ip == direct.ip)
                        "⚠️ УТЕЧКА: адрес одинаковый, трафик идёт мимо туннеля"
                    else "✅ адреса разные — трафик идёт через туннель")

                // Резолверов теперь два, и в разговоре об утечках это как раз
                // существенно: имена сайтов разрешает первый, адрес ноды —
                // второй, и видят их разные люди.
                val rIn = com.zen.blaster.core.DnsChoice.tunnelName(prefs.dnsProvider, prefs.dnsCustom)
                val rPre = com.zen.blaster.core.DnsChoice.preName(prefs.dnsProvider, prefs.dnsCustom)
                out += "Резолвер в туннеле" to rIn
                if (rIn != rPre) out += "Резолвер до туннеля" to rPre
                out += "Часовой пояс" to java.util.TimeZone.getDefault().id
                out += "Язык системы" to java.util.Locale.getDefault().toString()
                val tm = getSystemService(android.content.Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
                out += "Страна SIM" to ((tm?.networkCountryIso ?: "").uppercase()
                    .ifEmpty { "нет SIM" })
            }
            lines = out
            busy = false
        }

        AlertDialog(
            onDismissRequest = { showLeaks.value = false },
            containerColor = ZenCard,
            title = { Text("Что о вас видно снаружи", color = Color.White, fontSize = 17.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (busy) Text("Спрашиваю у внешних служб…", color = ZenGray, fontSize = 13.sp)
                    lines.forEach { (k, v) ->
                        Text(k, color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                        Text(v, color = when {
                            v.startsWith("⚠️") -> ZenRed
                            v.startsWith("✅") -> ZenCyan
                            else -> Color.White
                        }, fontSize = 14.sp)
                    }
                    if (!busy) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "Часовой пояс, язык и SIM видит любой сайт напрямую из системы — " +
                            "им ваш адрес не нужен. Ни один VPN этого не скрывает: " +
                            "«Москва» на сайтах чаще всего именно отсюда, а не из утечки. " +
                            "Google вдобавок помнит ваши прошлые действия — там же, под " +
                            "результатами, есть «Попробовать без персонализации».",
                            color = ZenGray, fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLeaks.value = false }) {
                    Text("Закрыть", color = ZenCyan)
                }
            }
        )
    }

    // Чёрный ящик: что с ним можно сделать руками.
    @Composable
    private fun JournalDialog() {
        val kb = com.zen.blaster.core.Blackbox.size() / 1024
        AlertDialog(
            onDismissRequest = { showJournal.value = false },
            containerColor = ZenCard,
            title = { Text("Журнал отладки", color = Color.White, fontSize = 17.sp) },
            text = {
                Column {
                    Text(
                        "Приложение само записывает каждую попытку подключения: сеть и " +
                        "оператора, ноду, ядро, режимы, ход событий и чем кончилось. " +
                        "Запись идёт на диск и переживает закрытие приложения — именно " +
                        "по ней потом видно, почему нода не поднялась.",
                        color = ZenGray, fontSize = 12.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("Накоплено: $kb КБ", color = ZenCyan, fontSize = 12.sp)
                    Text(com.zen.blaster.core.Blackbox.path(), color = ZenGray, fontSize = 10.sp)
                    Spacer(Modifier.height(12.dp))
                    // Метка ставится в момент странности, а подпись к ней —
                    // одной строкой, пока не забылось.
                    OutlinedTextField(
                        value = markNote.value,
                        onValueChange = { markNote.value = it.take(120) },
                        label = { Text("что случилось (необязательно)", fontSize = 11.sp) },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    // Отступы между пунктами НЕ декоративные. Compose растягивает
                    // область касания у каждого до минимальных 48dp, и при
                    // прежних 10dp зоны наезжали друг на друга на полсантиметра:
                    // человек метил в «пометить», а попадал в «показать здесь».
                    Text("★ пометить этот момент", color = ZenCyan, fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 8.dp).clickable {
                            com.zen.blaster.core.Blackbox.mark(markNote.value.trim().ifEmpty {
                                "${nodes.getOrNull(selected.intValue)?.name ?: "без сервера"} · " +
                                com.zen.blaster.core.NetInfo.line(this@MainActivity)
                            })
                            markNote.value = ""
                            showJournal.value = false
                            toast("Помечено — ищите ★★★ в журнале")
                            log("★ Момент помечен в журнале")
                        })
                    Spacer(Modifier.height(6.dp))
                    Text("показать здесь", color = ZenCyan, fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                            .clickable { showJournal.value = false; dumpJournal() })
                    Spacer(Modifier.height(6.dp))
                    Text("отправить файлом", color = ZenCyan, fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                            .clickable { showJournal.value = false; shareJournal() })
                    Spacer(Modifier.height(6.dp))
                    Text("стереть накопленное", color = ZenRed, fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 8.dp).clickable {
                            com.zen.blaster.core.Blackbox.clear()
                            showJournal.value = false
                            log("🧹 Журнал отладки стёрт — счётчики нод обнулены")
                        })
                }
            },
            confirmButton = {
                TextButton(onClick = { showJournal.value = false }) {
                    Text("Закрыть", color = ZenGray)
                }
            }
        )
    }

    // Показать отчёт прямо на вкладке логов. Хвост, а не весь файл: на экране
    // всё равно читаются последние события, а 300 КБ в список класть незачем.
    private fun dumpJournal() {
        val r = com.zen.blaster.core.Blackbox.report(this)
        val lines = r.lines()
        val head = lines.takeWhile { !it.startsWith("── как оно шло") }
        val tail = lines.drop(head.size).takeLast(150)
        (head + tail).forEach { if (it.isNotBlank()) log(it) }
    }

    // Отдать отчёт наружу — в мессенджер, почтой, куда угодно.
    private fun shareJournal() {
        val f = com.zen.blaster.core.Blackbox.export(this)
        if (f == null) { toast("Не смог собрать отчёт"); return }
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.files", f)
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

    // Шапка: название по центру готикой, справа две рабочие кнопки.
    //
    // Обе вынесены сюда намеренно: и обновление подписок, и вставка ноды из
    // буфера раньше жили в глубине Настроек, а нужны они чаще всего именно
    // тогда, когда некогда — нода сдохла, ссылку скинули в чат, надо
    // подключиться сейчас. Высота строки 46dp — плотно, кольцо не поджимает.
    @Composable
    private fun TopBar() {
        Box(
            Modifier.fillMaxWidth().statusBarsPadding()
                .height(46.dp).padding(horizontal = 6.dp)
        ) {
            Text(
                titleText.value.ifBlank { "ZEN NITRO" },
                color = Color.White,
                fontFamily = zenTitleFont(titleFont.intValue),
                fontSize = titleSize.intValue.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                // letterSpacing в минус: готика и так узкая, а с обычным
                // трекингом название расползалось под самые кнопки.
                letterSpacing = (-0.5).sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    // Ширину ограничиваем явно: своё длинное название иначе
                    // уехало бы под кнопки справа и накрыло их собой.
                    .fillMaxWidth(0.62f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showTitleDlg.value = true },
                textAlign = TextAlign.Center
            )
            // Слева — режимы: ядро и «туннель или прокси». Раньше они висели
            // двумя рядами кнопок под кольцом и перегружали главный экран.
            Icon(
                Icons.Outlined.Tune, "режимы",
                tint = if (tunEngine.intValue != 0 || useProxy.value) ZenCyan else Color.White,
                modifier = Modifier.align(Alignment.CenterStart).size(34.dp)
                    .clip(CircleShape)
                    .clickable { showModesDlg.value = true }
                    .padding(6.dp)
            )
            Row(
                Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Обновить подписки. Крутится, пока идёт загрузка.
                val spin = rememberInfiniteTransition(label = "subs")
                val a = if (subsLoading.value)
                    spin.animateFloat(0f, 360f,
                        infiniteRepeatable(tween(900, easing = LinearEasing)),
                        label = "subsAngle").value
                else 0f
                Icon(
                    Icons.Outlined.Refresh, "обновить подписки",
                    tint = if (subsLoading.value) ZenCyan else Color.White,
                    modifier = Modifier.size(34.dp)
                        .clip(CircleShape)
                        .clickable { loadServers() }
                        .padding(6.dp)
                        .graphicsLayer { rotationZ = a }
                )
                Spacer(Modifier.width(2.dp))
                // Вставить ноду/подписку из буфера — одно нажатие, без диалогов.
                Icon(
                    Icons.Outlined.Add, "добавить из буфера",
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                        .clip(CircleShape)
                        .clickable { quickAddFromClipboard() }
                        .padding(5.dp)
                )
            }
        }
    }

    // Раздельное туннелирование — одна кнопка на главном экране.
    //
    // Смысл: РУ-сайты и выбранные РУ-приложения идут МИМО туннеля своим
    // настоящим адресом, остальное остаётся в туннеле. Банк, госуслуги и
    // маркетплейс видят обычное подключение из России и не поднимают шум,
    // а выключать ради них весь VPN не нужно.
    //
    // Кнопка тут, а не в глубине настроек, потому что жмут её часто — ровно
    // в тот момент, когда некогда искать.
    // Две кнопки под кольцом: чем поднимать ноду и куда пускать РУ.
    // Обе на виду, потому что переключают их часто и обычно в спешке.
    @Composable
    private fun ModeChips() {
        // Под кольцом остаётся ОДНА строка — обход РУ. Его переключают часто
        // и на бегу, поэтому ему место на виду.
        //
        // Выбор ядра и «туннель или прокси» переехали в отдельное окно под
        // значком слева сверху: их трогают редко, а три ряда кнопок под
        // кольцом превращали главный экран в приборную панель.
        SplitRuChip()
    }

    // Окно «Режимы» — то, что раньше висело рядами под кольцом.
    @Composable
    private fun ModesDialog() {
        AlertDialog(
            onDismissRequest = { showModesDlg.value = false },
            containerColor = ZenCard,
            title = { Text("Режимы", color = Color.White, fontSize = 17.sp) },
            text = {
                // С прокруткой: на Xiaomi 14.11.2026 третий режим уходил за низ окна,
                // и выбрать «Только прокси» отсюда было нельзя.
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("ЯДРО ТУННЕЛЯ", color = ZenRed, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        listOf(0 to "Авто", 1 to "sing-box", 2 to "Xray").forEach { (v, label) ->
                            val on = tunEngine.intValue == v
                            Surface(
                                color = if (on) ZenCyan.copy(alpha = 0.18f) else ZenBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f).padding(end = 5.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { switchEngine(v) }
                            ) {
                                Text(label, color = if (on) ZenCyan else ZenGray, fontSize = 12.sp,
                                    maxLines = 1, textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp))
                            }
                        }
                    }
                    Text(
                        "Авто: XHTTP и kcp — через Xray, остальное — sing-box. Ручной — " +
                        "если нода встаёт лишь в одном ядре (откат на второе тогда выключен).",
                        color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
                    )

                    Spacer(Modifier.height(12.dp))
                    Text("КАК ПОДНИМАТЬ НОДУ", color = ZenRed, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold)
                    // Столбиком, как в настройках: в три кнопки в ряд «TUN + прокси» и
                    // «Только прокси» не влезали — на Xiaomi 14.11.2026 было «Только» × 2.
                    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        listOf("tun_proxy" to "TUN + прокси" to "VPN и SOCKS5/HTTP на 127.0.0.1:${Prefs.PROXY_PORT}",
                            "tun" to "Только TUN" to "весь телефон через VPN",
                            "proxy" to "Только прокси" to "без VPN: только SOCKS5/HTTP").forEach { (p, sub) ->
                            ModeOption(p.second, sub, tunMode.value == p.first, compact = true) {
                                switchTunnelMode(p.first) }
                        }
                    }
                }
            },
            confirmButton = {
                Text("ГОТОВО", color = ZenCyan, fontSize = 14.sp,
                    modifier = Modifier
                        .clickable { showModesDlg.value = false }
                        .padding(horizontal = 12.dp, vertical = 8.dp))
            }
        )
    }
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
            lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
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

    @Composable
    private fun QuotaLine(subName: String, center: Boolean = false) {
        val q = remember(subName, quotaTick.intValue) { com.zen.blaster.core.Quotas.forSub(prefs, subName) } ?: return
        val t = com.zen.blaster.core.Quotas.text(q)
        if (t.isEmpty()) return
        val c = when (com.zen.blaster.core.Quotas.level(q)) { 2 -> Color(0xFFE0483C); 1 -> Color(0xFFE87A3A); else -> ZenGray }
        // Две строки, а не одна: «💾 864,0 из 900,0 ГБ · 📅 ещё 26 дн. (до 20.12)» на
        // узкой полке обрезалась посередине (24.11). Лимит — только у подписки,
        // под активной нодой на главной его больше нет.
        Text(if (center) t else "  $t", color = c, fontSize = 11.sp, maxLines = 2, softWrap = true,
            textAlign = if (center) TextAlign.Center else null,
            modifier = if (center) Modifier.fillMaxWidth().padding(top = 2.dp) else Modifier)
    }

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
            lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
        }
    }

    private fun switchProxyMode(v: Boolean) {
        if (useProxy.value == v) return
        useProxy.value = v
        prefs.proxyMode = v
        log(if (v) "🔌 Нода как прокси: 127.0.0.1:${Prefs.PROXY_PORT}, маршруты не трогаю"
            else "🛡 Нода как туннель: весь трафик телефона")
        if (connState.intValue != 0) {
            log("🔄 Смена режима — переподключаюсь…")
            stopTunnel()
            lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
        }
    }

    @Composable
    private fun SplitRuChip() {
        val on = splitRu.value
        val apps = remember(on, showAppPicker.value) { prefs.splitApps().size }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (on) ZenCyan.copy(alpha = 0.16f) else ZenCard,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable { toggleSplitRu(!on) }
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (on) "🇷🇺" else "🌍", fontSize = 13.sp)
                    Spacer(Modifier.width(7.dp))
                    // Без хвоста «· вкл»: состояние и так читается по цвету и
                    // заливке, а на узком экране эти четыре знака выталкивали
                    // соседнюю кнопку за край — она обрезалась на полуслове.
                    Text("РУ мимо туннеля",
                        color = if (on) ZenCyan else ZenGray, fontSize = 13.sp,
                        maxLines = 1, softWrap = false)
                }
            }
            if (on) {
                Spacer(Modifier.width(6.dp))
                Surface(
                    color = ZenCard,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.clip(RoundedCornerShape(20.dp))
                        .clickable { showAppPicker.value = true }
                ) {
                    Text(
                        if (apps > 0) "$apps прил." else "приложения",
                        color = ZenGray, fontSize = 12.sp, maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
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
            lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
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
            lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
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
        if (on && prefs.splitApps().isEmpty()) {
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
            lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
        }
    }

    // Выбор приложений, которые ходят мимо туннеля.
    @Composable
    private fun AppPicker() {
        var query by remember { mutableStateOf("") }
        var chosen by remember { mutableStateOf(prefs.splitApps()) }
        var all by remember { mutableStateOf<List<com.zen.blaster.core.RuApps.Entry>?>(null) }
        // Список установленного собирается сотнями миллисекунд — не на главном
        // потоке, иначе окно открывается рывком.
        LaunchedEffect(Unit) {
            all = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.zen.blaster.core.RuApps.installed(this@MainActivity)
            }
        }
        fun save(s: Set<String>) { chosen = s; prefs.setSplitApps(s) }

        Box(
            Modifier.fillMaxSize().background(Color(0xCC000000)).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null
            ) { showAppPicker.value = false },
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                color = ZenCard,
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.88f).clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null
                ) {}
            ) {
                Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.width(34.dp).height(4.dp)
                            .background(Color(0xFF3A3A3F), RoundedCornerShape(2.dp)))
                    }
                    Text("Мимо туннеля", color = Color.White, fontSize = 17.sp,
                        modifier = Modifier.padding(horizontal = 20.dp))
                    Text(
                        "Эти приложения не заходят в туннель вовсе: видят настоящий адрес " +
                        "и обычную сеть. Отмечено: ${chosen.size}",
                        color = ZenGray, fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                    )
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                        Text("все российские", color = ZenCyan, fontSize = 12.sp,
                            modifier = Modifier.clickable {
                                save(chosen + (all.orEmpty().filter { it.ru }.map { it.pkg }))
                            })
                        Spacer(Modifier.width(16.dp))
                        Text("снять все", color = ZenGray, fontSize = 12.sp,
                            modifier = Modifier.clickable { save(emptySet()) })
                    }
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text("поиск", color = ZenGray, fontSize = 13.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ZenCyan, unfocusedBorderColor = ZenDivider,
                            cursorColor = ZenCyan),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
                    )

                    val list = all
                    if (list == null) {
                        Text("Читаю список приложений…", color = ZenGray, fontSize = 13.sp,
                            modifier = Modifier.padding(20.dp))
                    } else {
                        val q = query.trim().lowercase()
                        val shown = if (q.isEmpty()) list
                        else list.filter { it.label.lowercase().contains(q) || it.pkg.contains(q) }
                        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                            items(shown, key = { it.pkg }) { e ->
                                val on = e.pkg in chosen
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            save(if (on) chosen - e.pkg else chosen + e.pkg)
                                        }
                                        .padding(horizontal = 20.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(e.label, color = if (on) ZenCyan else Color.White,
                                            fontSize = 14.sp, maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                        Text(e.pkg + if (e.ru) "  · российское" else "",
                                            color = ZenGray, fontSize = 10.sp, maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    }
                                    Switch(checked = on, onCheckedChange = {
                                        save(if (on) chosen - e.pkg else chosen + e.pkg)
                                    })
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            showAppPicker.value = false
                            if (connState.intValue != 0) {
                                log("🔄 Список изменился — переподключаюсь…")
                                stopTunnel()
                                lifecycleScope.launch {
                                    kotlinx.coroutines.delay(900); toggleConnect(force = true)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ZenCyan),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
                    ) { Text("ГОТОВО", color = Color.Black) }
                }
            }
        }
    }

    // Метка ноды — маленькая плашка перед именем.
    @Composable
    private fun LabelChip(label: String, size: Int, modifier: Modifier = Modifier.padding(end = 8.dp)) {
        Surface(
            color = ZenCyan.copy(alpha = 0.16f),
            shape = RoundedCornerShape(6.dp),
            modifier = modifier
        ) {
            Text(label, color = ZenCyan, fontSize = size.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }

    // ПОДПИСЬ НОДЫ. Человек знает про ноду то, чего не знаем мы: «этот
    // каскад вышел в США напрямую — для нейросетей». Готовые метки — одним
    // нажатием, своя — текстом. Метка живёт по имени ноды (см. Prefs).
    @Composable
    private fun LabelDialog(name: String) {
        val current = nodeLabels.value[name].orEmpty()
        var text by remember(name) { mutableStateOf(current) }
        fun save(v: String?) {
            val node = nodes.firstOrNull { it.name == name }
            prefs.setNodeLabel(name, v, node?.let { traitKey(it) } ?: "")
            nodeLabels.value = prefs.nodeLabels()
            labelFor.value = null
            val msg = if (v.isNullOrBlank()) "🏷 «$name»: метка снята" else "🏷 «$name» подписана: ${v.trim()}"
            log(msg)
            // И в журнал — по нему метки можно восстановить, если что.
            com.zen.blaster.core.Blackbox.note(msg + (node?.let { " (${traitKey(it)})" } ?: ""))
        }
        AlertDialog(
            onDismissRequest = { labelFor.value = null },
            containerColor = ZenCard,
            title = { Text("Метка сервера", color = Color.White, fontSize = 17.sp) },
            text = {
                Column {
                    Text(name, color = ZenGray, fontSize = 13.sp, maxLines = 2)
                    // Что нода показала на деле: пускают ли с неё нейросети.
                    // Метку «AI» ставить по факту, а не по флагу в имени.
                    val ai = remember(name) { prefs.aiAccess(name) }
                    Text(ai?.let { "🤖 проверено: ${it.first}" }
                            ?: "🤖 нейросети с этой ноды ещё не проверялись — подключитесь к ней",
                        color = if (ai?.second == true) ZenCyan else ZenGray, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    NODE_LABEL_PRESETS.forEach { (label, hint) ->
                        Surface(
                            color = if (label == current) ZenCyan.copy(alpha = 0.18f) else Color.Transparent,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                .clickable { save(label) }
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                LabelChip(label, 13)
                                Text(hint, color = ZenGray, fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.take(24) },
                        singleLine = true,
                        label = { Text("своя метка", fontSize = 12.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedBorderColor = ZenCyan, cursorColor = ZenCyan)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { save(text) }) { Text("СОХРАНИТЬ", color = ZenCyan) }
            },
            dismissButton = {
                if (current.isNotEmpty())
                    TextButton(onClick = { save(null) }) { Text("СНЯТЬ МЕТКУ", color = ZenRed) }
                else
                    TextButton(onClick = { labelFor.value = null }) { Text("ОТМЕНА", color = ZenGray) }
            }
        )
    }

    // Настройка надписи сверху — по тапу прямо по ней.
    //
    // Готика нравится не всем, а спорить о вкусах бессмысленно: проще дать
    // человеку поменять. Меняется сразу, без «применить» — видно на самом
    // заголовке за спиной у окошка.
    @Composable
    private fun BatteryDialog() {
        AlertDialog(
            onDismissRequest = { showBattery.value = false },
            containerColor = ZenCard,
            title = { Text("Разрешите работу в фоне", color = Color.White, fontSize = 17.sp) },
            text = {
                Text("Android сейчас может усыплять Zen ради экономии батареи — и туннель " +
                    "замирает в кармане, а потом рвётся. Особенно на Xiaomi/HyperOS. " +
                    "Разрешите Zen работать без ограничений — соединение будет держаться.",
                    color = ZenGray, fontSize = 13.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    showBattery.value = false
                    runCatching {
                        startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:$packageName")))
                    }.onFailure {
                        runCatching { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                }) { Text("РАЗРЕШИТЬ", color = ZenCyan) }
            },
            dismissButton = {
                TextButton(onClick = { showBattery.value = false }) { Text("НЕ СЕЙЧАС", color = ZenGray) }
            }
        )
    }

    @Composable
    private fun TitleDialog() {
        AlertDialog(
            onDismissRequest = { showTitleDlg.value = false },
            containerColor = ZenCard,
            title = { Text("Надпись сверху", color = Color.White, fontSize = 17.sp) },
            text = {
                Column {
                    Text("ШРИФТ", color = ZenRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    ZEN_TITLE_FONTS.forEachIndexed { i, (name, family) ->
                        val on = i == titleFont.intValue
                        Surface(
                            color = if (on) ZenCyan.copy(alpha = 0.18f) else Color.Transparent,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                .clickable { titleFont.intValue = i; prefs.titleFont = i }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Каждый вариант написан САМИМ собой — иначе
                                // выбирать пришлось бы вслепую по названию.
                                Text(
                                    titleText.value.ifBlank { "ZEN NITRO" },
                                    color = if (on) ZenCyan else Color.White,
                                    fontFamily = family, fontSize = 19.sp, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(name, color = ZenGray, fontSize = 10.sp)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("РАЗМЕР — ${titleSize.intValue}", color = ZenRed, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold)
                    Slider(
                        value = titleSize.intValue.toFloat(),
                        onValueChange = { titleSize.intValue = it.toInt() },
                        onValueChangeFinished = { prefs.titleSize = titleSize.intValue },
                        valueRange = Prefs.TITLE_MIN.toFloat()..Prefs.TITLE_MAX.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = ZenCyan, activeTrackColor = ZenCyan,
                            inactiveTrackColor = ZenDivider
                        )
                    )

                    Text("СВОЙ ТЕКСТ", color = ZenRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = titleText.value,
                        onValueChange = {
                            // Перевод строки в одну строку заголовка не влезет,
                            // а вставить его из буфера можно легко.
                            val s = it.replace("\n", " ").take(24)
                            titleText.value = s; prefs.titleText = s
                        },
                        placeholder = { Text("ZEN NITRO", color = ZenGray, fontSize = 13.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = Color.White, fontSize = 14.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ZenCyan, unfocusedBorderColor = ZenDivider,
                            cursorColor = ZenCyan
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    )
                    Text("Пусто — вернётся «ZEN NITRO». До 24 знаков.",
                        color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            },
            confirmButton = {
                Text("ГОТОВО", color = ZenCyan, fontSize = 14.sp,
                    modifier = Modifier
                        .clickable { showTitleDlg.value = false }
                        .padding(horizontal = 12.dp, vertical = 8.dp))
            },
            dismissButton = {
                Text("СБРОСИТЬ", color = ZenGray, fontSize = 14.sp,
                    modifier = Modifier
                        .clickable {
                            titleText.value = ""; prefs.titleText = ""
                            titleFont.intValue = 0; prefs.titleFont = 0
                            titleSize.intValue = 30; prefs.titleSize = 30
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp))
            }
        )
    }

    // Кнопка обновления. Её нет вовсе, пока снаружи не появится версия новее.
    //
    // Так и просили: «если всё свежее — не надо чтобы её показывало».
    // Никакого «у вас последняя версия» тут не будет.
    @Composable
    private fun UpdateButton() {
        val rel = update.value ?: return
        val pct = updProgress.intValue
        val ready = updReady.value != null
        val busy = pct != -2

        Surface(
            color = ZenCyan.copy(alpha = 0.14f),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.padding(top = 10.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = !busy) { if (ready) installUpdate() else downloadUpdate() }
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (ready) Icons.Outlined.Download else Icons.Outlined.FileDownload,
                    null, tint = ZenCyan, modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    when {
                        busy && pct >= 0 -> "Качаю… $pct%"
                        busy -> "Качаю…"
                        ready -> "Установить ${rel.name}"
                        else -> "Доступно обновление ${rel.name}"
                    },
                    color = ZenCyan, fontSize = 13.sp, maxLines = 1
                )
            }
        }
        // Что нового — одной строкой и только если это вписали в манифест.
        if (rel.notes.isNotBlank() && !busy)
            Text(rel.notes, color = ZenGray, fontSize = 11.sp, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp, start = 24.dp, end = 24.dp))
    }

    // Выбор сервера.
    //
    // Раньше это был ModalBottomSheet, и он был источником вечных жалоб на
    // прокрутку: у шторки собственный жест перетаскивания, который спорит с
    // жестом списка. Тянешь вниз — уезжает не список, а шторка; тянешь вверх —
    // список залипает, пока шторка не решит, что жест её. Никакими настройками
    // это до конца не лечится, поэтому шторки больше нет: обычная панель
    // поверх экрана, единственный скроллируемый элемент — сам список.
    @Composable
    @OptIn(ExperimentalFoundationApi::class)
    private fun ServerPicker() {
        Box(
            Modifier.fillMaxSize()
                .background(Color(0xCC000000))
                // Тап по затемнению закрывает; клик без ряби, как везде в UI.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null
                ) { showPicker.value = false },
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                color = ZenCard,
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f)
                    // Перехватываем клики, чтобы тап по панели её не закрывал.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.width(34.dp).height(4.dp)
                        .background(Color(0xFF3A3A3F), RoundedCornerShape(2.dp)))
                }
                if (engine.intValue == 1) { AwgPickerBody(); return@Column }
                // ПОКАЗЫВАЕМ ВСЁ, ЧТО ПРИСЛАЛА ПОДПИСКА.
                //
                // Раньше список по умолчанию прятал ноды, не ответившие на нашу
                // пробу, — и это врало. Проба стучится по TCP, а живой сервер
                // Hysteria2/QUIC на такой стук молчать вправе: провайдер поднял
                // ноды обратно, человек ходил через них руками, а клиент всё
                // ещё держал их за мёртвые и не показывал вовсе. Проба — это
                // подсказка рядом с именем, а не право вычеркнуть сервер.
                var showAll by remember { mutableStateOf(true) }
                // Читаем тик: он меняется после замера пинга и заставляет
                // список перерисоваться с новыми цифрами.
                @Suppress("UNUSED_EXPRESSION") pingTick.intValue
                // Молчащие ноды прячем: в списке они выглядели живыми, но при
                // выборе просто не подключались. ping = -1 — ещё не мерили.
                val visible = nodes.mapIndexed { i, n -> i to n }
                    .filter { (_, n) -> showAll || (n.supported() && n.ping < 900 && !n.gone) }
                val hidden = nodes.size - visible.size
                // Заголовок — своей строкой, действия — кнопками под ним.
                // В одну строку при крупном шрифте системы слово «Серверы»
                // срезалось до «Серверь» (скриншот 31.10).
                Text("Серверы", color = Color.White, fontSize = 17.sp, maxLines = 1,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp))
                // Три разные операции — раньше была одна «обновить», и было
                // непонятно, что она делает: тянет подписки или мерит.
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val pd = pingDone.intValue
                    ActionChip(if (pd >= 0) "пинг $pd/${pingTotal.intValue}" else "пинг") { repingAll() }
                    ActionChip(if (probing.value) "проверяю…" else "проверка") { probeActive() }
                    ActionChip(if (subsLoading.value) "обновляю…" else "обновить") { loadServers() }
                }
                // Итог кнопок — две строки, по нажатию целиком. Вердикт проверки
                // линии бывает в абзац и выталкивал список (09.11: видна одна
                // нода); полностью он и так лежит в журнале.
                if (pickerStatus.value.isNotEmpty()) {
                    var full by remember(pickerStatus.value) { mutableStateOf(false) }
                    Text(pickerStatus.value, color = ZenGray, fontSize = 12.sp, lineHeight = 15.sp,
                        maxLines = if (full) 12 else 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 20.dp).clickable { full = !full })
                }
                // Что можно убрать крестиком разом. Выбранную не трогаем:
                // убирать сервер, на котором сидишь, — это другое действие.
                val dead = nodes.filterIndexed { i, n -> i != selected.intValue && removable(n) }
                val dismissedCount = prefs.dismissedNodes().size
                // Убрать пачкой — с подтверждением вторым нажатием: одно
                // случайное касание не должно смести полсписка.
                var confirmDead by remember { mutableStateOf(false) }
                LaunchedEffect(confirmDead) {
                    if (confirmDead) { kotlinx.coroutines.delay(4000); confirmDead = false }
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        buildString {
                            append("всего ${visible.size}")
                            if (hidden > 0 && !showAll) append(" · не отвечают: $hidden — показать")
                            if (showAll) append(" · показать только рабочие")
                        },
                        color = ZenGray, fontSize = 12.sp,
                        modifier = Modifier.clickable { showAll = !showAll }
                    )
                    if (dead.isNotEmpty())
                        Text(if (confirmDead) "✕ точно убрать ${dead.size}? — ещё раз"
                             else "✕ убрать мёртвые: ${dead.size}",
                            color = Color(0xFFE0483C), fontSize = 12.sp,
                            modifier = Modifier.clickable {
                                if (confirmDead) { confirmDead = false; dismissNodes(dead) }
                                else confirmDead = true
                            })
                    if (dismissedCount > 0)
                        Text("вернуть убранные: $dismissedCount", color = ZenCyan, fontSize = 12.sp,
                            modifier = Modifier.clickable { restoreDismissed() })
                }
                if (nodes.isEmpty()) {
                    Text("Список пуст. Добавьте подписку или конфиг в Настройках.",
                        color = ZenGray, fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                }
                // weight(1f): список занимает ВСЮ оставшуюся высоту панели.
                // Раньше стояло heightIn(max = 460.dp) — при длинном списке
                // получался второй уровень прокрутки внутри уже скроллящейся
                // шторки, отсюда и «залипает».
                // Группируем по подписке: из какого источника какой сервер —
                // видно сразу, без гадания.
                val groups = visible.groupBy { (_, n) -> n.sub.ifEmpty { "Свои ссылки" } }
                    // Аварийная группа всегда сверху.
                    .toList().sortedByDescending { it.first == WL_GROUP }
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    groups.forEach { (subName, rows) ->
                        val isWl = subName == WL_GROUP
                        // Полка: нажал на подписку — её серверы свернулись.
                        //
                        // Сотня нод в одном свитке — это не список, а свиток:
                        // чтобы добраться до нужной подписки, приходилось
                        // пролистывать чужие. Открытой держим ту, где лежит
                        // выбранный сервер, — с ней человек и работает.
                        val hasSelected = rows.any { (i, _) -> i == selected.intValue }
                        val open = subOpen[subName] ?: hasSelected
                        item(key = "hdr:$subName") {
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(if (isWl) ZenCyan.copy(alpha = 0.12f) else ZenBg)
                                    .clickable { subOpen[subName] = !open }
                                    .padding(horizontal = 20.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(if (open) "▾" else "▸", color = ZenCyan, fontSize = 13.sp)
                                Column(Modifier.weight(1f)) {
                                    Text("  $subName", color = ZenCyan, fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold, maxLines = 1)
                                    // Панель вместо нод отдала табличку — ноды
                                    // ниже старые и могут не работать.
                                    subStubs[subName]?.let { stub ->
                                        Text("  ⚠ $stub — ноды ниже старые", color = Color(0xFFE87A3A),
                                            fontSize = 11.sp, maxLines = 2)
                                    }
                                    QuotaLine(subName)
                                }
                                // На закрытой полке видно, здесь ли выбранный.
                                if (!open && hasSelected)
                                    Text("выбран  ", color = ZenCyan, fontSize = 12.sp)
                                // «Живой» считается нода с ответом, нода, через
                                // которую туннель уже поднимался, и молчун,
                                // которого ещё не признали глухим.
                                // Отвечающая нода считается живой, даже если
                                // выпала из выдачи: счётчик про работоспособность,
                                // а не про то, что панель нам показала.
                                val live = rows.count { (_, n) ->
                                    n.ping in 1..899 || n.lastOkAt > 0L ||
                                    (!n.gone && n.quic() && n.silentTries < Node.SILENT_LIMIT) }
                                Text("$live / ${rows.size}", color = ZenGray, fontSize = 12.sp)
                            }
                        }
                    if (open) items(rows, key = { (i, n) -> "$i|${n.addr}:${n.port}" }) { (i, n) ->
                        val active = i == selected.intValue
                        val ok = n.supported()
                        Row(
                            Modifier.fillMaxWidth()
                                .combinedClickable(
                                    // Долгое нажатие — подписать ноду («🤖 AI»).
                                    onLongClick = { labelFor.value = n.name }
                                ) {
                                    showPicker.value = false
                                    switchServer(i)      // переключение на лету
                                }
                                .background(if (active) ZenCyan.copy(alpha = 0.10f) else Color.Transparent)
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                // Имя — одно на всю ширину, в одну строку без
                                // переноса по словам. Плашка метки стояла перед
                                // ним и съедала полстроки: «Германия_A…»,
                                // «Нидерланды…», а с переносом — один флаг.
                                // Плашка теперь во второй строке.
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(n.name,
                                        color = when {
                                            !ok -> ZenGray
                                            n.gone && !(n.ping in 1..899 || n.lastOkAt > 0L) -> ZenGray
                                            active -> ZenCyan
                                            else -> Color.White
                                        },
                                        // До трёх строк: метка живёт ниже, имени ничто не мешает,
                                        // а длинное «⚡ Умный маршрут (СПб · ЕКБ · НСК)» в
                                        // одну строку теряло хвост (09.11).
                                        fontSize = 16.sp, maxLines = 3, lineHeight = 19.sp,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false))
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                nodeLabels.value[n.name]?.let { LabelChip(it, 10) }
                                Text(
                                    when {
                                        // ЖИВАЯ НОДА НЕ БЫВАЕТ «ПРОПАВШЕЙ».
                                        //
                                        // «Нет в подписке — сервер лёг?» рядом
                                        // с честным пингом в 136 мс — это ложь
                                        // и повод не выбирать рабочий сервер.
                                        // Пропажа из выдачи и смерть сервера —
                                        // разные вещи: панель просто перестала
                                        // отдавать ноду в том шаблоне, который
                                        // мы спрашиваем, а сервер работает.
                                        // Говорим ровно то, что знаем.
                                        n.gone && (n.ping in 1..899 || n.lastOkAt > 0L) ->
                                            "${n.badge()} · нет в свежей выдаче, но отвечает"
                                        // ГОВОРИМ ТОЛЬКО ТО, ЧТО ЗНАЕМ.
                                        //
                                        // Здесь стояло «НЕТ В ПОДПИСКЕ — сервер
                                        // лёг?» — две догадки в одной строке, и
                                        // обе чаще всего неверные. Панель могла
                                        // просто сменить шаблон выдачи (так у
                                        // Lunaire разом «пропали» двадцать нод,
                                        // живых и работающих), а про сервер мы
                                        // не знаем ничего: он нам не отвечал,
                                        // вот и всё. Пишем ровно это.
                                        n.gone -> "${n.badge()} · нет ответа · с ${goneDate(n.goneAt)} не приходит в выдаче"
                                        !ok -> "${n.badge()} · не поддерживается ядром"
                                        // У аварийных нод сразу видно, годятся
                                        // ли они под подмену имени.
                                        n.whitelistNative() ->
                                            "⚪ маскируется под ${n.sni.ifEmpty { n.host }}"
                                        n.wl && n.frontable() -> "${n.badge()} · прикрытие возможно"
                                        n.wl -> "${n.badge()} · ПРИКРЫТИЕ НЕВОЗМОЖНО"
                                        // Глухая, но однажды поднялась — самый
                                        // важный случай: крест на такой ставить
                                        // нельзя, её просто нечем измерить.
                                        n.ping < 0 && n.lastOkAt > 0L ->
                                            "${n.badge()} · не отвечает на пробы, но работала ${goneDate(n.lastOkAt)}"
                                        n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT ->
                                            "${n.badge()} · молчит ${n.silentTries}-й замер подряд"
                                        // IP — раньше имени: не влезет — обрежется
                                        // имя, а адрес останется виден.
                                        else -> "${n.badge()} · " +
                                            (com.zen.blaster.core.Resolver.lastKnown(n.addr)?.let { "$it · " } ?: "") +
                                            n.addr
                                    },
                                    color = when {
                                        n.gone -> Color(0xFFE87A3A)
                                        !ok -> Color(0xFFE87A3A)
                                        n.ping < 0 && n.lastOkAt > 0L -> ZenGray
                                        n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT ->
                                            Color(0xFFE0483C)
                                        n.whitelistNative() -> ZenCyan
                                        n.wl && n.frontable() -> ZenCyan
                                        n.wl -> Color(0xFFE87A3A)
                                        else -> ZenGray
                                    },
                                    // Две строки: «нет в свежей выдаче, но
                                    // отвечает» в одну не влезало и рвалось.
                                    fontSize = 12.sp, maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                }
                            }
                            Text(
                                when {
                                    // Знак ✕ теперь один — у кнопки «убрать»;
                                    // в колонке пинга он путал бы.
                                    !ok -> "—"
                                    // Тильда = цифра приблизительная: сам порт
                                    // QUIC-ноды молчит, и время померено до
                                    // соседнего порта того же сервера. Путь тот
                                    // же, но выдавать это за точный пинг нельзя.
                                    n.ping in 1..899 ->
                                        if (n.pingExact) "${n.ping} мс" else "~${n.ping} мс"
                                    // Пинга нет, но туннель через неё уже
                                    // поднимался — значит сервер рабочий, и
                                    // крест на нём ставить нельзя.
                                    n.ping < 0 && n.lastOkAt > 0L -> "✓ была"
                                    // Молчит не первый замер подряд — глухая.
                                    // Раньше здесь стояло слово «QUIC»: оно
                                    // ничего не говорило и не менялось никогда,
                                    // сколько бы сервер ни лежал.
                                    n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT -> "нет"
                                    // Промолчала первый раз — это ещё ни о чём:
                                    // бывает от своей же сети. Пробуем дальше.
                                    n.ping < 0 && n.quic() -> "…"
                                    else -> "—"
                                },
                                color = when {
                                    !ok -> Color(0xFFE87A3A)
                                    n.ping in 1..150 -> ZenCyan
                                    n.ping in 151..399 -> Color(0xFFE8B23A)
                                    n.ping in 400..899 -> Color(0xFFE87A3A)
                                    n.ping < 0 && n.lastOkAt > 0L -> ZenCyan
                                    n.ping < 0 && n.silentTries >= Node.SILENT_LIMIT ->
                                        Color(0xFFE0483C)
                                    else -> ZenGray
                                },
                                fontSize = 13.sp
                            )
                            // Крестик: убрать из списка мёртвую, пропавшую из
                            // выдачи или неподдерживаемую ноду. Своё касание —
                            // нажатие по крестику не переключает сервер.
                            if (!active && removable(n))
                                Text("✕", color = Color(0xFFE0483C), fontSize = 16.sp,
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFE0483C).copy(alpha = 0.12f))
                                        .clickable { dismissNodes(listOf(n)) }
                                        .padding(horizontal = 9.dp, vertical = 3.dp))
                        }
                        HorizontalDivider(color = ZenDivider, thickness = 0.5.dp)
                    }
                    }
                }
            }
            }
        }
    }

    // Список профилей Amnezia в той же шторке.
    @Composable
    private fun AwgPickerBody() {
        Text("Профили Amnezia (${awgProfiles.size})", color = Color.White,
            fontSize = 20.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        if (awgProfiles.isEmpty()) {
            Text("Пусто. Настройки → «Импорт конфига Amnezia»: вставьте .conf " +
                 "или ссылку vpn://, либо откройте файл конфига через «Поделиться».",
                color = ZenGray, fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
        // Адрес и пинг каждого профиля — по открытию списка, мимо туннеля.
        // Раньше здесь было только имя хоста: ни IP, ни задержки.
        LaunchedEffect(awgProfiles.size) {
            val gentle = prefs.awgRunning || com.zen.blaster.core.NetInfo.snapshot(this@MainActivity).mobile
            awgProfiles.toList().forEach { p ->
                launch(kotlinx.coroutines.Dispatchers.IO) {
                    val ip = if (com.zen.blaster.core.Resolver.isIpLiteral(p.host)) p.host
                             else com.zen.blaster.core.Resolver.resolve(p.host).orEmpty()
                    if (ip.isNotEmpty() && ip != p.host) awgIp[p.name] = ip
                    awgPing[p.name] = com.zen.blaster.core.Subscriptions.estimatePing(ip.ifEmpty { p.host }, p.port, gentle)
                }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
            itemsIndexed(awgProfiles) { i, p ->
                val active = i == selectedAwg.intValue
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { showPicker.value = false; switchAwg(i) }
                        .background(if (active) ZenCyan.copy(alpha = 0.10f) else Color.Transparent)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val ip = awgIp[p.name]; val ms = awgPing[p.name]
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = if (active) ZenCyan else Color.White,
                            fontSize = 16.sp, maxLines = 1)
                        Text("${p.badge()} · ${p.host}" + (if (ip != null) " · $ip" else ""),
                            color = ZenGray, fontSize = 12.sp, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    when {
                        ms == null -> Text("…", color = ZenGray, fontSize = 13.sp)
                        ms > 0 -> Text("~$ms мс", color = if (ms < 150) ZenCyan else Color(0xFFE8B03A),
                            fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp))
                        else -> Text("—", color = ZenGray, fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp))
                    }
                    Text("удалить", color = Color(0xFFE87A3A), fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            // Выбранный профиль — по ИМЕНИ, а не по номеру: удаление
                            // сдвигает номера. И сохраняем выбор: раньше он правился
                            // только в памяти, после перезапуска указывал на
                            // удалённый профиль — «Нет профилей Amnezia» при живом.
                            val keep = awgProfiles.getOrNull(selectedAwg.intValue)?.name
                            prefs.removeAwgProfile(i)
                            awgProfiles.clear(); awgProfiles.addAll(prefs.awgProfiles())
                            selectedAwg.intValue = awgProfiles.indexOfFirst { it.name == keep }
                                .let { if (it < 0) 0 else it }
                            prefs.selectedAwg = selectedAwg.intValue
                        })
                }
                HorizontalDivider(color = ZenDivider, thickness = 0.5.dp)
            }
        }
    }

    @Composable
    // Подпись вкладки — для экранного чтеца (TalkBack) и для автотеста
    // ядер на ПК (tools/zen-cores), который находит вкладку по ней.
    private fun NavIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
                        active: Boolean, onClick: () -> Unit) {
        val ringColor = if (connState.intValue == 0) ZenCyan else ZenRed
        Icon(
            imageVector = icon, contentDescription = label,
            tint = if (active) ringColor else ZenGray,
            modifier = Modifier.size(26.dp).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null
            ) { onClick() }
        )
    }

    // Главный экран — раскладка 1:1 с Amnezia: кольцо по центру,
    // строка статуса под ним, карточка-шторка сервера снизу.
    @Composable
    private fun HomeTab() {
        val n = nodes.getOrNull(selected.intValue)
        val awg = awgProfiles.getOrNull(selectedAwg.intValue)
        val isAwg = engine.intValue == 1
        val title = if (isAwg) awg?.name ?: "Импортируйте конфиг" else n?.name ?: "Выберите сервер"
        val subtitle = if (isAwg) awg?.let { "${it.badge()} | ${it.host}" } ?: "нет профилей"
                       else n?.let { "${it.badge()} | " +
                           (com.zen.blaster.core.Resolver.lastKnown(it.addr)?.let { ip -> "$ip · " } ?: "") + it.addr }
                           ?: "нет данных"
        // БОКОМ ВЫСОТЫ НЕ ХВАТАЕТ. Телефон в альбомной ориентации (или
        // маленькое окно) — и место под кольцо «всё, что осталось» сжималось
        // до нуля: 06.11 на Xiaomi Zen четыре раза падал при открытии
        // («ending radius must be > 0»), воспроизводится поворотом экрана.
        // Тесно — главная прокручивается, кольцо остаётся своего размера.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val tight = maxHeight < 520.dp
            Column(if (tight) Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                   else Modifier.fillMaxSize()) {
                // Кольцо: центр примерно на 36% высоты, как у Amnezia.
                // Кнопка обновления живёт вплотную под кольцом и появляется, только
                // когда обновление действительно есть, — в остальное время колонка
                // состоит из одного кольца, и оно стоит ровно там же, где стояло.
                Box(if (tight) Modifier.fillMaxWidth().padding(vertical = 12.dp)
                    else Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ConnectRing()
                        UpdateButton()
                    }
                }

                // Строка статуса (у Amnezia тут «Раздельное туннелирование»)
                StatusRow()

                Spacer(Modifier.height(10.dp))
                ModeChips()

                Spacer(Modifier.height(14.dp))

                // Нижняя карточка-шторка с сервером — по тапу открывается выбор
                Surface(
                    color = ZenCard,
                    shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                    modifier = Modifier.fillMaxWidth().clickable { showPicker.value = true }
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // «грабер»
                        Box(Modifier.width(34.dp).height(4.dp)
                            .background(Color(0xFF3A3A3F), RoundedCornerShape(2.dp)))
                        Spacer(Modifier.height(18.dp))
                        // Метка — строкой над именем: рядом с именем она съедала
                        // место, и «Каскад NoV-US_AWG 3.0» обрезался до «Каскад NoV-…».
                        if (!isAwg) n?.let { nodeLabels.value[it.name] }?.let {
                            LabelChip(it, 13, Modifier)
                            Spacer(Modifier.height(6.dp))
                        }
                        // Имена серверов бывают длинными («Moscow-Czechia HYSTERIA2»).
                        // Раньше строка в 30sp без переполнения просто вылезала за
                        // карточку: флаг срезало слева, текст обрубало справа.
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            // Не влезает — уменьшаем шрифт, пока не влезет (не мельче
                            // 14sp, дальше — многоточие). «🇺🇸 Каскад NoV-US_AWG 3.0»
                            // при крупном системном шрифте Xiaomi резался на «NoV-US_A…».
                            val startSize = if (title.length > 18) 22 else 30
                            var fit by remember(title) { mutableIntStateOf(startSize) }
                            Text(
                                title, color = Color.White,
                                fontSize = fit.sp,
                                fontWeight = FontWeight.Normal, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                onTextLayout = { if (it.hasVisualOverflow && fit > 14) fit -= 1 },
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Outlined.KeyboardArrowDown, null, tint = Color.White,
                                modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(subtitle, color = ZenGray, fontSize = 15.sp, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 20.dp))
                    }
                }
            }
        }
    }

    // Скорость / пинг / режим — живые цифры из ядра.
    @Composable
    private fun StatusRow() {
        val down by Stats.down.collectAsState()
        val up by Stats.up.collectAsState()
        // Показываем «прибитый» пинг, а не каждый замер сторожа — см. Stats.feedPing.
        val ping by Stats.shownPing.collectAsState()
        val stage by Stats.stage.collectAsState()
        val blocked by Stats.blocked.collectAsState()
        val connected = connState.intValue == 2
        val c = if (connState.intValue == 0) ZenCyan else ZenRed

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Блокировку показываем ПЕРВОЙ. Иначе её перекрыла бы ветка
            // «подключено»: состояние подключения при падении туннеля ещё
            // не сброшено, и человек видел бы бодрые нули скорости вместо
            // объяснения, почему сети нет.
            if (blocked) {
                Icon(Icons.Outlined.Shield, null, tint = ZenRed, modifier = Modifier.size(16.dp))
                Text("  Трафик заблокирован — туннель лежит", color = ZenRed, fontSize = 14.sp)
            } else if (connState.intValue == 1) {
                // Пока крутится кольцо — показываем, что именно проверяется.
                // Цифры рисуем тут же: строка не должна «схлопываться» в пустоту.
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stage.ifEmpty { "Запускаю…" }, color = ZenGray, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("↓ ${Stats.fmtSpeed(down)}   ↑ ${Stats.fmtSpeed(up)}   " +
                         (if (ping >= 0) "$ping мс" else "— мс"),
                        color = ZenGray, fontSize = 12.sp)
                }
            } else if (connected) {
                Icon(Icons.Outlined.ArrowDownward, null, tint = c, modifier = Modifier.size(16.dp))
                Text(" ${Stats.fmtSpeed(down)}", color = Color.White, fontSize = 14.sp)
                Spacer(Modifier.width(16.dp))
                Icon(Icons.Outlined.ArrowUpward, null, tint = c, modifier = Modifier.size(16.dp))
                Text(" ${Stats.fmtSpeed(up)}", color = Color.White, fontSize = 14.sp)
                Spacer(Modifier.width(16.dp))
                Text(if (ping >= 0) "$ping мс" else "— мс", color = ZenGray, fontSize = 14.sp)
            } else {
                Icon(Icons.Outlined.Shield, null, tint = ZenGray, modifier = Modifier.size(16.dp))
                Text(
                    "  " + when {
                        prefs.vpnEnabled && prefs.dpiEnabled -> "VPN + DPI-щит"
                        prefs.vpnEnabled && tunMode.value == "proxy" -> "Режим прокси"
                        prefs.vpnEnabled && tunMode.value == "tun_proxy" -> "Режим VPN + прокси"
                        prefs.vpnEnabled -> "Режим VPN"
                        prefs.dpiEnabled -> "Режим DPI-щита"
                        else -> "Режим не выбран"
                    },
                    color = ZenGray, fontSize = 14.sp
                )
            }
        }

        // Строка «фактический выход … · проверить утечки» жила здесь и была
        // убрана по просьбе оператора: главный экран — это кнопка, режим и
        // сервер, а справка о выходе на нём лишняя. Сама проверка никуда не
        // делась — она в настройках, в разделе «Защита и роутинг», и на
        // вкладке журнала кнопкой «утечки».
    }

    @Composable
    private fun ConnectRing() {
        val state = connState.intValue

        // ЦВЕТ КНОПКИ: покой = аква; подключение = плавный морф аква → кровь за 5с
        // (пока крутится комета); подключено = красный. Отключение = обратно в акву.
        val ringColor by animateColorAsState(
            targetValue = if (state == 0) ZenCyan else ZenRed,
            animationSpec = tween(durationMillis = if (state == 1) 5000 else 500, easing = LinearEasing),
            label = "ringColor"
        )

        // Анимации крутим ТОЛЬКО когда они видны.
        // Раньше обе висели постоянно: комета перерисовывала Canvas ~130 раз в
        // секунду даже в покое и под открытой шторкой серверов — из-за этого
        // список и подтормаживал при прокрутке.
        val angle = if (state == 1) {
            // Быстрое вращение, как у Amnezia: ~2.2 оборота в секунду.
            val spin = rememberInfiniteTransition(label = "spin")
            spin.animateFloat(0f, 360f,
                infiniteRepeatable(tween(450, easing = LinearEasing)), label = "angle").value
        } else 0f

        val glowPulse = if (state == 2) {
            val pulse = rememberInfiniteTransition(label = "pulse")
            pulse.animateFloat(0.35f, 0.75f,
                infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "glow").value
        } else 0.5f

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(250.dp).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null
            ) { toggle() }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val w = 3.dp.toPx()                       // тонкое кольцо, как у Amnezia
                val r = size.minDimension / 2f - 12.dp.toPx()
                // ВЫЛЕТ 06.11 (4 раза, Xiaomi): «ending radius must be > 0».
                // Холст кольца сжимается, когда экрану тесно — клавиатура в
                // окне метки или надписи поверх главной, окно поменьше, — и
                // при высоте меньше 24dp радиус уходил в ноль и минус, а
                // RadialGradient с таким радиусом роняет всё приложение.
                // Нечего рисовать — не рисуем.
                if (r <= 1f) return@Canvas

                // Тонкий плотный ореол вплотную к кольцу (как у Amnezia),
                // а не широкое размытое пятно.
                val glowAlpha = when (state) { 2 -> 0.30f + glowPulse * 0.22f; 1 -> 0.34f; else -> 0.22f }
                val gr = r * 1.13f
                drawCircle(
                    brush = Brush.radialGradient(
                        0.865f to Color.Transparent,
                        0.925f to ringColor.copy(alpha = glowAlpha),
                        1f to Color.Transparent,
                        center = center, radius = gr
                    ),
                    radius = gr, center = center
                )

                if (state == 1) {
                    // Тусклая база + яркая вращающаяся дуга (механика Amnezia).
                    drawCircle(ringColor.copy(alpha = 0.25f), r, center, style = Stroke(w))
                    rotate(degrees = angle, pivot = center) {
                        // Короткая дуга с затухающим хвостом — вращение хорошо читается.
                        drawArc(
                            brush = Brush.sweepGradient(
                                0.00f to Color.Transparent,
                                0.28f to ringColor.copy(alpha = 0.55f),
                                0.38f to ringColor,
                                0.40f to Color.Transparent,
                                1.00f to Color.Transparent,
                                center = center
                            ),
                            startAngle = -90f, sweepAngle = 360f, useCenter = false,
                            topLeft = Offset(center.x - r, center.y - r),
                            size = Size(r * 2, r * 2),
                            style = Stroke(width = w * 1.4f, cap = StrokeCap.Round)
                        )
                    }
                } else {
                    // Сплошное кольцо.
                    drawCircle(ringColor, r, center, style = Stroke(w))
                }
            }
            // ЧЕСТНОЕ «ПОДКЛЮЧЕНО».
            //
            // Служба говорит «туннель поднят» — но сторож мог в это время
            // переподключаться, а нода — не принимать соединение. 01.11.2026,
            // Realme: весь день на кольце горело «Подключено» при 0 Б/с и
            // 1989 возвратах. Стадия сторожа — в Stats.stage, по ней и судим.
            val stage by com.zen.blaster.core.Stats.stage.collectAsState()
            val dead = state == 2 && stage.startsWith("Нода не принимает")
            val noNet = state == 2 && stage.startsWith("Нет сети")
            val silent = state == 2 && stage.startsWith("Канал молчит")
            val udpCut = state == 2 && stage.startsWith("Оператор режет UDP")
            val ipCut = state == 2 && stage.startsWith("Оператор режет адрес")
            val shaky = state == 2 && !dead && (stage.startsWith("Переподключаюсь") ||
                stage.startsWith("Поднимаю ядро") || stage.startsWith("Проверяю канал") || noNet || silent)
            val label = when {
                dead -> "Нет связи"
                noNet -> "Нет сети"
                silent -> "Связь пропала…"
                udpCut -> "UDP режут"
                ipCut -> "Адрес режут"
                shaky -> "Переподключаюсь…"
                state == 2 -> "Подключено"
                state == 1 -> "Подключение…"
                else -> "Подключиться"
            }
            // НАДПИСЬ — ВНУТРИ КОЛЬЦА. «Переподключаюсь…» при крупном шрифте
            // системы (Xiaomi) вылезала за кольцо (09.11). Ширина — по
            // внутреннему диаметру; не влезает — шрифт меньше, пока не влезет.
            var fit by remember(label) { mutableIntStateOf(if (shaky) 22 else 26) }
            Text(
                label,
                color = when {
                    dead || shaky -> Color(0xFFE87A3A)
                    state == 2 -> ringColor
                    else -> Color.White
                },
                fontWeight = FontWeight.Normal, fontSize = fit.sp,
                maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
                onTextLayout = { if (it.hasVisualOverflow && fit > 12) fit -= 1 },
                modifier = Modifier.widthIn(max = 180.dp)
            )
        }
    }

    // Выбор ядра и всё, что относится к режиму Amnezia.
    @Composable
    private fun EngineSection() {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf(
                0 to "sing-box + Xray",
                1 to "Amnezia (AWG)"
            ).forEach { (id, label) ->
                Surface(
                    color = if (engine.intValue == id) ZenRed.copy(alpha = 0.30f) else ZenCard,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.weight(1f).padding(end = 6.dp).clickable {
                        if (engine.intValue != id) {
                            engine.intValue = id; prefs.engine = id
                            if (connState.intValue != 0) {
                                log("🔄 Смена ядра — переподключаюсь…")
                                stopTunnel()
                                lifecycleScope.launch {
                                    kotlinx.coroutines.delay(900); toggleConnect(force = true)
                                }
                            }
                        }
                    }
                ) {
                    Text(label, color = Color.White, fontSize = 13.sp,
                        modifier = Modifier.padding(10.dp))
                }
            }
        }
        val awgCoreVer = androidx.compose.runtime.remember(engine.intValue) {
            com.zen.blaster.core.CoreModules.active(this@MainActivity, com.zen.blaster.core.CoreModules.AWG)
                ?.version?.let { "$it (модуль)" } ?: com.zen.blaster.core.AmneziaCore.BUILD
        }
        Text(
            if (engine.intValue == 1)
                "протоколы Amnezia: WireGuard, AWG 1.5, 2.0 и 3 (Jc/S/H/I, защита заголовков), " +
                "ядро amneziawg-go $awgCoreVer"
            else "VLESS (Reality/Vision/WS/gRPC/XHTTP/mKCP), Hysteria2, TUIC, Trojan, Shadowsocks",
            color = ZenGray, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
        )

        if (engine.intValue == 1) {
            Spacer(Modifier.height(14.dp))
            Text("ИМПОРТ КОНФИГА AMNEZIA", color = ZenRed, fontWeight = FontWeight.Bold)
            var text by remember { mutableStateOf("") }
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                placeholder = { Text("вставьте .conf или ссылку vpn://…", color = ZenGray, fontSize = 12.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 200.dp)
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Button(
                    onClick = { if (text.isNotBlank()) { importAwg(text); text = "" } },
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ZenRed)
                ) { Text("ДОБАВИТЬ", color = Color.White, fontSize = 13.sp) }
                Button(
                    onClick = {
                        val cb = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        val s = cb.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()
                        if (s.isNullOrBlank()) log("⚠️ Буфер обмена пуст") else importAwg(s)
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = ZenCard)
                ) { Text("ИЗ БУФЕРА", color = Color.White, fontSize = 13.sp) }
            }

            val p = awgProfiles.getOrNull(selectedAwg.intValue)
            if (p != null) {
                Spacer(Modifier.height(10.dp))
                Text("АКТИВНЫЙ ПРОФИЛЬ", color = ZenRed, fontWeight = FontWeight.Bold)
                Text(
                    "${p.name}\n${p.badge()} · ${p.endpoint}\n" +
                    "маскировка: " + (if (p.junk.isEmpty()) "нет (чистый WireGuard)"
                                      else p.junk.entries.joinToString(" ") { "${it.key}=${it.value}" }),
                    color = ZenGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }

    @Composable
    private fun SettingsTab() {
        val scroll = rememberScrollState()
        // Пришли с надписи «Доступно обновление ядер» — сразу к раскрытой
        // карточке «Ядра» (она в самом низу; 09.12.2026 человек её искал).
        LaunchedEffect(jumpToCores.value) {
            if (!jumpToCores.value) return@LaunchedEffect
            kotlinx.coroutines.delay(300)   // вкладка разложилась, карточка раскрылась
            scroll.animateScrollTo(coresTop.coerceIn(0, scroll.maxValue))
            jumpToCores.value = false
        }
        Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(scroll)) {
            Text("НАСТРОЙКИ", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)

            SetGroup("ЯДРО")
            SetCard(Icons.Outlined.Bolt, "Ядро туннеля", "sing-box + Xray или Amnezia", startOpen = true) { EngineSection() }

            SetGroup("СЕРВЕРЫ")
            // Перенос между обычной и стелс-версией (core/Transfer): у стелс-версии свои,
            // пустые данные — «куда пропали все мои ноды» (26.11).
            SetCard(Icons.Outlined.Hub, "Перенос в ${com.zen.blaster.core.Transfer.targetName}",
                "подписки, профили Amnezia и настройки — одним нажатием") {
                Text("📦 Перенести всё в ${com.zen.blaster.core.Transfer.targetName}", color = ZenCyan, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { sendTransfer() }.padding(vertical = 10.dp))
                Text("Вторая версия Zen — отдельное приложение со своими данными. Перенос добавит ей ваши подписки " +
                    "и профили Amnezia (что там уже есть — останется). Принять может только Zen с той же подписью.",
                    color = ZenGray, fontSize = 11.sp)
            }
            SetCard(Icons.Outlined.Hub, "Выбор сервера", "ноды по подпискам, нажми — выбрать") {
            // Тот же принцип, что и в нижнем списке: сперва подписка, под ней
            // её серверы. Иначе сотня нод сливается в кашу.
            nodes.withIndex()
                .groupBy { (_, n) -> n.sub.ifEmpty { "Свои ссылки" } }
                .forEach { (subName, rows) ->
                    val live = rows.count { (_, n) -> n.ping in 1..899 || n.lastOkAt > 0L ||
                        (n.quic() && n.silentTries < Node.SILENT_LIMIT) }
                    // Подписка — это полка, и она закрыта, пока её не откроют.
                    //
                    // Раньше все сотни нод вываливались списком разом, и до
                    // остальных настроек приходилось листать минуту. Открытой
                    // держим ту полку, где лежит выбранный сервер, — чтобы,
                    // зайдя в настройки, человек сразу видел, на чём сидит.
                    val hasSelected = rows.any { (i, _) -> i == selected.intValue }
                    val open = subOpen[subName] ?: hasSelected
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp)
                            .clickable { subOpen[subName] = !open },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (open) "▾" else "▸", color = ZenCyan, fontSize = 13.sp)
                        Column(Modifier.weight(1f)) {
                            Text("  $subName", color = ZenCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            QuotaLine(subName)
                        }
                        // На закрытой полке видно, что внутри: сколько живых из
                        // скольких и не здесь ли выбранный сервер.
                        if (!open && hasSelected)
                            Text("выбран  ", color = ZenRed, fontSize = 12.sp)
                        Text("$live / ${rows.size}", color = ZenGray, fontSize = 12.sp)
                    }
                    if (open) rows.forEach { (i, n) ->
                        Surface(
                            color = if (i == selected.intValue) ZenRed.copy(alpha = 0.25f) else ZenCard,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable {
                                // Как в шторке выбора: при живом туннеле —
                                // сразу на эту ноду, иначе экран показал бы
                                // одну ноду, а туннель шёл бы через другую.
                                switchServer(i)
                            }) {
                            Text(n.display(), color = Color.White, fontSize = 13.sp,
                                modifier = Modifier.padding(10.dp))
                        }
                    }
                }
            Button(onClick = { loadServers() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ZenRed)) {
                Text("ОБНОВИТЬ И ЗАГРУЗИТЬ СЕРВЕРЫ", color = Color.White)
            }
            Button(onClick = { autoSelectBest() }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ZenCyan)) {
                Text("🚀 НАЙТИ ЛУЧШИЙ (по пингу)", color = Color.Black)
            }

            // ---------- ПОДПИСКИ И КОНФИГИ ----------
            }
            SetCard(Icons.Outlined.CloudSync, "Подписки и конфиги", "добавить, обновить, убрать") {

            var subs by remember { mutableStateOf(prefs.subscriptions()) }
            subs.forEachIndexed { i, s ->
                Surface(color = ZenCard, shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, color = Color.White, fontSize = 14.sp, maxLines = 1)
                            Text(s.url.take(46) + if (s.url.length > 46) "…" else "",
                                color = ZenGray, fontSize = 11.sp, maxLines = 1)
                        }
                        Text("удалить", color = ZenRed, fontSize = 13.sp,
                            modifier = Modifier.clickable {
                                prefs.removeSubscription(s.url)
                                subs = prefs.subscriptions()
                                dropSubNodes(s.name, "Подписка «${s.name}»")
                                loadServers()
                            })
                    }
                }
            }
            if (subs.isEmpty())
                Text("Пока пусто. Вставьте ссылку подписки или конфиг ниже.",
                    color = ZenGray, fontSize = 12.sp)

            var input by remember { mutableStateOf("") }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("https://… или vless:// hysteria2:// trojan:// ss:// tuic://",
                    color = ZenGray, fontSize = 12.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ZenCyan, unfocusedBorderColor = ZenDivider,
                    cursorColor = ZenCyan
                ),
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Button(
                    onClick = {
                        // Можно вставить сразу пачку строк — добавляем каждую.
                        val lines = input.split('\n', '\r')
                            .map { it.trim() }.filter { it.isNotEmpty() }
                        if (lines.isEmpty()) return@Button
                        var added = 0
                        for (raw in lines) {
                            val name = when {
                                raw.contains('#') ->
                                    runCatching { java.net.URLDecoder.decode(raw.substringAfterLast('#'), "UTF-8") }
                                        .getOrDefault("Конфиг")
                                raw.startsWith("http") ->
                                    runCatching { java.net.URI(raw).host }.getOrNull() ?: "Подписка"
                                else -> "Конфиг"
                            }.take(40)
                            if (prefs.addSubscription(name, raw)) added++
                        }
                        subs = prefs.subscriptions()
                        input = ""
                        log(if (added > 0) "➕ Добавлено записей: $added" else "• Эти ссылки уже есть в списке")
                        loadServers()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ZenCyan),
                    modifier = Modifier.weight(1f)
                ) { Text("ДОБАВИТЬ", color = Color.Black) }

                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = {
                        val cb = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        val t = cb.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                        if (t.isNotBlank()) input = t.trim() else log("⚠️ Буфер обмена пуст")
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("ИЗ БУФЕРА", color = ZenCyan) }
            }
            Text("Поддерживаются подписки (http/https) и прямые конфиги. Можно вставить несколько строк.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))

            }
            SetGroup("ОБХОД БЛОКИРОВОК")
            SetCard(Icons.Outlined.Layers, "Режим работы", "VPN, DPI-щит, прокси") {
            ToggleRow("VPN (сервер из списка, меняет IP)", prefs.vpnEnabled) { prefs.vpnEnabled = it }
            ToggleRow("DPI-щит Zen (обход без VPN)", prefs.dpiEnabled) { prefs.dpiEnabled = it }
            Text(
                "Оба сразу = «Режим БОГА»: VPN-хендшейк прячется за щитом. " +
                "Конфликта нет — туннель один (его держит ядро), щит работает как локальный SOCKS.",
                color = ZenGray, fontSize = 11.sp
            )

            }
            SetCard(Icons.Outlined.FilterAlt, "Стратегия обхода DPI", "как щит режет приветствие") {
            var stratSel by remember { mutableIntStateOf(prefs.dpiStrategy) }
            com.zen.blaster.core.ByeDpi.STRATEGIES.forEachIndexed { i, s ->
                Surface(color = if (i == stratSel) ZenCyan.copy(alpha = 0.22f) else ZenCard,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable {
                        stratSel = i; prefs.dpiStrategy = i
                    }) {
                    Text(s.name, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(10.dp))
                }
            }
            Text("Не открывается сайт — смени стратегию. Щит сам перебирает приёмы внутри стратегии и запоминает удачный для каждого адреса.", color = ZenGray, fontSize = 11.sp)
            ToggleRow("Старый движок ByeDPI — если с нашим щитом что-то не открывается", prefs.dpiLegacy) { prefs.dpiLegacy = it }

            }
            SetCard(Icons.Outlined.Shield, "Броня от детекта", "отпечаток, шум, ритм проверок") {
            ToggleRow("Маскировка туннеля под обычный HTTPS", prefs.armor) { prefs.armor = it }
            Text(
                "Оператор ловит не VPN, а сам ФАКТ туннеля — и душит абонента. Броня прячет признаки:\n" +
                "• TLS-отпечаток меняется каждую сессию (ломает JA3/JA4-профиль)\n" +
                "• padding ломает анализ размеров и равномерности пакетов\n" +
                "• xudp прячет UDP-паттерн, IPv6 выключен (утечка выдаёт туннель)\n" +
                "• фрагментация ClientHello — включите DPI-щит, её делает он",
                color = ZenGray, fontSize = 11.sp
            )

            }
            SetCard(Icons.Outlined.AddLink, "Добавить сервер ссылкой", "vless://, hy2://, vpn:// и другие") {
            var link by remember { mutableStateOf("") }
            OutlinedTextField(
                value = link, onValueChange = { link = it },
                placeholder = { Text("vless://…  hysteria2://…  ss://…", color = ZenGray, fontSize = 12.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Button(
                    onClick = {
                        val v = link.trim()
                        if (v.contains("://")) {
                            prefs.addManualLink(v); link = ""
                            log("➕ Ссылка добавлена, обновляю список"); loadServers()
                        } else log("❌ Это не похоже на ссылку сервера")
                    },
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ZenRed)
                ) { Text("ДОБАВИТЬ", color = Color.White, fontSize = 13.sp) }
                Button(
                    onClick = {
                        val cb = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        val s = cb.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()?.trim()
                        if (s.isNullOrEmpty() || !s.contains("://")) log("⚠️ В буфере нет ссылки")
                        else { prefs.addManualLink(s); log("➕ Из буфера добавлено"); loadServers() }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = ZenCard)
                ) { Text("ИЗ БУФЕРА", color = Color.White, fontSize = 13.sp) }
            }
            // «Свои ссылки» — раньше их можно было только добавить. Список
            // копился, мёртвые ноды оставались в нём навсегда и каждый раз
            // тормозили обновление подписок, а убрать их было нечем.
            var mine by remember { mutableStateOf(prefs.manualLinks()) }
            if (mine.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Свои ссылки: ${mine.size}", color = ZenGray, fontSize = 11.sp,
                        modifier = Modifier.weight(1f))
                    Text("удалить все", color = ZenRed, fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            mine.forEach { prefs.removeManualLink(it) }
                            mine = prefs.manualLinks()
                            dropSubNodes("Свои ссылки", "Вкладка «Свои ссылки»")
                            log("🗑 Вкладка «Свои ссылки» очищена")
                            loadServers()
                        })
                }
                mine.forEach { l ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(l.take(44) + if (l.length > 44) "…" else "",
                            color = ZenGray, fontSize = 11.sp, maxLines = 1,
                            modifier = Modifier.weight(1f))
                        Text("удалить", color = Color(0xFFE87A3A), fontSize = 11.sp,
                            modifier = Modifier.clickable {
                                prefs.removeManualLink(l)
                                mine = prefs.manualLinks()
                                if (mine.isEmpty()) dropSubNodes("Свои ссылки", "Последняя своя ссылка")
                                log("🗑 Ссылка удалена")
                                loadServers()
                            })
                    }
                }
            }

            }
            SetCard(Icons.Outlined.Speed, "Разгон Hysteria2", "Brutal или BBR") {
            var boost by remember { mutableStateOf(prefs.hyBoost) }
            var hDown by remember { mutableStateOf(prefs.hyDownMbps.toString()) }
            var hUp by remember { mutableStateOf(prefs.hyUpMbps.toString()) }
            ToggleRow("Держать темп (режим Brutal)", boost) { boost = it; prefs.hyBoost = it }
            if (boost) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    OutlinedTextField(
                        value = hDown,
                        onValueChange = {
                            hDown = it.filter { c -> c.isDigit() }.take(5)
                            hDown.toIntOrNull()?.let { v -> prefs.hyDownMbps = v }
                        },
                        label = { Text("приём, Мбит/с", color = ZenGray, fontSize = 11.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                        singleLine = true,
                        modifier = Modifier.weight(1f).padding(end = 6.dp)
                    )
                    OutlinedTextField(
                        value = hUp,
                        onValueChange = {
                            hUp = it.filter { c -> c.isDigit() }.take(5)
                            hUp.toIntOrNull()?.let { v -> prefs.hyUpMbps = v }
                        },
                        label = { Text("отдача, Мбит/с", color = ZenGray, fontSize = 11.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Text(
                "Без заданных скоростей Hysteria2 работает на BBR: при потере пакетов честно " +
                "сбавляет темп. На мобильной сети потери есть всегда — отсюда и вечное " +
                "«еле ползёт». Заданные значения включают режим Brutal: ядро держит заявленный " +
                "темп, не отступая на каждую потерю.\n\n" +
                "Важно: ставить БОЛЬШЕ реального канала нельзя — станет только хуже, клиент " +
                "начнёт забивать канал и топить сам себя. Ставьте примерно свою реальную " +
                "скорость или чуть ниже. Часть серверов такие заявки игнорирует — тогда " +
                "останется BBR, вреда не будет.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )

            }
            SetGroup("БЕЛЫЕ СПИСКИ")
            SetCard(Icons.Outlined.VerifiedUser, "Аварийные серверы", "ноды на день белых списков") {
            Text(
                "Отдельный арсенал: эти ноды идут первой группой в списке и получают " +
                "собственный, максимально консервативный набор параметров — отпечаток chrome, " +
                "обычный TLS вместо QUIC, только IPv4, одна длинная сессия вместо пачки " +
                "коротких, без цепочки через DPI-щит. Скорость приносится в жертву " +
                "проходимости: под белым списком у нас один выстрел.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)
            )
            var wlLink by remember { mutableStateOf("") }
            OutlinedTextField(
                value = wlLink, onValueChange = { wlLink = it },
                placeholder = { Text("ссылка ноды или подписки для аварий", color = ZenGray, fontSize = 12.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Button(
                    onClick = {
                        val v = wlLink.trim()
                        if (v.contains("://")) {
                            prefs.addWlLink(v); wlLink = ""
                            log("⚪ Добавлено в аварийный арсенал"); loadServers()
                        } else log("❌ Это не похоже на ссылку")
                    },
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ZenRed)
                ) { Text("В АВАРИЙНЫЕ", color = Color.White, fontSize = 13.sp) }
                Button(
                    onClick = {
                        val cb = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        val s = cb.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()?.trim()
                        if (s.isNullOrEmpty() || !s.contains("://")) log("⚠️ В буфере нет ссылки")
                        else { prefs.addWlLink(s); log("⚪ Из буфера в аварийные"); loadServers() }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = ZenCard)
                ) { Text("ИЗ БУФЕРА", color = Color.White, fontSize = 13.sp) }
            }
            prefs.wlLinks().forEach { l ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(l.take(46) + if (l.length > 46) "…" else "",
                        color = ZenGray, fontSize = 11.sp, maxLines = 1,
                        modifier = Modifier.weight(1f))
                    Text("удалить", color = Color(0xFFE87A3A), fontSize = 11.sp,
                        modifier = Modifier.clickable {
                            prefs.removeWlLink(l)
                            if (prefs.wlLinks().isEmpty()) dropSubNodes(WL_GROUP, "Белый список")
                            loadServers()
                        })
                }
            }
            // Сразу показываем, сколько из них реально годится под подмену.
            val wlNodes = nodes.filter { it.wl }
            if (wlNodes.isNotEmpty()) {
                val good = wlNodes.count { it.frontable() }
                Text(
                    "В арсенале ${wlNodes.size}, прикрытие возможно у $good." +
                    if (good < wlNodes.size)
                        " Остальные — Reality или голый TCP: у них имя подменить нельзя."
                    else "",
                    color = if (good > 0) ZenCyan else Color(0xFFE87A3A),
                    fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
                )
            }

            }
            SetCard(Icons.Outlined.Policy, "Обход белых списков", "прикрытие разрешённым доменом") {
            var wl by remember { mutableStateOf(prefs.whitelistMode) }
            var wlDomain by remember { mutableStateOf(prefs.whitelistDomain) }
            ToggleRow("Прикрываться разрешённым доменом", wl) { wl = it; prefs.whitelistMode = it }
            if (wl) {
                OutlinedTextField(
                    value = wlDomain,
                    onValueChange = { wlDomain = it; prefs.whitelistDomain = it.trim() },
                    placeholder = { Text("www.gosuslugi.ru", color = ZenGray, fontSize = 12.sp) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("CDN VK", color = ZenGray, fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.fillMaxWidth()) {
                    listOf("sun9-1.userapi.com", "vk.com", "vkvideo.ru").forEach { d ->
                        Text(d, color = ZenCyan, fontSize = 11.sp,
                            modifier = Modifier.padding(end = 12.dp)
                                .clickable { wlDomain = d; prefs.whitelistDomain = d })
                    }
                }
                Text("CDN Яндекс", color = ZenGray, fontSize = 11.sp,
                    modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.fillMaxWidth()) {
                    listOf("yastatic.net", "avatars.mds.yandex.net", "mc.yandex.ru").forEach { d ->
                        Text(d, color = ZenCyan, fontSize = 11.sp,
                            modifier = Modifier.padding(end = 12.dp)
                                .clickable { wlDomain = d; prefs.whitelistDomain = d })
                    }
                }
            }
            Text(
                "Прикрываться лучше раздатчиками статики VK и Яндекса: картинки, скрипты и " +
                "видео с этих адресов ходят у всех и постоянно, поэтому такой трафик вопросов " +
                "не вызывает.\n\n" +
                "Когда оператор рубит всё, кроме списка разрешённых сайтов, наружу проходит " +
                "только то, что ВЫГЛЯДИТ походом на разрешённый домен. Имя сайта DPI читает из " +
                "открытой части TLS-приветствия (SNI) и из заголовка Host — их и подменяем, " +
                "соединяясь при этом с настоящим адресом сервера.\n\n" +
                "Главная граница: это работает, когда оператор фильтрует по ИМЕНИ сайта. " +
                "Если он режет по списку разрешённых IP-адресов, подмена имени не поможет " +
                "ничем — пакет просто не выйдет за пределы сети. Проверяется быстро: если " +
                "с прикрытием не поднимается ни одна нода, значит фильтр по адресам.\n\n" +
                "Честно о границах: лучше всего работает на WS и XHTTP через CDN. " +
                "Reality не подменяется — там имя жёстко связано с настройкой сервера, " +
                "да он и так маскируется под чужой сайт. При подмене проверка имени в " +
                "сертификате отключается (шифрование остаётся) — иначе рукопожатие не пройдёт.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )

            }
            SetGroup("СЕТЬ")
            SetCard(Icons.Outlined.Router, "Режим туннеля", "TUN + прокси, только TUN или только прокси") {
            // РЕЖИМ ТУННЕЛЯ — как у INCY: TUN + прокси / только TUN / только прокси.
            val mode = tunMode.value
            var authOn by remember { mutableStateOf(prefs.localAuth) }
            var creds by remember { mutableStateOf(prefs.localUser to prefs.localPass) }
            fun reconnectIfUp() {
                if (connState.intValue == 0) return
                log("🔄 Режим прокси изменён — переподключаюсь…")
                stopTunnel()
                lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
            }
            TUNNEL_MODES.forEach { (k, title, sub) ->
                ModeOption(title, sub, mode == k) { switchTunnelMode(k) }
            }
            if (mode != "tun") {
                HorizontalDivider(color = ZenDivider, modifier = Modifier.padding(vertical = 10.dp))
                Text("ЛОКАЛЬНЫЙ ПРОКСИ · SOCKS5 + HTTP", color = ZenGray, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                CopyRow("Адрес", "127.0.0.1")
                CopyRow("Порт", "${Prefs.PROXY_PORT}")
                ToggleRow("SOCKS5 авторизация — логин и пароль на прокси: без них любое приложение " +
                    "на телефоне может сходить через него и узнать, что включён VPN", authOn) {
                    authOn = it; prefs.localAuth = it; reconnectIfUp() }
                if (authOn) {
                    CopyRow("Логин", creds.first)
                    CopyRow("Пароль", creds.second, secret = true)
                    Text("↻  Сбросить логин и пароль", color = ZenCyan, fontSize = 13.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                            prefs.resetLocalCreds(); creds = prefs.localUser to prefs.localPass
                            log("🔑 Новый логин и пароль локального прокси"); reconnectIfUp()
                        }.padding(vertical = 8.dp))
                }
                Text(
                    if (mode == "proxy")
                        "Системный VPN не поднимается, значка ключа нет. Прокси прописывается вручную " +
                        "в приложении (браузер, Telegram, Termux); остальной трафик телефона идёт напрямую."
                    else "Весь телефон идёт через VPN, а приложения, которые умеют прокси (Telegram, " +
                        "браузеры, Termux), могут ходить и через 127.0.0.1:${Prefs.PROXY_PORT} — в ту же ноду. " +
                        "Раздача на компьютер ниже открывает тот же порт для Wi-Fi со своим паролем.",
                    color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }

            // ---------- РАЗДАЧА НА КОМПЬЮТЕР ----------
            }
            SetCard(Icons.Outlined.Computer, "Раздача на компьютер", "прокси и туннель по USB-модему и Wi-Fi, с паролем") {
            var lan by remember { mutableStateOf(prefs.lanProxy) }
            ToggleRow("Пускать в прокси из локальной сети", lan) {
                lan = it
                prefs.lanProxy = it
                if (it) prefs.ensureLanPass()
                if (connState.intValue != 0) {
                    log("🔄 Раздача изменилась — переподключаюсь…")
                    stopTunnel()
                    lifecycleScope.launch { kotlinx.coroutines.delay(900); toggleConnect(force = true) }
                }
            }
            if (lan) {
                val addrs = remember(lan, connState.intValue) {
                    com.zen.blaster.core.LanInfo.addresses()
                }
                Text("Пропишите на компьютере прокси SOCKS5 или HTTP:",
                    color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                if (addrs.isEmpty())
                    Text("  адрес появится, когда включите режим модема",
                        color = ZenGray, fontSize = 12.sp)
                addrs.forEach { a ->
                    Text("  ${a.ip}:${Prefs.PROXY_PORT}   — ${a.kind}",
                        color = ZenCyan, fontSize = 13.sp)
                }
                Text("  логин ${prefs.lanUser}   пароль ${prefs.lanPass}",
                    color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text("новый пароль", color = ZenCyan, fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            prefs.lanPass = ""; prefs.ensureLanPass()
                            log("🔑 Пароль раздачи изменён — пропишите новый на компьютере")
                            lan = false; lan = true
                        })
                    Spacer(Modifier.width(16.dp))
                    Text("скопировать", color = ZenCyan, fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            val cb = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            val a = addrs.firstOrNull()?.ip ?: "127.0.0.1"
                            cb.setPrimaryClip(android.content.ClipData.newPlainText("zen",
                                "$a:${Prefs.PROXY_PORT} ${prefs.lanUser} ${prefs.lanPass}"))
                            toast("Скопировано")
                        })
                }
                // ТУННЕЛЬ ДЛЯ ПК ЦЕЛИКОМ (26.11): раздачу Android пускает мимо VPN, поэтому
                // туннель поднимает сам компьютер — sing-box с TUN, весь трафик в этот прокси
                // (core/PcTunnel). Конфиг — через «Поделиться» и файлом в папке приложения.
                Text("🖥 Туннель для ПК целиком — конфиг sing-box", color = ZenCyan, fontSize = 14.sp,
                    modifier = Modifier.padding(top = 10.dp).clip(RoundedCornerShape(8.dp)).clickable {
                        val ip = com.zen.blaster.core.PcTunnel.phoneIp()
                        if (ip.isEmpty()) { toast("Включите режим модема (USB или Wi-Fi)"); return@clickable }
                        val cfg = com.zen.blaster.core.PcTunnel.config(ip, Prefs.PROXY_PORT, prefs.lanUser, prefs.ensureLanPass())
                        try { java.io.File(getExternalFilesDir(null), "zen-pc.json").writeText(cfg) } catch (_: Throwable) {}
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "zen-pc.json").putExtra(Intent.EXTRA_TEXT, cfg),
                            "Конфиг туннеля для ПК"))
                        log("🖥 Конфиг туннеля для ПК: прокси $ip:${Prefs.PROXY_PORT}, файл zen-pc.json в папке приложения")
                    }.padding(vertical = 6.dp))
                Text("Сохраните как zen-pc.json на компьютере и запустите sing-box: Linux — " +
                    "sudo sing-box run -c zen-pc.json, Windows — sing-box.exe run -c zen-pc.json от " +
                    "администратора. Весь компьютер пойдёт через туннель телефона по кабелю — без " +
                    "настройки прокси в каждой программе. Файл также лежит в папке Android/data приложения.",
                    color = ZenGray, fontSize = 11.sp)
                Text(
                    "Телефон в режиме модема раздаёт интернет, а компьютер ходит через этот " +
                    "прокси — и попадает в туннель вместе с телефоном. Хотите на компьютере " +
                    "без VPN — просто не прописывайте прокси: раздача продолжит работать " +
                    "напрямую. Переключать что-то на телефоне для этого не нужно.\n\n" +
                    "Почему именно прокси, а не «весь трафик модема в туннель»: Android не " +
                    "пускает трафик раздачи в VPN. Пакеты чужих устройств пересылает ядро " +
                    "системы, а правила VPN применяются по владельцу сокета, которого у " +
                    "такого трафика нет. Без root это не обходится — и это ровно та причина, " +
                    "по которой «раздача через VPN» криво работает у всех клиентов.\n\n" +
                    "Пароль обязателен не для красоты: прокси слушает всю сеть, и без пароля " +
                    "им воспользуется любой сосед по Wi-Fi, а наружу это пойдёт как ваш трафик.",
                    color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
                )
            }

            // ---------- DNS ----------
            }
            SetCard(Icons.Outlined.Dns, "Резолвер DNS", "кто превращает имена сайтов в адреса") {
            var dnsSel by remember { mutableIntStateOf(prefs.dnsProvider) }
            var dnsOwn by remember { mutableStateOf(prefs.dnsCustom) }

            // АВТО — первым, потому что это лучший ответ из возможных.
            //
            // Подписка в формате конфига несёт секцию dns, и провайдер кладёт
            // туда резолвер, который для ЕГО нод отдаёт настоящие адреса, а не
            // подменённые оператором. Наш собственный выбор из списка — всегда
            // догадка, а тут ответ прислали вместе с серверами. Пока никто
            // ничего не прислал, «Авто» ведёт себя как выбор по умолчанию.
            val autoName = com.zen.blaster.core.DnsChoice.fromSub
            Surface(
                color = if (dnsSel == com.zen.blaster.core.DnsChoice.AUTO)
                    ZenCyan.copy(alpha = 0.18f) else ZenCard,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        dnsSel = com.zen.blaster.core.DnsChoice.AUTO
                        applyDns(dnsSel, dnsOwn)
                    }
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text("Авто — как советует подписка",
                        color = if (dnsSel == com.zen.blaster.core.DnsChoice.AUTO) ZenCyan else Color.White,
                        fontSize = 14.sp)
                    // Показываем и то, что назвал провайдер, и то, куда мы
                    // на самом деле пойдём: известные имена подменяются на
                    // адреса, иначе резолвер пришлось бы резолвить.
                    val said = autoName.removePrefix("https://").substringBefore('/')
                    val real = com.zen.blaster.core.DnsChoice.autoUrl()
                        .removePrefix("https://").substringBefore('/')
                    Text(
                        when {
                            autoName.isEmpty() ->
                                "подписка пока ничего не назвала — беру " +
                                com.zen.blaster.core.DnsChoice.LIST[
                                    com.zen.blaster.core.DnsChoice.PREFERRED].name
                            said != real -> "провайдер назвал $said — иду на $real"
                            else -> "провайдер назвал $said"
                        },
                        color = ZenGray, fontSize = 11.sp)
                    // Совет провайдера годится ВНУТРИ туннеля: там запрос
                    // зашифрован до сервера и никто его не режет. Снаружи,
                    // пока канала нет, тот же адрес легко оказывается тем,
                    // по которому ТСПУ и бьёт, — поэтому адрес ноды
                    // разрешаем заведомо живучим.
                    if (autoName.isNotEmpty())
                        Text("адрес ноды при этом разрешает " +
                             com.zen.blaster.core.DnsChoice.LIST[
                                 com.zen.blaster.core.DnsChoice.PREFERRED].name +
                             " — снаружи туннеля совет провайдера не годится",
                            color = ZenGray, fontSize = 11.sp,
                            modifier = Modifier.padding(top = 2.dp))
                }
            }

            com.zen.blaster.core.DnsChoice.LIST.forEachIndexed { i, s ->
                Surface(
                    color = if (i == dnsSel) ZenCyan.copy(alpha = 0.18f) else ZenCard,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { dnsSel = i; applyDns(i, dnsOwn) }
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text(s.name, color = if (i == dnsSel) ZenCyan else Color.White, fontSize = 14.sp)
                        Text(s.hint, color = ZenGray, fontSize = 11.sp)
                    }
                }
            }
            // Системный — отдельно и с честной оговоркой: обычно он худший,
            // но в день ограничений единственный живой.
            Surface(
                color = if (dnsSel == com.zen.blaster.core.DnsChoice.SYSTEM)
                    ZenCyan.copy(alpha = 0.18f) else ZenCard,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        dnsSel = com.zen.blaster.core.DnsChoice.SYSTEM
                        applyDns(dnsSel, dnsOwn)
                    }
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text("Системный (оператора)",
                        color = if (dnsSel == com.zen.blaster.core.DnsChoice.SYSTEM) ZenCyan else Color.White,
                        fontSize = 14.sp)
                    Text("оператор видит имена, зато работает когда режут DoH",
                        color = ZenGray, fontSize = 11.sp)
                }
            }
            Surface(
                color = if (dnsSel == com.zen.blaster.core.DnsChoice.CUSTOM)
                    ZenCyan.copy(alpha = 0.18f) else ZenCard,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        dnsSel = com.zen.blaster.core.DnsChoice.CUSTOM
                        applyDns(dnsSel, dnsOwn)
                    }
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text("Свой адрес",
                        color = if (dnsSel == com.zen.blaster.core.DnsChoice.CUSTOM) ZenCyan else Color.White,
                        fontSize = 14.sp)
                    Text("любой DoH — например свой сервер", color = ZenGray, fontSize = 11.sp)
                }
            }
            if (dnsSel == com.zen.blaster.core.DnsChoice.CUSTOM)
                OutlinedTextField(
                    value = dnsOwn,
                    onValueChange = { dnsOwn = it; applyDns(dnsSel, it) },
                    placeholder = { Text("https://адрес/dns-query", color = ZenGray, fontSize = 12.sp) },
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ZenCyan, unfocusedBorderColor = ZenDivider,
                        cursorColor = ZenCyan),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
            Button(
                onClick = { checkDns() },
                colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            ) { Text("ПРОВЕРИТЬ ВСЕ РЕЗОЛВЕРЫ", color = Color.White, fontSize = 13.sp) }

            // ---- СБРОС DNS-КЕША ----
            //
            // ТСПУ отравляет DNS-кеш фейковыми ответами с огромным TTL.
            // Одна инъекция — и устройство «помнит» мусор часами, даже если
            // потом выйдет на чистую сеть. Сброс чистит три кеша: наш
            // (Resolver), ядра (sing-box) и даёт системе намёк пересмотреть
            // свой. Кнопка для ручного, переключатель для автоматического.
            Spacer(Modifier.height(10.dp))
            }
            SetCard(Icons.Outlined.Storage, "DNS-кеш", "запомненные адреса") {

            // Индикатор здоровья DNS
            val dnsHealth = remember { mutableIntStateOf(com.zen.blaster.core.DnsCacheManager.healthStatus) }
            val lastFlush = remember { mutableLongStateOf(com.zen.blaster.core.DnsCacheManager.lastFlushAt) }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Кнопка сброса кеша
                Button(
                    onClick = {
                        com.zen.blaster.core.DnsCacheManager.onLog = { msg -> runOnUiThread { log(msg) } }
                        com.zen.blaster.core.DnsCacheManager.flush()
                        lastFlush.longValue = com.zen.blaster.core.DnsCacheManager.lastFlushAt
                        // Кеш ядра через его API не чистится — в нашей версии
                        // такого вызова нет. Чистый кеш ядра бывает только у
                        // заново поднятого ядра, поэтому при живом туннеле
                        // переподнимаем его.
                        if (connState.intValue != 0) {
                            log("🔄 Переподнимаю ядро — у нового кеш имён пустой…")
                            stopTunnel()
                            lifecycleScope.launch { kotlinx.coroutines.delay(600); toggleConnect(force = true) }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
                    modifier = Modifier.weight(1f)
                ) { Text("🧹 СБРОСИТЬ КЕШ", color = Color.White, fontSize = 12.sp) }

                // Кнопка проверки здоровья DNS
                Button(
                    onClick = {
                        com.zen.blaster.core.DnsCacheManager.onLog = { msg -> runOnUiThread { log(msg) } }
                        log("🩺 Проверяю DNS…")
                        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val r = com.zen.blaster.core.DnsCacheManager.checkHealth()
                            dnsHealth.intValue = r.status
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when (dnsHealth.intValue) {
                            1 -> Color(0xFF1B5E20).copy(alpha = 0.3f) // зелёный
                            2 -> Color(0xFFF57F17).copy(alpha = 0.3f) // жёлтый
                            3 -> Color(0xFFB71C1C).copy(alpha = 0.3f) // красный
                            else -> ZenCard
                        }
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        when (dnsHealth.intValue) {
                            1 -> "🟢 DNS ЗДОРОВ"
                            2 -> "🟡 DNS МЕДЛЕННЫЙ"
                            3 -> "🔴 DNS ОТРАВЛЕН"
                            else -> "🔍 ПРОВЕРИТЬ DNS"
                        },
                        color = Color.White, fontSize = 12.sp
                    )
                }
            }

            // Время последнего сброса
            if (lastFlush.longValue > 0) {
                val ago = (System.currentTimeMillis() - lastFlush.longValue) / 1000
                Text(
                    "последний сброс: " + when {
                        ago < 5 -> "только что"
                        ago < 60 -> "${ago}с назад"
                        ago < 3600 -> "${ago / 60} мин назад"
                        else -> "${ago / 3600}ч назад"
                    },
                    color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)
                )
            }

            // Переключатель автоматического сброса при смене сети
            var autoFlush by remember { mutableStateOf(prefs.autoFlushDns) }
            ToggleRow("Авто-сброс при смене сети", autoFlush) {
                autoFlush = it
                prefs.autoFlushDns = it
                com.zen.blaster.core.DnsCacheManager.setAutoFlush(it)
                log(if (it) "🧹 Авто-сброс DNS при смене сети: включён"
                    else "🧹 Авто-сброс DNS при смене сети: выключен")
            }

            Text(
                "Адреса числовые, а не доменные, и это нарочно: чтобы разрешить имя " +
                "резолвера, нужен резолвер — получилась бы петля.\n\n" +
                "Резолвер важнее, чем кажется. Раньше он был один и зашит намертво, и " +
                "в день, когда оператор прикрыл Cloudflare, приложение осталось без имён " +
                "вообще: ни ноду разрешить, ни подписку загрузить. Если что-то «не " +
                "грузится вообще» — сначала смените здесь адрес и нажмите проверку.\n\n" +
                "«Сбросить кеш» забывает адреса нод, а при поднятом туннеле ещё и " +
                "переподнимает ядро — у нового ядра кеш имён пустой. Системный кеш " +
                "Android без root не чистится, но он и не мешает: пока туннель поднят, " +
                "приложения спрашивают имена у ядра, а не у оператора.\n\n" +
                "Подменить ответ шифрованного резолвера на проводе нельзя, поэтому " +
                "запоминаем только их. Если DoH молчал и адрес пришлось взять у " +
                "оператора — такой ответ используется один раз и не хранится.\n\n" +
                "«Проверить» отвечает на два вопроса: работает ли наш резолвер (от " +
                "этого зависит, встанут ли ноды с доменным адресом) и подменяет ли " +
                "ответы DNS оператора — второе для справки, мы им не пользуемся.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )

            }
            SetGroup("ЗАЩИТА")
            SetCard(Icons.Outlined.Security, "Защита и роутинг", "обход РУ-приложений, утечки") {

            // ГДЕ МЫ ВЫШЛИ НА САМОМ ДЕЛЕ.
            //
            // Имя ноды пишет провайдер, и оно врёт: каскадные ноды называют
            // точку ВХОДА, а выходят в третьей стране — «🇫🇮 Каскад NoV-FI»
            // на проверке вышла в Румынии. Человек выбирает страну осознанно,
            // так что настоящую надо показать. Но на главном экране этой
            // строке не место — там кнопка и сервер, остальное мешает.
            val exit by Stats.exitPlace.collectAsState()
            val exitIp by Stats.exitIp.collectAsState()
            Surface(
                color = ZenCard, shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp)
                    .clickable { showLeaks.value = true }
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("ПРОВЕРИТЬ УТЕЧКИ", color = ZenCyan, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                    Text(
                        if (exit.isNotEmpty())
                            "фактический выход: $exit" +
                            (if (exitIp.isNotEmpty()) " ($exitIp)" else "")
                        else "нажмите, чтобы сверить адрес в туннеле и без него",
                        color = ZenGray, fontSize = 12.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            ToggleRow("РУ-сайты и приложения мимо туннеля", splitRu.value) { toggleSplitRu(it) }
            if (splitRu.value) {
                Button(
                    onClick = { showAppPicker.value = true },
                    colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                ) {
                    Text("ВЫБРАТЬ ПРИЛОЖЕНИЯ (${prefs.splitApps().size})",
                        color = Color.White, fontSize = 13.sp)
                }
            }
            Text(
                "Выключено — весь трафик и весь DNS идут в туннель, сайты видят только " +
                "страну сервера.\n\n" +
                "Включено — раздельное туннелирование: РУ-сайты и отмеченные приложения " +
                "ходят напрямую, своим настоящим адресом, а всё остальное остаётся в " +
                "туннеле. Банк, госуслуги и маркетплейс видят обычное подключение из " +
                "России и не поднимают шум — выключать ради них весь VPN не нужно.\n\n" +
                "Приложение, выведенное из туннеля, получает настоящий IP и настоящую " +
                "активную сеть: по адресу его не отличить от «VPN выключен». Но если оно " +
                "специально перебирает сетевые интерфейсы и ищет tun0, оно увидит, что " +
                "VPN на телефоне вообще есть. Спрятать это без root не может никто.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)
            )

            }
            SetCard(Icons.Outlined.Block, "Kill switch", "нет туннеля — нет интернета") {
            ToggleRow("Рвать трафик, если туннель упал", prefs.killSwitch) { prefs.killSwitch = it }
            Text(
                "Туннель может упасть сам: сервер отвалился, сеть моргнула, ядро умерло. " +
                "Обычно в этот момент трафик молча уходит в открытую сеть с настоящим " +
                "адресом — и именно там вас и видят.\n\n" +
                "Включено — интерфейс остаётся поднятым, но за ним никого нет: пакеты " +
                "умирают в нём. Снаружи это выглядит как «интернета нет», и это правильно: " +
                "лучше без сети, чем с засвеченным адресом. Приложения, выведенные мимо " +
                "туннеля, продолжают работать — иначе защита рубила бы связь как раз тем, " +
                "ради кого делался обход. Выпустить трафик можно только вручную, отключив " +
                "туннель в приложении.\n\n" +
                "Граница честно: это работает, пока живо само приложение. Если система " +
                "выгрузит его целиком, защищать станет некому. От этого спасает только " +
                "системная настройка — «Постоянная VPN» вместе с «Блокировать соединения " +
                "без VPN». Её нельзя включить из приложения, только руками.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )
            Button(
                onClick = {
                    runCatching {
                        startActivity(Intent(android.provider.Settings.ACTION_VPN_SETTINGS))
                    }.onFailure { log("⚠️ Не открылись настройки VPN: ${it.message}") }
                },
                colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            ) { Text("ОТКРЫТЬ СИСТЕМНЫЕ НАСТРОЙКИ VPN", color = Color.White, fontSize = 13.sp) }
            ToggleRow("Авто-реконнект при обрыве", prefs.autoReconnect) { prefs.autoReconnect = it }
            ToggleRow("Сам переходить на другую ноду, если выбранная не встаёт", prefs.autoSwitchNode) {
                prefs.autoSwitchNode = it }
            ToggleRow("Держать телефон бодрствующим, пока работает туннель (нужно на Xiaomi/HyperOS)",
                prefs.holdAwake) { prefs.holdAwake = it }
            }
            SetGroup("СОЕДИНЕНИЕ")
            SetCard(Icons.Outlined.Tune, "Соединение · VLESS / Reality", "IPv6, Google через IPv6, mux, нарезка, QUIC, отпечаток, стек TUN") { TuningSection() }
            SetCard(Icons.Outlined.AltRoute, "Маршрутизация", "свои списки: напрямую, через туннель, блок; реклама") { RoutingSection() }
            SetCard(Icons.Outlined.DeveloperBoard, "Память ядер", "предел, сборка мусора, сколько занято сейчас") { MemorySection() }

            SetGroup("ПРИЛОЖЕНИЕ")
            SetCard(Icons.Outlined.Palette, "Внешний вид", "цветовая тема и надпись на главной", startOpen = false) {
            ThemePicker()
            Text(
                "Надпись сверху настраивается: нажмите прямо на неё. Можно сменить " +
                "шрифт (готика не обязательна), размер или вписать своё название.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)
            )
            Button(
                onClick = { showTitleDlg.value = true },
                colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            ) { Text("НАСТРОИТЬ НАДПИСЬ", color = Color.White, fontSize = 13.sp) }

            // ---------- ОБНОВЛЕНИЯ ----------
            }
            SetCard(Icons.Outlined.SystemUpdate, "Обновления", "новая версия Zen Nitro") {
            val upd = com.zen.blaster.core.Updater
            Text("Сейчас стоит ${upd.myName(this@MainActivity)} (сборка ${upd.myCode(this@MainActivity)})",
                color = ZenGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))

            var updUrl by remember { mutableStateOf(prefs.updateUrl) }
            OutlinedTextField(
                value = updUrl,
                onValueChange = { updUrl = it; prefs.updateUrl = it },
                placeholder = { Text("https://…/update.json — пусто = не проверять",
                    color = ZenGray, fontSize = 12.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ZenCyan, unfocusedBorderColor = ZenDivider,
                    cursorColor = ZenCyan
                ),
                maxLines = 2,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Button(
                onClick = { checkUpdate(force = true) },
                colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            ) { Text("ПРОВЕРИТЬ СЕЙЧАС", color = Color.White, fontSize = 13.sp) }
            Text(
                "Приложение проверяет обновления раз в сутки и, если снаружи есть версия " +
                "новее, показывает кнопку под кольцом. Само оно ничего не ставит: файл " +
                "скачивается, установку подтверждаете вы. Молчаливой подмены сборки в " +
                "антицензурном клиенте быть не должно — это готовый канал для подсовывания " +
                "чужого кода.\n\n" +
                "Ядро sing-box приезжает только вместе с новым APK. Xray и Amnezia можно " +
                "обновлять отдельно — подписанными модулями, раздел «Ядра» ниже. Молча " +
                "обновляются лишь гео-правила — это списки доменов, а не код.\n\n" +
                "Ключ подписи тот же, что и у стоящей версии, — обновление ложится " +
                "поверх, серверы и настройки остаются на месте.",
                color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )

            }
            Box(Modifier.onGloballyPositioned { coresTop = it.positionInParent().y.toInt() }) {
                SetCard(Icons.Outlined.Memory, CORES_CARD, "Xray, Amnezia, sing-box — версии и обновления") { CoresSection() }
            }

            Text("ℹ️ Обход DPI: в режиме VPN его дают сами протоколы (Reality, Hysteria2+Salamander, Gecko), " +
                "без VPN — DPI-щит Zen на SPARK (Режим работы → DPI-щит). Рут не нужен.", color = ZenGray, fontSize = 11.sp)
        }
    }

    // ---------- ЯДРА: «Доступно обновление ядер» ----------
    //
    //  Раньше о новых ядрах человек узнавал, только если сам открывал
    //  Настройки → Ядра и жал «проверить». Теперь проверка идёт тихо, не чаще
    //  раза в три часа, а найденное горит надписью на главном экране.
    //  Ставит ядро по-прежнему сам человек: надпись ведёт в Настройки.
    //  Выкладка на сервер — только после проверки на телефоне (cores-bot.sh).
    private val coreOffer = mutableStateOf("")
    private val CORES_CARD = "Ядра"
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

    // ---------- ЯДРА (модули) ----------
    //
    // Xray и Amnezia обновляются без нового Zen: подписанные модули с нашего
    // сервера или второго источника (GitHub). Подробности — CoreModules.kt.
    @Composable
    private fun CoresSection() {
        val ctx = this@MainActivity
        val cm = com.zen.blaster.core.CoreModules
        var builtinXray by remember { mutableStateOf("…") }
        var tick by remember { mutableStateOf(0) }            // перерисовать после установки
        var status by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var offers by remember { mutableStateOf<List<com.zen.blaster.core.CoreModules.Module>>(emptyList()) }
        var catalog by remember { mutableStateOf<com.zen.blaster.core.CoreModules.Catalog?>(null) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            builtinXray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                builtinXrayVersion()
            }
        }
        fun line(name: String, slot: String, builtin: String): String {
            val a = cm.active(ctx, slot)
            return "$name: встроенное $builtin" + (a?.let { " · модуль ${it.version} — в работе" } ?: "")
        }
        // Модуль поставлен или снят — процесс Amnezia, если туннеля в нём нет,
        // перезапускаем, чтобы он подхватил другое ядро (библиотека грузится
        // в процесс один раз).
        fun recycleAwg(slot: String) {
            if (slot != cm.XRAY && !(prefs.awgRunning || prefs.awgLegacyRunning)) ZenAwgService.stopAll(ctx)
        }

        key(tick) {
            Text(
                line("Xray", cm.XRAY, builtinXray) + "\n" +
                line("Amnezia", cm.AWG, com.zen.blaster.core.AmneziaCore.BUILD) + "\n" +
                line("Amnezia, запасное (AWG 1.x)", cm.AWG_LEGACY, com.zen.blaster.core.AmneziaCore.BUILD_LEGACY) + "\n" +
                "sing-box: ${io.nekohasekai.libbox.Libbox.version()} — только с новой версией Zen",
                color = ZenGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
        fun check() {
            if (busy) return
            busy = true; status = "Проверяю…"
            lifecycleScope.launch {
                val cat = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    cm.fetch(ctx) { m -> runOnUiThread { log(m) } }
                }
                // Встроенный Xray ещё спрашивается — сравнивать не с чем.
                var w = 0
                while (builtinXray == "…" && w++ < 50) kotlinx.coroutines.delay(100)
                busy = false
                catalog = cat
                if (cat == null) { status = "Источники модулей не ответили или подпись не сошлась"; offers = emptyList(); return@launch }
                // Предлагаем то, что новее стоящего сейчас (модуля или встроенного).
                offers = coreOffers(cat, builtinXray)
                prefs.lastCoreCheck = System.currentTimeMillis()
                prefs.coreOffer = offerText(offers); coreOffer.value = prefs.coreOffer
                status = if (offers.isEmpty()) "Новее того, что стоит, ничего нет (${cat.modules.size} модулей под ${cm.abi()})"
                         else "Есть обновления: ${offers.size}"
                log("🧩 Модули ядер: $status")
            }
        }
        // На главной горит «Доступно обновление ядер» — значит, проверять
        // человеку нечего: проверяем сами, кнопки «Поставить» видны сразу
        // (09.12.2026: надпись есть, а как обновить — непонятно).
        androidx.compose.runtime.LaunchedEffect(Unit) {
            if (coreOffer.value.isNotEmpty() && catalog == null) check()
        }
        Button(
            onClick = { check() },
            colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        ) { Text(if (busy) "…" else "ПРОВЕРИТЬ ОБНОВЛЕНИЯ ЯДЕР", color = Color.White, fontSize = 13.sp) }
        if (status.isNotEmpty()) Text(status, color = ZenGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))

        for (m in offers) {
            Button(
                onClick = {
                    val cat = catalog ?: return@Button
                    if (busy) return@Button
                    busy = true; status = "Ставлю ${m.core} ${m.version}…"
                    lifecycleScope.launch {
                        val err = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cm.install(ctx, cat, m) }
                        busy = false
                        status = if (err == null) "Поставлен ${m.core} ${m.version} — заработает при следующем подключении"
                                 else "Не поставился: $err"
                        log("🧩 $status")
                        if (err == null) {
                            offers = offers - m; recycleAwg(m.slot); tick++
                            // Поставил — надпись на главной гаснет (или
                            // остаётся про оставшиеся ядра).
                            prefs.coreOffer = offerText(offers); coreOffer.value = prefs.coreOffer
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                Text("ПОСТАВИТЬ ${if (m.slot == cm.XRAY) "XRAY" else if (m.slot == cm.AWG) "AMNEZIA" else "AMNEZIA 1.x"} ${m.version}" +
                    " (${m.size / 1048576} МБ)", color = Color.White, fontSize = 13.sp)
            }
            if (m.notes.isNotEmpty()) Text(m.notes, color = ZenGray, fontSize = 11.sp)
        }

        key(tick) {
            for ((slot, name) in listOf(cm.XRAY to "XRAY", cm.AWG to "AMNEZIA", cm.AWG_LEGACY to "AMNEZIA 1.x")) {
                val a = cm.active(ctx, slot) ?: continue
                Button(
                    onClick = {
                        cm.revert(ctx, slot, "вернули вручную")
                        log("↩️ $name: модуль ${a.version} снят — дальше встроенное ядро")
                        recycleAwg(slot); tick++
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                ) { Text("ВЕРНУТЬ ВСТРОЕННОЕ: $name", color = Color.White, fontSize = 13.sp) }
            }
        }

        var src by remember { mutableStateOf(prefs.coresSource) }
        OutlinedTextField(
            value = src,
            onValueChange = { src = it; prefs.coresSource = it },
            placeholder = { Text("второй источник, напр. https://github.com/…/releases/latest/download/",
                color = ZenGray, fontSize = 12.sp) },
            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = ZenCyan, unfocusedBorderColor = ZenDivider, cursorColor = ZenCyan),
            maxLines = 2,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        Text(
            "Модуль — свежая сборка ядра под ваш телефон. Ставится только с нашей подписью: " +
            "чужой или повреждённый файл не примется, откуда бы он ни пришёл. Встроенные ядра " +
            "остаются внутри приложения: если модуль трижды не поднимется сам, Zen вернётся " +
            "на встроенное и напишет об этом в журнал.",
            color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
        )
    }

    // ------------------------------------------------- плитки настроек
    //
    // 12.11.2026, по скриншотам INCY: настройки — не простыня заголовков, а
    // плитки. Слева значок в цветном квадрате, название и подпись, справа
    // стрелка; нажал — плитка раскрылась. Над группами плиток — серые
    // подписи. Что открыто, помним до выхода из приложения.
    private val cardOpen = mutableStateMapOf<String, Boolean>()

    @Composable
    private fun SetGroup(label: String) {
        Text(label, color = ZenGray, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp, modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 6.dp))
    }

    @Composable
    private fun SetCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, summary: String,
                        tint: Color = ZenCyan, startOpen: Boolean = false,
                        content: @Composable ColumnScope.() -> Unit) {
        val open = cardOpen[title] ?: startOpen
        val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, label = "chev")
        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp))
            .background(ZenCard).border(1.dp, if (open) tint.copy(alpha = 0.35f) else ZenDivider,
                RoundedCornerShape(16.dp))) {
            Row(Modifier.fillMaxWidth().clickable { cardOpen[title] = !open }
                .padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (summary.isNotEmpty()) Text(summary, color = ZenGray, fontSize = 12.sp)
                }
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = ZenGray,
                    modifier = Modifier.graphicsLayer { rotationZ = turn })
            }
            androidx.compose.animation.AnimatedVisibility(open) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                    HorizontalDivider(color = ZenDivider, modifier = Modifier.padding(bottom = 10.dp))
                    content()
                }
            }
        }
    }

    // Режимы туннеля — порядок как в меню INCY.
    private val TUNNEL_MODES = listOf(
        Triple("tun_proxy", "TUN + прокси",
            "весь телефон через VPN и ещё SOCKS5/HTTP на 127.0.0.1:${Prefs.PROXY_PORT}"),
        Triple("tun", "Только TUN", "весь телефон через VPN, без локального прокси"),
        Triple("proxy", "Только прокси", "без VPN и значка ключа: только SOCKS5/HTTP, остальное напрямую"),
    )

    // Вариант выбора плиткой с кружком слева — для взаимоисключающих режимов.
    @Composable
    // compact — для окна «Режимы»: меньше отступы и мельче пояснение, чтобы
    // всё влезало в окно без прокрутки.
    private fun ModeOption(title: String, sub: String, on: Boolean, compact: Boolean = false, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().padding(vertical = if (compact) 2.dp else 3.dp).clip(RoundedCornerShape(12.dp))
            .background(if (on) ZenCyan.copy(alpha = 0.12f) else Color.Transparent)
            .border(1.dp, if (on) ZenCyan else ZenDivider, RoundedCornerShape(12.dp))
            .clickable { onClick() }.padding(if (compact) 9.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).clip(CircleShape).border(2.dp, if (on) ZenCyan else ZenGray, CircleShape),
                contentAlignment = Alignment.Center) {
                if (on) Box(Modifier.size(9.dp).clip(CircleShape).background(ZenCyan))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, color = Color.White, fontSize = if (compact) 13.sp else 14.sp, fontWeight = FontWeight.SemiBold)
                Text(sub, color = ZenGray, fontSize = if (compact) 11.sp else 12.sp)
            }
        }
    }

    // Строка «название — значение» с кнопкой копирования (логин, пароль, порт).
    // Пароль скрыт точками, глаз — показать.
    @Composable
    private fun CopyRow(label: String, value: String, secret: Boolean = false) {
        var show by remember { mutableStateOf(!secret) }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = ZenGray, fontSize = 13.sp, modifier = Modifier.width(72.dp))
            Text(if (show) value else "•".repeat(12), color = Color.White, fontSize = 14.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.weight(1f))
            if (secret) Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, null,
                tint = ZenGray, modifier = Modifier.size(34.dp).clip(CircleShape).clickable { show = !show }.padding(7.dp))
            Icon(Icons.Outlined.ContentCopy, null, tint = ZenCyan,
                modifier = Modifier.size(34.dp).clip(CircleShape).clickable {
                    (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("zen-$label", value))
                    toast("$label скопирован")
                }.padding(7.dp))
        }
    }

    // ЦВЕТОВЫЕ ТЕМЫ — плитками, как «Оформление» у INCY: название, пара слов,
    // кружки цветов и отметка у выбранной. Применяется сразу, без перезапуска.
    @Composable
    private fun ThemePicker() {
        Text("ЦВЕТОВАЯ ТЕМА", color = ZenGray, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp, modifier = Modifier.padding(bottom = 6.dp))
        val cur = zenPalette.id
        ZEN_THEMES.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { t ->
                    val on = t.id == cur
                    Column(Modifier.weight(1f).padding(3.dp).clip(RoundedCornerShape(14.dp))
                        .background(t.card).border(if (on) 2.dp else 1.dp, if (on) t.accent else t.divider,
                            RoundedCornerShape(14.dp))
                        .clickable { prefs.themeId = t.id; setZenTheme(t.id); log("🎨 Тема: ${t.name}") }
                        .padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(t.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f))
                            if (on) Icon(Icons.Outlined.Check, null, tint = t.accent, modifier = Modifier.size(18.dp))
                        }
                        Text(t.about, color = t.gray, fontSize = 11.sp, maxLines = 2, minLines = 2)
                        Row(Modifier.padding(top = 8.dp)) {
                            listOf(t.bg, t.accent, t.accent2).forEach { c ->
                                Box(Modifier.padding(end = 6.dp).size(16.dp).clip(CircleShape).background(c)
                                    .border(1.dp, t.divider, CircleShape))
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(10.dp))
    }

    // Переключатель строкой, как у INCY: сверху название, под ним серым —
    // пояснение. Старые подписи вида «Название — пояснение» делим по тире.
    @Composable
    private fun ToggleRow(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
        var checked by remember { mutableStateOf(initial) }
        val title = label.substringBefore(" — ")
        val sub = if (label.contains(" — ")) label.substringAfter(" — ") else ""
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .clickable { checked = !checked; onChange(checked) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(title, color = Color.White, fontSize = 14.sp)
                if (sub.isNotEmpty()) Text(sub.replaceFirstChar { it.uppercase() }, color = ZenGray, fontSize = 12.sp)
            }
            Switch(checked = checked, onCheckedChange = { checked = it; onChange(it) },
                colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = ZenCyan,
                    uncheckedThumbColor = ZenGray, uncheckedTrackColor = Color(0xFF1C1D22),
                    uncheckedBorderColor = ZenDivider))
        }
    }

    // Выбор из нескольких значений — чипами, как «Память 40/60/80 МБ» у INCY:
    // все варианты видны сразу, выбранный подсвечен.
    @Composable
    private fun ChoiceRow(label: String, options: List<Pair<String, String>>, initial: String,
                          onChange: (String) -> Unit) {
        var cur by remember { mutableStateOf(initial) }
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text(label, color = Color.White, fontSize = 14.sp)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState())) {
                options.forEach { (k, v) ->
                    val on = k == cur
                    Box(Modifier.padding(end = 6.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (on) ZenCyan.copy(alpha = 0.18f) else Color(0xFF1C1D22))
                        .border(1.dp, if (on) ZenCyan else ZenDivider, RoundedCornerShape(10.dp))
                        .clickable { cur = k; onChange(k) }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(v, color = if (on) ZenCyan else Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    // МАРШРУТИЗАЦИЯ — как «Прямые / Proxy / Block» в профиле маршрутизации INCY:
    // свои списки по строке (домен — по суффиксу, адрес или подсеть), # —
    // комментарий. Порядок: блок → через туннель → напрямую → обход РУ.
    @Composable
    private fun RoutingSection() {
        Text("Применяется при следующем подключении. Домен — с поддоменами (vk.com — это и m.vk.com), " +
            "адрес — 1.2.3.4 или подсеть 10.0.0.0/8.", color = ZenGray, fontSize = 11.sp,
            modifier = Modifier.padding(bottom = 4.dp))
        ToggleRow("Блокировать рекламу и трекеры — по списку geosite-ads, и без обхода РУ", prefs.adBlock) {
            prefs.adBlock = it }
        @Composable
        fun ListBox(title: String, hint: String, initial: String, save: (String) -> Unit) {
            var t by remember { mutableStateOf(initial) }
            Text(title, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            OutlinedTextField(
                value = t, onValueChange = { t = it; save(it) },
                placeholder = { Text(hint, color = ZenGray, fontSize = 12.sp) },
                minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ZenCyan,
                    unfocusedBorderColor = ZenDivider, cursorColor = ZenCyan))
            val n = t.lines().count { it.substringBefore('#').isNotBlank() }
            Text(if (n == 0) "пусто" else "правил: $n", color = ZenGray, fontSize = 11.sp)
        }
        ListBox("🚫 Блокировать", "doubleclick.net\nads.example.com", prefs.routeBlock) { prefs.routeBlock = it }
        ListBox("🔐 Только через туннель", "chatgpt.com\nclaude.ai\ngemini.google.com", prefs.routeProxy) { prefs.routeProxy = it }
        ListBox("➡️ Напрямую (мимо туннеля)", "sberbank.ru\n192.168.0.0/16", prefs.routeDirect) { prefs.routeDirect = it }
        Text("«Через туннель» сильнее обхода РУ: российский сайт из этого списка всё равно пойдёт через VPN. " +
            "Локальная сеть (192.168.*, 10.*) всегда мимо туннеля.", color = ZenGray, fontSize = 11.sp,
            modifier = Modifier.padding(top = 8.dp))
    }

    // ПАМЯТЬ ЯДЕР — как «Память» у INCY: предел кучи Go и частота сборки мусора
    // (MemTune), сколько занято прямо сейчас и «освободить» (перезапуск Xray
    // на том же порту — туннель не рвётся).
    @Composable
    private fun MemorySection() {
        var app by remember { mutableIntStateOf(MemTune.appMb()) }
        var xray by remember { mutableIntStateOf(-1) }
        LaunchedEffect(Unit) {
            while (true) {
                val (a, x) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    MemTune.appMb() to MemTune.xrayMb() }
                app = a; xray = x
                kotlinx.coroutines.delay(2000)
            }
        }
        Text("Сейчас: Zen и sing-box — ${if (app >= 0) "$app МБ" else "—"}" +
            (if (xray >= 0) " · Xray — $xray МБ" else " · Xray не запущен"),
            color = Color.White, fontSize = 14.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        ChoiceRow("Предел памяти ядра", listOf("0" to "Авто", "48" to "48 МБ", "64" to "64 МБ",
            "96" to "96 МБ", "128" to "128 МБ", "192" to "192 МБ", "256" to "256 МБ"),
            prefs.memLimitMb.toString()) { prefs.memLimitMb = it.toInt() }
        ChoiceRow("Сборка мусора", listOf("eco" to "Экономно", "normal" to "Обычно", "fast" to "Быстрее"),
            prefs.gcMode) { prefs.gcMode = it }
        Text("Предел — мягкий: ядро не упадёт, а будет чаще чистить память. На слабых телефонах и при " +
            "вылетах Xray ставьте 64–96 МБ и «Экономно»; на мощных — «Авто» и «Быстрее». " +
            "Xray возьмёт новое со следующего подключения, sing-box — после перезапуска приложения.",
            color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        Button(
            onClick = {
                System.gc()
                if (connState.intValue != 0) startService(Intent(this@MainActivity, ZenVpnService::class.java)
                    .apply { action = ZenVpnService.ACTION_XRAY_RESPAWN })
                else toast("Память приложения почищена")
            },
            colors = ButtonDefaults.buttonColors(containerColor = ZenCard),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        ) { Text("🧹 ОСВОБОДИТЬ ПАМЯТЬ СЕЙЧАС", color = Color.White, fontSize = 13.sp) }
    }

    // ТОНКАЯ НАСТРОЙКА СОЕДИНЕНИЯ — 10.11.2026, после того как VLESS и Reality
    // встали у всех: каждая вещь, которая меняет байты в проводе, — под рукой
    // и с честным описанием. Применяется при следующем подключении.
    @Composable
    private fun TuningSection() {
        Text("Применяется при следующем подключении. Умолчания — по замерам на телефоне.",
            color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        ToggleRow("🌐 IPv6 через туннель — сайты с IPv6-адресом идут и по нему. Нужен IPv6 у выхода " +
            "ноды: без него приложения теряют секунды на попытки. Выкл. — только IPv4, IPv6 отбивается " +
            "сразу (так и под бронёй)", prefs.ipv6) { prefs.ipv6 = it }
        ToggleRow("🔁 Google, YouTube и Gemini — через IPv6 выхода, если по IPv4 Google считает выход " +
            "российским, а по IPv6 — нет. Zen меряет сам после подключения и переключает на лету, " +
            "остальной трафик не трогает. Работает и с выключенным IPv6 выше", prefs.googleV6Auto) {
            prefs.googleV6Auto = it }
        Text("Почему Gemini молчит на ноде, где ChatGPT работает: у Google своя база адресов. Через " +
            "выход сидит много людей из России с геолокацией на телефоне — и Google записывает его " +
            "IPv4 в Россию, хотя Cloudflare видит Европу. IPv6 того же сервера он часто видит честно. " +
            "Что Google думает о выходе, журнал пишет строкой 🔎.",
            color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
        ChoiceRow("🧭 Режим DNS (как в Karing)", listOf(
            "direct" to "Напрямую",
            "proxy" to "Текущий сервер",
            "fakeip" to "Fake-IP"
        ), dnsModeState.value) { setDnsMode(it) }
        ChoiceRow("🤖 Маршрут ИИ / Gemini", listOf(
            "auto" to "Авто (спасение)",
            "current" to "Текущий сервер",
            "direct" to "Напрямую",
            "fakeip" to "Fake-IP (домен)"
        ), aiRouteState.value) { setAiRoute(it) }
        ToggleRow("🤖 ИИ-выход — Gemini и AI Studio через другую вашу ноду, которую Google пускает, если " +
            "выход текущей для Google — Россия (или другая запретная страна) и IPv6 не спасает. " +
            "Остальной трафик остаётся на выбранной ноде. Включается на лету, без переподключения",
            prefs.aiExitAuto) { prefs.aiExitAuto = it }
        ToggleRow("🦵 Турбо при плохой сети — соединение, которое за 6 с не получило ни байта ответа, " +
            "Zen закрывает сам (приложение тут же открывает новое, мимо заглохшего потока), а модем " +
            "на сотовой сети держит бодрым, пока горит экран: первый тап после паузы не ждёт его " +
            "пробуждения. Итог — строкой 🦵 в журнале",
            prefs.turbo) { prefs.turbo = it }
        // HyperOS/MIUI без «Автозапуска» не будит Zen даже системным «приложение
        // обновлено» (09.12.2026: «process is not permitted to auto start») —
        // туннель после обновления не возвращался сам (vpn.UpdateResume).
        if (android.os.Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")) {
            Text("📲 Xiaomi: включите Zen «Автозапуск» — без него система не даёт Zen подняться " +
                "самому (после обновления туннель ждал бы, пока вы откроете приложение). Нажмите здесь",
                color = ZenCyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp).clickable {
                    runCatching {
                        startActivity(Intent().setComponent(android.content.ComponentName(
                            "com.miui.securitycenter",
                            "com.miui.permcenter.autostart.AutoStartManagementActivity")))
                    }.onFailure {
                        runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:$packageName"))) }
                    }
                })
        }
        ToggleRow("⚡ Быстрый DNS (Fake-IP) — новому сайту адрес сразу, имя разрешает сервер. Включать, если " +
            "DNS через туннель медленный (журнал: «DNS через туннель: N мс» больше 150); у быстрых — выигрыша нет",
            prefs.fakeIp) { prefs.fakeIp = it }
        ToggleRow("Маскировка от ИИ-фильтра — убирает приметы туннеля, по которым учится " +
            "машинное обучение ТСПУ: keepalive вразнобой, Reality целым приветствием, Hysteria2 без " +
            "ровного темпа Brutal", prefs.antiMl) { prefs.antiMl = it }
        ChoiceRow("🧬 Шейпер — форма пакетов (нарезка, переброс, mux/xmux, прыжки UDP; ноды не трогает)", listOf("off" to "Выкл",
            "advise" to "Советовать", "auto" to "Подбирать сам"), prefs.autoTune) { prefs.autoTune = it; prefs.tuneMisses = 0 }
        Text("Маленькая нейросеть (ансамбль из четырёх) учится на ваших сеансах: какая форма трафика живёт на " +
            "вашем операторе и сколько везёт до заморозки. Новые формы выводит сама — скрещивает и мутирует " +
            "лучшие. При подключении меняет ваше, только если оно здесь мёрзло; на заморозке канала пересобирает " +
            "пакеты на лету — Xray с новой формой на том же порту, нода и отпечаток те же. 6 промахов подряд — " +
            "выключается сам. Что он знает — команда shaper в терминале.", color = ZenGray, fontSize = 11.sp)
        Text("🧽 Забыть всё, что выучил шейпер", color = ZenCyan, fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                prefs.tuneStats = "{}"; com.zen.blaster.core.Shaper.forget(prefs); toast("Шейпер начнёт с чистого листа")
            }.padding(vertical = 8.dp))
        ToggleRow("🧠 Умный сторож — учится, что возвращает канал на вашей сети: ждать, сбросить соединения, " +
            "встряхнуть Xray или переподнять туннель. Ноды не трогает, туннель не роняет, после 12 промахов " +
            "подряд уступает обычному сторожу", prefs.smartWatch) { prefs.smartWatch = it }
        Text("🧽 Забыть опыт умного сторожа", color = ZenCyan, fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                com.zen.blaster.core.WatchBrain.forget(prefs); toast("Сторож снова решает по журналу 15–22.11")
            }.padding(vertical = 8.dp))
        ToggleRow("Мультиплексирование (Mux) — несколько потоков в одном соединении. " +
            "Выкл., как у INCY и Karing: придушат одно соединение — встанет всё", prefs.muxOn) {
            prefs.muxOn = it }
        ToggleRow("Нарезка TLS-приветствия (фрагментация, 100–200 Б) — против DPI", prefs.fragOn) {
            prefs.fragOn = it }
        ToggleRow("Блокировать QUIC на TCP-нодах — YouTube и Google сразу идут по TCP, а не висят",
            prefs.blockQuic) { prefs.blockQuic = it }
        ChoiceRow("Отпечаток TLS", listOf(
            "light" to "Chrome 120 (лёгкий)", "ios" to "iOS", "chrome" to "Chrome (тяжёлый, 1,8 КБ)",
            "firefox" to "Firefox (тяжёлый)"), prefs.tlsFpChoice) { prefs.tlsFpChoice = it }
        ChoiceRow("Стек TUN", listOf(
            "auto" to "авто", "gvisor" to "gvisor", "system" to "system", "mixed" to "mixed"),
            prefs.tunStack) { prefs.tunStack = it }
        Text("Стек «авто»: gvisor, когда трафик идёт через Xray (VLESS, Reality, XHTTP), иначе system. " +
            "Через Xray всегда gvisor — со стеком system там не проходит TCP приложений.",
            color = ZenGray, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
    }

    // ЖУРНАЛ И ТЕРМИНАЛ — две вкладки одного экрана.
    //
    // Журнал — как «Логи туннеля» у INCY, только наш: поиск, фильтр по виду
    // строк, номера и цвет по смыслу, кнопки внизу. Терминал — отдельный
    // экран со своим выводом: команды управления клиентом (см. runCli и
    // helpzen). Вывод терминала в журнал не сыплется — туда идут только
    // действия, которые что-то меняют («⌨️ терминал: …»), чтобы при разборе
    // было видно, кто включил mux.
    private val logTab = mutableStateOf("log")
    private val logFilter = mutableStateOf("all")
    private val logQuery = mutableStateOf("")
    private val cliLines = mutableStateListOf<String>()
    private val cliHistory = mutableListOf<String>()

    private fun cliOut(s: String) {
        cliLines.add(s); if (cliLines.size > 600) cliLines.removeAt(0)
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

    private fun logColor(kind: String, s: String): Color = when (kind) {
        "err" -> Color(0xFFFF5A6E)
        "warn" -> Color(0xFFFFB347)
        "diag" -> Color(0xFFB39DFF)
        "core" -> ZenGray
        else -> if (s.contains("✅") || s.contains("✔")) ZenCyan else Color(0xFFCFE9E4)
    }

    @Composable
    private fun LogChip(label: String, on: Boolean, onClick: () -> Unit) {
        Box(Modifier.padding(end = 6.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) ZenCyan.copy(alpha = 0.18f) else ZenCard)
            .border(1.dp, if (on) ZenCyan else ZenDivider, RoundedCornerShape(10.dp))
            .clickable { onClick() }.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(label, color = if (on) ZenCyan else Color.White, fontSize = 12.sp)
        }
    }

    @Composable
    private fun LogAction(icon: String, label: String, tint: Color = Color.White,
                          modifier: Modifier = Modifier, onClick: () -> Unit) {
        Column(modifier.clip(RoundedCornerShape(10.dp)).clickable { onClick() }
            .padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(icon, fontSize = 16.sp)
            Text(label, color = tint, fontSize = 10.sp, maxLines = 1, softWrap = false)
        }
    }

    private fun copyText(label: String, txt: String, n: Int) {
        val cb = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cb.setPrimaryClip(android.content.ClipData.newPlainText(label, txt))
        toast("Скопировано строк: $n")
    }

    @Composable
    private fun LogsTab() {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
            // Переключатель вкладок — как сегменты у INCY.
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ZenCard)
                .border(1.dp, ZenDivider, RoundedCornerShape(14.dp)).padding(4.dp)) {
                listOf("log" to "📜  Журнал", "cli" to "⌨️  Терминал").forEach { (k, l) ->
                    val on = logTab.value == k
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (on) ZenCyan.copy(alpha = 0.18f) else Color.Transparent)
                        .clickable { logTab.value = k }.padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center) {
                        Text(l, color = if (on) ZenCyan else ZenGray, fontSize = 14.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (logTab.value == "log") JournalPane() else TerminalPane()
        }
    }

    // Порядок: поиск, фильтры, кнопки — и последним список, который забирает
    // всё оставшееся место. Кнопки под списком 12.11.2026 на Xiaomi уезжали
    // за нижнюю панель (список на весе Column сжимался до двух строк, а с
    // расчётом высоты низ не помещался) — сверху им ничего не грозит.
    @Composable
    private fun JournalPane() {
        val list = rememberLazyListState()
        val filter = logFilter.value
        val q = logQuery.value.trim()
        val shown = logLines.withIndex().filter { (_, s) ->
            (filter == "all" || logKind(s) == filter) && (q.isEmpty() || s.contains(q, ignoreCase = true))
        }
        LaunchedEffect(logLines.size, filter, q) {
            if (shown.isNotEmpty()) list.scrollToItem(shown.size - 1)
        }
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${shown.size} из ${logLines.size} строк", color = ZenGray, fontSize = 11.sp,
                        modifier = Modifier.weight(1f))
                    // Тот же разбор, что срабатывает при неудачном подключении,
                    // но по нажатию: спросить сеть можно и до того, как всё встало.
                    LogChip("🧾 сеть", false) { sniffRegime() }
                    // Что о нас видно снаружи — доступно всегда, а не только при
                    // поднятом туннеле: вопрос «работает ли» возникает, когда не так.
                    LogChip("🔍 утечки", false) { showLeaks.value = true }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = logQuery.value, onValueChange = { logQuery.value = it },
                    placeholder = { Text("🔎  Текст, IP или домен", color = ZenGray, fontSize = 13.sp) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ZenCyan, unfocusedBorderColor = ZenDivider, cursorColor = ZenCyan)
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    listOf("all" to "Все", "err" to "Ошибки", "warn" to "Предупр.", "diag" to "Разбор",
                        "core" to "Ядро", "info" to "События").forEach { (k, l) ->
                        val n = if (k == "all") logLines.size else logLines.count { logKind(it) == k }
                        LogChip("$l $n", filter == k) { logFilter.value = k }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                LogAction("⧉", "Копия", modifier = Modifier.weight(1f)) {
                    copyText("zen-log", shown.joinToString("\n") { it.value }, shown.size) }
                LogAction("📤", "Послать", modifier = Modifier.weight(1f)) { shareJournal() }
                LogAction("📓", "Полный", modifier = Modifier.weight(1f)) { showJournal.value = true }
                LogAction("💥", "Падения", modifier = Modifier.weight(1f)) { dumpCrashLog() }
                LogAction("🗑", "Очистить", Color(0xFFFF5A6E), Modifier.weight(1f)) { logLines.clear() }
            }
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF07080A)).border(1.dp, ZenDivider, RoundedCornerShape(12.dp))) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(8.dp)) {
                        items(shown, key = { it.index }) { (i, s) ->
                            Row(Modifier.padding(vertical = 1.dp)) {
                                Text("${i + 1}".padStart(3), color = Color(0xFF3A3D44), fontSize = 10.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    modifier = Modifier.padding(end = 6.dp, top = 1.dp))
                                Text(s, color = logColor(logKind(s), s), fontSize = 11.sp,
                                    fontFamily = if (HEX_ROW.containsMatchIn(s))
                                        androidx.compose.ui.text.font.FontFamily.Monospace else null)
                            }
                        }
                    }
                }
                if (shown.isEmpty()) Text(if (logLines.isEmpty()) "Журнал пуст — подключитесь, и здесь пойдут события"
                    else "Ничего не нашлось", color = ZenGray, fontSize = 12.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(24.dp))
            }
        }
    }
    // Строки дампа по байтам («0000  16 03 01 …») — моноширинным, чтобы
    // колонки hex и ASCII стояли ровно.
    private val HEX_ROW = Regex("\\b[0-9a-f]{4} {2}[0-9a-f]{2} [0-9a-f]{2} ")

    @Composable
    private fun ColumnScope.TerminalPane() {
        val list = rememberLazyListState()
        var cmd by remember { mutableStateOf("") }
        var histPos by remember { mutableStateOf(-1) }
        LaunchedEffect(Unit) {
            if (cliLines.isEmpty()) {
                cliOut("ZEN NITRO · терминал управления клиентом")
                cliOut("help — коротко все команды · helpzen — подробно и простыми словами")
                cliOut("")
            }
        }
        LaunchedEffect(cliLines.size) { if (cliLines.isNotEmpty()) list.scrollToItem(cliLines.size - 1) }
        val mono = androidx.compose.ui.text.font.FontFamily.Monospace
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF040506)).border(1.dp, ZenCyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp))) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(10.dp)) {
                    items(cliLines.size) { i ->
                        val s = cliLines[i]
                        Text(s, fontSize = 12.sp, fontFamily = mono, color = when {
                            s.startsWith("zen>") -> Color.White
                            s.startsWith("━") || s.startsWith("▌") -> ZenCyan
                            s.startsWith("  ✗") || s.startsWith("✗") -> Color(0xFFFF5A6E)
                            s.startsWith("    ") -> Color(0xFF8FA8A3)
                            else -> Color(0xFF9EF7E0)
                        }, modifier = Modifier.padding(vertical = 1.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        fun send() {
            val c = cmd.trim(); if (c.isEmpty()) return
            cliHistory.remove(c); cliHistory.add(c); histPos = -1
            cmd = ""
            runCli(c)
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF040506))
            .border(1.dp, ZenCyan.copy(alpha = 0.6f), RoundedCornerShape(12.dp)),
            verticalAlignment = Alignment.CenterVertically) {
            Text("zen>", color = ZenCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = mono,
                modifier = Modifier.padding(start = 12.dp))
            androidx.compose.foundation.text.BasicTextField(
                value = cmd, onValueChange = { cmd = it }, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp, fontFamily = mono),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(ZenCyan),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Send, autoCorrectEnabled = false),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { send() }),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 12.dp),
                decorationBox = { inner ->
                    if (cmd.isEmpty()) Text("команда… (help)", color = Color(0xFF4A4D55), fontSize = 13.sp, fontFamily = mono)
                    inner()
                })
            // ↑ — прошлые команды по кругу, как в обычном терминале.
            Text("↑", color = ZenGray, fontSize = 16.sp, modifier = Modifier.clickable {
                if (cliHistory.isEmpty()) return@clickable
                histPos = if (histPos <= 0) cliHistory.size - 1 else histPos - 1
                cmd = cliHistory[histPos]
            }.padding(horizontal = 8.dp, vertical = 10.dp))
            Text("⏎", color = ZenCyan, fontSize = 16.sp, modifier = Modifier.clickable { send() }
                .padding(start = 4.dp, end = 12.dp, top = 10.dp, bottom = 10.dp))
        }
        // Быстрые команды — нажал, и она выполнилась.
        Row(Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState())) {
            listOf("status", "helpzen", "ping", "diag", "flow", "net", "wl", "proxy", "get", "tail").forEach { c ->
                LogChip(c, false) { runCli(c) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            LogAction("⧉", "Копировать") { copyText("zen-cli", cliLines.joinToString("\n"), cliLines.size) }
            LogAction("📜", "В журнал") { logTab.value = "log" }
            LogAction("🗑", "Очистить", Color(0xFFFF5A6E)) { cliLines.clear() }
        }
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
                kotlin.concurrent.thread(name = "zen-aiprobe", isDaemon = true) {
                    com.zen.blaster.core.AiProbe.run(sec, say = { m -> runOnUiThread { out(m); log(m) } })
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
                kotlin.concurrent.thread(name = "zen-audit", isDaemon = true) {
                    val r = com.zen.blaster.core.SelfAudit.run(prefs, connState.intValue == 2)
                    runOnUiThread { r.forEach { out(it) } }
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
