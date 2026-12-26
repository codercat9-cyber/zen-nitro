package com.zen.blaster.core

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody

// ============================================================================
//  Как приложению сходить наружу ИЗНУТРИ собственного туннеля.
//
//  Само приложение из туннеля исключено — иначе ядро заворачивало бы свой же
//  трафик в туннель, который от него и зависит. Побочный итог: любой запрос,
//  отправленный приложением напрямую, уходит мимо VPN и показывает настоящий
//  адрес. Поэтому «узнать, где мы вышли» нельзя обычным запросом — он честно
//  ответит домашним IP.
//
//  Решение: ядро всегда держит локальный вход на 127.0.0.1, и приложение
//  ходит через него как через обычный прокси. Тогда путь ровно тот же, каким
//  идёт трафик телефона, и ответ настоящий.
// ============================================================================
object LocalProbe {

    private const val FIRST = 2081
    private const val LAST = 2101

    @Volatile
    var port: Int = FIRST
        private set

    @Volatile var user: String = ""; private set
    @Volatile var pass: String = ""; private set

    fun claim(): Int {
        user = "z" + ClashApi.token(8); pass = ClashApi.token(20)
        for (p in FIRST..LAST) if (ClashApi.free(p)) { port = p; return p }
        port = FIRST
        return FIRST
    }

