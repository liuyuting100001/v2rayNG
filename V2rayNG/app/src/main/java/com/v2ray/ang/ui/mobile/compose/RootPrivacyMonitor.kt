package com.v2ray.ang.ui.mobile.compose

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.root.RootManager
import com.v2ray.ang.root.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val uidPattern = Regex("\\buid:(\\d+)\\b")

private suspend fun networkSnapshot(context: Context): String = withContext(Dispatchers.IO) {
    val result = RootShell.runScript(context, "privacy_snapshot.sh", """
        date
        echo '===== TCP and UDP sockets ====='
        ss -ntupe 2>&1 || true
        echo '===== IPv4 policy rules and proxy routing table ====='
        ip rule show 2>&1 || true
        ip route show table 2024 2>&1 || true
        echo '===== IPv6 policy rules and proxy routing table ====='
        ip -6 rule show 2>&1 || true
        ip -6 route show table 2024 2>&1 || true
        echo '===== TUN interface ====='
        ip -s link show utun7788 2>&1 || true
        for cmd in iptables ip6tables; do
            echo "===== ${'$'}cmd ====="
            "${'
                "${'$'}cmd" -t filter -nvxL "${'$'}chain" 2>&1 || true
            done
        done
    """.trimIndent())
    val cache = mutableMapOf<Int, String>()
    result.output.lineSequence().take(2000).joinToString("\n") { line ->
        val uid = uidPattern.find(line)?.groupValues?.get(1)?.toIntOrNull()
        if (uid == null) line else {
            val name = cache.getOrPut(uid) {
                context.packageManager.getPackagesForUid(uid).orEmpty().joinToString(", ")
            }
            if (name.isBlank()) line else "$line [$name]"
        }
    }
}

