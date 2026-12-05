package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Grouped settings rows: rounded group ends, small internal corners, native list semantics. */
@Composable
internal fun SettingsOverviewRow(
    title: String,
    summary: String,
    iconRes: Int,
    first: Boolean = true,
    last: Boolean = true,
    tone: Int = 0,
    onClick: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val (iconBackground, iconForeground) = when (tone % 3) {
        1 -> c.secondaryContainer to c.onSecondaryContainer
        2 -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.primaryContainer to c.onPrimaryContainer
    }
    val top = if (first) 20.dp else 4.dp
    val bottom = if (last) 20.dp else 4.dp
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
        color = c.surfaceContainerHigh
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
            supportingContent = { Text(summary, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) },
            leadingContent = {
                Surface(shape = CircleShape, color = iconBackground, modifier = Modifier.size(42.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(iconRes), contentDescription = null, tint = iconForeground, modifier = Modifier.size(24.dp))
                    }
                }
            }
        )
    }
}
