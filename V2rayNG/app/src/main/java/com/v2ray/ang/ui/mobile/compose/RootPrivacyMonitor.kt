package com.v2ray.ang.ui.mobile.compose

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
        echo '===== TCP sockets ====='
        ss -ntpei 2>&1 || true
        echo '===== UDP sockets ====='
        ss -nupe 2>&1 || true
        for cmd in iptables ip6tables; do
            echo "===== ${'$'}cmd ====="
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_privacy_monitor)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_monitor_help), style = MaterialTheme.typography.bodySmall)
                Row {
                    Checkbox(checked = autoRefresh, onCheckedChange = { autoRefresh = it })
                    Text(stringResource(R.string.local_privacy_live))
                }
                if (noRoot) Text(stringResource(R.string.local_privacy_root_unavailable))
                if (busy && output == null) CircularProgressIndicator()
                SelectionContainer {
                    Text(
                        text = output.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { request++ }, enabled = !busy && !autoRefresh) {
                Text(stringResource(R.string.local_privacy_refresh))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.local_privacy_close)) }
        }
    )
}
}cmd" -t filter -nvxL "$chain" 2>&1 || true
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_privacy_monitor)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_monitor_help), style = MaterialTheme.typography.bodySmall)
                Row {
                    Checkbox(checked = autoRefresh, onCheckedChange = { autoRefresh = it })
                    Text(stringResource(R.string.local_privacy_live))
                }
                if (noRoot) Text(stringResource(R.string.local_privacy_root_unavailable))
                if (busy && output == null) CircularProgressIndicator()
                SelectionContainer {
                    Text(
                        text = output.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { request++ }, enabled = !busy && !autoRefresh) {
                Text(stringResource(R.string.local_privacy_refresh))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.local_privacy_close)) }
        }
    )
}
}chain" 2>&1 || true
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_privacy_monitor)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_monitor_help), style = MaterialTheme.typography.bodySmall)
                Row {
                    Checkbox(checked = autoRefresh, onCheckedChange = { autoRefresh = it })
                    Text(stringResource(R.string.local_privacy_live))
                }
                if (noRoot) Text(stringResource(R.string.local_privacy_root_unavailable))
                if (busy && output == null) CircularProgressIndicator()
                SelectionContainer {
                    Text(
                        text = output.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { request++ }, enabled = !busy && !autoRefresh) {
                Text(stringResource(R.string.local_privacy_refresh))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.local_privacy_close)) }
        }
    )
}
}cmd" -t filter -nvxL "${' 2>&1 || true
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_privacy_monitor)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_monitor_help), style = MaterialTheme.typography.bodySmall)
                Row {
                    Checkbox(checked = autoRefresh, onCheckedChange = { autoRefresh = it })
                    Text(stringResource(R.string.local_privacy_live))
                }
                if (noRoot) Text(stringResource(R.string.local_privacy_root_unavailable))
                if (busy && output == null) CircularProgressIndicator()
                SelectionContainer {
                    Text(
                        text = output.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { request++ }, enabled = !busy && !autoRefresh) {
                Text(stringResource(R.string.local_privacy_refresh))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.local_privacy_close)) }
        }
    )
}
}chain" 2>&1 || true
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_privacy_monitor)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.local_privacy_monitor_help), style = MaterialTheme.typography.bodySmall)
                Row {
                    Checkbox(checked = autoRefresh, onCheckedChange = { autoRefresh = it })
                    Text(stringResource(R.string.local_privacy_live))
                }
                if (noRoot) Text(stringResource(R.string.local_privacy_root_unavailable))
                if (busy && output == null) CircularProgressIndicator()
                SelectionContainer {
                    Text(
                        text = output.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { request++ }, enabled = !busy && !autoRefresh) {
                Text(stringResource(R.string.local_privacy_refresh))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.local_privacy_close)) }
        }
    )
}
