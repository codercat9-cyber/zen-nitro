package com.zen.blaster.core

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody

// ============================================================================
//  Порт управляющего интерфейса ядра (clash_api).
//
//  Через него мы спрашиваем у sing-box задержку до сервера и число соединений.
//  Порт был зашит намертво — 9095, — и это порождало драку на каждой смене
//  сервера: старое ядро ещё держит сокет, новое уже поднимается и падает с
//  «address already in use». Ядро при этом живёт, но своего API не имеет, и
//  проверка канала уходит к остаткам прежнего экземпляра.
//
//  Лечить ожиданием бесполезно: Go-рантайм отпускает сокет когда сочтёт
//  нужным, иногда через несколько секунд, и всё это время человек смотрит на
//  крутящееся кольцо. Поэтому порт больше не один на всех — каждый подъём
//  берёт свободный. Драться становится не за что.
// ============================================================================
object ClashApi {

    // С какого номера начинаем искать. 9095 оставлен первым, чтобы в обычной
    // жизни (одно ядро, порт свободен) ничего не менялось.
    private const val FIRST = 9095
    private const val LAST = 9115

    @Volatile
    var port: Int = FIRST
        private set

    val base: String get() = "http://127.0.0.1:$port"

    // ПАРОЛЬ НА УПРАВЛЯЮЩИЙ ПОРТ — новый на каждый подъём.
    //
    // Без него любое приложение на телефоне могло спросить наше ядро о
    // соединениях и гонять через него запросы («/proxies/proxy/delay» — это
    // готовый запрос через туннель). Так приложения со встроенной аналитикой
    // и вычисляют VPN: стучатся по 127.0.0.1 в известные порты клиентов.
    @Volatile var secret: String = ""
        private set

    fun token(n: Int = 24): String {
        val abc = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val r = java.security.SecureRandom()
        return (1..n).map { abc[r.nextInt(abc.length)] }.joinToString("")
    }

    // Запрос к управляющему порту — сразу с паролем.
    fun req(path: String): okhttp3.Request.Builder =
        okhttp3.Request.Builder().url(base + path).also {
            if (secret.isNotEmpty()) it.header("Authorization", "Bearer $secret")
        }

    private val http by lazy {
        okhttp3.OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
            .connectTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(3, java.util.concurrent.TimeUnit.SECONDS).build()
    }

    // Режим ядра (clash_mode) на лету: правила с этим условием включаются без
    // переподключения (Google через IPv6 — ConfigBuilder.GOOGLE6_MODE). Режим
    // ядро помнит в cache_file между подъёмами — поэтому служба ставит его
    // после КАЖДОГО подъёма, а не только при смене.
    fun setMode(mode: String): Boolean = try {
        val body = org.json.JSONObject().put("mode", mode).toString()
            .toRequestBody("application/json".toMediaTypeOrNull())
        http.newCall(req("/configs").patch(body).build()).execute().use { it.isSuccessful }
    } catch (_: Throwable) { false }

    fun mode(): String = try {
        http.newCall(req("/configs").build()).execute().use { r ->
            org.json.JSONObject(r.body?.string().orEmpty()).optString("mode")
        }
    } catch (_: Throwable) { "" }

    // Закрыть соединения, чьё имя (host или подсмотренное) подходит под
    // суффиксы: приложение тут же переоткроет их — уже по новым правилам.
    fun closeMatching(suffixes: List<String>): Int = try {
        val conns = http.newCall(req("/connections").build()).execute().use { r ->
            org.json.JSONObject(r.body?.string().orEmpty()).optJSONArray("connections")
        }
        var n = 0
        for (i in 0 until (conns?.length() ?: 0)) {
            val c = conns!!.optJSONObject(i) ?: continue
            val host = c.optJSONObject("metadata")?.optString("host").orEmpty().lowercase().trimEnd('.')
            if (host.isEmpty() || !matchesSuffix(host, suffixes)) continue
            val id = c.optString("id")
            if (id.isEmpty()) continue
            if (http.newCall(req("/connections/$id").delete().build()).execute().use { it.isSuccessful }) n++
        }
        n
    } catch (_: Throwable) { 0 }

    // Закрыть одно соединение по id (Турбо: пинок немого).
    fun close(id: String): Boolean = try {
        http.newCall(req("/connections/$id").delete().build()).execute().use { it.isSuccessful }
    } catch (_: Throwable) { false }

    // Как domain_suffix у sing-box: «google.com» — сам домен и всё под ним.
    fun matchesSuffix(host: String, suffixes: List<String>): Boolean =
        suffixes.any { s -> val t = s.trimStart('.'); host == t || host.endsWith(".$t") }

