package com.zen.blaster.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import java.net.DatagramSocket
import java.net.Socket

// ============================================================================
//  ГЛАВНЫЙ ПРОЦЕСС ВЫХОДИТ МИМО ТУННЕЛЯ AMNEZIA, 24.11.2026.
//
//  Служба sing-box живёт в главном процессе и сама ставит Bypass.protector.
//  Служба Amnezia — в процессе :awg, и под ней главный процесс (пинги нод,
//  подписки, проверка сети, обновления) мимо туннеля выйти не мог. Отсюда
//  «пинг не показывает» у списка под Amnezia и ложное «сеть молчит».
//
//  Пока Amnezia поднята, держим привязку к её службе (ACTION_PROTECT) и
//  каждый наш сокет отдаём ей копией дескриптора: служба зовёт protect(fd),
//  метка ложится на сам сокет. См. ZenAwgService.protectBinder.
// ============================================================================
object AwgProtect {

    @Volatile private var binder: IBinder? = null
    private var conn: ServiceConnection? = null
    private val tcp: (Socket) -> Boolean = { s -> pass(ParcelFileDescriptor.fromSocket(s)) }
    private val udp: (DatagramSocket) -> Boolean = { d -> pass(ParcelFileDescriptor.fromDatagramSocket(d)) }

    @Synchronized fun bind(ctx: Context) {
        if (conn != null) return
        val c = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, b: IBinder?) {
                binder = b
                com.zen.blaster.core.Bypass.protector = tcp
                com.zen.blaster.core.Bypass.protectorUdp = udp
            }
            override fun onServiceDisconnected(name: ComponentName?) { release() }
        }
        try {
            // Без BIND_AUTO_CREATE: процесс :awg будить незачем — привязка
            // нужна, только пока Amnezia и так работает.
            if (ctx.applicationContext.bindService(
                    Intent(ctx, ZenAwgService::class.java).setAction(ZenAwgService.ACTION_PROTECT), c, 0))
                conn = c
        } catch (_: Throwable) {}
    }

    @Synchronized fun unbind(ctx: Context) {
        val c = conn ?: return
        conn = null
        try { ctx.applicationContext.unbindService(c) } catch (_: Throwable) {}
        release()
    }

    // Снимаем только СВОЙ protector: sing-box мог уже поставить свой.
    private fun release() {
        binder = null
        if (com.zen.blaster.core.Bypass.protector === tcp) com.zen.blaster.core.Bypass.protector = null
        if (com.zen.blaster.core.Bypass.protectorUdp === udp) com.zen.blaster.core.Bypass.protectorUdp = null
    }

    private fun pass(pfd: ParcelFileDescriptor): Boolean {
        val b = binder ?: run { pfd.close(); return false }
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeFileDescriptor(pfd.fileDescriptor)
            b.transact(ZenAwgService.TX_PROTECT, data, reply, 0) && reply.readInt() == 1
        } catch (_: Throwable) { false } finally {
            data.recycle(); reply.recycle()
            try { pfd.close() } catch (_: Throwable) {}
        }
    }
}