    // Клиент, ходящий ЧЕРЕЗ туннель.
    // Через HTTP-прокси того же входа, а не SOCKS: у SOCKS в Java пароль
    // передать толком нечем, а HTTP-прокси берёт его заголовком. OkHttp
    // спрашивает proxyAuthenticator заранее, ещё до CONNECT для https.
    private val baseDirect: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY)
            .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    @Volatile private var cachedThroughPort = -1
    @Volatile private var cachedThrough: okhttp3.OkHttpClient? = null

    fun through(): okhttp3.OkHttpClient {
        val p = port
        cachedThrough?.let { if (cachedThroughPort == p) return it }
        val c = baseDirect.newBuilder()
            .proxy(java.net.Proxy(java.net.Proxy.Type.HTTP,
                java.net.InetSocketAddress("127.0.0.1", p)))
            .proxyAuthenticator { _, resp ->
                if (user.isEmpty() || resp.request.header("Proxy-Authorization") != null) null
                else resp.request.newBuilder()
                    .header("Proxy-Authorization", okhttp3.Credentials.basic(user, pass)).build()
            }
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        cachedThroughPort = p
        cachedThrough = c
        return c
    }

    // Клиент, идущий НАПРЯМУЮ, мимо туннеля. Нужен для сравнения: именно так
    // выглядит телефон, если защита отвалится.
    // ОБЪЁМ ЧЕРЕЗ ТУННЕЛЬ: сколько байт пройдёт, прежде чем встанет.
    //
    // Журнал 31.10, «Белые списки #3»: маленькие проверки (204) проходят,
    // а YouTube молчит; через три минуты та же нода работает. Отличить
    // заморозку потока на линии (почерк поведенческой блокировки ТСПУ:
    // первые килобайты идут, дальше тишина) от глухого выхода сервера
    // (не приходит ничего) можно только по этой цифре.
    fun volume(): Pair<Long, Boolean> {
        val c = through().newBuilder()
            .readTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
        var total = 0L
        return try {
            val req = okhttp3.Request.Builder().url("https://speed.cloudflare.com/__down?bytes=262144").build()
            c.newCall(req).execute().use { r ->
                val src = r.body?.source() ?: return 0L to false
                val sink = okio.Buffer()
                while (true) { val n = src.read(sink, 8192); if (n < 0) break; total += n; sink.clear() }
            }
            total to false
        } catch (_: java.io.InterruptedIOException) { total to true
        } catch (_: Exception) { total to (total > 0) }
    }

    private fun direct(): okhttp3.OkHttpClient = baseDirect

    // ПУСКАЮТ ЛИ НЕЙРОСЕТИ С ЭТОГО ВЫХОДА.
    //
    // Человек ставит на ноду метку «🤖 AI» — значит, должен знать, что с неё
    // правда открываются ChatGPT и Claude, а не гадать по флагу в имени.
    // 04.11: «🇺🇸 Каскад NoV-US» выходит в Новосибирске, а «🇺🇸 SPb-US» —
    // то в Шарлотте, то на Кипре (выход через Cloudflare WARP). Спрашиваем
    // сами службы, без ключа: «нет ключа» (401) — регион пускают, «страна не
    // поддерживается» (403) — нет. Плюс страна, какой нас видит Cloudflare
    // перед chatgpt.com, — по ней такие службы и решают.
    // Gemini (3.9.9) — его спрашиваем отдельно: у Google СВОЯ база адресов, и
    // она расходится с Cloudflare. 08.12.2026 «нода для нейросетей»: ChatGPT ✓,
    // Claude ✓, страна DE — а Gemini молчал: для Google тот же выход — Россия.
    // gcc — страна, какой выход видит сам Gemini (пусто — не узнали).
    class AiAccess(val openai: Boolean?, val anthropic: Boolean?, val loc: String,
                   val gemini: Boolean? = null, val gcc: String = "") {
        val good: Boolean get() = openai == true && anthropic == true && gemini != false
        fun line(): String =
            listOf("ChatGPT" to openai, "Claude" to anthropic, "Gemini" to gemini)
                .filter { it.first != "Gemini" || it.second != null }
                .joinToString(" · ") { (n, v) ->
                n + when (v) { true -> " ✓"; false -> " ✗ регион"; null -> " ?" }
            } + (if (loc.isNotEmpty()) " · страна для них: $loc" else "") +
                (if (gcc.isNotEmpty() && gcc != loc) " · для Google: $gcc" else "")
    }

    // ---------------------------------------------- СТРАНА ГЛАЗАМИ GOOGLE

    // Где Gemini не работает: Google сам не пускает туда свои нейросети.
    val GOOGLE_BLOCKED = setOf("RU", "BY", "CN", "HK", "MO", "IR", "KP", "SY", "CU")

    // Главная Google без cookie сама называет страну адреса: <html
    // lang="en-RU"> — регион после языка ставится по IP. Сверено 08.12.2026:
    // выход ПК (Австрия) — "en-AT", «нейро»-нода Триллера по IPv4 — "en-RU",
    // по IPv6 — "en-PL"; Gemini на тех же адресах писал те же RU и GB/PL.
    private val LANG_CC = Regex("<html[^>]*\\blang=\"[a-zA-Z]{2,3}-([A-Z]{2})\"")
    fun langCountry(head: String): String? = LANG_CC.find(head)?.groupValues?.get(1)

    // Страна, какой выход видит сам Gemini: на его странице поле
    // "vXmutd":"%.@.\"RU\",\"ZZ\",…" (08.12.2026: через «российский» выход —
    // RU, через австрийский — GB). Имя поля у Google может смениться — тогда
    // null, и вердикт берём по главной Google.
    private val GEMINI_CC = Regex("\"vXmutd\":\"%\\.@\\.\\\\\"([A-Z]{2})\\\\\"")
    fun geminiCountry(page: String): String? = GEMINI_CC.find(page)?.groupValues?.get(1)

    // Решение: Google через IPv6 выхода — когда по IPv6 Google видит не
    // запретную страну, а по IPv4 — запретную (или IPv4 не ответил).
    fun wantGoogle6(v4: String?, v6: String?): Boolean =
        !v6.isNullOrEmpty() && v6 !in GOOGLE_BLOCKED && (v4.isNullOrEmpty() || v4 in GOOGLE_BLOCKED)

    private const val UA_CHROME = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    // Читаем страницу через туннель, пока find не найдёт своё (или limit байт).
    private fun scan(url: String, limit: Int, timeoutSec: Long, find: (String) -> String?): String? = try {
        val c = through().newBuilder()
            .callTimeout(timeoutSec, java.util.concurrent.TimeUnit.SECONDS).build()
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", UA_CHROME)
            .header("Accept-Language", "en-US,en;q=0.9").build()
        c.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val ins = r.body?.byteStream() ?: return@use null
            val chunk = ByteArray(16 * 1024)
            var total = 0
            var carry = ""
            var hit: String? = null
            while (hit == null && total < limit) {
                val n = ins.read(chunk); if (n < 0) break
                total += n
                // Ищем в новом куске с хвостом прошлого (4 КБ — с запасом на
                // стык): искомое — ASCII, порванная на стыке буква ему не мешает.
                val s = carry + String(chunk, 0, n, Charsets.UTF_8)
                hit = find(s)
                carry = s.takeLast(4096)
            }
            hit
        }
    } catch (_: Throwable) { null }

    // Как Google видит выход по IPv4 и по IPv6. Замерные адреса режим
    // «Google через IPv6» не трогает (ConfigBuilder.GOOGLE_PROBE), а имя до
    // сервера идёт как есть — он сам выходит на ipv4.google.com по IPv4 и на
    // ipv6.google.com по IPv6. v6 == null — у выхода нет IPv6 (или не ответил).
    data class GoogleExit(val v4: String?, val v6: String?)

    fun googleExit(): GoogleExit {
        val res = arrayOfNulls<String>(2)
        val urls = listOf("https://ipv4.google.com/?hl=en", "https://ipv6.google.com/?hl=en")
        val jobs = urls.mapIndexed { i, u ->
            Thread { res[i] = scan(u, 16 * 1024, 10) { langCountry(it) } }.apply { isDaemon = true; start() }
        }
        jobs.forEach { it.join(11_000) }
        return GoogleExit(res[0], res[1])
    }

    // Страна для Gemini по ТЕКУЩЕМУ пути (с учётом режима Google через IPv6).
    fun geminiNow(): String? =
        scan("https://gemini.google.com/app?hl=en", 600 * 1024, 15) { geminiCountry(it) }
            ?: scan("https://www.google.com/?hl=en", 16 * 1024, 10) { langCountry(it) }

    fun ai(): AiAccess {
        val c = through().newBuilder()
            .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
        fun call(req: okhttp3.Request): Pair<Int, String>? = try {
            c.newCall(req).execute().use { it.code to it.body?.string().orEmpty().take(800) }
        } catch (_: Throwable) { null }
        val ua = "Mozilla/5.0 (Linux; Android 14)"
        val json = "application/json".toMediaTypeOrNull()
        val res = arrayOfNulls<Pair<Int, String>>(3)
        val reqs = listOf(
            okhttp3.Request.Builder().url("https://api.openai.com/v1/models")
                .header("User-Agent", ua).build(),
            okhttp3.Request.Builder().url("https://api.anthropic.com/v1/messages")
                .header("User-Agent", ua).header("anthropic-version", "2023-06-01")
                .post("{}".toRequestBody(json)).build(),
            okhttp3.Request.Builder().url("https://chatgpt.com/cdn-cgi/trace")
                .header("User-Agent", ua).build()
        )
        var gcc: String? = null
        val jobs = reqs.mapIndexed { i, r -> Thread { res[i] = call(r) }.apply { isDaemon = true; start() } } +
            Thread { gcc = geminiNow() }.apply { isDaemon = true; start() }
        jobs.forEach { it.join(16_000) }
        val openai = res[0]?.let { (code, body) -> when {
            code == 401 -> true
            code == 403 && body.contains("unsupported_country") -> false
            else -> null } }
        val anthropic = res[1]?.let { (code, body) -> when {
            code == 401 -> true
            code == 403 && (body.contains("not allowed") || body.contains("forbidden")) -> false
            else -> null } }
        val loc = res[2]?.second?.let { Regex("(?m)^loc=(\\w+)").find(it)?.groupValues?.get(1) }.orEmpty()
        val g = gcc
        return AiAccess(openai, anthropic, loc, gemini = g?.let { it !in GOOGLE_BLOCKED }, gcc = g.orEmpty())
    }

    data class Where(val ip: String, val country: String, val city: String, val isp: String) {
        fun short(): String = when {
            country.isEmpty() -> ip
            city.isEmpty() -> country
            else -> "$country, $city"
        }
    }

    // Спрашиваем у нескольких служб по очереди: одна может лежать или быть
    // заблокированной, и делать по ней вывод о туннеле нельзя.
    // Только HTTPS: cleartext http://ip-api.com запрещён network_security_config.xml.
    private val ASK = listOf(
        "https://ipwho.is/",
        "https://ifconfig.co/json"
    )

    fun where(viaTunnel: Boolean): Where? {
        val http = if (viaTunnel) through() else direct()
        for (url in ASK) {
            try {
                val req = okhttp3.Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13)").build()
                val body = http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use ""
                    r.body?.string().orEmpty()
                }
                if (body.isBlank()) continue
                val o = org.json.JSONObject(body)
                val ip = o.optString("query", o.optString("ip"))
                if (ip.isEmpty()) continue
                val connIsp = o.optJSONObject("connection")?.optString("isp").orEmpty()
                return Where(
                    ip = ip,
                    country = o.optString("country", o.optString("country_name")),
                    city = o.optString("city"),
                    isp = o.optString("isp").ifEmpty { connIsp }
                        .ifEmpty { o.optString("asn_org").ifEmpty { o.optString("org") } }
                )
            } catch (_: Throwable) { /* пробуем следующую */ }
        }
        return null
    }
}
