package dev.chr0nzz.traefikmanager.ui.routemap

import dev.chr0nzz.traefikmanager.data.model.RouteKey
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.chr0nzz.traefikmanager.ui.components.DrawerButton
import dev.chr0nzz.traefikmanager.ui.components.ModalSideSheet
import dev.chr0nzz.traefikmanager.ui.routes.RouteFormScreen
import dev.chr0nzz.traefikmanager.ui.components.EmptyState
import dev.chr0nzz.traefikmanager.ui.components.ErrorState
import dev.chr0nzz.traefikmanager.ui.components.LoadingState
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.MonoFamily
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing
import androidx.compose.ui.res.stringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.ui.components.TopBarTitle
import dev.chr0nzz.traefikmanager.ui.components.asString

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteMapScreen(
    onOpenDrawer: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: RouteMapViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val palette = LocalTmPalette.current
    var filterMenuOpen by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RouteKey?>(null) }
    var visits by remember { mutableIntStateOf(0) }

    LifecycleResumeEffect(Unit) {
        viewModel.setActive(true)
        onPauseOrDispose { viewModel.setActive(false) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
                title = { TopBarTitle(stringResource(R.string.nav_route_map)) },
                navigationIcon = {
                    DrawerButton(onOpenDrawer)
                },
                actions = {
                    Box {
                        IconButton(onClick = { filterMenuOpen = true }) {
                            Icon(Icons.Outlined.FilterList, contentDescription = stringResource(R.string.common_filters))
                        }
                        if (state.filtered) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 10.dp, end = 10.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent),
                            )
                        }
                        RouteMapFilterMenu(
                            expanded = filterMenuOpen,
                            state = state,
                            onDismiss = { filterMenuOpen = false },
                            onProtocol = viewModel::onProtocol,
                            onProvider = viewModel::onProvider,
                            onEntryPoint = viewModel::onEntryPoint,
                            onClear = viewModel::clearFilters,
                        )
                    }
                    IconButton(onClick = viewModel::refresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.routemap_refresh))
                    }
                },
            )
        },
    ) { insets ->
        Column(modifier = Modifier.padding(insets)) {
            if (state.graph.nodes.isNotEmpty()) LiveBar(state = state, onToggle = viewModel::toggleLive)
            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    state.loading -> LoadingState(label = stringResource(R.string.routemap_loading))
                    state.error != null -> ErrorState(
                        headline = stringResource(R.string.routemap_error),
                        body = state.error?.asString(),
                        onRetry = viewModel::refresh,
                    )
                    state.graph.nodes.isEmpty() -> EmptyState(
                        headline = if (state.filtered) stringResource(R.string.routemap_no_match) else stringResource(R.string.routemap_empty),
                        body = if (state.filtered) {
                            stringResource(R.string.routemap_no_match_body)
                        } else {
                            stringResource(R.string.routemap_empty_body)
                        },
                    )
                    else -> RouteMapCanvas(
                        graph = state.graph,
                        focusIds = state.focusIds,
                        onTap = viewModel::focus,
                        pulses = if (state.live) state.pulses else emptyList(),
                        heat = if (state.live) state.heat else emptyMap(),
                    )
                }

                editing?.let { key ->
                    RouteMapEditSheet(route = key, visit = visits, onClose = { editing = null })
                }

                state.focus?.let { node ->
                    NodeSheet(
                        node = node,
                        graph = state.graph,
                        onDismiss = { viewModel.focus(null) },
                        onEdit = { id ->
                            viewModel.focus(null)
                            visits++
                            editing = id
                        },
                        live = state,
                        onUnban = viewModel::unban,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveBar(state: RouteMapUiState, onToggle: () -> Unit) {
    val palette = LocalTmPalette.current
    val mono = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TmSpacing.md),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TmSpacing.lg, vertical = TmSpacing.xs),
    ) {
        if (state.live && state.liveMissing) {
            Text(
                text = stringResource(R.string.routemap_live_missing),
                style = mono,
                color = palette.yellow,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            val ready = state.live && state.liveReady
            listOf(
                R.string.routemap_req_s to if (ready) "%.1f".format(state.rps) else "-",
                R.string.routemap_errors to if (ready) state.errors.toString() else "-",
                R.string.routemap_blocked to if (ready) state.blocked.toString() else "-",
            ).forEach { (label, value) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(label), style = mono, color = palette.muted)
                    Spacer(Modifier.width(4.dp))
                    Text(value, style = mono.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Spacer(Modifier.weight(1f))
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(palette.bg)
                .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                .clickable(onClickLabel = stringResource(R.string.routemap_live_toggle), onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (state.live) palette.green else palette.muted),
            )
            Spacer(Modifier.width(6.dp))
            Text(stringResource(if (state.live) R.string.routemap_live else R.string.routemap_paused), style = mono, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun RouteMapEditSheet(route: RouteKey, visit: Int, onClose: () -> Unit) {
    ModalSideSheet(visible = true, onDismiss = onClose) {
        RouteFormScreen(
            route = route,
            onClose = onClose,
            onSaved = { onClose() },
            viewModel = hiltViewModel(key = "route-map-edit-$visit"),
        )
    }
}

@Composable
private fun RouteMapFilterMenu(
    expanded: Boolean,
    state: RouteMapUiState,
    onDismiss: () -> Unit,
    onProtocol: (String?) -> Unit,
    onProvider: (String?) -> Unit,
    onEntryPoint: (String?) -> Unit,
    onClear: () -> Unit,
) {
    val palette = LocalTmPalette.current
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.common_label_protocol).uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
            color = palette.muted,
            modifier = Modifier.padding(start = TmSpacing.md, top = TmSpacing.xs),
        )
        state.protocols.forEach { value ->
            DropdownMenuItem(
                text = { Text(value.uppercase()) },
                onClick = { onProtocol(value.takeIf { state.protocol != value }) },
                trailingIcon = {
                    if (state.protocol == value) Icon(Icons.Outlined.Check, contentDescription = null)
                },
            )
        }
        if (state.providers.size > 1) {
            HorizontalDivider()
            Text(
                text = stringResource(R.string.common_label_provider).uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
                color = palette.muted,
                modifier = Modifier.padding(start = TmSpacing.md, top = TmSpacing.xs),
            )
            state.providers.forEach { value ->
                DropdownMenuItem(
                    text = { Text(value) },
                    onClick = { onProvider(value.takeIf { state.provider != value }) },
                    trailingIcon = {
                        if (state.provider == value) Icon(Icons.Outlined.Check, contentDescription = null)
                    },
                )
            }
        }
        if (state.entryPoints.size > 1) {
            HorizontalDivider()
            Text(
                text = stringResource(R.string.common_label_entry_point).uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
                color = palette.muted,
                modifier = Modifier.padding(start = TmSpacing.md, top = TmSpacing.xs),
            )
            state.entryPoints.forEach { value ->
                DropdownMenuItem(
                    text = { Text(value) },
                    onClick = { onEntryPoint(value.takeIf { state.entryPoint != value }) },
                    trailingIcon = {
                        if (state.entryPoint == value) Icon(Icons.Outlined.Check, contentDescription = null)
                    },
                )
            }
        }
        if (state.filtered) {
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_clear_filters), color = palette.accent) },
                onClick = {
                    onClear()
                    onDismiss()
                },
            )
        }
    }
}