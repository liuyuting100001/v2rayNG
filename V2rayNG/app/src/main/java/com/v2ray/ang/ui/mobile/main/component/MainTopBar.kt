package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.compose.AppTopBar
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
    var sheet by rememberSaveable { mutableStateOf(0) }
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
            if (!showSearch) IconButton(onClick = { onSearchToggle(true) }, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_search_24dp), stringResource(R.string.acc_search))
            }
            FilledIconButton(onClick = { sheet = 1 }, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_add_24dp), stringResource(R.string.acc_add))
            }
            IconButton(onClick = { sheet = 2 }, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_more_vert_24dp), stringResource(R.string.acc_more))
            }
        }
    )
    if (sheet != 0) {
        val import = sheet == 1
        // Keep the menu a secondary surface, with a bounded independently scrollable list.
        val maxListHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.50f - 100.dp).coerceAtLeast(80.dp)
        ModalBottomSheet(
            onDismissRequest = { sheet = 0 },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)
        ) {
            Text(stringResource(if (import) R.string.local_menu_add_title else R.string.local_menu_actions_title),
                style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = maxListHeight),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (import) {
                    item { MenuSectionTitle(R.string.local_menu_import_section) }
                    itemsIndexed(ImportMenuAction.entries.take(3)) { index, item ->
                        SheetMenuRow(stringResource(item.labelRes), index, 3) { sheet = 0; onAction(item.action) }
                    }
                    item { MenuSectionTitle(R.string.local_menu_manual_section) }
                    itemsIndexed(ImportMenuAction.entries.drop(3)) { index, item ->
                        SheetMenuRow(stringResource(item.labelRes), index, ImportMenuAction.entries.size - 3) { sheet = 0; onAction(item.action) }
                    }
                } else {
                    item { MenuSectionTitle(R.string.local_menu_connection_section) }
                    itemsIndexed(listOf(MainMoreMenuAction.RestartService, MainMoreMenuAction.LocateSelected,
                        MainMoreMenuAction.TestAll, MainMoreMenuAction.TestAllRealPing,
                        MainMoreMenuAction.SortByTestResults, MainMoreMenuAction.UpdateSubscriptions)) { index, item ->
                        SheetMenuRow(stringResource(item.labelRes), index, 6) { sheet = 0; onMoreMenuAction(item) }
                    }
                    item { MenuSectionTitle(R.string.local_menu_manage_section) }
                    itemsIndexed(listOf(MainMoreMenuAction.ExportAll, MainMoreMenuAction.DeleteDuplicate,
                        MainMoreMenuAction.DeleteInvalid, MainMoreMenuAction.DeleteAll)) { index, item ->
                        SheetMenuRow(stringResource(item.labelRes), index, 4, item == MainMoreMenuAction.DeleteAll) { sheet = 0; onMoreMenuAction(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuSectionTitle(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SheetMenuRow(label: String, index: Int, count: Int, destructive: Boolean = false, onClick: () -> Unit) {
    SegmentedListItem(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge,
            color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}
