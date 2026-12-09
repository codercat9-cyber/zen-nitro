package com.zen.blaster.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.zen.blaster.core.Blackbox
import com.zen.blaster.core.Prefs

// ============================================================================
//  ТУННЕЛЬ ПЕРЕЖИВАЕТ ОБНОВЛЕНИЕ ZEN (4.0.1).
//
//  Установка новой версии убивает процесс — вместе со службой VPN. Обратно
//  туннель не вставал, пока человек сам не откроет Zen и не нажмёт кнопку:
//  09.12.2026 04:58 и 18:13 (установка 4.0.1 на телефон) — «отключился,
//  хотя сеть была». Система сразу после установки шлёт приложению
//  MY_PACKAGE_REPLACED, и с него запуск службы на переднем плане разрешён.
//  Поднимаем то же, что стояло: туннель был включён (connectedKey не стёрт
//  ручным отключением) и разрешение VPN уже дано — как плитка в шторке.
// ============================================================================
class UpdateResume : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = Prefs(ctx)
        if (VpnService.prepare(ctx) != null) return
        try {
            if (prefs.engine == 1) {
                if (!prefs.awgRunning || prefs.lastAwg.isEmpty()) return
                Blackbox.note("🔄 Zen обновился, пока работала Amnezia — поднимаю её снова")
                ZenAwgService.start(ctx, prefs.lastAwg)
                return
            }
            if (prefs.connectedKey.isEmpty() || prefs.lastConfig.isEmpty()) return
            Blackbox.note("🔄 Zen обновился посреди работы туннеля — поднимаю его снова, как было")
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, ZenVpnService::class.java).apply {
                    action = ZenVpnService.ACTION_START
                    putExtra(ZenVpnService.EXTRA_CONFIG, prefs.lastConfig)
                    putExtra(ZenVpnService.EXTRA_DPI, prefs.lastDpi)
                    putExtra(ZenVpnService.EXTRA_DPI_STRATEGY, prefs.dpiStrategy)
                    if (prefs.lastXray.isNotEmpty())
                        putExtra(ZenVpnService.EXTRA_XRAY, prefs.lastXray)
                })
        } catch (t: Throwable) {
            Blackbox.note("🔄 после обновления туннель поднять не вышло: ${t.javaClass.simpleName}: ${t.message?.take(120)}")
        }
    }
}
