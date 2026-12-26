package com.zen.blaster.core

import com.zen.blaster.model.AwgProfile
import java.security.SecureRandom
import java.util.Base64

// ============================================================================
//  Валидация параметров AmneziaWG 1.0–3.0 и генератор приманок I1–I5.
//  Использует существующий AwgBait.valid() для проверки выражений.
// ============================================================================
object AwgValidator {

    data class Issue(val field: String, val message: String)

    private fun parseRange(raw: String): LongRange? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        if (!t.contains('-')) {
            val v = t.toLongOrNull() ?: return null
            if (v < 0 || v > 0xFFFFFFFFL) return null
            return v..v
        }
        val parts = t.split('-')
        if (parts.size != 2) return null
        val a = parts[0].trim().toLongOrNull() ?: return null
        val b = parts[1].trim().toLongOrNull() ?: return null
        if (a < 0 || b > 0xFFFFFFFFL || a > b) return null
        return a..b
    }

    private fun overlaps(a: LongRange, b: LongRange): Boolean = a.first <= b.last && b.first <= a.last

    fun validate(profile: AwgProfile): List<Issue> {
        val issues = mutableListOf<Issue>()
        if (profile.name.isBlank()) issues += Issue("name", "Имя профиля не должно быть пустым")
        if (profile.endpoint.isBlank() || !profile.endpoint.contains(':')) {
            issues += Issue("endpoint", "Endpoint должен быть в формате host:port")
        }
        if (profile.port !in 1..65535) issues += Issue("endpoint", "Порт вне диапазона 1–65535")
        if (profile.mtu !in 576..9000) issues += Issue("mtu", "MTU вне диапазона 576–9000")
        if (profile.addresses.isEmpty()) issues += Issue("addresses", "Укажите хотя бы один IP-адрес интерфейса")
        if (!isValidKey32(profile.privateKey)) issues += Issue("privateKey", "PrivateKey должен быть base64 на 32 байта")
        if (!isValidKey32(profile.peerPublicKey)) issues += Issue("peerPublicKey", "PublicKey пира должен быть base64 на 32 байта")

        val j = profile.junk.mapKeys { it.key.lowercase() }
        val jc = j["jc"]?.toIntOrNull()
        if (j.containsKey("jc") && (jc == null || jc !in 0..128)) issues += Issue("jc", "Jc вне диапазона 0–128")
        val jmin = j["jmin"]?.toIntOrNull()
        val jmax = j["jmax"]?.toIntOrNull()
        if (j.containsKey("jmin") && (jmin == null || jmin !in 0..1280)) issues += Issue("jmin", "Jmin вне диапазона 0–1280")
        if (j.containsKey("jmax") && (jmax == null || jmax !in 0..1280)) issues += Issue("jmax", "Jmax вне диапазона 0–1280")
        if (jmin != null && jmax != null && jmin > jmax) issues += Issue("jmin/jmax", "Jmin не может быть больше Jmax")

        for (s in listOf("s1", "s2", "s3", "s4")) {
            val raw = j[s] ?: continue
            val v = raw.toIntOrNull()
            if (v == null || v !in 0..1280) issues += Issue(s, "${s.uppercase()} вне диапазона 0–1280")
        }

        val hRanges = mutableListOf<Pair<String, LongRange>>()
        for (h in listOf("h1", "h2", "h3", "h4")) {
            val raw = j[h] ?: continue
            val r = parseRange(raw)
            if (r == null) issues += Issue(h, "${h.uppercase()} должен быть числом или диапазоном a-b (uint32)")
            else hRanges += h.uppercase() to r
        }
        for (i in hRanges.indices) {
            for (k in i + 1 until hRanges.size) {
                if (overlaps(hRanges[i].second, hRanges[k].second)) {
                    issues += Issue("${hRanges[i].first}/${hRanges[k].first}", "Диапазоны ${hRanges[i].first} и ${hRanges[k].first} пересекаются")
                }
            }
        }

        j["headerprotectionkey"]?.let { hpk ->
            if (!isValidKey32(hpk)) issues += Issue("headerProtectionKey", "HeaderProtectionKey должен быть base64 на 32 байта")
        }

        for (i in 1..5) {
            val expr = j["i$i"] ?: continue
            if (!AwgBait.valid(expr)) issues += Issue("i$i", "Невалидный синтаксис приманки I$i")
        }
        return issues
    }

    fun isValidKey32(b64: String): Boolean {
        val t = b64.trim()
        if (t.isEmpty()) return false
        return try {
            Base64.getDecoder().decode(t).size == 32
        } catch (_: Throwable) {
            false
        }
    }

    // Генерирует набор из 1–3 приманок I1–I3 (QUIC/DNS-подобные заголовки + случайный хвост).
    fun generateBaits(count: Int = 3, rng: SecureRandom = SecureRandom()): Map<String, String> {
        val templates = listOf(
            { "<b 0xc${(rng.nextInt(15) + 1).toString(16)}00000001><r ${8 + rng.nextInt(24)}>" },
            { "<b 0x${hex(rng, 2)}01000001000000000000><r ${12 + rng.nextInt(32)}>" },
            { "<b 0x${hex(rng, 4)}><rc ${6 + rng.nextInt(12)}><t>" },
        )
        val n = count.coerceIn(1, 5)
        val out = linkedMapOf<String, String>()
        for (i in 0 until n) {
            val expr = templates[i % templates.size]()
            if (AwgBait.valid(expr)) out["i${i + 1}"] = expr
        }
        return out
    }

    private fun hex(rng: SecureRandom, bytes: Int): String {
        val buf = ByteArray(bytes)
        rng.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }
}
