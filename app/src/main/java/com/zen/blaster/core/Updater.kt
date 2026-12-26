package com.zen.blaster.core

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

// ============================================================================
//  Обновления — как в HAPP: приложение САМО ничего не ставит.
//
//  Оно только ходит за списком версий и, если снаружи лежит что-то новее,
//  зажигает кнопку. Дальше решает человек. Молчаливой подмены нет и не будет:
//  антицензурный клиент, который сам себе перезаписывает код, — это готовый
//  канал для подмены сборки, и доверять ему нельзя даже своему.
//
//  Что реально обновляемо:
//    • САМО ПРИЛОЖЕНИЕ — APK ставится поверх, ключ подписи тот же.
//    • ГЕО-ПРАВИЛА (.srs) — обычные файлы данных, тянутся отдельно и дёшево.
//    • ЯДРА Xray и sing-box — НЕТ. Это нативные библиотеки внутри APK, и
//      Android не даёт исполнять код, скачанный после установки. Ядра
//      приезжают только вместе с приложением — это ограничение системы,
//      а не лень.
// ============================================================================
object Updater {

    // Что лежит снаружи.
    data class Release(
        val code: Int,          // versionCode новой сборки
        val name: String,       // versionName, для показа человеку
        val notes: String,      // что нового, одной строкой
        val url: String,        // APK под АРХИТЕКТУРУ этого телефона
        val size: Long,         // байт, 0 — если в манифесте не указано
        val sha256: String = "" // опциональный SHA-256 из update.json
    )

    private fun isSafeHttps(u: String): Boolean = try {
        val uri = java.net.URI(u.trim())
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    } catch (_: Throwable) { false }

