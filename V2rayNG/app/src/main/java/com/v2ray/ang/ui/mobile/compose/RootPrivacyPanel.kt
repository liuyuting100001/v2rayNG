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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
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
    fun apply() {
        if (rootMode) PrivacyRestart.request(context)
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
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SettingsSwitchItem(
                        icon = painterResource(R.drawable.ic_privacy_24dp),
                        title = stringResource(R.string.local_privacy_guard),
                        summary = stringResource(R.string.local_privacy_guard_help),
                        checked = guard,
                        enabled = rootMode,
                        segmentIndex = 0,
                        segmentCount = 2,
                        onCheckedChange = {
                            guard = it
                            MmkvManager.encodeSettings(RootPrivacyPolicy.PREF_EGRESS_GUARD, it)
                            apply()
                        }
                    )
                    SettingsSwitchItem(
                        icon = painterResource(R.drawable.ic_lock_24dp),
                        title = stringResource(R.string.local_privacy_dns),
                        summary = stringResource(R.string.local_privacy_dns_help),
                        checked = dns,
                        enabled = rootMode,
                        segmentIndex = 1,
                        segmentCount = 2,
                        onCheckedChange = {
                            dns = it
                            MmkvManager.encodeSettings(RootPrivacyPolicy.PREF_SECURE_DNS, it)
                            apply()
                        }
                    )
                }
                Text(stringResource(R.string.local_privacy_apply_help), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
                NavigationBarsSpacer()
            }
        }
    }

}