@Composable
internal fun RootPrivacyMonitor(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var autoRefresh by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf(0) }
    var output by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf(false) }
    val connections = remember(output) {
        output.orEmpty().lineSequence().filter { it.startsWith("tcp ") || it.startsWith("udp ") || it.startsWith("tcp6 ") || it.startsWith("udp6 ") }
            .mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 7)
                if (parts.size < 6 || parts[1] == "LISTEN") null else Triple(uidPattern.find(line)?.groupValues?.get(1), parts[0].uppercase(), parts[5])
            }.toList()
    }
    val groups = remember(connections) { connections.groupBy { it.first }.entries.sortedByDescending { it.value.size } }
    var noRoot by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(request, autoRefresh) {
        busy = true
        try {
            if (!RootManager.refresh()) {
                noRoot = true
                return@LaunchedEffect
            }
            noRoot = false
            do {
                output = networkSnapshot(context)
                busy = false
                if (autoRefresh) delay(5000)
            } while (autoRefresh)
        } finally {
            busy = false
        }
    }

    BackHandler(onBack = onDismiss)
    Scaffold(
        topBar = { AppTopBar(title = stringResource(R.string.local_privacy_monitor), onBackClick = onDismiss) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { request++ }, enabled = !busy && !autoRefresh) {
                Text(stringResource(R.string.local_privacy_refresh))
            }
        
                }
            }
        }
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_monitor_help), style = MaterialTheme.typography.bodySmall)
                ListItem(
                    trailingContent = { Switch(checked = autoRefresh, onCheckedChange = { autoRefresh = it }) }
                ) { Text(stringResource(R.string.local_privacy_live)) }
                if (noRoot) Text(stringResource(R.string.local_privacy_root_unavailable))
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.local_privacy_connections, connections.size), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.local_privacy_apps_connected, groups.size), style = MaterialTheme.typography.bodyMedium)
                if (groups.isEmpty()) Text(stringResource(R.string.local_privacy_no_connections))
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(groups, key = { it.key ?: "unknown" }) { group ->
                        val uid = group.key?.toIntOrNull()
                        val unknown = stringResource(R.string.local_privacy_unknown)
                        val title = remember(uid) {
                            val pm = context.packageManager
                            val packages = uid?.let { pm.getPackagesForUid(it) }.orEmpty()
                            packages.joinToString(", ") { pkg ->
                                runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
                            }.ifEmpty { if (uid == null) unknown else "UID $uid" }
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(title, style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.local_privacy_connections, group.value.size), style = MaterialTheme.typography.bodySmall)
                                group.value.map { it.second + "  " + it.third }.distinct().take(8).forEach {
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = { details = !details }) { Text(stringResource(R.string.local_privacy_details)) }
                if (details && output != null) TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("Root network diagnostics", output.orEmpty()))
                }) { Text(stringResource(R.string.local_privacy_copy_diagnostics)) }
                if (details) SelectionContainer {
                    Text(
                        text = output.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

            }
        }
    }
}
}cmd" -t mangle -nvxL CORE_FILTER 2>&1 || true
            "${'
                "${'$'}cmd" -t filter -nvxL "${'$'}chain" 2>&1 || true
            done
        done
    """.trimIndent())
    val cache = mutableMapOf<Int, String>()
    result.output.lineSequence().take(2000).joinToString("\n") { line ->
        val uid = uidPattern.find(line)?.groupValues?.get(1)?.toIntOrNull()
        if (uid == null) line else {
            val name = cache.getOrPut(uid) {
                context.packageManager.getPackagesForUid(uid).orEmpty().joinToString(", ")
            }
            if (name.isBlank()) line else "$line [$name]"
        }
    }
}

@Composable
internal fun RootPrivacyMonitor(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var autoRefresh by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf(0) }
    var output by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf(false) }
    val connections = remember(output) {
        output.orEmpty().lineSequence().filter { it.startsWith("tcp ") || it.startsWith("udp ") || it.startsWith("tcp6 ") || it.startsWith("udp6 ") }
            .mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 7)
                if (parts.size < 6 || parts[1] == "LISTEN") null else Triple(uidPattern.find(line)?.groupValues?.get(1), parts[0].uppercase(), parts[5])
            }.toList()
    }
    val groups = remember(connections) { connections.groupBy { it.first }.entries.sortedByDescending { it.value.size } }
    var noRoot by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(request, autoRefresh) {
        busy = true
        try {
            if (!RootManager.refresh()) {
                noRoot = true
                return@LaunchedEffect
            }
            noRoot = false
            do {
                output = networkSnapshot(context)
                busy = false
                if (autoRefresh) delay(5000)
            } while (autoRefresh)
        } finally {
            busy = false
        }
    }

    BackHandler(onBack = onDismiss)
    Scaffold(
        topBar = { AppTopBar(title = stringResource(R.string.local_privacy_monitor), onBackClick = onDismiss) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { request++ }, enabled = !busy && !autoRefresh) {
                Text(stringResource(R.string.local_privacy_refresh))
            }
        
                }
            }
        }
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_monitor_help), style = MaterialTheme.typography.bodySmall)
                ListItem(
                    trailingContent = { Switch(checked = autoRefresh, onCheckedChange = { autoRefresh = it }) }
                ) { Text(stringResource(R.string.local_privacy_live)) }
                if (noRoot) Text(stringResource(R.string.local_privacy_root_unavailable))
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.local_privacy_connections, connections.size), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.local_privacy_apps_connected, groups.size), style = MaterialTheme.typography.bodyMedium)
                if (groups.isEmpty()) Text(stringResource(R.string.local_privacy_no_connections))
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(groups, key = { it.key ?: "unknown" }) { group ->
                        val uid = group.key?.toIntOrNull()
                        val unknown = stringResource(R.string.local_privacy_unknown)
                        val title = remember(uid) {
                            val pm = context.packageManager
                            val packages = uid?.let { pm.getPackagesForUid(it) }.orEmpty()
                            packages.joinToString(", ") { pkg ->
                                runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
                            }.ifEmpty { if (uid == null) unknown else "UID $uid" }
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(title, style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.local_privacy_connections, group.value.size), style = MaterialTheme.typography.bodySmall)
                                group.value.map { it.second + "  " + it.third }.distinct().take(8).forEach {
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = { details = !details }) { Text(stringResource(R.string.local_privacy_details)) }
                if (details) SelectionContainer {
                    Text(
                        text = output.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

            }
        }
    }
}
}cmd" -t nat -nvxL CORE_DNS_OUT 2>&1 || true
            for chain in V2NG_PRIVACY_OUT V2NG_EGRESS_OUT; do
                "${'$'}cmd" -t filter -nvxL "${'$'}chain" 2>&1 || true
            done
        done
    """.trimIndent())
    val cache = mutableMapOf<Int, String>()
    result.output.lineSequence().take(2000).joinToString("\n") { line ->
        val uid = uidPattern.find(line)?.groupValues?.get(1)?.toIntOrNull()
        if (uid == null) line else {
            val name = cache.getOrPut(uid) {
                context.packageManager.getPackagesForUid(uid).orEmpty().joinToString(", ")
            }
            if (name.isBlank()) line else "$line [$name]"
        }
    }
}

