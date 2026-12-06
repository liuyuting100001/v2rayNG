package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import com.v2ray.ang.ui.mobile.compose.ExpressiveIdentityMark
import com.v2ray.ang.ui.mobile.main.MainAction

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MainTopBar(
    isLoading: Boolean,
    showSearch: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSearchClose: () -> Unit,
    onSearchToggle: (Boolean) -> Unit,
    onMenuClick: () -> Unit,
    onAction: (MainAction) -> Unit,
    onMoreMenuAction: (MainMoreMenuAction) -> Unit
) {
    var menu by rememberSaveable { mutableStateOf(0) }
    AppTopBar(
        title = stringResource(R.string.app_name),
        onBackClick = {},
        isLoading = isLoading,
        isSearchActive = showSearch,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        onSearchClose = onSearchClose,
        searchPlaceholder = stringResource(R.string.menu_item_search),
        navigationIcon = {
            IconButton(onClick = if (showSearch) onSearchClose else onMenuClick,
                shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(if (showSearch) R.drawable.ic_arrow_back_24dp else R.drawable.ic_menu_24dp),
                    stringResource(if (showSearch) R.string.acc_back else R.string.acc_open_menu))
            }
        },
        actions = {
            if (!showSearch) {
                IconButton(onClick = { onSearchToggle(true) }, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_search_24dp), stringResource(R.string.acc_search))
                }
                Box {
                    FilledTonalIconButton(onClick = { menu = 1 }, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_add_24dp), stringResource(R.string.acc_add))
                    }
                    DropdownMenu(
                        expanded = menu == 1, onDismissRequest = { menu = 0 },
                        modifier = Modifier.widthIn(max = 320.dp),
                        shape = MaterialTheme.shapes.large,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        MenuSectionTitle(R.string.local_menu_import_section)
                        ImportMenuAction.entries.take(3).forEachIndexed { index, item ->
                            val icon = when (item) {
                                ImportMenuAction.QRCode -> R.drawable.ic_scan_24dp
                                ImportMenuAction.Clipboard -> R.drawable.ic_copy
                                else -> R.drawable.ic_file_24dp
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(item.labelRes), style = MaterialTheme.typography.bodyLarge) },
                                leadingIcon = {
                                    ExpressiveIdentityMark(tone = index, size = 28.dp) { ink ->
                                        Icon(painterResource(icon), null, tint = ink, modifier = Modifier.padding(5.dp))
                                    }
                                },
                                onClick = { menu = 0; onAction(item.action) }
                            )
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        MenuSectionTitle(R.string.local_menu_manual_section)
                        ImportMenuAction.entries.drop(3).forEach { item ->
                            DropdownMenuItem(
                                text = { Text(stringResource(item.labelRes), style = MaterialTheme.typography.bodyLarge) },
                                onClick = { menu = 0; onAction(item.action) }
                            )
                        }
                    }
                }
            }
            Box {
                IconButton(onClick = { menu = 2 }, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_more_vert_24dp), stringResource(R.string.acc_more))
                }
                DropdownMenu(
                    expanded = menu == 2, onDismissRequest = { menu = 0 },
                    modifier = Modifier.widthIn(max = 320.dp),
                    shape = MaterialTheme.shapes.large,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    MenuSectionTitle(R.string.local_menu_connection_section)
                    listOf(MainMoreMenuAction.RestartService, MainMoreMenuAction.LocateSelected,
                        MainMoreMenuAction.TestAll, MainMoreMenuAction.TestAllRealPing,
                        MainMoreMenuAction.SortByTestResults, MainMoreMenuAction.UpdateSubscriptions).forEach { item ->
                        MainMenuItem(item) { menu = 0; onMoreMenuAction(item) }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    MenuSectionTitle(R.string.local_menu_manage_section)
                    listOf(MainMoreMenuAction.ExportAll, MainMoreMenuAction.DeleteDuplicate,
                        MainMoreMenuAction.DeleteInvalid, MainMoreMenuAction.DeleteAll).forEach { item ->
                        MainMenuItem(item) { menu = 0; onMoreMenuAction(item) }
                    }
                }
            }
        }
    )
}

@Composable
private fun MainMenuItem(item: MainMoreMenuAction, onClick: () -> Unit) {
    val icon = when (item) {
        MainMoreMenuAction.RestartService, MainMoreMenuAction.UpdateSubscriptions -> R.drawable.ic_refresh_24dp
        MainMoreMenuAction.LocateSelected -> R.drawable.ic_search_24dp
        MainMoreMenuAction.TestAll, MainMoreMenuAction.TestAllRealPing -> R.drawable.ic_stopwatch_24dp
        MainMoreMenuAction.SortByTestResults -> R.drawable.ic_outline_filter_alt_24
        MainMoreMenuAction.ExportAll -> R.drawable.ic_share_24dp
        else -> R.drawable.ic_delete_24dp
    }
    val color = if (item == MainMoreMenuAction.DeleteAll) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    DropdownMenuItem(
        text = { Text(stringResource(item.labelRes), style = MaterialTheme.typography.bodyLarge, color = color) },
        leadingIcon = { Icon(painterResource(icon), null, tint = color) },
        onClick = onClick
    )
}

@Composable
private fun MenuSectionTitle(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp))
}
