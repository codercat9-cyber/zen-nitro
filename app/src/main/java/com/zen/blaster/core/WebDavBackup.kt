package com.zen.blaster.core

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

// ============================================================================
//  WebDAV-клиент поверх OkHttp (без лишних зависимостей).
//  Инварианты безопасности (как в Throne WebDavBackup.cpp):
//   • followRedirects = false: при редиректе на другой origin Basic Auth
//     никогда не пересылается;
//   • строгие лимиты размера (32 МБ) и таймаутов;
//   • пароли не попадают в логи и ошибки.
// ============================================================================
class WebDavBackup(
    serverUrl: String,
    private val folder: String = "ZenNitro",
    user: String = "",
    password: String = "",
    baseClient: OkHttpClient = defaultClient,
) {
    data class Response(val code: Int, val body: ByteArray = ByteArray(0), val etag: String = "", val error: String = "") {
        val ok: Boolean get() = code in 200..299 && error.isEmpty()
    }

    private val baseUrl: HttpUrl = parseBase(serverUrl)
    private val authHeader: String? = if (user.isNotEmpty() || password.isNotEmpty()) Credentials.basic(user, password) else null
    private val client: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    fun folderUrl(): HttpUrl {
        val b = baseUrl.newBuilder()
        folder.split('/').filter { it.isNotBlank() }.forEach { b.addPathSegment(it) }
        return b.addPathSegment("").build()
    }

    fun fileUrl(name: String): HttpUrl = folderUrl().newBuilder().addPathSegment(name).build()

    fun ensureFolder(): Response {
        var cur = baseUrl.newBuilder()
        for (seg in folder.split('/').filter { it.isNotBlank() }) {
            cur.addPathSegment(seg)
            val url = cur.addPathSegment("").build()
            val r = send("MKCOL", url, ByteArray(0), "text/plain")
            // 201 Created, 405 Method Not Allowed (уже существует), 301/409 обрабатываются на проверке.
            if (r.code !in setOf(200, 201, 204, 405) || r.error.isNotEmpty()) return r
            cur = url.newBuilder()
        }
        return Response(204)
    }

    fun upload(name: String, data: ByteArray, ifMatchEtag: String = ""): Response {
        require(BackupCrypto.isEncrypted(data)) { "Для WebDAV требуется зашифрованная копия" }
        require(data.size <= MAX_BYTES) { "Копия превышает 32 МБ" }
        val headers = if (ifMatchEtag.isNotEmpty()) mapOf("If-Match" to ifMatchEtag) else emptyMap()
        return send("PUT", fileUrl(name), data, "application/octet-stream", headers)
    }

    fun download(name: String): Response = send("GET", fileUrl(name), null, null)

    fun propfind(): Response {
        val xml = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getcontentlength/><d:getetag/></d:prop></d:propfind>"""
        return send("PROPFIND", folderUrl(), xml.toByteArray(Charsets.UTF_8), "application/xml", mapOf("Depth" to "1"))
    }

    private fun send(
        method: String,
        initialUrl: HttpUrl,
        body: ByteArray?,
        contentType: String?,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Response {
        var url = initialUrl
        repeat(MAX_REDIRECTS + 1) {
            val rb = Request.Builder().url(url).header("User-Agent", "ZenNitro/${com.zen.blaster.BuildConfig.VERSION_NAME}")
            if (authHeader != null) rb.header("Authorization", authHeader)
            extraHeaders.forEach { (k, v) -> rb.header(k, v) }
            val reqBody = if (body != null && contentType != null) body.toRequestBody(contentType.toMediaType()) else null
            rb.method(method, if (method == "GET") null else (reqBody ?: ByteArray(0).toRequestBody(null)))
            try {
                client.newCall(rb.build()).execute().use { r ->
                    if (r.code in setOf(301, 302, 303, 307, 308)) {
                        val loc = r.header("Location") ?: return Response(r.code, error = "Редирект без Location")
                        val next = url.resolve(loc) ?: return Response(r.code, error = "Некорректный Location")
                        if (!sameOrigin(url, next)) return Response(r.code, error = "Перенаправление на другой сервер запрещено")
                        url = next
                        return@use
                    }
                    val cl = r.header("Content-Length")?.toLongOrNull() ?: -1L
                    if (cl > MAX_BYTES) return Response(r.code, error = "Ответ превышает 32 МБ")
                    val source = r.body?.source()
                    if (source != null && source.request(MAX_BYTES + 1L))
                        return Response(r.code, error = "Ответ превышает 32 МБ")
                    val bytes = source?.readByteArray() ?: ByteArray(0)
                    return Response(r.code, bytes, r.header("ETag").orEmpty())
                }
            } catch (t: Throwable) {
                return Response(0, error = t.message ?: t.javaClass.simpleName)
            }
        }
        return Response(0, error = "Слишком много редиректов")
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val MAX_BYTES = 32 * 1024 * 1024

        private val defaultClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        internal fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
            a.scheme.equals(b.scheme, ignoreCase = true) &&
                a.host.equals(b.host, ignoreCase = true) &&
                a.port == b.port

        private fun parseBase(raw: String): HttpUrl {
            val u = raw.trim().toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Некорректный URL WebDAV")
            require(u.scheme == "https") { "WebDAV требует https://" }
            return u.newBuilder().username("").password("").query(null).fragment(null).build()
        }
    }
}
