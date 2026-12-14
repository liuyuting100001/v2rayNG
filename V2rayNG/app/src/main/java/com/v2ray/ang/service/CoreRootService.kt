package com.v2ray.ang.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import com.v2ray.ang.AppConfig
import com.v2ray.ang.contracts.ServiceControl
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.handler.AppLocaleManager
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.root.RootProxyManager
import com.v2ray.ang.root.RootShell
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.SoftReference

/**
 * Foreground service for the root (system-wide) run modes. Unlike [CoreVpnService] it
 * does not use Android VpnService — traffic is routed by iptables instead
 * (see [RootProxyManager]).
 *
 * The in-process core is started first (so its listener is up and the foreground
 * notification is posted promptly), then the root routing rules are installed off the
 * main thread. On teardown the rules are removed before the core stops.
 */
class CoreRootService : Service(), ServiceControl {

    private companion object {
        var cleanupBarrier: Job? = null
    }

    private var setupJob: Job? = null
    private var shutdownJob: Job? = null
    private var carrierJob: Job? = null
    private var cleaned = false
    private var destroyed = false
    private var restartRequested = false
    private var cleanupPending = false
    private val sessionScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        LogUtil.i(AppConfig.TAG, "StartCore-Root: Service created")
        CoreServiceManager.serviceControl = SoftReference(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationManager.ensureForeground()
        if (cleanupPending && shutdownJob?.isActive != true) {
            requestStop(true)
            return START_NOT_STICKY
        }
        if (shutdownJob?.isActive != true && setupJob?.isActive != true &&
            (cleanupBarrier?.isActive == true || !CoreServiceManager.isRunning())) {
            startSession()
        }
        return START_NOT_STICKY
    }

    private fun startSession() {
        cleaned = false
        if (cleanupBarrier?.isActive != true) CoreServiceManager.registerControlReceiver(this)
        setupJob = sessionScope.launch {
            cleanupBarrier?.join()
            if (destroyed) return@launch
            NotificationManager.ensureForeground()
            CoreServiceManager.registerControlReceiver(this@CoreRootService)
            val started = SystemClock.elapsedRealtime()
            val armed = withContext(Dispatchers.IO) { RootProxyManager.prepareStart(this@CoreRootService) }
            if (!armed) {
                MessageHelper.sendMsg2UI(this@CoreRootService, AppConfig.MSG_STATE_START_FAILURE, "Root routing preparation failed")
                stopService()
                return@launch
            }
            val coreStartedAt = SystemClock.elapsedRealtime()
            val coreStarted = CoreServiceManager.startCoreLoop(null)
            withContext(Dispatchers.IO) {
                RootShell.recordTiming(this@CoreRootService, "core-start", SystemClock.elapsedRealtime() - coreStartedAt, if (coreStarted) 0 else 1)
            }
            if (!coreStarted) {
                stopService()
                return@launch
            }
            val installed = withContext(Dispatchers.IO) { RootProxyManager.start(this@CoreRootService, prepared = true) }
            if (!installed) {
                MessageHelper.sendMsg2UI(this@CoreRootService, AppConfig.MSG_STATE_START_FAILURE,
                    RootProxyManager.lastStartError ?: "Root tunnel setup failed")
                stopService()
                return@launch
            }
            carrierJob = sessionScope.launch(Dispatchers.IO) {
                while (isActive) {
                    try {
                        RootProxyManager.refreshCarrierNetworks(this@CoreRootService)
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        LogUtil.w(AppConfig.TAG, "StartCore-Root: carrier refresh failed", e)
                    }
                    delay(5000)
                }
            }
            CoreServiceManager.rootRoutingInstalled(this@CoreRootService)
            withContext(Dispatchers.IO) {
                RootShell.recordTiming(this@CoreRootService, "root-start-total", SystemClock.elapsedRealtime() - started, 0)
            }
        }
    }

    /** Runs on Main; cancellation can join setup without blocking its Main continuations. */
    private fun requestStop(restart: Boolean) {
        restartRequested = restart && !destroyed
        if (shutdownJob?.isActive == true || cleaned) return
        val stopStarted = SystemClock.elapsedRealtime()
        CoreServiceManager.beginRootStop()
        shutdownJob = sessionScope.launch {
            setupJob?.cancelAndJoin()
            setupJob = null
            carrierJob?.cancelAndJoin()
            carrierJob = null
            withContext(Dispatchers.IO) {
                RootShell.recordTiming(this@CoreRootService, "root-stop-wait-setup", SystemClock.elapsedRealtime() - stopStarted, 0)
            }
            val routingRemoved = withContext(Dispatchers.IO) { RootProxyManager.stop(this@CoreRootService) }
            val stopped = CoreServiceManager.stopRootCoreLoop(this@CoreRootService, routingRemoved)
            cleaned = stopped
            cleanupPending = !stopped
            withContext(Dispatchers.IO) {
                RootShell.recordTiming(this@CoreRootService, "root-stop-total", SystemClock.elapsedRealtime() - stopStarted, if (stopped) 0 else 1)
            }
            if (destroyed) return@launch
            if (!stopped) {
                LogUtil.e(AppConfig.TAG, "StartCore-Root: cleanup incomplete; keep control available for retry")
                restartRequested = false
                NotificationManager.ensureForeground()
                return@launch
            }
            if (restartRequested && SettingsManager.isRootMode()) {
                shutdownJob = null
                startSession()
            } else {
                val switchMode = restartRequested
                stopSelf()
                if (switchMode) LauncherManager.startService(applicationContext)
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        restartRequested = false
        if (!cleaned) {
            if (shutdownJob?.isActive != true) requestStop(false)
            cleanupBarrier = shutdownJob
            shutdownJob?.invokeOnCompletion { sessionScope.coroutineContext[Job]?.cancel() }
        } else {
            sessionScope.coroutineContext[Job]?.cancel()
        }
        super.onDestroy()
    }

    override fun getService(): Service = this

    override fun startService() {
        // do nothing
    }

    override fun stopService() {
        sessionScope.launch { requestStop(false) }
    }

    fun restartSession() {
        sessionScope.launch { requestStop(true) }
    }

    override fun vpnProtect(socket: Int): Boolean = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun attachBaseContext(newBase: Context?) {
        val context = newBase?.let(AppLocaleManager::localizedContext)
        super.attachBaseContext(context)
    }
}
