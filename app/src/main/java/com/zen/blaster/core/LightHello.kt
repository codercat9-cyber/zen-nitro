package com.zen.blaster.core

import org.json.JSONObject

// ============================================================================
//  ЛЁГКОЕ ПРИВЕТСТВИЕ ПОСЛЕ ПЕРЕХОДА НА SING-BOX 1.14.6, 28.11.2026.
//
//  В 1.14.6 sing-box перестал вырезать X25519MLKEM768 из приветствия Reality
//  («Stop removing X25519MLKEM768 from reality ClientHello») и обновил uTLS до
//  1.9.0-alpha.1. Замер на ПК: приветствие ловит локальный приёмник,
//  1.14.4 → 1.14.6, байт:
//
//                 Reality         без Reality (TLS)
//    chrome       505 → 1759      1822 → 1790   (тяжёлым был и раньше)
//    firefox      665 → 1892       664 → 1891
//    safari       517 → 1540       517 → 1539
//    random(ized) 517 → 1564–1892  517 → 1582–1758
//    edge, ios    517 → 517        517 → 517
//    android        —              191 → 191
//
//  Всё, что потяжелело, — два TCP-сегмента с постквантовым ключом. Такие ТСПУ
//  глушит с 10.11 (см. ConfigBuilder.HEAVY_FP, XrayEngine.LIGHT_FP). Поэтому
//  потяжелевшее пересаживаем на edge: приветствие остаётся тем же, что было
//  на 1.14.4. Не трогаем:
//   • chrome без Reality — он был тяжёлым и раньше, и закалка белосписочных
//     нод (ConfigBuilder.hardenTls) ставит его намеренно;
//   • явный выбор человека — chrome или firefox в настройках
//     (Prefs.tlsFpChoice): он знает, что делает. Именно выбор человека, а не
//     XrayEngine.allowHeavy — тот ставит и ИИ-подборщик, перебирая отпечатки.
// ============================================================================
object LightHello {

    const val LIGHT = "edge"

    // ПОСТКВАНТОВОЕ ПРИВЕТСТВИЕ ПО ТРЕБОВАНИЮ СЕРВЕРА (07.12.2026). С версии от
    // 08.09.2026 (Xray ≥ 26.9) сервер REALITY отвергает приветствие без
    // X25519MLKEM768 («reject outdated/strange Client Hello») и отдаёт клиенту
    // настоящий сайт: Xray пишет «REALITY: received real certificate», sing-box —
    // «reality verification failed». Проверено на стенде: сервер Xray 26.11.9
    // пускает только chrome; hellochrome_120, edge и ios — нет. ТСПУ так не
    // делает (он глушит, а не подставляет сайт), значит приветствие дошло.
    // Такой ноде — полный Chrome с ML-KEM, остальным по-прежнему лёгкое.
    // pqNow ставит MainActivity на подъём ноды (Prefs.pqNodes или проба).
    @Volatile var pqNow = false
    // Теги отдельных выходов (например, ai-1/ai-2), которым нужен полный Chrome
    // даже когда основная нода идёт лёгким приветствием.
    @Volatile var pqTags: Set<String> = emptySet()

    fun pqRefused(line: String): Boolean =
        line.contains("REALITY: received real certificate") || line.contains("reality verification failed", ignoreCase = true)

    private val HEAVY_REALITY = setOf("chrome", "firefox", "safari", "random", "randomized", "")
    private val HEAVY_TLS = setOf("firefox", "safari", "random", "randomized")

    fun heavy(fp: String, reality: Boolean): Boolean =
        fp.lowercase() in (if (reality) HEAVY_REALITY else HEAVY_TLS)

    // Возвращает конфиг и список замен «тег: был → стал» для журнала.
    fun apply(config: String, allowHeavy: Boolean): Pair<String, List<String>> = try {
        val root = JSONObject(config)
        val outs = root.optJSONArray("outbounds")
        val done = mutableListOf<String>()
        if (outs != null) for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            val tls = o.optJSONObject("tls") ?: continue
            if (!tls.optBoolean("enabled")) continue
            val utls = tls.optJSONObject("utls") ?: continue
            if (!utls.optBoolean("enabled")) continue
            val fp = utls.optString("fingerprint").lowercase()
            val reality = tls.optJSONObject("reality")?.optBoolean("enabled") == true
            if (!heavy(fp, reality)) continue
            val tag = o.optString("tag")
            if ((allowHeavy || ((pqNow || tag in pqTags) && reality)) && fp in setOf("chrome", "firefox")) continue
            utls.put("fingerprint", LIGHT)
            done += "${o.optString("tag")}: ${fp.ifEmpty { "по умолчанию" }} → $LIGHT"
        }
        (if (done.isEmpty()) config else root.toString()) to done
    } catch (_: Throwable) { config to emptyList() }
}
