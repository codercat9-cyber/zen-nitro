package com.zen.blaster.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import com.zen.blaster.core.Blackbox
import com.zen.blaster.core.Prefs

// ============================================================================
//  Автозапуск туннеля и планировщика подписок после перезагрузки устройства.
//  Сам VPN стартует ТОЛЬКО при явно включённой настройке startOnBoot (по умолч. false)
//  и только если системное разрешение VPN уже выдано.
// ============================================================================
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val ctx = context.applicationContext
        val prefs = Prefs(ctx)
        runCatching { SubUpdateJob.schedule(ctx, prefs) }
        if (!prefs.startOnBoot) return
        if (VpnService.prepare(ctx) != null) return
        try {
            if (prefs.engine == 1 && prefs.lastAwg.isNotEmpty()) {
                val i = Intent(ctx, ZenAwgService::class.java).setAction(ZenAwgService.ACTION_START)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } else if (prefs.lastConfig.isNotEmpty()) {
                val i = Intent(ctx, ZenVpnService::class.java)
                    .setAction(ZenVpnService.ACTION_START)
                    .putExtra(ZenVpnService.EXTRA_CONFIG, prefs.lastConfig)
                    .putExtra(ZenVpnService.EXTRA_XRAY, prefs.lastXray)
                    .putExtra(ZenVpnService.EXTRA_DPI, prefs.lastDpi)
                    .putExtra(ZenVpnService.EXTRA_DPI_STRATEGY, prefs.dpiStrategy)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            }
            Blackbox.note("🚀 Автозапуск после загрузки устройства")
        } catch (t: Throwable) {
            Blackbox.note("⚠️ Автозапуск после загрузки не удался: ${t.message}")
        }
    }
}
