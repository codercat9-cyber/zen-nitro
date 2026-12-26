package com.zen.blaster.core

import okio.ByteString.Companion.decodeBase64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.zen.blaster.model.Node
import com.zen.blaster.model.Subscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

// Загрузка и парсинг подписок — Kotlin-порт fetch_nodes.py.
object Subscriptions {

    // 15 секунд, а не 8.
    //
    // Подписка тянется в том числе когда туннель уже поднят, то есть запрос
    // идёт через него же — по мобильной сети восьми секунд не хватало, и
    // источник «молчал» на ровном месте. Ждать чуть дольше дешевле, чем
    // потерять список серверов.
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        // Предел на весь запрос целиком. readTimeout считает паузу между
        // кусками, и подписка, которая цедит ответ по байту, держала
        // «обновить» минутами — кнопка выглядела мёртвой.
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    private val loadLock = Mutex()
    private val DIRECT = listOf(
        "vless://", "vmess://", "hysteria2://", "hy2://", "trojan://", "ss://", "tuic://",
        "anytls://", "shadowtls://", "socks://", "socks5://", "socks4://", "socks4a://", "ssh://"
    )

    // measure=false — не мерить пинги. Подписки тянутся при каждом открытии
    // приложения, и раньше вместе с ними каждый раз шёл полный замер двухсот
    // серверов. Пинг за десять минут не меняется, а нагрузка от веера —
    // настоящая. Цифры при этом не теряются: их переносят со старого списка.
    suspend fun loadAll(subs: List<Subscription>, gentle: Boolean = false,
                        measure: Boolean = true, alternatives: Map<String, String> = emptyMap()): List<Node> =
            refresh(subs, gentle, measure, alternatives).nodes

    internal data class Result(val nodes: List<Node>, val renamed: Map<String, String>,
        val quotas: Map<String, Quotas.Quota>, val stubs: Map<String, String>,
        val intervalHours: Int, val report: List<String>, val unparsed: List<String>, val subDns: String)

    // Snapshot the metadata under the same lock as the response. Another refresh
    // can start before the UI resumes on the main thread.
    internal suspend fun refresh(subs: List<Subscription>, gentle: Boolean,
        measure: Boolean, alternatives: Map<String, String>): Result = withContext(Dispatchers.IO) {
        loadLock.withLock {
            val nodes = loadSources(subs, gentle, measure, alternatives)
            Result(nodes, renamed.toMap(), quotas.toMap(), stubs.toMap(), minServerIntervalHours,
                report.toList(), unparsed.toList(), subDns)
        }
    }