    private fun sha256Hex(file: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    // Представляемся во ВСЕХ запросах канала, не только в проверке версии.
    //
    // На сервере мессенджера стоит фильтр, который отбивает запросы без
    // имени и с именами сканеров (curl, wget, python-requests). Безымянный
    // клиент однажды попадёт под ту же гребёнку — а заодно по имени видно
    // в журнале сервера, кто тянет сборки.
    private val UA = "ZenNitro"

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder().header("User-Agent", UA).build()
            )
        }
        .build()

    // «Напрямую» — это через ФИЗИЧЕСКУЮ сеть, мимо туннеля. Обычный клиент
    // при поднятом VPN ходит В туннель (в режиме sing-box приложение из него
    // не исключено). 31.10.2026, Realme: туннель был мёртв (938 возвратов по
    // испорченному конфигу), и обновление не получило ни байта; с выключенным
    // VPN то же самое скачалось за 9 секунд. Привязываем и сокеты, и DNS к
    // физической сети — как пинг и проверка линии.
    private fun direct(): OkHttpClient {
        Resolver.physical() ?: return http
        return http.newBuilder()
            .socketFactory(Bypass.factory)
            .dns(Bypass.dns)
            .build()
    }

    // 10.11.2026: было 22 ч — после выкладки кнопка «Доступно обновление»
    // появлялась у людей через сутки, и они лезли за ним в настройки.
    private const val PERIOD_MS = 3L * 60 * 60 * 1000

    fun myCode(ctx: Context): Int = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode.toInt()
        else @Suppress("DEPRECATION") pi.versionCode
    } catch (_: Throwable) { com.zen.blaster.BuildConfig.VERSION_CODE }

    @Suppress("DEPRECATION")
    private fun fingerprint(ctx: Context): String? = runCatching {
        val pm = ctx.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners
        } else pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_SIGNATURES).signatures
        val cert = signatures?.singleOrNull() ?: return@runCatching null
        java.security.MessageDigest.getInstance("SHA-256").digest(cert.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }.getOrNull()

    fun incompatible(ctx: Context, source: String): Boolean =
        UpdatePolicy.incompatible(source, fingerprint(ctx))

    fun myName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (_: Throwable) { "?" }

    // Последнее, что мы знаем о новой версии, — без похода в сеть.
    // Нужно при запуске: кнопка должна быть на месте сразу, а не через
    // секунды ожидания ответа сервера.
    fun cached(ctx: Context): Release? {
        val p = Prefs(ctx)
        if (p.updateUrl.isBlank() || !isSafeHttps(p.updUrl) || !UpdatePolicy.offer(myCode(ctx), p.updCode, p.updUrl,
                incompatible(ctx, p.updateUrl))) {
            if (p.updCode != 0) p.forgetUpdate()
            return null
        }
        val sha = ctx.getSharedPreferences("zen", Context.MODE_PRIVATE).getString("updSha256", "").orEmpty()
        return Release(p.updCode, p.updName, p.updNotes, p.updUrl, p.updSize, sha)
    }

    // Возвращает null, если обновления нет ИЛИ проверять ещё рано.
    // force = true — человек нажал «обновить» руками, идём в сеть сразу.
    suspend fun check(ctx: Context, force: Boolean = false): Release? = withContext(Dispatchers.IO) {
        val p = Prefs(ctx)
        val src = p.updateUrl.trim()
        if (src.isEmpty()) return@withContext null

        val now = System.currentTimeMillis()
        // Раз в три часа, пока нет активного предложения.
        //
        // Если предложение уже висит, переспрашиваем при каждом запуске.
        // Невыполненное обещание надо перепроверять: сборку могли отозвать,
        // манифест поправить, а человек тем временем уже поставил новую
        // версию другим путём — и кнопка «Доступно обновление» осталась бы
        // висеть сутки, ведя в никуда. Один запрос на запуск того стоит.
        if (!force && cached(ctx) == null && now - p.updCheckedAt < PERIOD_MS)
            return@withContext null

        var httpCode = 0
        // Напрямую, не вышло — через туннель (как и само скачивание ниже):
        // с части мобильных сетей наш сервер напрямую недоступен (10.11,
        // Билайн), и о новой версии человек не узнавал вовсе.
        val ways = buildList {
            add(direct())
            if (com.zen.blaster.vpn.ZenVpnService.running) add(LocalProbe.through().newBuilder()
                .addInterceptor { ch -> ch.proceed(ch.request().newBuilder().header("User-Agent", UA).build()) }
                .build())
        }
        var body = ""
        for (c in ways) {
            body = try {
                c.newCall(Request.Builder().url(src).build())
                    .execute().use { r ->
                        httpCode = r.code
                        if (r.isSuccessful) r.body?.string().orEmpty() else ""
                    }
            } catch (_: Exception) { "" }
            if (body.isNotBlank() || httpCode in 400..499) break
        }

        if (body.isBlank()) {
            // Разделяем «не смог спросить» и «спросил, ответили что нечего».
            //
            // 4xx — по этому адресу канала обновлений нет (снесли файл, сменили
            // адрес, закрыли доступ). Прошлое предложение забываем, иначе
            // кнопка «Доступно обновление» висела бы вечно и вела в никуда.
            //
            // Обрыв связи (код 0) или 5xx — сервер жив или просто не отвечает
            // сейчас. Знание сохраняем: сеть у нас лежит регулярно, и терять
            // из-за этого готовое обновление незачем.
            if (httpCode in 400..499) { p.updCheckedAt = now; p.forgetUpdate(); return@withContext null }
            return@withContext cached(ctx)
        }

        p.updCheckedAt = now
        val o = try { JSONObject(body) } catch (_: Exception) { return@withContext cached(ctx) }

        // Гео-правила живут своей жизнью: их можно обновить прямо сейчас,
        // молча и без спроса — это просто списки доменов, не код.
        try { syncGeo(ctx, o.optJSONObject("geo")) } catch (_: Throwable) {}

        val code = o.optInt("versionCode", 0)
        val url = pickApk(o.optJSONObject("apk"))
        if (p.updateUrl.trim() != src) return@withContext cached(ctx)
        if (!isSafeHttps(url) || !UpdatePolicy.offer(myCode(ctx), code, url, incompatible(ctx, src))) {
            // Свежее некуда — стираем прошлое предложение, иначе кнопка
            // «Доступно обновление» останется висеть после установки.
            p.forgetUpdate()
            return@withContext null
        }

        val sha = o.optString("sha256", "").trim().lowercase()
        p.updCode = code
        p.updName = o.optString("versionName", "")
        p.updNotes = o.optString("notes", "")
        p.updUrl = url
        p.updSize = o.optLong("size", 0L)
        if (sha.length == 64) {
            ctx.getSharedPreferences("zen", Context.MODE_PRIVATE).edit().putString("updSha256", sha).apply()
        } else {
            ctx.getSharedPreferences("zen", Context.MODE_PRIVATE).edit().remove("updSha256").apply()
        }
        cached(ctx)
    }

    // APK собираются на каждую архитектуру отдельно (иначе три ядра мёртвым
    // грузом). Берём тот, что подходит ИМЕННО этому телефону, а universal —
    // только как последнее средство.
    // Стелс-сборка (другое имя пакета) берёт ТОЛЬКО свои ключи «<abi>-stealth»: обычный
    // APK встал бы ей вторым приложением com.zen.nitro, а не обновлением. Сервер
    // отдаёт любые ключи набора apk, обычные клиенты ищут точное имя ABI — «-stealth»
    // им не мешает.
    private fun pickApk(apk: JSONObject?): String {
        if (apk == null) return ""
        val sfx = if (com.zen.blaster.BuildConfig.STEALTH) "-stealth" else ""
        for (abi in Build.SUPPORTED_ABIS) {
            val u = apk.optString(abi + sfx, "")
            if (u.isNotEmpty()) return u
        }
        return apk.optString("universal$sfx", "")
    }

    // ------------------------------------------------------------ гео-правила
    //
    // Файлы .srs читает само ядро с диска, поэтому подменить их можно на
    // живую — достаточно положить новые рядом. Пишем через .tmp и только
    // потом переименовываем: оборванная закачка не должна оставить ядру
    // обрубок вместо списка доменов.
    private fun syncGeo(ctx: Context, geo: JSONObject?) {
        if (geo == null) return
        val p = Prefs(ctx)
        val ver = geo.optInt("version", 0)
        if (ver <= p.geoVersion) return
        val files = geo.optJSONObject("files") ?: return
        val dir = File(ctx.filesDir, "geo").apply { mkdirs() }
        var ok = 0
        val it = files.keys()
        while (it.hasNext()) {
            val name = it.next()
            // Имя приходит снаружи — в каталог выше по дереву оно не уедет.
            if (name.contains('/') || name.contains('\\') || name.contains("..")) continue
            val entry = files.opt(name)
            val url = when (entry) {
                is JSONObject -> entry.optString("url", "")
                is String -> entry
                else -> ""
            }
            val wantSha = (entry as? JSONObject)?.optString("sha256", "").orEmpty().lowercase()
            if (url.isEmpty() || !isSafeHttps(url)) continue
            val tmp = File(dir, "$name.tmp")
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val bytes = r.body?.bytes() ?: return@use
                    if (bytes.size < 100 || bytes.size > 32 * 1024 * 1024) return@use
                    tmp.writeBytes(bytes)
                    if (wantSha.length == 64 && sha256Hex(tmp) != wantSha) return@use
                    if (tmp.renameTo(File(dir, name))) ok++
                }
            } catch (_: Exception) {} finally { tmp.delete() }
        }
        if (ok > 0) p.geoVersion = ver
    }

    // ---------------------------------------------------------------- закачка
    //
    // Кладём во «внешние файлы приложения»: оттуда установщик системы может
    // прочитать файл по FileProvider, а при удалении приложения он уберётся
    // сам, не оставляя 25 МБ мусора в памяти телефона.
    fun apkFile(ctx: Context): File =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "update/ZenNitro-update.apk")

    // onProgress(0..100); -1 — размер неизвестен, показываем просто «качаю».
    // СКАЧАТЬ ОБНОВЛЕНИЕ — через туннель, с докачкой, с причиной в журнале.
    //
    //  31.10.2026 человек не смог скачать 3.7, а сервер в это время отдавал
    //  её целиком (проверено с телефона снаружи). Три слабости было у нас:
    //   • качали МИМО своего туннеля (приложение из него исключено) — где
    //     оператор режет путь до нашего сервера, обновление не шло даже при
    //     работающем VPN. Теперь при поднятом туннеле — сначала через него
    //     (локальный вход ядра, LocalProbe), потом напрямую;
    //   • обрыв на 80 % — всё сначала. Сервер умеет Range (206), так что
    //     докачиваем с места обрыва, до пяти попыток на путь;
    //   • причина нигде не оставалась — теперь каждая неудача в журнале.
    suspend fun download(ctx: Context, rel: Release, onProgress: (Int) -> Unit): File? =
        withContext(Dispatchers.IO) {
            if (!isSafeHttps(rel.url)) {
                Blackbox.note("❌ обновление ${rel.name}: небезопасный URL (нужен https://)")
                return@withContext null
            }
            val out = apkFile(ctx)
            out.parentFile?.mkdirs()
            val tmp = File(out.parentFile, out.name + ".part")
            val meta = File(out.parentFile, out.name + ".url")
            if (runCatching { meta.readText() }.getOrNull() != rel.url || (rel.size > 0 && tmp.length() > rel.size)) {
                tmp.delete()
                runCatching { meta.writeText(rel.url) }
            }
            var total = rel.size
            var lastErr = ""
            // Сначала напрямую по физической сети — так быстрее всего и не
            // зависит от того, жив ли туннель. Не вышло, а туннель поднят —
            // через него: там, где оператор режет путь до нашего сервера.
            val paths = buildList {
                add(Triple("напрямую", direct(), 3))
                if (com.zen.blaster.vpn.ZenVpnService.running) add(Triple("через туннель",
                    LocalProbe.through().newBuilder()
                        .readTimeout(30, TimeUnit.SECONDS)
                        .addInterceptor { ch -> ch.proceed(ch.request().newBuilder().header("User-Agent", UA).build()) }
                        .build(), 2))
            }
            for ((how, client, tries) in paths) {
                for (attempt in 1..tries) {
                    val have = tmp.length()
                    try {
                        val rb = Request.Builder().url(rel.url)
                        if (have > 0) rb.header("Range", "bytes=$have-")
                        var restartNeeded = false
                        client.newCall(rb.build()).execute().use { r ->
                            if (r.code == 416) {
                                if (total > 0 && have == total) return@use
                                tmp.delete()
                                restartNeeded = true
                                lastErr = "HTTP 416 с неполным .part — начинаю заново"
                                return@use
                            }
                            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                            val append = have > 0 && r.code == 206
                            val body = r.body ?: throw java.io.IOException("пустой ответ")
                            val len = body.contentLength()
                            if (len > 0) total = (if (append) have else 0L) + len
                            var lastPct = -1
                            java.io.FileOutputStream(tmp, append).use { o ->
                                body.byteStream().use { i ->
                                    val buf = ByteArray(64 * 1024)
                                    var done = if (append) have else 0L
                                    while (true) {
                                        val n = i.read(buf)
                                        if (n < 0) break
                                        o.write(buf, 0, n); done += n
                                        if (total > 0) {
                                            val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
                                            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                                        } else onProgress(-1)
                                    }
                                }
                            }
                        }
                        if (!restartNeeded && tmp.length() > 0 && (total <= 0 || tmp.length() == total)) {
                            if (rel.sha256.length == 64 && sha256Hex(tmp) != rel.sha256) {
                                tmp.delete()
                                lastErr = "SHA-256 обновления не совпал"
                                Blackbox.note("❌ обновление ${rel.name}: $lastErr")
                                return@withContext null
                            }
                            out.delete()
                            if (!tmp.renameTo(out)) { lastErr = "не удалось сохранить файл"; break }
                            meta.delete()
                            Blackbox.note("⬇️ обновление ${rel.name} скачано $how" +
                                (if (attempt > 1 || have > 0) " (с докачкой)" else ""))
                            return@withContext out
                        }
                        if (!restartNeeded) lastErr = "оборвалось на ${tmp.length() / 1024} из ${total / 1024} КБ"
                    } catch (e: Exception) {
                        lastErr = "${e.javaClass.simpleName}: ${e.message}" +
                            (if (tmp.length() > 0) " · есть ${tmp.length() / 1024} КБ" else "")
                    }
                    Blackbox.note("⬇️ обновление $how, попытка $attempt: $lastErr")
                    kotlinx.coroutines.delay(1500)
                }
            }
            Blackbox.note("❌ обновление ${rel.name} не скачалось: $lastErr")
            tmp.delete()
            meta.delete()
            null
        }
}
