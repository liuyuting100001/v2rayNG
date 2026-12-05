package com.v2ray.ang.ui.mobile.compose

import android.content.pm.ApplicationInfo
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Switch
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.root.RootAppFirewall
import com.v2ray.ang.root.RootAppAudit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

    BackHandler(onBack = onDismiss)
    Scaffold(
        topBar = { AppTopBar(title = stringResource(R.string.local_privacy_apps), onBackClick = onDismiss) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = {
                val available = apps.orEmpty().filter { it.canBlock }.map { it.packageName }.toSet()
                val valid = selected.intersect(available)
                onSave(valid.sorted().joinToString(","), reviewedSelection.intersect(valid).sorted().joinToString(","))
            }, enabled = apps != null && error == null) { Text(stringResource(R.string.local_privacy_save)) }
        
                }
            }
        }
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    val visible = entries.filter {
                        (!systemOnly || it.system) && (it.name.contains(search, true) || it.packageName.contains(search, true) ||
                            it.uid.toString().contains(search))
                    }
                    LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(visible, key = { it.packageName }) { item ->
                            val checked = item.packageName in selected
                            Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                                ListItem(
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    supportingContent = {
                                        Column {
                                            Text(item.packageName, style = MaterialTheme.typography.bodySmall)
                                            Text(stringResource(if (!item.canBlock) R.string.local_privacy_protected
                                                else if (checked) R.string.local_privacy_blocked else R.string.local_privacy_allowed),
                                                color = if (checked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                            FilledTonalButton(onClick = { auditTarget = item }) {
                                                Text(stringResource(R.string.local_privacy_audit))
                                            }
                                        }
                                    },
                                    trailingContent = {
                                        Switch(
                                            checked = !checked,
                                            enabled = item.canBlock || checked,
                                            onCheckedChange = { allowed ->
                                                if (allowed) {
                                                    selected = selected - item.packageName
                                                    reviewedSelection = reviewedSelection - item.packageName
                                                } else if (item.system && item.packageName !in reviewedSelection) {
                                                    pending = item
                                                } else selected = selected + item.packageName
                                            }
                                        )
                                    }
                                ) { Text(item.name) }
                            }
                        }
                    }
                }

            }
        }
    }

    auditTarget?.let { item ->
        RootPrivacyAuditDialog(item.name, item.packageName) { auditTarget = null }
    }
    pending?.let { item ->
        AlertDialog(
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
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
    var permissionError by remember(pkg) { mutableStateOf(false) }
    var changing by remember(pkg) { mutableStateOf(false) }
    var pendingPermission by remember(pkg) { mutableStateOf<RootAppAudit.Permission?>(null) }
    val scope = rememberCoroutineScope()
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
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_audit_help), style = MaterialTheme.typography.bodySmall)
                if (permissionError) Text(stringResource(R.string.local_privacy_permission_error), color = MaterialTheme.colorScheme.error)
                if (changing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                val scan = result
                if (error != null) {
                    Text(error.orEmpty())
                } else if (scan == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    Text(stringResource(R.string.local_privacy_audit_classes, scan.inspectedClasses))
                    if (scan.partial) Text(stringResource(R.string.local_privacy_audit_partial))
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        item { Text(stringResource(R.string.local_privacy_audit_trackers, scan.trackers.size), style = MaterialTheme.typography.titleSmall) }
                        items(scan.trackers) { Text(it, modifier = Modifier.padding(vertical = 4.dp)) }
                        item { Text(stringResource(R.string.local_privacy_audit_permissions), style = MaterialTheme.typography.titleSmall) }
                        items(scan.permissions, key = { it.name }) { permission ->
                            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), shape = MaterialTheme.shapes.large) {
                                ListItem(
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    supportingContent = {
                                        Column {
                                            Text(permission.name, style = MaterialTheme.typography.bodySmall)
                                            Text(stringResource(if (permission.granted) R.string.local_privacy_audit_granted else R.string.local_privacy_audit_not_granted))
                                            if (!permission.editable) Text(stringResource(R.string.local_privacy_permission_readonly), style = MaterialTheme.typography.bodySmall)
                                        }
                                    },
                                    trailingContent = {
                                        Switch(checked = permission.granted, enabled = permission.editable && !changing,
                                            onCheckedChange = { pendingPermission = permission })
                                    }
                                ) { Text(permission.label) }
                            }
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
    pendingPermission?.let { permission ->
        AlertDialog(
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            onDismissRequest = { pendingPermission = null },
            title = { Text(stringResource(R.string.local_privacy_permission_change)) },
            text = { Text(stringResource(R.string.local_privacy_permission_confirm, permission.label, name)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingPermission = null
                    changing = true
                    permissionError = false
                    scope.launch {
                        try {
                            permissionError = !RootAppAudit.changePermission(context, pkg, permission.name, !permission.granted)
                            val latest = withContext(Dispatchers.IO) { RootAppAudit.readPermissions(context, pkg) }
                            result = result?.copy(permissions = latest)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            permissionError = true
                        } finally {
                            changing = false
                        }
                    }
                }) { Text(stringResource(if (permission.granted) R.string.local_privacy_permission_revoke else R.string.local_privacy_permission_grant)) }
            },
            dismissButton = { TextButton(onClick = { pendingPermission = null }) { Text(stringResource(android.R.string.cancel)) } }
        )
    }

}
