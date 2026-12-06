package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R

@Composable
fun PreferenceGroupHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
    )
}

@Composable
fun CollapsiblePreferenceGroupHeader(
    title: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onExpandedChange(!expanded) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Icon(
            painter = painterResource(R.drawable.ic_expand_more_24dp),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier
                .size(24.dp)
                .rotate(if (expanded) 180f else 0f)
        )
    }
}

// Material3 1.5.0 native segmented list rows own their press/shape transitions.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsItemRow(
    icon: Painter?,
    title: String,
    description: String?,
    enabled: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    segmentIndex: Int = 0,
    segmentCount: Int = 1,
    checked: Boolean? = null,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    val shapes = ListItemDefaults.segmentedShapes(index = segmentIndex, count = segmentCount)
    val scheme = MaterialTheme.colorScheme
    // A switch already communicates its state; do not recolor its entire row.
    val colors = ListItemDefaults.segmentedColors(
        containerColor = scheme.surfaceContainerLow,
        selectedContainerColor = scheme.surfaceContainerLow,
        selectedContentColor = scheme.onSurface
    )
    val supporting: (@Composable () -> Unit)? = description?.takeIf { it.isNotEmpty() }?.let { summary ->
        { Text(summary, style = MaterialTheme.typography.bodyMedium, color = if (enabled) scheme.onSurfaceVariant else scheme.onSurface.copy(alpha = 0.38f)) }
    }
    val leading: (@Composable () -> Unit)? = icon?.let { painter ->
        {
            ExpressiveIdentityMark(tone = title.hashCode(), size = 36.dp, enabled = enabled) { ink ->
                Icon(painter = painter, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
            }
        }
    }
    val endContent = trailing ?: if (checked == null && onClick != null) {
        @Composable {
            Icon(
                painterResource(R.drawable.ic_expand_more_24dp),
                contentDescription = null,
                tint = if (enabled) scheme.onSurfaceVariant else scheme.onSurface.copy(alpha = 0.38f),
                modifier = Modifier.size(20.dp).rotate(-90f)
            )
        }
    } else null
    if (checked != null && onCheckedChange != null) {
        SegmentedListItem(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier.fillMaxWidth().heightIn(min = 64.dp),
            enabled = enabled,
            shapes = shapes,
            colors = colors,
            supportingContent = supporting,
            leadingContent = leading,
            trailingContent = endContent
        ) { Text(title, style = MaterialTheme.typography.bodyLarge) }
    } else {
        SegmentedListItem(
            onClick = onClick ?: {},
            modifier = modifier.fillMaxWidth().heightIn(min = 64.dp),
            enabled = enabled && onClick != null,
            shapes = shapes,
            colors = colors,
            supportingContent = supporting,
            leadingContent = leading,
            trailingContent = endContent
        ) { Text(title, style = MaterialTheme.typography.bodyLarge) }
    }
}

@Composable
fun SettingsEditItem(
    icon: Painter? = null,
    title: String,
    value: String,
    onValueChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isPassword: Boolean = false,
    keyboardNumber: Boolean = false,
    segmentIndex: Int = 0,
    segmentCount: Int = 1
) {
    var showDialog by remember { mutableStateOf(false) }
    val description = if (isPassword) {
        if (value.isEmpty()) null else "******"
    } else {
        value.ifEmpty { null }
    }

    SettingsItemRow(
        icon = icon,
        title = title,
        description = description,
        enabled = enabled,
        onClick = if (enabled) {
            { showDialog = true }
        } else null,
        modifier = modifier,
        segmentIndex = segmentIndex,
        segmentCount = segmentCount
    )

    if (showDialog) {
        var text by remember { mutableStateOf(value) }
        InputDialog(
            title = title,
            fields = listOf(
                InputField(
                    label = title,
                    value = text,
                    visualTransformation = if (isPassword) androidx.compose.ui.text.input.PasswordVisualTransformation() else VisualTransformation.None
                )
            ),
            onFieldChange = { _, v -> text = v },
            confirmText = stringResource(R.string.action_ok),
            dismissText = stringResource(R.string.action_cancel),
            onConfirm = { showDialog = false; onValueChanged(text) },
            onDismiss = { showDialog = false }
        )
    }
}

@Composable
fun SettingsListItem(
    icon: Painter? = null,
    title: String,
    entries: List<String>,
    values: List<String>,
    selectedValue: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    segmentIndex: Int = 0,
    segmentCount: Int = 1
) {
    var showDialog by remember { mutableStateOf(false) }
    val options = entries.zip(values)
    val selectedOption = options.find { it.second == selectedValue } ?: options.firstOrNull()
    val summary = selectedOption?.first.orEmpty()

    SettingsItemRow(
        icon = icon,
        title = title,
        description = summary.ifEmpty { null },
        enabled = enabled,
        onClick = if (enabled) {
            { showDialog = true }
        } else null,
        modifier = modifier,
        segmentIndex = segmentIndex,
        segmentCount = segmentCount
    )

    if (showDialog) {
        SelectListDialog(
            title = title,
            options = options,
            optionText = { it.first },
            selectedOption = selectedOption,
            onSelected = { option ->
                showDialog = false
                onSelected(option.second)
            },
            onDismiss = { showDialog = false },
            showRadio = true
        )
    }
}

@Composable
fun SettingsMenuItem(
    icon: Painter? = null,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    segmentIndex: Int = 0,
    segmentCount: Int = 1
) {
    SettingsItemRow(
        icon = icon,
        title = title,
        description = subtitle,
        enabled = true,
        onClick = onClick,
        modifier = modifier,
        segmentIndex = segmentIndex,
        segmentCount = segmentCount
    )
}

@Composable
fun SettingsSwitchItem(
    icon: Painter? = null,
    title: String,
    summary: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    segmentIndex: Int = 0,
    segmentCount: Int = 1
) {
    SettingsItemRow(
        icon = icon,
        title = title,
        description = summary,
        enabled = enabled,
        onClick = null,
        modifier = modifier.then(LocalEditorFocus.current?.target() ?: Modifier),
        segmentIndex = segmentIndex,
        segmentCount = segmentCount,
        checked = checked,
        onCheckedChange = onCheckedChange,
        trailing = {
            // The row owns toggle semantics and focus; the native switch displays its state.
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    )
}