@Composable
internal fun RootPrivacyMonitor(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var autoRefresh by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf(0) }
    var output by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf(false) }
    val connections = remember(output) {
        output.orEmpty().lineSequence().filter { it.startsWith("tcp ") || it.startsWith("udp ") || it.startsWith("tcp6 ") || it.startsWith("udp6 ") }
            .mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 7)
                if (parts.size < 6 || parts[1] == "LISTEN") null else Triple(uidPattern.find(line)?.groupValues?.get(1), parts[0].uppercase(), parts[5])
            }.toList()
    }
    val groups = remember(connections) { connections.groupBy { it.first }.entries.sortedByDescending { it.value.size } }
    var noRoot by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(request, autoRefresh) {
        busy = true
        try {
            if (!RootManager.refresh()) {
                noRoot = true
                return@LaunchedEffect
            }
            noRoot = false
            do {
                output = networkSnapshot(context)
                busy = false
                if (autoRefresh) delay(5000)
            } while (autoRefresh)
        } finally {
            busy = false
        }
    }

    BackHandler(onBack = onDismiss)
    Scaffold(
        topBar = { AppTopBar(title = stringResource(R.string.local_privacy_monitor), onBackClick = onDismiss) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { request++ }, enabled = !busy && !autoRefresh) {
                Text(stringResource(R.string.local_privacy_refresh))
            }
        
                }
            }
        }
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_monitor_help), style = MaterialTheme.typography.bodySmall)
                ListItem(
                    trailingContent = { Switch(checked = autoRefresh, onCheckedChange = { autoRefresh = it }) }
                ) { Text(stringResource(R.string.local_privacy_live)) }
                if (noRoot) Text(stringResource(R.string.local_privacy_root_unavailable))
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.local_privacy_connections, connections.size), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.local_privacy_apps_connected, groups.size), style = MaterialTheme.typography.bodyMedium)
                if (groups.isEmpty()) Text(stringResource(R.string.local_privacy_no_connections))
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(groups, key = { it.key ?: "unknown" }) { group ->
                        val uid = group.key?.toIntOrNull()
                        val unknown = stringResource(R.string.local_privacy_unknown)
                        val title = remember(uid) {
                            val pm = context.packageManager
                            val packages = uid?.let { pm.getPackagesForUid(it) }.orEmpty()
                            packages.joinToString(", ") { pkg ->
                                runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
                            }.ifEmpty { if (uid == null) unknown else "UID $uid" }
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(title, style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.local_privacy_connections, group.value.size), style = MaterialTheme.typography.bodySmall)
                                group.value.map { it.second + "  " + it.third }.distinct().take(8).forEach {
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = { details = !details }) { Text(stringResource(R.string.local_privacy_details)) }
                if (details) SelectionContainer {
                    Text(
                        text = output.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

            }
        }
    }
}
