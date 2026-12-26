package com.zen.blaster.vpn

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.zen.blaster.core.Blackbox
import com.zen.blaster.core.Prefs
import com.zen.blaster.core.Quotas
import com.zen.blaster.core.Subscriptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// ============================================================================
//  Фоновое автообновление подписок на системном JobScheduler (без WorkManager).
//  При ошибке сети прежний кэш нод не затирается.
// ============================================================================
class SubUpdateJob : JobService() {

    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        val prefs = Prefs(ctx)
        if (prefs.subUpdateVpnOnly && !hasActiveVpn(ctx)) {
            jobFinished(params, false)
            return false
        }
        val subs = prefs.subscriptions()
        if (subs.isEmpty()) {
            jobFinished(params, false)
            return false
        }
        job = scope.launch {
            var retry = false
            try {
                val fresh = Subscriptions.loadAll(subs, gentle = true, measure = false)
                if (fresh.isNotEmpty()) {
                    val prev = prefs.cachedNodes().associateBy { "${it.addr}:${it.port}|${it.name}" }
                    val merged = fresh.map { n ->
                        prev["${n.addr}:${n.port}|${n.name}"]?.let { old ->
                            n.ping = old.ping; n.pingAt = old.pingAt; n.lastOkAt = old.lastOkAt
                        }
                        n
                    }
                    prefs.cacheNodes(merged)
                    if (Subscriptions.quotas.isNotEmpty()) Quotas.merge(prefs, Subscriptions.quotas)
                    Blackbox.note("🔄 Автообновление подписок: ${merged.size} нод")
                } else {
                    retry = true
                }
            } catch (t: Throwable) {
                retry = true
                Blackbox.note("⚠️ Автообновление подписок не удалось: ${t.message}")
            } finally {
                jobFinished(params, retry)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        job = null
        return true
    }

    private fun hasActiveVpn(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.allNetworks.any { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    } catch (_: Throwable) {
        false
    }

    companion object {
        private const val JOB_ID = 4061

        fun effectiveIntervalHours(userHours: Int, serverHours: Int, respectServer: Boolean): Int {
            if (userHours <= 0 && !(respectServer && serverHours > 0)) return 0
            if (respectServer && serverHours > 0) {
                return if (userHours > 0) minOf(userHours, serverHours).coerceAtLeast(1) else serverHours.coerceAtLeast(1)
            }
            return userHours.coerceAtLeast(1)
        }

        fun schedule(ctx: Context, prefs: Prefs = Prefs(ctx)) {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val serverHours = Subscriptions.minServerIntervalHours
            val hours = effectiveIntervalHours(prefs.subAutoUpdateHours, serverHours, prefs.subRespectServerInterval)
            if (hours <= 0) {
                js.cancel(JOB_ID)
                return
            }
            val netType = if (prefs.subUpdateWifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
            val info = JobInfo.Builder(JOB_ID, ComponentName(ctx, SubUpdateJob::class.java))
                .setRequiredNetworkType(netType)
                .setPeriodic(hours * 3600_000L)
                .setPersisted(true)
                .build()
            js.schedule(info)
        }
    }
}
