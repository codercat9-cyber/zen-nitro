package com.zen.blaster.core

import android.content.Context

// ============================================================================
//  ПАМЯТЬ ЯДЕР — как «Память» у INCY (40 / 60 / 80 / 100 / 150 МБ и «снять
//  ограничение»), 19.11.2026.
//
//  Оба ядра написаны на Go, и сколько им держать памяти, решает рантайм Go:
//  GOMEMLIMIT — мягкий потолок кучи (дальше он чаще собирает мусор, а не
//  растёт), GOGC — как рано начинать сборку (50 — вдвое чаще обычного,
//  экономнее; 200 — реже, быстрее, но жаднее).
//
//  Xray — отдельный процесс: переменные кладём ему в окружение при каждом
//  запуске (XrayEngine). sing-box живёт в НАШЕМ процессе, а Go читает их один
//  раз — когда библиотека загружается. Поэтому ставим их в окружение процесса
//  в самом начале (MainActivity и ZenVpnService.onCreate), до первого
//  обращения к libbox; поменяли в настройках — sing-box возьмёт их после
//  перезапуска приложения, Xray — со следующего подключения.
// ============================================================================
object MemTune {

    fun gogc(mode: String): Int = when (mode) { "eco" -> 50; "fast" -> 200; else -> 100 }

    fun applyEnv(ctx: Context) {
        try {
            val p = Prefs(ctx)
            if (p.memLimitMb > 0) android.system.Os.setenv("GOMEMLIMIT", "${p.memLimitMb}MiB", true)
            else android.system.Os.unsetenv("GOMEMLIMIT")
            android.system.Os.setenv("GOGC", gogc(p.gcMode).toString(), true)
        } catch (_: Throwable) {}
    }

    // Сколько сейчас занимает наш процесс (UI + служба + sing-box), МБ.
    fun appMb(): Int = try { android.os.Debug.getPss().toInt() / 1024 } catch (_: Throwable) { -1 }

    // Сколько занимает процесс Xray, МБ (-1 — не запущен).
    fun xrayMb(): Int {
        val me = android.os.Process.myUid()
        val dirs = java.io.File("/proc").listFiles() ?: return -1
        for (d in dirs) {
            val pid = d.name.toIntOrNull() ?: continue
            try {
                if (android.system.Os.stat("/proc/$pid").st_uid != me) continue
                val cmd = java.io.File(d, "cmdline").readText()
                if (!cmd.contains("libxrayexec.so") && !cmd.contains("/cores/xray/")) continue
                val rss = java.io.File(d, "status").readLines().firstOrNull { it.startsWith("VmRSS:") }
                    ?.filter { it.isDigit() }?.toIntOrNull() ?: continue
                return rss / 1024
            } catch (_: Throwable) {}
        }
        return -1
    }
}