    private suspend fun loadSources(subs: List<Subscription>, gentle: Boolean,
                                    measure: Boolean, alternatives: Map<String, String>): List<Node> = coroutineScope {
        unparsed.clear()
        subDns = ""
        minServerIntervalHours = 0
        lastStub = ""
        report.clear()
        stubs.clear()
        titles.clear()
        val nodes = mutableListOf<Node>()
        quotas.clear()
        renamed.clear()
        val used = subs.map { it.name }.toMutableSet()
        // Download independently, but parse in source order. The parser owns
        // per-load metadata, so concurrent requests must not mutate it.
        val slots = Semaphore(if (gentle) 4 else 8)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(if (gentle) 45 else 32)
        // A slow provider must not take every slot before other providers get
        // their first request. Fetch the native format first across the list.
        val pending = UNION_AGENTS.map { agent ->
            subs.map { sub ->
                val url = sub.url.trim()
                async {
                    agent to if (DIRECT.any { url.startsWith(it) }) null
                        else slots.withPermit { get(url, agent, deadline) }
                }
            }
        }
        for ((index, s) in subs.withIndex()) {
            report += "▪ ${s.name}"
            val responses = pending.map { it[index].await() }
            lastStub = ""
            val part = try {
                val primary = fetchOne(s.url, responses, deadline)
                val alternate = alternatives[s.url]
                if (primary.isEmpty() && alternate != null) {
                    val agent = UNION_AGENTS.first()
                    val response = slots.withPermit { get(alternate, agent, deadline) }
                    val fallback = fetchOne(alternate, listOf(agent to response), deadline)
                    if (fallback.isNotEmpty()) stubs.remove(s.url)
                    fallback
                } else primary
            }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    report += "Не удалось разобрать источник (${e.javaClass.simpleName})"
                    emptyList()
                }
            // Подписка звалась адресом сервера, а панель назвала себя сама —
            // берём её имя («SiriusVPN 🚀 Ultra» вместо второго «s.creati.men»).
            val title = titles[s.url].orEmpty()
            // «Имя (2)» от заголовка, когда двойника уже нет, — тоже наше: его
            // возвращаем к чистому имени панели.
            val numbered = title.isNotEmpty() && s.name != title &&
                Regex("^" + Regex.escape(title) + " \\(\\d+\\)$").matches(s.name)
            val name = if (title.isNotEmpty() && (autoNamed(s) || (numbered && title !in used))) {
                used -= s.name
                var n = title; var i = 2
                while (n in used) n = "$title (${i++})"
                used += n; renamed[s.url] = n
                report += "   ✏️ называю «$n»"
                n
            } else s.name
            // Помечаем каждую ноду её подпиской: иначе в общем списке из сотни
            // серверов не понять, кто чей.
            nodes += part.onEach { it.sub = name }
        }
        if (measure) pingAll(nodes, gentle)
        // Сначала по подписке (чтобы группы шли подряд), внутри — по протоколу
        // и задержке.
        nodes.sortedWith(compareBy(
            { it.sub },
            { it.badge() },
            { if (it.ping in 1..899) it.ping else 100000 }
        ))
    }

    // ПРЕДСТАВЛЯЕМСЯ ТЕМ КЛИЕНТОМ, КОТОРОГО ПАНЕЛЬ ЗНАЕТ.
    //
    // Панели подписок (Marzban, 3x-ui, Remnawave и прочие) отдают РАЗНОЕ в
    // зависимости от того, кто пришёл. Незнакомому клиенту прилетает страница
    // «приложение не поддерживается» — и подписка, за которую человек заплатил,
    // выглядит пустой. Ноды при этом есть, их просто не показывают нам.
    //
    // Поэтому не выдумываем своё имя, а перебираем имена популярных клиентов,
    // пока не придёт то, что разбирается в ноды. Первым — Happ: сейчас
    // большинство панелей настроено под него.
    //
    // Порядок важен: панель отдаёт формат под конкретный клиент, и для Clash
    // это будет YAML, который мы не разбираем. Поэтому клиенты со «ссылочным»
    // форматом идут первыми.
    //
    // Версии держим свежими. Панели смотрят не только на имя, но и на номер:
    // старому клиенту отдают урезанный шаблон, а то и вовсе «обновите
    // приложение». Happ на телефоне оператора 6 сентября 2026 — 4.3.0,
    // а мы годами представлялись 1.62.
    private val AGENTS = listOf(
        "Happ/4.3.0",
        "v2rayNG/1.9.16",
        "v2rayN/6.42",
        "Streisand/1.6.30",
        "Shadowrocket/2.2.0",
        "sing-box/1.11.0",
        "NekoBox/1.3.1",
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126 Mobile Safari/537.36",
    )

    // Что вернула последняя попытка — показываем в журнале, чтобы человек
    // видел, каким именем подписка вообще открылась.
    @Volatile var lastAgent: String = ""

    // DoH-резолвер, который назвала сама подписка. Пусто — никто не называл.
    // Живёт до следующей загрузки; сохранённое значение лежит в настройках.
    @Volatile var subDns: String = ""

    // ПАНЕЛЬ ОТДАЁТ РАЗНЫМ КЛИЕНТАМ РАЗНЫЙ НАБОР НОД.
    //
    // Это не догадка, а то, что видно глазами: в Hiddify из подписки
    // fastlanehosting приходит десяток нод Hysteria2, а у нас из той же
    // подписки — ни одной, только VLESS. Причина в шаблонах: панель держит
    // для каждого известного клиента свой список и отдаёт то, что тот, по её
    // мнению, умеет. Мы брали ПЕРВЫЙ непустой ответ — и на этом успокаивались,
    // теряя всё, чего не было в happ-шаблоне.
    //
    // Поэтому спрашиваем тремя именами сразу и СКЛАДЫВАЕМ результаты. Ноды
    // из разных шаблонов совпадают по адресу и порту, дубликаты отсеиваются.
    // Порядок ВАЖЕН: при совпадении ноды побеждает тот, кто в списке выше.
    //
    // Первыми идут клиенты, которым панель отдаёт обычные ссылки
    // (vless://…?pbk=…&sid=…&flow=…) — в них параметры лежат ровно так, как
    // их задумал провайдер. Happ-шаблон у части панелей отдаёт вместо ссылок
    // готовые JSON-конфиги Xray: разбор такого файла всегда беднее, часть
    // полей до нас просто не доезжает, и нода потом не поднимается, хотя
    // сервер жив. Поэтому Happ — последний: он нужен там, где ссылок нет
    // вовсе (так отдаёт, например, Capybara).
    // СВОЁ ИМЯ — ПЕРВЫМ. С 18.10.2026 у Sirius (subs.bbobr.win, s.creati.men)
    // есть шаблон под ZEN NITRO: обычные ссылки без шифрования Happ. Кто нас
    // знает, отдаст по имени лучшее; кто не знает — промолчит, и остальные
    // имена ниже своё дадут. При совпадении ноды побеждает тот, кто выше.
    private val UNION_AGENTS = listOf(
        "ZenNitro/${com.zen.blaster.BuildConfig.VERSION_NAME}",
        "Hiddify/2.5.7",
        "v2rayNG/1.9.16",
        "Happ/4.3.0",
    )

    // Строки, похожие на ссылку, но не разобранные. Молчаливая потеря ноды —
    // ровно та болезнь, из-за которой Hysteria2 не было видно месяцами.
    // Копится за всю загрузку и показывается в журнале одним списком.
    val unparsed = java.util.Collections.synchronizedList(mutableListOf<String>())

    private data class Reply(val code: Int, val body: String, val quota: String?, val title: String?, val interval: Int?)

    private fun fetchOne(url: String, responses: List<Pair<String, Reply?>>, deadline: Long): List<Node> {
        val u = url.trim()
        if (DIRECT.any { u.startsWith(it) }) return listOfNotNull(parseLine(u))

        // ПРИМЕТА СЕРВЕРА ПРИ СКЛЕЙКЕ ТРЁХ ОТВЕТОВ.
        //
        // Один и тот же список мы просим тремя именами клиентов и сводим
        // вместе. Раньше приметой были только протокол, адрес с портом и
        // транспорт — и всё, что совпало по ним, считалось одним сервером.
        //
        // Но провайдер держит на одном хосте и порту несколько РАЗНЫХ серверов,
        // различая их путём, ключом или именем: у Sirius это отдельные входы
        // под YouTube, под российские сервисы, под торренты. Такие ноды
        // склеивались в одну, и подписка на 15 серверов превращалась в 8.
        //
        // Имя в примету входит последним и в осторожном виде: разные клиенты
        // подписки дают ему разные украшения (эмодзи, пометки «Новый»), и
        // сравнивать их дословно — значит раздвоить одну и ту же ноду.
        fun mergeKey(n: Node): String {
            val plain = n.name.filter { it.isLetterOrDigit() }.lowercase()
            return "${n.type}|${n.addr}:${n.port}|${n.transport}|${n.path}|" +
                "${n.uuid}${n.password}${n.auth}|${n.sni}|$plain"
        }

        if (responses.none { it.second != null }) {
            report += "Нет ответа от источника за отведённое время"
            return emptyList()
        }
        val headers = responses.mapNotNull { it.second }.filter { it.code in 200..299 }
        headers.mapNotNull { it.interval }.filter { it > 0 }.minOrNull()?.let { h ->
            if (minServerIntervalHours == 0 || h < minServerIntervalHours) minServerIntervalHours = h
        }
        val title = headers.firstNotNullOfOrNull { it.title }
        val quota = headers.firstNotNullOfOrNull { it.quota }
        userInfo(quota, title)?.let { report += "   📊 $it" }
        titleOf(title).takeIf { it.isNotEmpty() }?.let { titles[url] = it }
        Quotas.parse(quota)?.let { quotas[url] = it }
        val merged = LinkedHashMap<String, Node>()
        val gotFrom = mutableListOf<String>()
        val parsed = HashSet<String>()
        for ((agent, res) in responses) {
            val short = agent.substringBefore('/')
            if (res == null) { report += "$short: не ответил"; continue }
            if (res.code !in 200..299) { report += "$short: HTTP ${res.code}"; continue }
            if (!parsed.add(res.body)) { report += "$short: такой же ответ"; continue }
            lastStub = ""
            var part = decode(res.body)
            // «Нода» на 0.0.0.0 или 127.x — не сервер, а табличка панели
            // («🚨 Подписка закончилась»): 01.11.2026 у Пантеры такая попадала
            // в список, выбиралась, и клиент «подключался» в пустоту.
            val fake = part.filter { it.addr == "0.0.0.0" || it.addr.startsWith("127.") || it.port <= 0 }
            if (fake.isNotEmpty()) {
                if (fake.size == part.size) lastStub = fake.joinToString(" · ") { it.name.trim() }.take(200)
                part = part - fake.toSet()
            }
            report += "$short: HTTP ${res.code}, ${res.body.length} симв. → ${part.size} нод"
            if (res.body.trimStart().let { it.startsWith("{") || it.startsWith("[") })
                XrayConfigParser.groups(res.body).take(6).forEach { report += "   ⚖ $it" }
            if (part.isEmpty() && lastStub.isNotEmpty()) {
                report += "   ↳ заглушка панели: $lastStub"
                stubs[url] = lastStub
                lastStub = ""
            } else if (part.isEmpty() && res.body.isNotBlank()) {
                val kind = if (res.body.trimStart().startsWith("<")) "HTML вместо подписки" else "формат не распознан"
                report += "   ↳ $kind"
            }
            if (part.isEmpty()) continue
            gotFrom += short
            // Нода-группа из JSON совпала с обычной ссылкой (по ключу либо по
            // нормализованному имени внутри той же подписки, когда в URI стоял
            // только один сервер из пула балансировщика, как у «АВТО ВЫБОР» и
            // «АВТО ОБХОД ( БС )» Пантеры): переносим конфиг группы с запасными
            // серверами и недостающие поля Reality (pqv/spx/fp).
            for (n in part) {
                val k = mergeKey(n)
                val had = merged[k]
                if (had != null) {
                    merged[k] = had.copy(
                        raw = had.raw.ifEmpty { n.raw },
                        spx = had.spx.ifEmpty { n.spx },
                        pqv = had.pqv.ifEmpty { n.pqv },
                        fp = had.fp.ifEmpty { n.fp }
                    )
                } else if (n.raw.isNotEmpty()) {
                    val plain = n.name.filter { it.isLetterOrDigit() }.lowercase()
                    val byNameKey = if (plain.length >= 4) merged.entries.firstOrNull { (_, m) ->
                        m.raw.isEmpty() && m.name.filter { it.isLetterOrDigit() }.lowercase() == plain
                    }?.key else null
                    if (byNameKey != null) {
                        val m = merged.getValue(byNameKey)
                        merged[byNameKey] = m.copy(
                            raw = n.raw,
                            spx = m.spx.ifEmpty { n.spx },
                            pqv = m.pqv.ifEmpty { n.pqv },
                            fp = m.fp.ifEmpty { n.fp }
                        )
                    } else merged[k] = n
                } else merged[k] = n
            }
        }
        if (merged.isNotEmpty()) {
            lastAgent = gotFrom.joinToString("+")
            return merged.values.toList()
        }

        // A provider error is not an invitation to send eight more requests.
        if (headers.isEmpty() || stubs.containsKey(url)) return emptyList()
        for (agent in AGENTS.filterNot { it in UNION_AGENTS }.take(2)) {
            val reply = get(u, agent, deadline) ?: break
            if (reply.code !in 200..299) break
            val nodes = decode(reply.body)
            if (nodes.isNotEmpty()) {
                lastAgent = agent.substringBefore('/')
                return nodes
            }
        }
        if (headers.any { it.body.trimStart().startsWith("<") })
            stubs[url] = "Пришла страница сайта. Нужна ссылка на подписку."
        return emptyList()
    }

    private fun get(url: String, agent: String, deadline: Long): Reply? {
        val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        if (remaining <= 0) return null
        return try {
            val call = client().newCall(Request.Builder().url(url)
                .header("User-Agent", agent).header("Accept", "*/*").device(url).build())
            call.timeout().timeout(minOf(remaining, 15_000L), TimeUnit.MILLISECONDS)
            call.execute().use { r ->
                Reply(r.code, readBodyLimited(r.body), r.header("subscription-userinfo"), r.header("profile-title"),
                    r.header("profile-update-interval")?.trim()?.toIntOrNull())
            }
        } catch (_: Exception) { null }
    }

    private const val MAX_SUB_BYTES = 4 * 1024 * 1024
    private fun readBodyLimited(body: okhttp3.ResponseBody?): String {
        val ins = body?.byteStream() ?: return ""
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_SUB_BYTES) throw java.io.IOException("Ответ подписки слишком большой")
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    // Заголовки панелей (profile-title) по адресу подписки и подписки,
    // которые на этой загрузке получили имя из заголовка.
    val titles = java.util.concurrent.ConcurrentHashMap<String, String>()
    val renamed = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun autoNamed(s: Subscription): Boolean {
        val host = try { java.net.URI(s.url.trim()).host.orEmpty() } catch (_: Exception) { "" }
        return host.isNotEmpty() && (s.name == host || Regex("^" + Regex.escape(host) + " \\(\\d+\\)$").matches(s.name))
    }

    private fun titleOf(raw: String?): String = raw?.let {
        if (it.startsWith("base64:")) try { it.removePrefix("base64:").decodeBase64()?.utf8().orEmpty() }
            catch (_: Exception) { "" } else it
    }.orEmpty().replace(Regex("\\s*-:\\d+\\s*$"), "").trim().take(40)

    // ЛИМИТ УСТРОЙСТВ (HWID).
    //
    // Панели Remnawave с лимитом устройств (Sirius — subs.bbobr.win) без
    // заголовка x-hwid отдают не ноды, а заглушку из семи «серверов» на
    // 0.0.0.0: «Приложение не поддерживается… Откройте настройки Happ →
    // Передавать HWID». Zen 14.10.2026 записывал её в список как семь нод.
    // Шлём то же, что Happ: идентификатор устройства, ОС, версию, модель.
    //
    // Идентификатор постоянный (ANDROID_ID — переустановка Zen не съест новый
    // слот устройства), но СВОЙ для каждой панели: хеш вместе с адресом
    // хоста. Разные провайдеры не смогут сопоставить одно устройство.
    @Volatile var deviceId: String = ""

    private fun hwid(url: String): String {
        val host = try { java.net.URI(url).host.orEmpty() } catch (_: Exception) { "" }
        val md = java.security.MessageDigest.getInstance("SHA-256")
            .digest("zen|$deviceId|$host".toByteArray())
        return md.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun Request.Builder.device(url: String): Request.Builder {
        if (deviceId.isEmpty()) return this
        return header("x-hwid", hwid(url))
            .header("x-device-os", "Android")
            .header("x-ver-os", android.os.Build.VERSION.RELEASE ?: "")
            .header("x-device-model", android.os.Build.MODEL ?: "")
    }

    // «upload=0; download=20143; total=5368709120; expire=1797890054» →
    // «0,0 из 5,0 ГБ · до 23.12.2026». Пусто — панель ничего не сказала.
    // Счётчики лимитов по адресу подписки за эту загрузку (см. Quotas).
    val quotas = java.util.concurrent.ConcurrentHashMap<String, Quotas.Quota>()
    private fun userInfo(raw: String?, title: String?): String? {
        val parts = raw?.split(';')?.mapNotNull {
            val kv = it.trim().split('='); if (kv.size == 2) kv[0].trim() to kv[1].trim() else null
        }?.toMap().orEmpty()
        val used = (parts["upload"]?.toLongOrNull() ?: 0) + (parts["download"]?.toLongOrNull() ?: 0)
        val total = parts["total"]?.toLongOrNull() ?: 0
        val exp = parts["expire"]?.toLongOrNull() ?: 0
        val name = title?.let {
            if (it.startsWith("base64:")) try { it.removePrefix("base64:").decodeBase64()?.utf8().orEmpty() }
                catch (_: Exception) { "" } else it
        }.orEmpty().trim()
        val out = mutableListOf<String>()
        if (name.isNotEmpty()) out += "«$name»"
        if (total > 0) out += "%.1f из %.1f ГБ".format(used / 1073741824.0, total / 1073741824.0)
        else if (used > 0) out += "%.1f ГБ".format(used / 1073741824.0)
        if (exp > 0) out += "до " + java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.US)
            .format(java.util.Date(exp * 1000))
        return if (out.isEmpty()) null else out.joinToString(" · ")
    }

    // Что ответила каждая панель на этой загрузке — построчно, для журнала.
    // Именно здесь видно, что happ-шаблон отдал 22 ноды, а hiddify-шаблон 34:
    // без этой строки пропажу целого протокола нечем доказать.
    val report = java.util.Collections.synchronizedList(mutableListOf<String>())

    // Что ответила панель, когда не признала нас за своего. Пустая строка —
    // такого не было.
    @Volatile var lastStub: String = ""

    // Что панель сказала вместо нод — по адресу подписки: «Достигнут лимит
    // устройств», «Subscription expired». Показывается на заголовке подписки
    // и всплывашкой: раньше это тонуло в журнале, а человек видел старые,
    // уже нерабочие ноды и «Подключено» при мёртвом канале.
    val stubs = java.util.concurrent.ConcurrentHashMap<String, String>()

    // Туннель поднят, но не проверен (петля сторожа, kill switch) — подписку
    // качаем по физической сети: иначе мёртвый туннель не даёт скачать то,
    // что его бы и починило. 01.11.2026, Realme: 1989 возвратов за день,
    // и ни одна загрузка подписок не прошла.
    private fun client(): OkHttpClient {
        val vpn = com.zen.blaster.vpn.ZenVpnService
        if (!vpn.running || vpn.channelProven) return http
        Resolver.physical() ?: return http
        return http.newBuilder()
            .socketFactory(Bypass.factory)
            .dns(Bypass.dns)
            .build()
    }

    // Разбор тела подписки: голые ссылки, base64 или base64 с переносами.
    internal fun decode(input: String): List<Node> {
        val trimmed = input.trim().removePrefix("\uFEFF").trimStart()
        if (trimmed.isEmpty() || trimmed.startsWith("<")) return emptyList()
        // Decode the envelope before dispatch: JSON and VMess may also be wrapped.
        val body = if (trimmed.startsWith("{") || trimmed.startsWith("[") || "://" in trimmed)
            trimmed else trimmed.decodeBase64()?.utf8()?.trim()?.removePrefix("\uFEFF")?.trimStart() ?: trimmed
        // Подписка может отдавать не ссылки, а готовые конфиги Xray в JSON —
        // так делает Capybara. Раньше мы искали в теле «://», не находили и
        // докладывали «ни одного сервера», хотя серверы были.
        // Конфиг sing-box проверяем ПЕРВЫМ: у него тоже есть «outbounds», и
        // проверка Xray принимает его за свой, после чего разбирает в ноль.
        if (SingBoxConfigParser.looksLike(body)) {
            val fromBox = SingBoxConfigParser.parse(body)
            if (fromBox.isNotEmpty()) {
                SingBoxConfigParser.dnsFrom(body)?.let { subDns = it }
                return fromBox
            }
        }
        if (XrayConfigParser.looksLikeConfig(body)) {
            val fromCfg = XrayConfigParser.parse(body)
            // Заодно запоминаем резолвер, который назвал сам провайдер: он
            // знает, какой DNS отдаёт для его нод правильные адреса, а не
            // подменённые оператором. Пригодится режиму «Авто».
            if (fromCfg.isNotEmpty()) {
                XrayConfigParser.dnsFrom(body)?.let { subDns = it }
                return fromCfg
            }
            XrayConfigParser.stubName(body)?.let { lastStub = it }
            return emptyList()
        }

        val text = body

        // Считаем не только то, что разобрали, но и то, что НЕ разобрали.
        //
        // Раньше нераспознанная ссылка просто исчезала: parseLine возвращал
        // null, и строка растворялась. Так и жили с потерянными Hysteria2 —
        // ни в списке, ни в логе, ни следа. Теперь каждая такая строка
        // попадает в журнал, обрезанная до схемы и хоста (ключи и пароли
        // наружу не отдаём).
        val out = mutableListOf<Node>()
        val lost = mutableListOf<String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val n = runCatching { parseLine(line) }.getOrNull()
            if (n != null) { out += n; continue }
            if (line.contains("://")) lost += safeShape(line)
        }
        // Одну и ту же подписку мы спрашиваем несколькими именами клиента,
        // поэтому непонятая строка приходит по разу на каждый ответ. В журнал
        // такую тройную бухгалтерию класть нельзя — счёт потерь должен быть
        // честным.
        synchronized(unparsed) { lost.forEach { if (it !in unparsed) unparsed += it } }
        // ЗАГЛУШКИ И ИНФОРМЕРЫ — НЕ СЕРВЕРЫ.
        //
        // Панели пишут «ноды» на 0.0.0.0 / 127.0.0.1 ради текста в имени:
        // «Приложение не поддерживается», «0.00 GiB/5.00 GiB», «Лимитные
        // сервера». В списке они выглядели серверами, и к ним даже пытались
        // подключиться. Если кроме них ничего нет — это заглушка целиком:
        // запоминаем текст, чтобы показать в журнале, и считаем, что нод нет.
        val real = out.filterNot { placeholder(it) }
        if (real.isEmpty() && out.isNotEmpty())
            lastStub = out.joinToString(" · ") { it.name.trim() }.take(200)
        return real
    }

    private val FAKE_HOSTS = setOf("0.0.0.0", "127.0.0.1", "::", "::1", "localhost", "")
    private fun placeholder(n: Node) = n.addr.trim('[', ']') in FAKE_HOSTS || n.port <= 1

    // Содержимое неизвестной ссылки в журнал не пишем.
    private fun safeShape(line: String): String {
        val scheme = line.substringBefore("://", "?").takeIf { it.matches(Regex("[a-zA-Z0-9+.-]{1,16}")) } ?: "?"
        return "$scheme:// … (${line.length} симв.)"
    }

    internal fun parseLine(line: String): Node? = when {
        line.startsWith("vless://") -> parseVless(line)
        line.startsWith("vmess://") -> parseVmess(line)
        line.startsWith("hysteria2://") || line.startsWith("hy2://") -> parseHy2(line)
        line.startsWith("tuic://") -> parseTuic(line)
        line.startsWith("trojan://") -> parseTrojan(line)
        line.startsWith("ss://") -> parseSs(line)
        line.startsWith("anytls://") -> parseAnyTls(line)
        line.startsWith("shadowtls://") -> parseShadowTls(line)
        line.startsWith("socks5://") || line.startsWith("socks://") ||
            line.startsWith("socks4://") || line.startsWith("socks4a://") -> parseSocks(line)
        line.startsWith("ssh://") -> parseSsh(line)
        else -> null
    }

    internal fun dec(s: String) = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (e: Exception) { s }
    private fun params(qs: String): Map<String, String> =
        qs.split("&").mapNotNull { val i = it.indexOf('='); if (i < 0) null else dec(it.substring(0, i)) to dec(it.substring(i + 1)) }.toMap()

    // ------------------------------------------------------------------
    //  РАЗБОР ССЫЛКИ ПО ЧАСТЯМ, А НЕ ОДНОЙ РЕГУЛЯРКОЙ НА ВСЁ.
    //
    //  Прежние регулярки требовали, чтобы у ссылки ОБЯЗАТЕЛЬНО был «?» с
    //  параметрами. Для VLESS это почти всегда так, а для Hysteria2 — нет:
    //  когда у ноды нет ни obfs, ни отдельного sni, панель отдаёт короткое
    //  «hysteria2://пароль@хост:порт#Имя». Такая ссылка не подходила под
    //  шаблон, parseLine возвращал null, и нода пропадала МОЛЧА — ни в
    //  списке, ни в логе. Отсюда и «у нас нет ни одной Hysteria2», хотя в
    //  той же подписке другой клиент их прекрасно показывает.
    //
    //  Заодно чинятся ещё три случая, которые терялись так же тихо:
    //   • IPv6-адрес в квадратных скобках — «[2a01:4f8::1]:443»;
    //   • порт-хоппинг Hysteria2 — «host:443,20000-50000»;
    //   • ссылка вообще без порта — берём 443.
    // ------------------------------------------------------------------
    private data class Parts(
        val user: String,          // до «@»: uuid, пароль, auth
        val host: String,
        val port: Int,
        val ports: String,         // диапазон порт-хоппинга, если он указан
        val path: String,
        val q: Map<String, String>,
        val name: String
    )

    private fun splitUri(line: String, scheme: String, defPort: Int = 443): Parts? {
        var rest = line.removePrefix("$scheme://")
        if (rest.isEmpty()) return null

        // Имя ноды — всё после «#», и оно может содержать что угодно, включая
        // «?» и «@», поэтому отрезаем его первым.
        var name = ""
        val h = rest.indexOf('#')
        if (h >= 0) { name = dec(rest.substring(h + 1)); rest = rest.substring(0, h) }

        var qs = ""
        val qm = rest.indexOf('?')
        if (qm >= 0) { qs = rest.substring(qm + 1); rest = rest.substring(0, qm) }

        // Разделяем по ПОСЛЕДНЕМУ «@»: в пароле Trojan/Hysteria2 «@» законен.
        val at = rest.lastIndexOf('@')
        if (at < 0) return null
        val user = rest.substring(0, at)
        var hostPort = rest.substring(at + 1)

        var path = ""
        val slash = hostPort.indexOf('/')
        if (slash >= 0) { path = hostPort.substring(slash); hostPort = hostPort.substring(0, slash) }

        val host: String
        var portPart: String
        if (hostPort.startsWith("[")) {                 // IPv6
            val close = hostPort.indexOf(']')
            if (close < 0) return null
            host = hostPort.substring(1, close)
            portPart = hostPort.substring(close + 1).removePrefix(":")
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon < 0) { host = hostPort; portPart = "" }
            else { host = hostPort.substring(0, colon); portPart = hostPort.substring(colon + 1) }
        }
        if (host.isBlank()) return null

        // «443,20000-50000» — первый порт рабочий, остальное диапазон прыжков.
        val ports = if (portPart.contains(',') || portPart.contains('-')) portPart else ""
        val first = Regex("\\d+").find(portPart)?.value
        val port = first?.toIntOrNull() ?: defPort

        return Parts(user, host, port, ports, path, params(qs), name.ifEmpty { host })
    }

    private fun parseVless(l: String): Node? {
        val u = splitUri(l, "vless") ?: return null
        val uuid = u.user; val addr = u.host; val port = u.port; val name = u.name
        val p = u.q
        return Node("VLESS", name.ifEmpty { addr }, addr, port, uuid = uuid,
            encryption = (p["encryption"] ?: "").takeIf { it != "none" } ?: "",
            sni = p["sni"] ?: "", pbk = p["pbk"] ?: "", sid = p["sid"] ?: "",
            spx = p["spx"] ?: p["spiderX"] ?: "", pqv = p["pqv"] ?: p["mldsa65Verify"] ?: "",
            flow = p["flow"] ?: "",
            transport = p["type"] ?: "tcp", path = p["path"] ?: "", host = p["host"] ?: "",
            serviceName = p["serviceName"] ?: "", alpn = p["alpn"] ?: "", security = p["security"] ?: "tls",
            fp = p["fp"] ?: "",
            // XHTTP-специфика: без mode и extra (xmux, scMax*, xPaddingBytes)
            // сервер отвечает 400/таймаутом — параметры должны совпасть точно.
            mode = p["mode"] ?: "", extra = p["extra"] ?: "",
            // Finalmask (Xray 26.3+): фрагментация, шум, свои заголовки —
            // JSON в параметре fm, как extra у XHTTP. Только ядро Xray.
            fm = p["fm"] ?: "",
            seed = p["seed"] ?: "", headerType = p["headerType"] ?: "",
            insecure = truthy(p["allowInsecure"]) || truthy(p["insecure"]),
            echConfig = p["ech"] ?: p["ech_config"] ?: "",
            echQueryServer = p["ech_q"] ?: p["ech_query"] ?: "")
    }

    // VMESS — ССЫЛКА, КОТОРУЮ МЫ ГОДАМИ ТЕРЯЛИ.
    //
    //  Формат у неё не такой, как у остальных: не «схема://пользователь@хост
    //  ?параметры», а base64 от JSON целиком. Наш разбор искал знакомую форму,
    //  не находил — и нода молча пропадала. В журнале это была вечная строка
    //  «⚠️ Не разобрано ссылок: 1», и до 6 сентября 2026 никто не знал, какая
    //  именно: оказалось, австрийская нода из SiriusVPN, живая.
    //
    //  Поля панели пишут кто во что горазд: порт и aid бывают и числом, и
    //  строкой, «tls» лежит в отдельном ключе, имя хоста — то в sni, то в host.
    //  Поэтому читаем терпимо, а не по букве.
    private fun parseVmess(l: String): Node? {
      return try {
        val raw = l.removePrefix("vmess://").trim()
        val json = raw.decodeBase64()?.utf8() ?: return null
        val o = org.json.JSONObject(json)
        fun str(vararg keys: String): String {
            for (k in keys) {
                val v = o.opt(k) ?: continue
                val t = v.toString().trim()
                if (t.isNotEmpty() && t != "null") return t
            }
            return ""
        }
        val addr = str("add", "address", "host")
        val port = str("port").toIntOrNull() ?: return null
        if (addr.isEmpty()) return null
        val net = str("net", "network").ifEmpty { "tcp" }
        val tls = str("tls", "security")
        Node(
            "VMess", str("ps", "remarks", "name").ifEmpty { addr }, addr, port,
            uuid = str("id"),
            alterId = str("aid", "alterId").toIntOrNull() ?: 0,
            // scy — способ шифрования полезной нагрузки. «auto» подходит всем.
            encryption = str("scy", "security").takeIf {
                it in setOf("auto", "none", "zero", "aes-128-gcm", "chacha20-poly1305")
            } ?: "auto",
            sni = str("sni", "peer"),
            transport = net,
            path = str("path"),
            host = str("host"),
            serviceName = str("serviceName", "path").takeIf { net == "grpc" } ?: "",
            alpn = str("alpn"),
            security = if (tls == "tls" || tls == "reality") "tls" else "none",
            fp = str("fp"),
            headerType = str("type").takeIf { it != "none" } ?: "",
            insecure = truthy(str("allowInsecure", "insecure"))
        )
      } catch (_: Throwable) { null }
    }

    private fun parseHy2(l0: String): Node? {
        val l = l0.replaceFirst("hy2://", "hysteria2://")
        val u = splitUri(l, "hysteria2") ?: return null
        val p = u.q
        // Имена параметров у Hysteria2 разнятся от панели к панели: sni/peer,
        // obfs-password/obfs_password, insecure=1/true. Принимаем все — иначе
        // нода поднимется без обфускации или без нужного имени и просто не
        // заработает, а выглядеть будет как «сервер плохой».
        return Node("Hysteria2", u.name, u.host, u.port,
            auth = dec(u.user),
            sni = p["sni"] ?: p["peer"] ?: "",
            alpn = p["alpn"] ?: "",
            obfs = p["obfs"] ?: "",
            obfsPw = p["obfs-password"] ?: p["obfs_password"] ?: p["obfsParam"] ?: "",
            // Порт-хоппинг: диапазон из адреса либо из mport/ports.
            hopPorts = u.ports.ifEmpty { p["mport"] ?: p["ports"] ?: "" },
            insecure = truthy(p["insecure"]) || truthy(p["allowInsecure"]))
    }

    private fun parseTuic(l: String): Node? {
        val u = splitUri(l, "tuic") ?: return null
        val p = u.q
        // В userinfo лежит «uuid:пароль», и пароль может содержать «:».
        val c = u.user.indexOf(':')
        val uuid = if (c < 0) u.user else u.user.substring(0, c)
        val pw = if (c < 0) "" else dec(u.user.substring(c + 1))
        return Node("TUIC", u.name, u.host, u.port, uuid = uuid, password = pw,
            sni = p["sni"] ?: p["peer"] ?: "", alpn = p["alpn"] ?: "h3",
            cc = p["congestion_control"] ?: "bbr",
            insecure = truthy(p["allow_insecure"]) || truthy(p["insecure"]))
    }

    private fun parseTrojan(l: String): Node? {
        val u = splitUri(l, "trojan") ?: return null
        val p = u.q
        return Node("Trojan", u.name, u.host, u.port, password = dec(u.user),
            sni = p["sni"] ?: p["peer"] ?: "", alpn = p["alpn"] ?: "", fp = p["fp"] ?: "",
            transport = p["type"] ?: "tcp", path = p["path"] ?: "", host = p["host"] ?: "",
            serviceName = p["serviceName"] ?: "", security = p["security"] ?: "tls",
            insecure = truthy(p["allowInsecure"]) || truthy(p["insecure"]),
            echConfig = p["ech"] ?: p["ech_config"] ?: "",
            echQueryServer = p["ech_q"] ?: p["ech_query"] ?: "")
    }

    private fun parseAnyTls(l: String): Node? {
        val u = splitUri(l, "anytls") ?: return null
        val p = u.q
        return Node(
            "AnyTLS", u.name, u.host, u.port,
            password = dec(u.user),
            sni = p["sni"] ?: p["peer"] ?: "",
            pbk = p["pbk"] ?: "",
            sid = p["sid"] ?: "",
            fp = p["fp"] ?: "",
            alpn = p["alpn"] ?: "",
            security = "tls",
            insecure = truthy(p["insecure"]) || truthy(p["allowInsecure"]),
            echConfig = p["ech"] ?: p["ech_config"] ?: "",
            echQueryServer = p["ech_q"] ?: p["ech_query"] ?: "",
        )
    }

    private fun parseShadowTls(l: String): Node? {
        val u = splitUri(l, "shadowtls") ?: return null
        val p = u.q
        val ver = (p["version"] ?: p["v"])?.toIntOrNull()?.takeIf { it in 1..3 } ?: 3
        return Node(
            "ShadowTLS", u.name, u.host, u.port,
            password = dec(u.user),
            sni = p["sni"] ?: p["host"] ?: p["peer"] ?: "",
            fp = p["fp"] ?: "",
            alpn = p["alpn"] ?: "",
            version = ver,
            security = "tls",
            insecure = truthy(p["insecure"]) || truthy(p["allowInsecure"]),
        )
    }

    private fun parseSocks(l: String): Node? {
        val scheme = l.substringBefore("://").lowercase()
        val u = splitUri(l, scheme, defPort = 1080) ?: return null
        val c = u.user.indexOf(':')
        val user = if (c < 0) dec(u.user) else dec(u.user.substring(0, c))
        val pass = if (c < 0) "" else dec(u.user.substring(c + 1))
        val ver = if (scheme.startsWith("socks4")) 4 else 5
        val s4a = scheme == "socks4a"
        return Node(
            "SOCKS", u.name, u.host, u.port,
            username = user, password = pass,
            version = ver, mode = if (s4a) "4a" else "",
            security = "none",
        )
    }

    private fun parseSsh(l: String): Node? {
        val u = splitUri(l, "ssh", defPort = 22) ?: return null
        val p = u.q
        val c = u.user.indexOf(':')
        val user = if (c < 0) dec(u.user) else dec(u.user.substring(0, c))
        val pass = if (c < 0) "" else dec(u.user.substring(c + 1))
        return Node(
            "SSH", u.name, u.host, u.port,
            username = user, password = pass,
            sshPrivateKey = p["pk"] ?: p["privateKey"] ?: "",
            sshPassphrase = p["passphrase"] ?: "",
            security = "none",
        )
    }

    // «1», «true», «yes» — панели пишут по-разному, значение одно.
    private fun truthy(v: String?) = v != null && v.lowercase() in setOf("1", "true", "yes")

    private fun parseSs(l: String): Node? {
        var body = l.substring(5); var name = ""; var qs = ""
        val h = body.indexOf('#'); if (h >= 0) { name = dec(body.substring(h + 1)); body = body.substring(0, h) }
        val qm = body.indexOf('?'); if (qm >= 0) { qs = body.substring(qm + 1); body = body.substring(0, qm) }
        val at = body.lastIndexOf('@'); if (at < 0) return null
        val userinfo = body.substring(0, at); val host = body.substring(at + 1).substringBefore('/')
        val creds = try {
            val d = userinfo.decodeBase64()?.utf8().orEmpty(); if (d.contains(':')) d else dec(userinfo)
        } catch (e: Exception) { dec(userinfo) }
        val c = creds.indexOf(':'); if (c < 0) return null
        val cc = host.lastIndexOf(':'); if (cc < 0) return null
        val rawHost = host.substring(0, cc).trim('[', ']')
        var stVer = 0; var stHost = ""; var stPass = ""
        val plugin = params(qs)["plugin"].orEmpty()
        if (plugin.startsWith("shadow-tls")) {
            val kv = plugin.split(';').mapNotNull { seg ->
                val eq = seg.indexOf('='); if (eq < 0) null else seg.substring(0, eq).trim() to seg.substring(eq + 1).trim()
            }.toMap()
            stVer = kv["version"]?.toIntOrNull()?.takeIf { it in 1..3 } ?: 3
            stHost = kv["host"].orEmpty()
            stPass = kv["password"].orEmpty()
        }
        return Node("Shadowsocks", name.ifEmpty { rawHost }, rawHost,
            host.substring(cc + 1).toIntOrNull() ?: return null,
            method = creds.substring(0, c), password = creds.substring(c + 1),
            security = if (stVer in 1..3) "tls" else "none",
            shadowTlsVersion = stVer, shadowTlsHost = stHost, shadowTlsPassword = stPass)
    }

    @Volatile var minServerIntervalHours: Int = 0
        private set

    // Сколько держать удачную цифру пинга при осечках следующих замеров.
    const val PING_HOLD = 60 * 60_000L

    // Перемерить задержку по уже загруженному списку — без похода за подписками.
    // onEach зовётся после КАЖДОЙ ноды, с потока IO: по нему список показывает
    // цифры по мере замера, а не одной пачкой через минуту.
    suspend fun reping(nodes: List<Node>, gentle: Boolean = false, onEach: ((Node) -> Unit)? = null) =
        withContext(Dispatchers.IO) { pingAll(nodes, gentle, onEach) }

    // ЩАДЯЩИЙ РЕЖИМ — ДЛЯ МОБИЛЬНОЙ СЕТИ.
    //
    //  Замер по всему списку — это не безобидная мелочь. На двухстах нодах он
    //  разом открывает две сотни TCP-соединений, а по каждой молчащей QUIC-ноде
    //  добавляет ещё до десяти боковых портов по полторы секунды и запуск
    //  системного ping. На домашнем Wi-Fi это незаметно, на сотовой связи —
    //  минута забитого эфира, и туннель в это время задыхается: в журнале
    //  4 сентября всплески замера ложатся ровно на записи «канал не отвечает».
    //
    //  Поэтому на мобильной сети: не больше восьми проверок разом, короче
    //  таймауты, боковой веер урезан, системный ping не запускаем вовсе.
    // Сокет по НАСТОЯЩЕЙ сети оператора, мимо нашего же туннеля.
    //
    // Пока туннель поднят, обычный Socket() уходит в TUN, а там ядро
    // принимает соединение само, не дожидаясь сервера, — и замер показывал
    // «1 мс» у нод на другом краю Европы (14.10.2026, ноды fastlane). Такой
    // пинг врёт дважды: сервер мог быть мёртв, а выглядел самым быстрым.
    // Имя ноды разрешаем шифрованным DNS: ответ оператора бывает заглушкой.
    private fun physSocket(): Socket =
        Bypass.socket()

    private fun target(host: String, port: Int): InetSocketAddress {
        val ip = if (Resolver.isIpLiteral(host)) host else Resolver.resolve(host)
        return if (ip != null) InetSocketAddress(java.net.InetAddress.getByName(ip), port)
               else InetSocketAddress(host, port)
    }

    private suspend fun pingAll(nodes: List<Node>, gentle: Boolean = false,
                                onEach: ((Node) -> Unit)? = null) = coroutineScope {
        val gate = Semaphore(if (gentle) 8 else 64)
        val wait = if (gentle) 1200 else 2000
        nodes.map { n ->
            async(Dispatchers.IO) {
                val ms = gate.withPermit {
                    // QUIC-нода — честный UDP-пинг на её же порту (вопрос о
                    // версии QUIC, см. LineProbe.quicPing). Не ответила —
                    // дальше по-старому, оценкой по соседнему TCP.
                    if (n.quic()) {
                        val ip = target(n.addr, n.port).address?.hostAddress
                        val q = if (ip != null) LineProbe.quicPing(ip, n.port,
                            if (n.obfs.equals("salamander", true)) n.obfsPw else "", wait) else -1
                        if (q > 0) { n.pingExact = true; return@withPermit q }
                    }
                    try {
                        val addr = target(n.addr, n.port)
                        val t = System.currentTimeMillis()
                        physSocket().use { it.connect(addr, wait) }
                        n.pingExact = true
                        (System.currentTimeMillis() - t).toInt()
                    } catch (e: Exception) {
                        // Группа провайдера жива, пока отвечает хоть один её сервер.
                        if (n.raw.isNotEmpty()) for ((h, p) in XrayEngine.groupEndpoints(n).drop(1)) {
                            try {
                                val t = System.currentTimeMillis()
                                physSocket().use { it.connect(target(h, p), wait) }
                                n.pingExact = false
                                return@withPermit (System.currentTimeMillis() - t).toInt()
                            } catch (_: Exception) {}
                        }
                        // QUIC-ноде отказ по TCP ничего не говорит: сервер может
                        // слушать только UDP. Помечаем «не измерено» (-1), а не
                        // «мертва» (999) — иначе рабочие ноды пропадают из списка.
                        if (n.quic()) sideProbe(n, gentle) else 999
                    }
                }
                // Удачный замер — новая цифра. Осечка свежую цифру НЕ стирает:
                // один не дошедший пакет ничего не говорит о скорости сервера,
                // а список от таких осечек мигал «нет ответа» через раз. Держим
                // час; молчит дольше — значит правда молчит, говорим как есть.
                val now = System.currentTimeMillis()
                if (ms in 1..899) { n.ping = ms; n.pingAt = now }
                else if (n.pingAt == 0L || now - n.pingAt > PING_HOLD) n.ping = ms
                // МОНИТОР МОЛЧУНОВ.
                //
                // Счётчик ведём только по QUIC-нодам: у остальных отказ по
                // TCP — это уже ответ (999, «мертва»), считать нечего. А
                // молчащая Hysteria2 может быть и живой, и глухой, и отличить
                // их можно только по тому, повторяется ли молчание.
                // Молчание засчитываем в вину ТОЛЬКО на нормальной сети.
                //
                // Здесь была систематическая ошибка: на мобильной связи у
                // QUIC-ноды режется и боковой TCP, и ICMP, поэтому молчат
                // поголовно все — в журнале 4 сентября глухими оказались
                // 8 из 8, потом 4 из 4, и каждый раз ВСЕ до единой Hysteria2,
                // включая ту, через которую туннель в тот день поднимался.
                // Так не выглядят случайно падающие серверы, так выглядит
                // негодный способ измерения. Красный крест по нему не ставим.
                if (n.quic()) { if (ms > 0) n.silentTries = 0 else if (!gentle) n.silentTries++ }
                onEach?.invoke(n)
                ms
            }
        }.awaitAll()
    }

    // ЗАДЕРЖКА ДО QUIC-НОДЫ, КОГДА САМ ПОРТ МОЛЧИТ.
    //
    // У Hysteria2 и TUIC порт живёт по UDP и на чужие пакеты не отвечает
    // принципиально: обфускация (salamander) молча отбрасывает всё, что не
    // опознала, а без обфускации сервер ждёт валидное QUIC-рукопожатие.
    // Проверено на живых нодах — QUIC Initial молчит у всех.
    //
    // Но САМ ХОСТ обычно отзывается на соседних портах: у одних открыт 443
    // (веб-маскировка), у других 22. Это тот же сервер и тот же путь до него,
    // поэтому время до него — честная ОЦЕНКА задержки, а не выдумка. Именно
    // так она и подписана в списке: «~41 мс», с тильдой.
    //
    // Раньше здесь стоял прочерк и надпись «QUIC»: формально честно, а на
    // деле бесполезно — по такому списку нельзя выбрать ближний сервер, и
    // все обходные ноды выглядели одинаково никакими.
    // Первые два — самые ходовые, дальше идут порты, которые открывает
    // Cloudflare-совместимая обвязка панелей; 22 в конце, он есть почти
    // везде, но у части хостеров закрыт наглухо для чужих адресов.
    // ОЦЕНКА ПИНГА ДО СЕРВЕРА AMNEZIA (24.11). Порт AWG на чужие пакеты не
    // отвечает по замыслу — меряем тот же хост по соседним TCP-портам, как у
    // молчащих QUIC-нод («~41 мс»). gentle — без веера и без системного ping:
    // на сотовой и пока сама Amnezia поднята (ping ушёл бы через её туннель).
    fun estimatePing(host: String, port: Int, gentle: Boolean): Int =
        sideProbe(Node("AmneziaWG", "", host, port), gentle)

    private val SIDE_PORTS = listOf(443, 80, 8443, 2087, 2083, 2053, 2096, 8080, 8880, 22)

    private fun sideProbe(n: Node, gentle: Boolean = false): Int {
        // Нода уже признана глухой: гонять по ней весь веер на каждом замере
        // незачем — это десяток таймаутов по полторы секунды на пустом месте.
        // Молчунов достаточно коротко переспрашивать: ожила — счётчик сбросится
        // сам, и следующий замер снова будет полным.
        val ports = when {
            gentle -> SIDE_PORTS.take(2)       // на сотовой связи веер непозволителен
            n.silentTries >= Node.SILENT_LIMIT -> SIDE_PORTS.take(2)
            else -> SIDE_PORTS
        }
        for (p in ports) {
            if (p == n.port) continue          // этот уже пробовали
            try {
                val t = System.currentTimeMillis()
                physSocket().use { it.connect(target(n.addr, p), if (gentle) 900 else 1500) }
                n.pingExact = false            // цифра приблизительная
                return (System.currentTimeMillis() - t).toInt()
            } catch (_: Exception) { /* пробуем следующий */ }
        }
        // Последняя ступень — эхо-запрос. Раньше здесь стоял InetAddress
        // .isReachable(): на Android он почти всегда впустую, потому что без
        // прав на ICMP молча скатывается в стук по TCP-порту 7, закрытому у
        // всех. Системный ping такими правами обладает и меряет настоящий
        // путь — ровно тот, которым пойдёт и сам туннель.
        // Системный ping — это форк процесса на каждую ноду. Двести форков
        // на мобильной сети телефон переживёт, а канал нет.
        if (!gentle) icmpProbe(n.addr)?.let { n.pingExact = false; return it }
        return -1                              // сказать нечего
    }

    private val SAFE_HOST = Regex("^[A-Za-z0-9][A-Za-z0-9.:-]{0,252}$")

    internal fun isSafePingTarget(addr: String): Boolean {
        val a = addr.trim()
        if (a.isEmpty() || a.startsWith("-")) return false
        return Resolver.isIpLiteral(a) || SAFE_HOST.matches(a)
    }

    // Одиночный эхо-запрос через системный ping. Цифру берём из вывода, а не
    // по секундомеру вокруг процесса: запуск процесса сам по себе стоит
    // десятки миллисекунд и приписал бы их серверу.
    private fun icmpProbe(addr: String): Int? {
        val clean = addr.trim().trim('[', ']')
        if (!isSafePingTarget(clean)) return null
        return try {
            val bin = if (clean.contains(':')) "/system/bin/ping6" else "/system/bin/ping"
            val p = ProcessBuilder(bin, "-c", "1", "-W", "1", "-n", "--", clean)
                .redirectErrorStream(true).start()
            val out = StringBuilder()
            val reader = kotlin.concurrent.thread(isDaemon = true) {
                try { p.inputStream.bufferedReader().use { out.append(it.readText().take(4096)) } } catch (_: Throwable) {}
            }
            val ok = p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
            if (!ok) { p.destroyForcibly(); p.waitFor(1, java.util.concurrent.TimeUnit.SECONDS) }
            reader.join(500)
            Regex("time=([0-9.]+)").find(out.toString())
                ?.groupValues?.get(1)?.toDouble()?.toInt()?.coerceAtLeast(1)
        } catch (_: Exception) { null }
    }
}
