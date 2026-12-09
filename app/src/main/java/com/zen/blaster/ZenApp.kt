package com.zen.blaster

import android.app.Application
import android.content.Context

// Приложение целиком — каждый наш процесс (основной, :dpi, :awg, :awg1)
// проходит через этот класс первым, раньше любых сервисов и активити.
// Здесь ставим броню SPARK (см. core/Spark): до того, как загрузятся ядра
// sing-box и AmneziaWG и начнут делать системные вызовы, которые seccomp
// прошивки может запретить.
class ZenApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        com.zen.blaster.core.Spark.armorOnce()
    }
}
