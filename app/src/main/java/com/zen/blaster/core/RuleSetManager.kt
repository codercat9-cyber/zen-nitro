package com.zen.blaster.core

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

// ============================================================================
//  Атомарное обновление бинарных rule-set (.srs) с проверкой и откатом.
//  При ошибке или битом файле прежняя база (или встроенная из assets) остаётся нетронутой.
// ============================================================================
object RuleSetManager {

    data class Result(val ok: Boolean, val bytes: Long = 0, val error: String = "")

    private const val MIN_SRS_BYTES = 128L
    private const val MAX_SRS_BYTES = 32L * 1024L * 1024L

    private val defaultClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    fun isLikelyBinarySrs(bytes: ByteArray): Boolean {
        if (bytes.size < MIN_SRS_BYTES) return false
        val head = String(bytes, 0, minOf(bytes.size, 32), Charsets.UTF_8).trimStart()
        // Отсекаем HTML-страницы ошибок, JSON API-лимитов и пустые заглушки.
        if (head.startsWith("<") || head.startsWith("{") || head.startsWith("[")) return false
        return true
    }

    fun download(
        url: String,
        target: File,
        client: OkHttpClient = defaultClient,
    ): Result {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return Result(false, error = "Недопустимая схема URL")
        }
        val parent = target.parentFile ?: return Result(false, error = "Нет каталога назначения")
        parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        return try {
            val req = Request.Builder().url(url).header("Accept", "application/octet-stream").build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return Result(false, error = "HTTP ${r.code}")
                val cl = r.header("Content-Length")?.toLongOrNull() ?: -1L
                if (cl > MAX_SRS_BYTES) return Result(false, error = "Файл превышает 32 МБ")
                val body = r.body?.bytes() ?: return Result(false, error = "Пустой ответ")
                if (body.size > MAX_SRS_BYTES) return Result(false, error = "Файл превышает 32 МБ")
                if (!isLikelyBinarySrs(body)) return Result(false, error = "Ответ не похож на бинарный .srs")
                tmp.writeBytes(body)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(body)
                    tmp.delete()
                }
                Result(true, bytes = body.size.toLong())
            }
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            Result(false, error = t.message ?: t.javaClass.simpleName)
        }
    }
}
