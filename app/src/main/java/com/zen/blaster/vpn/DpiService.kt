package com.zen.blaster.vpn

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import io.github.romanvht.byedpi.core.ByeDpiProxy
import kotlin.concurrent.thread

// ============================================================================
//  DPI-щит в СВОЁМ процессе.
//
//  С 4.0 щит наш — libzenspark.so на SPARK (см. core/Spark и каталог spark/).
//  ByeDPI остался запасным движком: на случай, если наша библиотека на
//  какой-то прошивке не загрузится, или человек сам выбрал старый движок.
//
//  Почему отдельный процесс. ByeDPI — чужой код на C, и он падал. Системный
//  архив падений телефона за сентябрь 2026 показал два случая, оба внутри
//  libbyedpi.so:
//
//   • 29.09 — «fdsan: attempted to close file descriptor 258 … owned by
//     SocketImpl». Щит закрыл свой сокет дважды. Между двумя закрытиями наш
//     же Java-код получил тот же номер под свой сокет, и щит закрыл чужой.
//     Android такое ловит и убивает процесс.
//   • 01.10 — SIGSEGV в mem_add ← on_trigger: обращение к почти-нулевому
//     указателю в авто-режиме щита.
//
//  Наш щит таких ошибок не содержит по построению: каждое обращение к буферу
//  доказано, дескриптор после закрытия обнуляется (это тоже часть контракта).
//  Но отдельный процесс оставляем: он ничего не стоит, а любое падение здесь
//  (хоть запасного движка) убивает только этот процесс, не туннель. Система,
//  раз мы держим привязку с BIND_AUTO_CREATE, поднимает его заново.
//
//  Управляется через привязку (ByeDpi.start / ByeDpi.stop), а не через
//  startService: привязка с BIND_IMPORTANT отдаёт этому процессу приоритет
//  самого VPN-сервиса, и система не убьёт его раньше туннеля.
// ============================================================================
class DpiService : Service() {

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun onBind(intent: Intent): IBinder {
        if (!started.compareAndSet(false, true)) return Binder()
        val engine = intent.getStringExtra(EXTRA_ENGINE) ?: ENGINE_SPARK
        val port = intent.getIntExtra(EXTRA_PORT, 1080)
        val strategy = intent.getIntExtra(EXTRA_STRATEGY, 0)
        val args = intent.getStringArrayExtra(EXTRA_ARGS) ?: arrayOf("ciadpi")
        val spark = engine == ENGINE_SPARK && com.zen.blaster.core.Spark.available
        thread(name = if (spark) "zen-shield" else "byedpi", isDaemon = true) {
            try {
                // Блокируется, пока щит жив. Если вернулся сам — значит не
                // смог встать (порт, аргументы). Процесс при этом не гасим:
                // иначе система тут же поднимала бы его заново, и щит падал бы
                // по кругу. Основной процесс увидит, что порт не слушает.
                if (spark) {
                    val code = com.zen.blaster.core.Spark.runShield(port, strategy)
                    android.util.Log.w(TAG, "Щит SPARK завершился сам, код $code")
                } else {
                    val code = ByeDpiProxy().startProxy(args)
                    android.util.Log.w(TAG, "ByeDPI завершился сам, код $code")
                }
            } catch (t: Throwable) {
                android.util.Log.e(TAG, "щит: ${t.message}")
            }
        }
        return Binder()
    }

    // Привязку сняли — щит больше не нужен. Гасим процесс целиком: цикл щита
    // (что наш, что ByeDPI) блокирует поток навсегда, а порт должен
    // освободиться сразу, чтобы следующий запуск встал на него без ожидания.
    override fun onUnbind(intent: Intent): Boolean {
        com.zen.blaster.core.ExitLog.markSelfKill(this, "щит DPI выключен — гашу его вместе с процессом")
        android.os.Process.killProcess(android.os.Process.myPid())
        return false
    }

    companion object {
        const val EXTRA_ARGS = "args"
        const val EXTRA_ENGINE = "engine"
        const val EXTRA_PORT = "port"
        const val EXTRA_STRATEGY = "strategy"
        const val ENGINE_SPARK = "spark"
        const val ENGINE_BYEDPI = "byedpi"
        private const val TAG = "ZenDpi"
    }
}
