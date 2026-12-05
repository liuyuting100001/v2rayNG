package com.v2ray.ang.ui.mobile.compose

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.root.RootAppFirewall
import com.v2ray.ang.root.RootPrivacyPolicy

/** Coalesce nearby UI edits, even if the user closes the panel. */
private object PrivacyRestart {
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    fun request(context: Context) {
        pending?.let { handler.removeCallbacks(it) }
        val app = context.applicationContext
        val task = Runnable {
            pending = null
            if (SettingsManager.isRootMode()) LauncherManager.restartService(app)
        }
        pending = task
        handler.postDelayed(task, 600L)
    }
}

/** Save synchronously before requesting a restart of an active service. */
@Composable
internal fun RootPrivacyPanel(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val rootMode = SettingsManager.isRootMode()
    var guard by remember { mutableStateOf(MmkvManager.decodeSettingsBool(RootPrivacyPolicy.PREF_EGRESS_GUARD, false)) }
    var dns by remember { mutableStateOf(MmkvManager.decodeSettingsBool(RootPrivacyPolicy.PREF_SECURE_DNS, false)) }
    var tracker by remember { mutableStateOf(MmkvManager.decodeSettingsBool(RootPrivacyPolicy.PREF_TRACKER_BLOCK, false)) }
    var exceptions by remember { mutableStateOf(MmkvManager.decodeSettingsString(RootPrivacyPolicy.PREF_TRACKER_ALLOW, "").orEmpty()) }
    var blocked by remember { mutableStateOf(MmkvManager.decodeSettingsString(RootAppFirewall.PREF_BLOCKED_PACKAGES, "").orEmpty()) }
    var reviewed by remember { mutableStateOf(MmkvManager.decodeSettingsString(RootPrivacyPolicy.PREF_REVIEWED_SYSTEM, "").orEmpty()) }
    var showApps by rememberSaveable { mutableStateOf(false) }
    var showMonitor by rememberSaveable { mutableStateOf(false) }
    fun apply() {
        if (rootMode) PrivacyRestart.request(context)
    }
    if (showApps) {
        RootPrivacyAppPicker(blocked, reviewed, { showApps = false }) { newBlocked, newReviewed ->
        reviewed = newReviewed
        blocked = newBlocked
        MmkvManager.encodeSettings(RootPrivacyPolicy.PREF_REVIEWED_SYSTEM, reviewed)
        MmkvManager.encodeSettings(RootAppFirewall.PREF_BLOCKED_PACKAGES, blocked)
        showApps = false
        apply()
    }
        return
    }
    if (showMonitor) {
        RootPrivacyMonitor { showMonitor = false }
        return
    }
    BackHandler(onBack = onDismiss)
    Scaffold(
        topBar = { AppTopBar(title = stringResource(R.string.local_privacy_policy_title), onBackClick = onDismiss) }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!rootMode) Text(stringResource(R.string.local_privacy_enable_root))
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                SettingsSwitchItem(title = stringResource(R.string.local_privacy_guard),
                    summary = stringResource(R.string.local_privacy_guard_help), checked = guard,
                    enabled = rootMode, onCheckedChange = {
                        guard = it
                        MmkvManager.encodeSettings(RootPrivacyPolicy.PREF_EGRESS_GUARD, it)
                        apply()
                    })
                SettingsSwitchItem(title = stringResource(R.string.local_privacy_dns),
                    summary = stringResource(R.string.local_privacy_dns_help), checked = dns,
                    enabled = rootMode, onCheckedChange = {
                        dns = it
                        MmkvManager.encodeSettings(RootPrivacyPolicy.PREF_SECURE_DNS, it)
                        apply()
                    })
                }
                }
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                SettingsSwitchItem(title = stringResource(R.string.local_privacy_tracker),
                    summary = stringResource(R.string.local_privacy_tracker_help), checked = tracker,
                    enabled = rootMode, onCheckedChange = {
                        tracker = it
                        MmkvManager.encodeSettings(RootPrivacyPolicy.PREF_TRACKER_BLOCK, it)
                        apply()
                    })
                SettingsEditItem(title = stringResource(R.string.local_privacy_allow), value = exceptions,
                    enabled = rootMode && tracker, onValueChanged = {
                        exceptions = it
                        MmkvManager.encodeSettings(RootPrivacyPolicy.PREF_TRACKER_ALLOW, it)
                        apply()
                    })
                }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SettingsOverviewRow(title = stringResource(R.string.local_privacy_apps),
                        summary = stringResource(R.string.local_privacy_app_overview), iconRes = R.drawable.ic_per_apps_24dp,
                        last = false, tone = 1, onClick = { showApps = true })
                    SettingsOverviewRow(title = stringResource(R.string.local_privacy_monitor),
                        summary = stringResource(R.string.local_privacy_monitor_overview), iconRes = R.drawable.ic_logcat_24dp,
                        first = false, tone = 1, onClick = { showMonitor = true })
                }
                Text(stringResource(R.string.local_privacy_apply_help), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
                NavigationBarsSpacer()
            }
        }
    }

}
