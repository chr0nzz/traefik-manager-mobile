package dev.chr0nzz.traefikmanager.ui.routes

import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.model.SavedItem
import dev.chr0nzz.traefikmanager.data.model.key
import dev.chr0nzz.traefikmanager.data.model.chosen
import dev.chr0nzz.traefikmanager.data.model.place
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.ui.components.CardColumns
import dev.chr0nzz.traefikmanager.ui.components.cardRows
import dev.chr0nzz.traefikmanager.ui.components.tmPaneScaffoldDirective
import dev.chr0nzz.traefikmanager.ui.components.ConfirmDeleteDialog
import dev.chr0nzz.traefikmanager.ui.components.EmptyState
import dev.chr0nzz.traefikmanager.ui.components.ErrorState
import dev.chr0nzz.traefikmanager.ui.components.LoadingState
import dev.chr0nzz.traefikmanager.ui.components.only
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.ui.components.asString
import androidx.compose.ui.platform.LocalResources

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun RoutesScreen(
    onOpenDrawer: () -> Unit = {},
    onCreateRoute: () -> Unit = {},
    onEditRoute: (RouteKey) -> Unit,
    onEditYaml: (RouteKey) -> Unit = {},
    initialStatus: String? = null,
    initialProto: String? = null,
    initialRouteId: String? = null,
    saved: SavedItem? = null,
    onSavedShown: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: RoutesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(initialStatus, initialProto) {
        viewModel.applyDeepLink(initialStatus, initialProto)
    }
    val paneDirective = tmPaneScaffoldDirective()
    val navigator = rememberListDetailPaneScaffoldNavigator<String>(scaffoldDirective = paneDirective)
    val twoPanes = paneDirective.maxHorizontalPartitions > 1
    val scope = rememberCoroutineScope()
    var selectedText by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedKey = remember(selectedText) { RouteKey.saved(selectedText) }
    val selected = state.routes.chosen(selectedKey)
    var pendingDelete by remember(state.server?.place) { mutableStateOf<Route?>(null) }

    LaunchedEffect(initialRouteId, state.routes.size) {
        val wanted = initialRouteId ?: return@LaunchedEffect
        if (selectedKey?.id == wanted) return@LaunchedEffect
        val route = state.routes.firstOrNull { it.id == wanted } ?: return@LaunchedEffect
        selectedText = route.key.encode()
        navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, route.key.encode())
    }
    LaunchedEffect(saved) {
        val item = saved ?: return@LaunchedEffect
        val before = selectedText
        if (before != null && viewModel.reload()) {
            val found = item.route(viewModel.state.value.routes, selectedKey)
            val stayed = selectedText == before
            if (stayed) selectedText = found?.key?.encode()
            if (found == null) {
                viewModel.tellSaved(item)
                if (stayed && navigator.canNavigateBack()) navigator.navigateBack()
            }
        }
        onSavedShown()
    }
    val searchBarState = rememberSearchBarState()
    val searchScrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val queryState = viewModel.queryState
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(queryState) {
        snapshotFlow { queryState.text.toString() }.collect(viewModel::onQueryChange)
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message.resolve(resources))
        viewModel.consumeMessage()
    }

    val select: (Route) -> Unit = { route ->
        selectedText = route.key.encode()
        scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, route.key.encode()) }
    }

    val detailOnly = navigator.canNavigateBack()

    state.certOffer?.let { offer ->
        dev.chr0nzz.traefikmanager.ui.components.TypedConfirmDialog(
            item = offer,
            title = pluralStringResource(R.plurals.routes_cert_offer_title, offer.certs.size, offer.certs.size),
            consequence = stringResource(
                R.string.routes_cert_offer_body,
                offer.certs.joinToString(", ") { it.main },
                offer.routeName,
            ),
            actionLabel = stringResource(R.string.common_remove),
            word = stringResource(R.string.common_delete).uppercase(),
            onDismiss = viewModel::dismissCertOffer,
            onConfirm = viewModel::removeOfferedCerts,
        )
    }

    pendingDelete?.let { route ->
        ConfirmDeleteDialog(
            item = route,
            routeName = route.name,
            place = route.place,
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                selectedText = null
                scope.launch { navigator.navigateBack() }
                viewModel.delete(route)
            },
        )
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(searchScrollBehavior.nestedScrollConnection),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = {
            SnackbarHost(snackbarHostState, modifier = Modifier.padding(bottom = 72.dp))
        },
        topBar = {
            if (!detailOnly) {
                RoutesTopBar(
                    onOpenDrawer = onOpenDrawer,
                    searchBarState = searchBarState,
                    queryState = queryState,
                    results = state.visible,
                    protocol = state.protocol,
                    status = state.status,
                    scrollBehavior = searchScrollBehavior,
                    onProtocolChange = viewModel::onProtocolChange,
                    onStatusChange = viewModel::onStatusChange,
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
                    Box(modifier = Modifier.fillMaxSize()) {
                        RoutesListPane(
                            state = state,
                            selectedKey = selected?.key,
                            contentPadding = insets,
                            onSelect = select,
                            onToggle = viewModel::toggle,
                            onRefresh = viewModel::refresh,
                        )
                        FloatingActionButton(
                            onClick = onCreateRoute,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    bottom = insets.calculateBottomPadding(),
                                    end = if (twoPanes) {
                                        0.dp
                                    } else {
                                        insets.calculateEndPadding(LocalLayoutDirection.current)
                                    },
                                )
                                .padding(TmSpacing.lg),
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.routes_new))
                        }
                    }
                }
            },
            detailPane = {
                AnimatedPane {
                    if (saved != null && selected == null) LoadingState() else RouteDetailPane(
                        route = selected,
                        showBack = navigator.canNavigateBack(),
                        contentPadding = insets,
                        onBack = { scope.launch { navigator.navigateBack() } },
                        onToggle = viewModel::toggle,
                        onEdit = { route -> onEditRoute(route.key) },
                        onDelete = { route -> pendingDelete = route },
                        onEditYaml = { route -> onEditYaml(route.key) },
                        onPing = viewModel::ping,
                        ping = selected?.let { state.pingResults[it.key] },
                        health = selected?.let(state::healthOf),
                        service = selected?.let { route ->
                            state.services[
                                dev.chr0nzz.traefikmanager.data.model.BackendHealth.key(route.protocol, route.serviceName)
                            ]
                        },
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RoutesListPane(
    state: RoutesUiState,
    selectedKey: RouteKey?,
    contentPadding: PaddingValues,
    onSelect: (Route) -> Unit,
    onToggle: (Route) -> Unit,
    onRefresh: () -> Unit,
) {
    val palette = LocalTmPalette.current
    val refreshState = rememberPullToRefreshState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding.only(bottom = false)),
    ) {
        if (state.configErrors.isNotEmpty()) {
            Text(
                text = state.configErrors.joinToString("; ") { "${it.file}: ${it.error}" },
                style = MaterialTheme.typography.bodySmall,
                color = palette.red,
                modifier = Modifier.padding(horizontal = TmSpacing.lg, vertical = TmSpacing.xs),
            )
        }

        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            state = refreshState,
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = refreshState,
                    isRefreshing = state.refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                state.loading -> LoadingState()
                state.error != null -> ErrorState(
                    headline = stringResource(R.string.routes_error_load),
                    body = state.error?.asString(),
                    onRetry = onRefresh,
                )
                else -> CardColumns { columns ->
                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = TmSpacing.lg,
                            end = TmSpacing.lg,
                            top = TmSpacing.xs,
                            bottom = contentPadding.calculateBottomPadding() + 88.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(TmSpacing.sm),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (state.visible.isEmpty()) {
                            item(key = "empty") {
                                EmptyState(
                                    headline = stringResource(if (state.routes.isEmpty()) R.string.routemap_empty else R.string.providers_no_match),
                                    body = if (state.routes.isEmpty()) {
                                        stringResource(R.string.routes_empty_body)
                                    } else {
                                        stringResource(R.string.common_no_match_body)
                                    },
                                )
                            }
                        } else {
                            cardRows(state.visible, columns, key = { it.key.encode() }) { route, cardModifier ->
                                RouteCard(
                                    route = route,
                                    selected = route.key == selectedKey,
                                    onClick = { onSelect(route) },
                                    iconUrls = if (state.icons.enabled) {
                                        dev.chr0nzz.traefikmanager.data.model.RouteIcons.urlsFor(
                                            route = route,
                                            config = state.icons.config,
                                            baseUrl = state.icons.baseUrl,
                                        )
                                    } else {
                                        emptyList()
                                    },
                                    health = state.healthOf(route),
                                    modifier = cardModifier,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
