package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.v2ray.ang.ui.mobile.main.MainStatus
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.main.MainAction

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MainBottomBar(
    displayText: String,
    isRunning: Boolean,
    isDarkTheme: Boolean,
    onAction: (MainAction) -> Unit,
    modifier: Modifier = Modifier,
    status: MainStatus? = null
) {
    val testResult = (status as? MainStatus.ConnectionTest)?.result
    var showDetails by remember { mutableStateOf(false) }
    val connectionScale by animateFloatAsState(
        targetValue = if (isRunning) 1f else 0.94f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 420f),
        label = "Connection shape feedback"
    )
    val title = if (testResult != null && testResult.delayMillis >= 0 && isRunning) stringResource(R.string.connection_connected)
        else displayText.lineSequence().firstOrNull().orEmpty()
    val detail = if (testResult != null && testResult.delayMillis >= 0) {
        listOfNotNull(stringResource(R.string.server_test_delay_value, testResult.delayMillis),
            testResult.country?.takeIf { it.isNotBlank() }).joinToString(" · ")
    } else displayText.lineSequence().drop(1).firstOrNull().orEmpty()
    Surface(
        modifier = modifier.widthIn(max = 720.dp).fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                onClick = { if (testResult != null) showDetails = true else onAction(MainAction.TestCurrentServer) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = MaterialTheme.shapes.large,
                color = Color.Transparent
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(shape = CircleShape, color = if (isRunning) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline, modifier = Modifier.size(8.dp)) {}
                    Text(title, style = MaterialTheme.typography.titleLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (detail.isNotEmpty()) {
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            FilledIconToggleButton(
                checked = isRunning,
                onCheckedChange = { onAction(MainAction.ToggleService) },
                modifier = Modifier.size(64.dp).graphicsLayer {
                    scaleX = connectionScale
                    scaleY = connectionScale
                },
                shapes = IconButtonDefaults.toggleableShapes(
                    shape = RoundedCornerShape(18.dp),
                    pressedShape = RoundedCornerShape(12.dp),
                    checkedShape = CircleShape
                ),
                colors = IconButtonDefaults.filledIconToggleButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    checkedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            ) {
                Icon(painterResource(if (isRunning) R.drawable.ic_stop_24dp else R.drawable.ic_play_24dp),
                    contentDescription = stringResource(if (isRunning) R.string.acc_stop else R.string.acc_start))
            }
        }
    }
    if (showDetails) AlertDialog(
        onDismissRequest = { showDetails = false },
        title = { Text(stringResource(R.string.local_menu_connection_section)) },
        text = { androidx.compose.foundation.text.selection.SelectionContainer { Text(displayText) } },
        confirmButton = { TextButton(onClick = { showDetails = false; onAction(MainAction.TestCurrentServer) }) {
            Text(stringResource(R.string.local_menu_retest))
        } },
        dismissButton = { TextButton(onClick = { showDetails = false }) { Text(stringResource(R.string.action_close)) } }
    )

}
