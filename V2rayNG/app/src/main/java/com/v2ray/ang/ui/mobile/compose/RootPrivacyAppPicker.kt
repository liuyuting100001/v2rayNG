package com.v2ray.ang.ui.mobile.compose

import android.content.pm.ApplicationInfo
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.root.RootAppFirewall
import com.v2ray.ang.root.RootAppAudit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class PrivacyApp(
    val name: String,
    val packageName: String,
    val uid: Int,
    val system: Boolean,
    val canBlock: Boolean,
    val reason: String?,
)

/** Uses standard Material 3 components, and never changes application permissions itself. */
@Composable
internal fun RootPrivacyAppPicker(
    blocked: String,
    reviewed: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<PrivacyApp>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(RootAppFirewall.parsePackages(blocked)) }
    var reviewedSelection by remember { mutableStateOf(RootAppFirewall.parsePackages(reviewed)) }
    var search by remember { mutableStateOf("") }
    var systemOnly by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PrivacyApp?>(null) }
    var auditTarget by remember { mutableStateOf<PrivacyApp?>(null) }

    LaunchedEffect(context) {
        try {
            apps = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0).map { info ->
                    val pkg = info.packageName
                    val system = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                    val eligibility = runCatching {
                        RootAppFirewall.resolveBlockedUids(context, pkg, if (system) pkg else "")
                    }
                    PrivacyApp(info.loadLabel(pm).toString(), pkg, info.uid, system,
                        eligibility.isSuccess, eligibility.exceptionOrNull()?.message)
                }.sortedWith(compareBy<PrivacyApp> { it.name.lowercase() }.thenBy { it.packageName })
            }
        } catch (e: Exception) {
            error = e.javaClass.simpleName
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_privacy_apps)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_apps_help), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = search, onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.local_privacy_search)) },
                )
                Row {
                    Checkbox(checked = systemOnly, onCheckedChange = { systemOnly = it })
                    Text(stringResource(R.string.local_privacy_system_only), modifier = Modifier.padding(top = 12.dp))
                }
                Text(stringResource(R.string.local_privacy_selected, selected.size))
                val entries = apps
                if (error != null) {
                    Text(error.orEmpty())
                } else if (entries == null) {
                    CircularProgressIndicator()
                } else {
                    val visible = entries.filter {
                        (!systemOnly || it.system) && (it.name.contains(search, true) || it.packageName.contains(search, true) ||
                            it.uid.toString().contains(search))
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                        items(visible, key = { it.packageName }) { item ->
                            val checked = item.packageName in selected
                            ListItem(
                                headlineContent = { Text(item.name) },
                                supportingContent = {
                                    Column {
                                    Text(buildString {
                                        append(item.packageName)
                                        append(" · UID ")
                                        append(item.uid)
                                        if (item.system) append(" · system")
                                        if (!item.canBlock && item.reason != null) append("\n" + item.reason)
                                    }, style = MaterialTheme.typography.bodySmall)
                                    TextButton(onClick = { auditTarget = item }) {
                                        Text(stringResource(R.string.local_privacy_audit))
                                    }
                                    }
                                },
                                trailingContent = {
                                    Checkbox(
                                        checked = checked,
                                        enabled = item.canBlock || checked,
                                        onCheckedChange = { desired ->
                                            if (!desired) {
                                                selected = selected - item.packageName
                                                reviewedSelection = reviewedSelection - item.packageName
                                            } else if (item.system && item.packageName !in reviewedSelection) {
                                                pending = item
                                            } else {
                                                selected = selected + item.packageName
                                            }
                                        }
                                    )
                                }
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val available = apps.orEmpty().filter { it.canBlock }.map { it.packageName }.toSet()
                val valid = selected.intersect(available)
                onSave(valid.sorted().joinToString(","), reviewedSelection.intersect(valid).sorted().joinToString(","))
            }, enabled = apps != null && error == null) { Text(stringResource(R.string.local_privacy_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )

    auditTarget?.let { item ->
        RootPrivacyAuditDialog(item.name, item.packageName) { auditTarget = null }
    }
    pending?.let { item ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.local_privacy_review_system)) },
            text = { Text(stringResource(R.string.local_privacy_review_help, item.name, item.packageName)) },
            confirmButton = {
                TextButton(onClick = {
                    selected = selected + item.packageName
                    reviewedSelection = reviewedSelection + item.packageName
                    pending = null
                }) { Text(stringResource(R.string.local_privacy_confirm_block)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(android.R.string.cancel)) } }
        )
    }
}

@Composable
private fun RootPrivacyAuditDialog(name: String, pkg: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var result by remember(pkg) { mutableStateOf<RootAppAudit.Result?>(null) }
    var error by remember(pkg) { mutableStateOf<String?>(null) }
    LaunchedEffect(pkg) {
        try {
            result = withContext(Dispatchers.IO) { RootAppAudit.inspect(context, pkg) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.javaClass.simpleName
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_audit_help), style = MaterialTheme.typography.bodySmall)
                val scan = result
                if (error != null) {
                    Text(error.orEmpty())
                } else if (scan == null) {
                    CircularProgressIndicator()
                } else {
                    Text(stringResource(R.string.local_privacy_audit_classes, scan.inspectedClasses))
                    if (scan.partial) Text(stringResource(R.string.local_privacy_audit_partial))
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        item { Text(stringResource(R.string.local_privacy_audit_trackers, scan.trackers.size), style = MaterialTheme.typography.titleSmall) }
                        items(scan.trackers) { Text(it, modifier = Modifier.padding(vertical = 4.dp)) }
                        item { Text(stringResource(R.string.local_privacy_audit_permissions), style = MaterialTheme.typography.titleSmall) }
                        items(scan.permissions) {
                            Text(it.name + " · " + stringResource(if (it.granted) R.string.local_privacy_audit_granted else R.string.local_privacy_audit_not_granted),
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }
            }) { Text(stringResource(R.string.local_privacy_audit_manage)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}
