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
import com.zen.blaster.core.SubscriptionCache
import com.zen.blaster.core.SubscriptionSources
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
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
        if (prefs.subAutoUpdateHours <= 0 || (prefs.subUpdateVpnOnly && !hasActiveVpn(ctx))) return false
        val subs = prefs.subscriptions()
        if (subs.isEmpty()) return false
        val groups = SubscriptionSources.groups(subs)
        val sources = groups.map { it.first() }
        val snapshot = prefs.cacheSnapshot()
        val cacheBefore = prefs.cachedNodes()
        job = scope.launch {
            var retry = false
            try {
                if (Subscriptions.deviceId.isBlank()) {
                    Subscriptions.deviceId = android.provider.Settings.Secure.getString(ctx.contentResolver,
                        android.provider.Settings.Secure.ANDROID_ID).orEmpty().ifEmpty {
                        prefs.deviceFingerprint() + "-" + android.os.Build.MODEL
                    }
                }
                val result = Subscriptions.refresh(sources, true, false, SubscriptionSources.alternatives(groups))
                val originalNames = sources.associate { (result.renamed[it.url] ?: it.name) to it.name }
                val fresh = result.nodes.onEach { originalNames[it.sub]?.let { name -> it.sub = name } }
                if (fresh.isEmpty()) retry = true
                else {
                    val merged = SubscriptionCache.merge(cacheBefore, fresh, sources, prefs.dismissedNodes())
                    withContext(Dispatchers.Main.immediate) {
                        if (prefs.subAutoUpdateHours <= 0 || prefs.subscriptions() != subs ||
                            prefs.cacheSnapshot() != snapshot) return@withContext
                        prefs.cacheNodes(merged)
                        Quotas.merge(prefs, result.quotas)
                        Blackbox.note("🔄 Автообновление подписок: ${merged.size} нод")
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                retry = true
                Blackbox.note("⚠️ Автообновление подписок не удалось: ${e.javaClass.simpleName}")
            } finally {
                if (isActive) withContext(Dispatchers.Main.immediate) { jobFinished(params, retry) }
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
            if (userHours <= 0) return 0
            return if (respectServer && serverHours > 0) minOf(userHours, serverHours) else userHours
        }

        fun schedule(ctx: Context, prefs: Prefs = Prefs(ctx)) {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val serverHours = prefs.subServerHours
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
