package com.zen.blaster.core

import android.content.Context

// ============================================================================
//  ПОЧЕМУ ПРОЦЕСС УМЕР — СЛОВАМИ САМОЙ СИСТЕМЫ (3.9.9).
//
//  «Сеанс оборвался: процесс не дожил до исхода» — всё, что журнал знал о
//  смерти процесса. А причину Android хранит сам (с Android 11):
//  ApplicationExitInfo — убит за память, прибит оптимизатором (HyperOS
//  «SIGNALED»), упал в нативном коде ядра, завис (ANR), вышел сам. Каждый
//  запуск переписываем в журнал то, чего там ещё нет, — для всех наших
//  процессов, включая :awg (туннель Amnezia) и :dpi.
// ============================================================================
object ExitLog {

    private const val SP = "zen.exitlog"
    private const val K_SEEN = "seenTs"

    @Synchronized fun record(ctx: Context) {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)
            val seen = sp.getLong(K_SEEN, 0L)
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 16)
                .filter { it.timestamp > seen }.sortedBy { it.timestamp }
            if (list.isEmpty()) return
            val fmt = java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.US)
            for (e in list) {
                // Обычный выход по нашей же команде — не новость.
                if (e.reason == android.app.ApplicationExitInfo.REASON_EXIT_SELF ||
                    e.reason == android.app.ApplicationExitInfo.REASON_USER_REQUESTED) continue
                val suffix = e.processName.removePrefix(ctx.packageName)
                val proc = suffix.ifEmpty { "главный" }
                val selfWhy = if (e.reason != android.app.ApplicationExitInfo.REASON_SIGNALED) null
                    else selfKillWhy(try { java.io.File(ctx.filesDir, selfKillFile(suffix)).readText() }
                                     catch (_: Throwable) { null }, e.timestamp)
                if (selfWhy != null) {
                    Blackbox.note("🧹 ${fmt.format(java.util.Date(e.timestamp))} процесс $proc погашен самим Zen" +
                        (if (selfWhy.isNotEmpty()) ": $selfWhy" else ""))
                    continue
                }
                Blackbox.note("💀 ${fmt.format(java.util.Date(e.timestamp))} процесс $proc: ${reason(e.reason)}" +
                    (if (e.status != 0) " (код ${e.status})" else "") +
                    (e.description?.takeIf { it.isNotBlank() }?.let { " — ${it.take(120)}" } ?: "") +
                    " · был ${importance(e.importance)}" +
                    (if (e.pss > 0) " · память ${e.pss / 1024} МБ" else ""))
            }
            sp.edit().putLong(K_SEEN, list.maxOf { it.timestamp }).apply()
        } catch (_: Throwable) {}
    }

    // ЗАВЕДОМОЕ САМОУБИЙСТВО ПРОЦЕССА. Zen гасит некоторые свои процессы сам
    // (:awg после смены модуля ядра или запасного ядра, :dpi после щита) —
    // для системы это тот же SIGKILL, что и от оптимизатора батареи. 08.12.2026
    // журнал так и назвал свой же баг: «прибит сигналом (оптимизатор батареи)».
    // Перед killProcess процесс оставляет метку-файл (настройки между
    // процессами не синхронны), а record сверяет её со временем смерти.
    fun markSelfKill(ctx: Context, why: String) {
        try {
            java.io.File(ctx.filesDir, selfKillFile(processSuffix(ctx)))
                .writeText("${System.currentTimeMillis()} $why")
        } catch (_: Throwable) {}
    }

    private fun selfKillFile(suffix: String) = "selfkill$suffix"

    private fun processSuffix(ctx: Context): String = try {
        val name = if (android.os.Build.VERSION.SDK_INT >= 28) android.app.Application.getProcessName() else ""
        name.removePrefix(ctx.packageName)
    } catch (_: Throwable) { "" }

    // Метка «ts причина» и время смерти процесса: смерть в пределах 10 с после
    // метки — наша, вернём причину; иначе null.
    fun selfKillWhy(marker: String?, exitTs: Long): String? {
        val m = marker?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val sp = m.indexOf(' ')
        val ts = (if (sp < 0) m else m.substring(0, sp)).toLongOrNull() ?: return null
        val d = exitTs - ts
        return if (d in -1_000L..10_000L) (if (sp < 0) "" else m.substring(sp + 1)) else null
    }

    private fun reason(r: Int) = when (r) {
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "убит системой — мало памяти"
        android.app.ApplicationExitInfo.REASON_CRASH -> "упал (Java)"
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "упал в нативном коде (ядро)"
        android.app.ApplicationExitInfo.REASON_ANR -> "завис (ANR) — система закрыла"
        android.app.ApplicationExitInfo.REASON_SIGNALED -> "прибит сигналом (оптимизатор батареи / система)"
        android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "убит за перерасход ресурсов"
        android.app.ApplicationExitInfo.REASON_FREEZER -> "заморожен и выгружен системой"
        android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "перезапуск из-за смены разрешений"
        android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "умер вслед за зависимостью"
        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "не смог стартовать"
        android.app.ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "обновление приложения"
        android.app.ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "смена состояния пакета"
        android.app.ApplicationExitInfo.REASON_OTHER -> "другое (система)"
        else -> "причина $r"
    }

    private fun importance(i: Int) = when {
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "на экране"
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "службой переднего плана"
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "виден"
        i <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "фоновой службой"
        else -> "в фоне ($i)"
    }
}
