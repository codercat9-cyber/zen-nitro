package com.zen.blaster.core

import org.json.JSONObject

// ============================================================================
//  ЛИМИТЫ ПОДПИСОК — сколько гигабайт осталось и до какого числа работает,
//  19.11.2026.
//
//  Панели (Marzban, Remnawave, 3x-ui…) отдают это в заголовке ответа
//  подписки: «subscription-userinfo: upload=…; download=…; total=…;
//  expire=…» (байты и unix-время; 0 — без предела). Раньше Zen писал это
//  одной строкой «📊» в журнал. Теперь — по каждой подписке, с сохранением, и
//  маленькими цифрами там, где человек выбирает ноду.
// ============================================================================
object Quotas {

    data class Quota(val used: Long, val total: Long, val expire: Long, val at: Long) {
        val left get() = if (total > 0) (total - used).coerceAtLeast(0) else -1L
        fun daysLeft(now: Long = System.currentTimeMillis()): Int =
            if (expire <= 0) -1 else ((expire.coerceAtMost(Long.MAX_VALUE / 1000L) * 1000L - now) / 86_400_000L).toInt()
    }

    fun parse(raw: String?): Quota? {
        if (raw.isNullOrBlank()) return null
        val p = raw.split(';').mapNotNull {
            val kv = it.trim().split('='); if (kv.size == 2) kv[0].trim().lowercase() to kv[1].trim() else null
        }.toMap()
        val up = (p["upload"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        val down = (p["download"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        val used = if (Long.MAX_VALUE - up < down) Long.MAX_VALUE else up + down
        val total = (p["total"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        val exp = (p["expire"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        if (total <= 0 && exp <= 0 && used <= 0) return null
        return Quota(used, total, exp, System.currentTimeMillis())
    }

    // Новые счётчики — поверх сохранённых (по адресу подписки).
    fun merge(p: Prefs, fresh: Map<String, Quota>) {
        if (fresh.isEmpty()) return
        val o = try { JSONObject(p.subQuotas) } catch (_: Throwable) { JSONObject() }
        for ((url, q) in fresh) o.put(url, org.json.JSONArray().put(q.used).put(q.total).put(q.expire).put(q.at))
        p.subQuotas = o.toString()
    }

    fun all(p: Prefs): Map<String, Quota> = try {
        val o = JSONObject(p.subQuotas)
        o.keys().asSequence().associateWith { k ->
            val a = o.getJSONArray(k); Quota(a.optLong(0), a.optLong(1), a.optLong(2), a.optLong(3)) }
    } catch (_: Throwable) { emptyMap() }

    // Счётчик для подписки по её имени в списке нод (Node.sub).
    fun forSub(p: Prefs, subName: String): Quota? {
        val url = p.subscriptions().firstOrNull { it.name == subName }?.url ?: return null
        return all(p)[url]
    }

    private fun gb(b: Long): String {
        val g = b / 1073741824.0
        return if (g >= 100) "%.0f".format(g) else if (g >= 10) "%.1f".format(g).replace('.', ',')
               else "%.2f".format(g).replace('.', ',')
    }

    // Маленькие цифры: «💾 37,6 из 50 ГБ · 📅 ещё 34 дн.». Пусто — нечего показать.
    fun text(q: Quota): String {
        val out = mutableListOf<String>()
        if (q.total > 0) out += "💾 ${gb(q.left)} из ${gb(q.total)} ГБ"
        else if (q.used > 0) out += "💾 потрачено ${gb(q.used)} ГБ · без предела"
        val d = q.daysLeft()
        if (q.expire > 0) out += when {
            d < 0 -> "📅 срок истёк"
            d == 0 -> "📅 кончается сегодня"
            else -> "📅 ещё $d дн. (до " + java.text.SimpleDateFormat("dd.MM", java.util.Locale.US)
                .format(java.util.Date(q.expire * 1000)) + ")"
        }
        return out.joinToString(" · ")
    }

    // 0 — всё хорошо, 1 — скоро кончится (меньше 10 % или 3 дней), 2 — кончилось.
    fun level(q: Quota): Int {
        val d = q.daysLeft()
        if ((q.total > 0 && q.left <= 0) || (q.expire > 0 && q.expire * 1000 < System.currentTimeMillis())) return 2
        if ((q.total > 0 && q.left < q.total / 10) || (q.expire > 0 && d < 3)) return 1
        return 0
    }
}
