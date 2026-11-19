package com.zen.trap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager

// ============================================================================
//  Служба охоты: висит в шторке, раз в N минут — круг проб (Hunt.round).
//  Пока идёт круг — держим процессор (WAKE_LOCK), между кругами спим; если
//  телефон уснул глубоко, круг просто сдвинется — это не беда, нам важны
//  перемены, а не точные часы.
// ============================================================================
class HuntService : Service() {

    companion object {
        const val ACTION_NOW = "com.zen.trap.NOW"
        const val ACTION_STOP = "com.zen.trap.STOP"
        @Volatile var running = false
        @Volatile var busy = false
        @Volatile var lastRound: List<String> = emptyList()
        @Volatile var lastAt = 0L
        var onUpdate: (() -> Unit)? = null

        fun prefs(ctx: Context) = ctx.getSharedPreferences("trap", Context.MODE_PRIVATE)
        fun interval(ctx: Context) = prefs(ctx).getInt("min", 30)
    }

    private val lock = Object()
    private var worker: Thread? = null
    @Volatile private var now = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                running = false; prefs(this).edit().putBoolean("on", false).apply()
                synchronized(lock) { lock.notifyAll() }
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); onUpdate?.invoke()
                return START_NOT_STICKY
            }
            ACTION_NOW -> { now = true; synchronized(lock) { lock.notifyAll() } }
        }
        startForeground(1, note("охочусь · раз в ${interval(this)} мин"))
        prefs(this).edit().putBoolean("on", true).apply()
        if (worker?.isAlive != true) {
            running = true
            worker = Thread({ loop() }, "hunt").apply { start() }
        }
        return START_STICKY
    }

    private fun loop() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        while (running) {
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zen:hunt")
            wl.acquire(10 * 60_000L)
            busy = true; now = false; onUpdate?.invoke()
            try {
                lastRound = Hunt.round(this); lastAt = System.currentTimeMillis()
                val bad = lastRound.count { it.startsWith("✋") || it.startsWith("🔇") || it.startsWith("🧊") || it.contains("🎲") || it.startsWith("⚡") }
                val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
                notify(note("круг в $t · ${if (bad == 0) "чисто" else "находок: $bad"} · раз в ${interval(this)} мин"))
            } catch (e: Throwable) {
                Hunt.event(this, "❔ круг сорвался: ${e.javaClass.simpleName} ${e.message.orEmpty().take(80)}")
            } finally {
                busy = false; if (wl.isHeld) wl.release(); onUpdate?.invoke()
            }
            synchronized(lock) {
                val until = System.currentTimeMillis() + interval(this) * 60_000L
                while (running && !now) {
                    val left = until - System.currentTimeMillis(); if (left <= 0) break
                    lock.wait(left)
                }
            }
        }
    }

    private fun notify(n: Notification) =
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, n)

    private fun note(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("hunt", "Охота", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, "hunt")
            .setSmallIcon(R.drawable.ic_trap)
            .setContentTitle("Zen Охотник")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() { running = false; synchronized(lock) { lock.notifyAll() }; super.onDestroy() }
}