    // Занять свободный порт под новый экземпляр ядра.
    //
    // Проверяем именно попыткой встать на него: держит ли его прошлое ядро,
    // чужое приложение или система — нам всё равно, важен сам факт занятости.
    fun claim(): Int {
        secret = token()
        for (p in FIRST..LAST) {
            if (free(p)) { port = p; return p }
        }
        // Все двадцать заняты — берём первый и надеемся, что освободится.
        // Это заведомо ненормальная ситуация, но молча падать здесь нельзя.
        port = FIRST
        return FIRST
    }

    // Свободен ли порт.
    //
    // reuse решает, что считать занятостью.
    //   false — строго: не занят никем и не остыл после прошлого хозяина.
    //           Так выбираем СВОЙ порт: взяли — значит наш.
    //   true  — по делу: слушает ли кто-то прямо сейчас. Закрытый сокет
    //           висит в TIME_WAIT около минуты, и строгая проверка всё это
    //           время врёт «занято». Так мы и теряли по три секунды на каждом
    //           подключении через Xray, ожидая порт, который на деле давно
    //           свободен: ядро-то встаёт поверх TIME_WAIT без вопросов.
    fun free(p: Int, reuse: Boolean = false): Boolean = try {
        java.net.ServerSocket().use {
            it.reuseAddress = reuse
            it.bind(java.net.InetSocketAddress("127.0.0.1", p))
        }
        true
    } catch (_: Throwable) {
        false
    }

    // Подставить занятый порт в готовый конфиг ядра.
    //
    // Конфиг собирается заранее (и сохраняется для переподключений), поэтому
    // номер в нём может устареть. Правим непосредственно перед стартом.
    fun retarget(config: String): String = try {
        val root = org.json.JSONObject(config)
        var changed = false
        val api = root.optJSONObject("experimental")?.optJSONObject("clash_api")
        if (api != null) {
            api.put("external_controller", "127.0.0.1:$port")
            if (secret.isNotEmpty()) api.put("secret", secret)
            changed = true
        }
        // И служебный вход тоже.
        //
        // Здесь была ровно та же дыра, из-за которой мы городили выбор
        // свободного порта: LocalProbe честно занимал свободный номер, а в
        // сохранённом конфиге оставался прежний — и ядро падало насмерть с
        // «listen tcp 127.0.0.1:2081: bind: address already in use», унося с
        // собой весь туннель. За один день это уронило три подъёма.
        // Выход на щит: у него порт тоже плавающий.
        val outs = root.optJSONArray("outbounds")
        if (outs != null) for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            if (o.optString("tag") == "dpi-socks") {
                o.put("server_port", ByeDpi.port)
                if (o.optString("server") == "127.0.0.1") o.put("inet4_bind_address", "127.0.0.1")
                changed = true
            }
            // Ход к Xray: его SOCKS теперь на случайном порту и с паролем
            // (см. XrayEngine.claim) — подставляем те, что выпали сейчас.
            // При гонке ядер ход к Xray — «proxy-x», а «proxy» — селектор.
            // inet4_bind_address = 127.0.0.1 не даёт sing-box привязывать
            // loopback-сокет к сотовому интерфейсу rmnet_dataN при auto_detect_interface.
            if (o.optString("tag") in setOf("proxy", ConfigBuilder.RACE_XRAY) && o.optString("type") == "socks" &&
                o.optString("server") == "127.0.0.1") {
                o.put("server_port", XrayEngine.port)
                o.put("inet4_bind_address", "127.0.0.1")
                if (XrayEngine.user.isNotEmpty())
                    o.put("username", XrayEngine.user).put("password", XrayEngine.pass)
                changed = true
            }
        }
        val ins = root.optJSONArray("inbounds")
        if (ins != null) for (i in 0 until ins.length()) {
            val o = ins.optJSONObject(i) ?: continue
            if (o.optString("tag") == "probe-in") {
                o.put("listen_port", LocalProbe.port)
                // Служебный вход ведёт ПРЯМО В ТУННЕЛЬ. Без пароля им мог
                // пользоваться кто угодно на телефоне — в том числе
                // приложения, пущенные мимо туннеля, — и узнать адрес нашего
                // сервера. Пароль новый на каждый подъём.
                if (LocalProbe.user.isNotEmpty())
                    o.put("users", org.json.JSONArray().put(org.json.JSONObject()
                        .put("username", LocalProbe.user).put("password", LocalProbe.pass)))
                changed = true
            }
        }
        if (changed) root.toString() else config
    } catch (_: Throwable) {
        config
    }
}
