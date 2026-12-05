package com.v2ray.ang.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.v2ray.ang.AppConfig
import com.v2ray.ang.contracts.ServiceControl
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.handler.AppLocaleManager
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.root.RootProxyManager
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

    private var setupJob: Job? = null
    @Volatile private var releaseOnDestroy = false

    override fun onCreate() {
        super.onCreate()
        LogUtil.i(AppConfig.TAG, "StartCore-Root: Service created")
        CoreServiceManager.serviceControl = SoftReference(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationManager.ensureForeground()
        LogUtil.i(AppConfig.TAG, "StartCore-Root: command received")

        if (CoreServiceManager.isRunning() || setupJob?.isActive == true) {
            LogUtil.i(AppConfig.TAG, "StartCore-Root: Core is already running")
            return START_STICKY
        }

        releaseOnDestroy = false
        setupJob = CoroutineScope(Dispatchers.IO).launch {
            if (!RootProxyManager.armPrivacyGuard(this@CoreRootService)) {
                LogUtil.e(AppConfig.TAG, "StartCore-Root: privacy guard could not be armed")
                MessageHelper.sendMsg2UI(this@CoreRootService, AppConfig.MSG_STATE_START_FAILURE, "Root routing preparation failed")
                stopSelf()
                return@launch
            }
            // Core startup and Android-dependent UI/plugin work remain on the main thread.
            val started = withContext(Dispatchers.Main.immediate) { CoreServiceManager.startCoreLoop(null) }
            if (!started) {
                LogUtil.e(AppConfig.TAG, "StartCore-Root: core failed to start; privacy guard retained if enabled")
                stopSelf()
                return@launch
            }
            if (!RootProxyManager.start(this@CoreRootService)) {
                LogUtil.e(AppConfig.TAG, "StartCore-Root: failed to start root mode; privacy guard retained if enabled")
                MessageHelper.sendMsg2UI(this@CoreRootService, AppConfig.MSG_STATE_START_FAILURE,
                    RootProxyManager.lastStartError ?: "Root tunnel setup failed")
                stopSelf()
                return@launch
            }
            withContext(Dispatchers.Main.immediate) { CoreServiceManager.rootRoutingInstalled(this@CoreRootService) }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        // Wait for any in-flight async setup to finish before tearing down. The rules are
        // installed off the main thread and can take seconds (the setup script waits for the
        // tun to appear); if a stop arrives during that window, teardown would run first and
        // the setup would then re-install the rules + tun pointing at a now-dead core,
        // blackholing all traffic until the next start/stop cycle clears it.
        runBlocking { setupJob?.cancelAndJoin() }
        // Remove routing rules BEFORE stopping the core so traffic is never redirected
        // to a dead listener. Synchronous on purpose — leaving rules behind breaks the net.
        RootProxyManager.stop(this, keepPrivacy = !releaseOnDestroy && RootProxyManager.privacyGuardRequested())
        CoreServiceManager.stopCoreLoop()
    }

    override fun getService(): Service = this

    override fun startService() {
        // do nothing
    }

    override fun stopService() {
        releaseOnDestroy = true
        stopSelf()
    }

    /** A profile/network-policy restart should not deliberately open the physical network. */
    fun stopForRestart() {
        releaseOnDestroy = !SettingsManager.isRootMode() || !RootProxyManager.privacyGuardRequested()
        stopSelf()
    }

    override fun vpnProtect(socket: Int): Boolean = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun attachBaseContext(newBase: Context?) {
        val context = newBase?.let(AppLocaleManager::localizedContext)
        super.attachBaseContext(context)
    }
}
