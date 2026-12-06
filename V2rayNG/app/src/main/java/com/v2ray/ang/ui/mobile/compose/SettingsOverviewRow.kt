package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import com.v2ray.ang.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Grouped settings rows: rounded group ends, small internal corners, native list semantics. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
    val iconBackground = c.secondaryContainer
    val iconForeground = c.onSecondaryContainer
    // Native expressive component manages press/focus/shape transitions itself.
    val count = if (first && last) 1 else if (first || last) 2 else 3
    val index = if (first) 0 else if (last) count - 1 else 1
    SegmentedListItem(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(containerColor = c.surfaceContainerLow),
        supportingContent = if (summary.isBlank()) null else {
            { Text(summary, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
        },
            leadingContent = {
                Surface(shape = CircleShape, color = iconBackground, modifier = Modifier.size(40.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(iconRes), contentDescription = null, tint = iconForeground, modifier = Modifier.size(24.dp))
                    }
                }
            },
        trailingContent = {
            Icon(painterResource(R.drawable.ic_expand_more_24dp), contentDescription = null,
                tint = c.onSurfaceVariant, modifier = Modifier.size(20.dp).rotate(-90f))
        }
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
    }
}
