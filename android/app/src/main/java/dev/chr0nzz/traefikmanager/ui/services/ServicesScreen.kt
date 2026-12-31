package dev.chr0nzz.traefikmanager.ui.services

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chr0nzz.traefikmanager.data.model.ServiceRow
import dev.chr0nzz.traefikmanager.data.repo.ProviderCount
import dev.chr0nzz.traefikmanager.ui.components.CardColumns
import dev.chr0nzz.traefikmanager.ui.components.cardRows
import dev.chr0nzz.traefikmanager.ui.components.tmPaneScaffoldDirective
import dev.chr0nzz.traefikmanager.ui.components.EmptyState
import dev.chr0nzz.traefikmanager.ui.components.ErrorState
import dev.chr0nzz.traefikmanager.ui.components.LoadingState
import dev.chr0nzz.traefikmanager.ui.components.ProviderRow
import dev.chr0nzz.traefikmanager.ui.components.SectionLabel
import dev.chr0nzz.traefikmanager.ui.components.TmStatus
import dev.chr0nzz.traefikmanager.ui.components.only
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.ui.components.asString
import androidx.compose.ui.platform.LocalResources

@OptIn(ExperimentalMaterial3AdaptiveApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ServicesScreen(
    onOpenDrawer: () -> Unit = {},
    initialStatus: String? = null,
    initialProvider: String? = null,
    modifier: Modifier = Modifier,
    viewModel: ServicesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = rememberListDetailPaneScaffoldNavigator<String>(
        scaffoldDirective = tmPaneScaffoldDirective(),
    )
    val scope = rememberCoroutineScope()
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val searchBarState = rememberSearchBarState()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    LaunchedEffect(initialStatus, initialProvider) {
        viewModel.applyDeepLink(initialStatus, initialProvider)
    }
    LaunchedEffect(viewModel.queryState) {
        snapshotFlow { viewModel.queryState.text.toString() }.collect(viewModel::onQueryChange)
    }

    val select: (ServiceRow) -> Unit = { service ->
        selectedKey = service.key
        scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, service.key) }
    }

    val moved = state.moved
    val shownKey = if (moved != null && moved.from == selectedKey) moved.to else selectedKey
    LaunchedEffect(moved) {
        if (moved == null) return@LaunchedEffect
        if (moved.from == selectedKey) {
            selectedKey = moved.to
            if (moved.to == null && navigator.canNavigateBack()) navigator.navigateBack()
        }
        viewModel.consumeMove()
    }

    val detailOnly = navigator.canNavigateBack()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    val editorOpen = state.editing != null
    LaunchedEffect(state.message, editorOpen) {
        val message = state.message?.takeUnless { editorOpen } ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message.resolve(resources))
        viewModel.consumeMessage()
    }

    state.editing?.let { draft ->
        ServiceEditorSheet(
            draft = draft,
            services = state.services.map { it.shortName }.filterNot { it == draft.originalName },
            busy = state.busy,
            error = state.editError?.asString(),
            refusals = state.editRefusals,
            onChange = viewModel::onDraftChange,
            onSave = viewModel::save,
            onDismiss = viewModel::cancelEdit,
        )
    }

    state.pendingDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { viewModel.askDelete(null) },
            title = { Text(stringResource(R.string.services_delete)) },
            text = { Text(stringResource(R.string.services_delete_body, row.shortName)) },
            confirmButton = {
                TextButton(onClick = { viewModel.delete(row) }) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { viewModel.askDelete(null) }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }

    state.blockedDelete?.let { blocked ->
        AlertDialog(
            onDismissRequest = viewModel::dismissBlockedDelete,
            title = { Text(stringResource(R.string.services_blocked_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(TmSpacing.xs)) {
                    Text(blocked.reason.asString())
                    if (blocked.routers.isNotEmpty()) {
                        Text(
                            pluralStringResource(
                                R.plurals.services_blocked_routes,
                                blocked.routers.size,
                                blocked.routers.size,
                                blocked.routers.joinToString(", "),
                            ),
                        )
                    }
                    if (blocked.parents.isNotEmpty()) {
                        Text(stringResource(R.string.services_blocked_parents, blocked.parents.joinToString(", ")))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.delete(blocked.row, force = true) }) {
                    Text(stringResource(R.string.services_delete_anyway))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissBlockedDelete) { Text(stringResource(R.string.services_keep)) }
            },
        )
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (state.authorable && !detailOnly) {
                FloatingActionButton(onClick = viewModel::startCreate) {
                    Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.services_add))
                }
            }
        },
        topBar = {
            if (!detailOnly) {
                ServicesTopBar(
                    onOpenDrawer = onOpenDrawer,
                    searchBarState = searchBarState,
                    queryState = viewModel.queryState,
                    results = state.visible,
                    state = state,
                    scrollBehavior = scrollBehavior,
                    onStatusChange = viewModel::onStatusChange,
                    onProtocolChange = viewModel::onProtocolChange,
                    onClearFilters = viewModel::clearFilters,
                    onResultClick = select,
                    onRefresh = viewModel::refresh,
                )
            }
        },
    ) { insets ->
        NavigableListDetailPaneScaffold(
            navigator = navigator,
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(insets),
            listPane = {
                AnimatedPane {
                    ServicesListPane(
                        state = state,
                        selectedKey = shownKey,
                        contentPadding = insets,
                        onSelect = select,
                        onProviderClick = viewModel::onProviderChange,
                        onRefresh = viewModel::refresh,
                        onClearFilters = viewModel::clearFilters,
                    )
                }
            },
            detailPane = {
                AnimatedPane {
                    val selected = state.services.firstOrNull { it.key == shownKey }
                    ServiceDetailPane(
                        service = selected,
                        showBack = navigator.canNavigateBack(),
                        contentPadding = insets,
                        onBack = { scope.launch { navigator.navigateBack() } },
                        authorable = state.authorable,
                        onEdit = { selected?.let(viewModel::startEdit) },
                        onDelete = { selected?.let { viewModel.askDelete(it) } },
                        onOwnership = { adopt -> selected?.let { viewModel.setOwnership(it, adopt) } },
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ServicesListPane(
    state: ServicesUiState,
    selectedKey: String?,
    contentPadding: PaddingValues,
    onSelect: (ServiceRow) -> Unit,
    onProviderClick: (String) -> Unit,
    onRefresh: () -> Unit,
    onClearFilters: () -> Unit,
) {
    val refreshState = rememberPullToRefreshState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding.only(bottom = false)),
    ) {
        if (state.providers.size > 1) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TmSpacing.sm),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = TmSpacing.lg,
                        end = TmSpacing.lg,
                        bottom = TmSpacing.xs,
                    ),
            ) {
                SectionLabel(stringResource(R.string.nav_section_providers))
                ProviderRow(
                    providers = state.providers.map { provider ->
                        ProviderCount(
                            name = provider,
                            count = state.services.count { it.provider == provider },
                            worst = worstStatus(state, provider),
                        )
                    },
                    activeProvider = state.provider,
                    onProviderClick = onProviderClick,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            state = refreshState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = refreshState,
                    isRefreshing = state.refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            },
        ) {
            when {
                state.loading -> LoadingState()

                state.error != null -> ErrorState(
                    headline = stringResource(R.string.common_error_traefik_unreachable),
                    body = state.error?.asString(),
                    onRetry = onRefresh,
                )

                !state.reachable -> ErrorState(
                    headline = stringResource(R.string.common_error_traefik_unreachable),
                    body = stringResource(R.string.services_unreachable_body),
                    onRetry = onRefresh,
                )

                state.services.isEmpty() -> EmptyState(
                    headline = stringResource(R.string.services_empty),
                    body = stringResource(R.string.services_empty_body),
                )

                state.visible.isEmpty() -> EmptyState(
                    headline = stringResource(R.string.services_no_match),
                    body = stringResource(R.string.services_no_match_body),
                    actionLabel = stringResource(R.string.common_clear_filters),
                    onAction = onClearFilters,
                )

                else -> CardColumns { columns ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = TmSpacing.lg,
                            end = TmSpacing.lg,
                            top = TmSpacing.xs,
                            bottom = contentPadding.calculateBottomPadding() + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(TmSpacing.sm),
                    ) {
                        cardRows(state.visible, columns, key = { it.key }) { service, cardModifier ->
                            ServiceCard(
                                service = service,
                                selected = service.key == selectedKey,
                                onClick = { onSelect(service) },
                                modifier = cardModifier,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun worstStatus(state: ServicesUiState, provider: String): TmStatus {
    val rows = state.services.filter { it.provider == provider }
    return when {
        rows.any { it.health == dev.chr0nzz.traefikmanager.data.model.ServiceHealth.Error } -> TmStatus.Error
        rows.any { it.health == dev.chr0nzz.traefikmanager.data.model.ServiceHealth.Warning } -> TmStatus.Warn
        else -> TmStatus.Ok
    }
}
