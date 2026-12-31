package dev.chr0nzz.traefikmanager.ui.certs

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.ExpandedFullScreenSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chr0nzz.traefikmanager.data.model.CertHealth
import dev.chr0nzz.traefikmanager.data.model.CertRow
import dev.chr0nzz.traefikmanager.data.model.CertVerdict
import dev.chr0nzz.traefikmanager.ui.components.CardColumns
import dev.chr0nzz.traefikmanager.ui.components.cardRows
import dev.chr0nzz.traefikmanager.ui.components.DrawerButton
import dev.chr0nzz.traefikmanager.ui.components.TopBarTitle
import dev.chr0nzz.traefikmanager.ui.components.TypedConfirmDialog
import dev.chr0nzz.traefikmanager.ui.components.VerdictLine
import dev.chr0nzz.traefikmanager.ui.components.CardDivider
import dev.chr0nzz.traefikmanager.ui.components.EmptyState
import dev.chr0nzz.traefikmanager.ui.components.ErrorState
import dev.chr0nzz.traefikmanager.ui.components.IconTile
import dev.chr0nzz.traefikmanager.ui.components.LoadingState
import dev.chr0nzz.traefikmanager.ui.components.TmCard
import dev.chr0nzz.traefikmanager.ui.components.TmStatus
import dev.chr0nzz.traefikmanager.ui.components.ValueRow
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.MonoFamily
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.UiText
import dev.chr0nzz.traefikmanager.ui.components.asString
import androidx.compose.ui.platform.LocalResources

fun CertHealth.asTmStatus(): TmStatus = when (this) {
    CertHealth.Healthy -> TmStatus.Ok
    CertHealth.Expiring -> TmStatus.Warn
    CertHealth.Critical -> TmStatus.Error
    CertHealth.Unknown -> TmStatus.Unknown
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CertificatesScreen(
    onOpenDrawer: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: CertificatesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val searchBarState = rememberSearchBarState()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val refreshState = rememberPullToRefreshState()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val palette = LocalTmPalette.current

    var pendingRemoval by remember(state.server?.place) { mutableStateOf<List<CertRow>?>(null) }
    var filterMenuOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel.queryState) {
        snapshotFlow { viewModel.queryState.text.toString() }.collect(viewModel::onQueryChange)
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message.resolve(resources))
        viewModel.consumeMessage()
    }

    pendingRemoval?.let { rows ->
        val inUse = rows.count { state.verdict(it)?.unused != true }
        TypedConfirmDialog(
            item = rows,
            title = if (rows.size == 1) {
                stringResource(R.string.certs_remove_title_one, rows.first().main)
            } else {
                pluralStringResource(R.plurals.certs_remove_title_many, rows.size, rows.size)
            },
            consequence = listOfNotNull(
                stringResource(R.string.certs_remove_restart),
                if (inUse > 0) pluralStringResource(R.plurals.certs_remove_in_use, inUse, inUse) else null,
                stringResource(R.string.certs_remove_backup),
            ).joinToString(" "),
            actionLabel = stringResource(R.string.common_remove),
            word = stringResource(R.string.common_delete).uppercase(),
            onDismiss = { pendingRemoval = null },
            onConfirm = {
                viewModel.remove(rows)
                pendingRemoval = null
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
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
                title = { TopBarTitle(stringResource(R.string.nav_certificates)) },
                navigationIcon = {
                    DrawerButton(onOpenDrawer)
                },
                actions = {
                    IconButton(onClick = { scope.launch { searchBarState.animateToExpanded() } }) {
                        Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.certs_search))
                    }
                    Box {
                        IconButton(onClick = { filterMenuOpen = true }) {
                            Icon(Icons.Outlined.FilterList, contentDescription = stringResource(R.string.common_filters))
                        }
                        if (state.filter != CertFilter.All) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 10.dp, end = 10.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent),
                            )
                        }
                        CertFilterMenu(
                            expanded = filterMenuOpen,
                            filter = state.filter,
                            unusedCount = if (state.removing) 0 else state.unusedRemovable.size,
                            onDismiss = { filterMenuOpen = false },
                            onFilterChange = viewModel::onFilterChange,
                            onRemoveUnused = { pendingRemoval = state.unusedRemovable },
                        )
                    }
                    IconButton(onClick = viewModel::refresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.certs_refresh))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { insets ->
        CertificatesSearchBar(
            searchBarState = searchBarState,
            queryState = viewModel.queryState,
            results = state.visible,
        )

        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = viewModel::refresh,
            state = refreshState,
            modifier = Modifier
                .fillMaxSize()
                .padding(insets),
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = refreshState,
                    isRefreshing = state.refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            },
        ) {
            when {
                state.loading -> LoadingState(label = stringResource(R.string.certs_loading))

                state.loadError != null -> ErrorState(
                    headline = stringResource(R.string.certs_error_load),
                    body = state.loadError?.asString(),
                    onRetry = viewModel::refresh,
                )

                state.certs.isEmpty() && state.serverError != null -> ErrorState(
                    headline = stringResource(R.string.certs_empty_server),
                    body = state.serverError,
                    onRetry = viewModel::refresh,
                )

                state.certs.isEmpty() -> EmptyState(
                    headline = stringResource(R.string.certs_empty),
                    body = stringResource(R.string.certs_empty_body),
                )

                state.visible.isEmpty() && state.filter == CertFilter.All -> EmptyState(
                    headline = stringResource(R.string.certs_no_search_match),
                )

                else -> CardColumns { columns ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = TmSpacing.lg,
                            end = TmSpacing.lg,
                            top = TmSpacing.xs,
                            bottom = 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(TmSpacing.sm),
                    ) {
                        item(key = "verdict") {
                            VerdictLine(verdict = state.statusVerdict, info = state.statusNote.asString())
                        }
                        if (state.visible.isEmpty()) {
                            item(key = "empty") {
                                EmptyState(
                                    headline = stringResource(R.string.certs_no_match),
                                    body = stringResource(R.string.common_no_match_body),
                                )
                            }
                        }
                        cardRows(state.visible, columns, key = { it.key }) { cert, cardModifier ->
                            CertificateCard(
                                cert = cert,
                                verdict = state.verdict(cert),
                                removable = state.removable(cert) && !state.removing,
                                onRemove = { pendingRemoval = listOf(cert) },
                                modifier = cardModifier,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CertFilterMenu(
    expanded: Boolean,
    filter: CertFilter,
    unusedCount: Int,
    onDismiss: () -> Unit,
    onFilterChange: (CertFilter) -> Unit,
    onRemoveUnused: () -> Unit,
) {
    val palette = LocalTmPalette.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 240.dp),
    ) {
        Text(
            text = stringResource(R.string.certs_filter_heading).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = palette.muted,
            modifier = Modifier.padding(start = TmSpacing.lg, end = TmSpacing.lg, top = TmSpacing.sm, bottom = TmSpacing.xs),
        )
        CertFilter.entries.forEach { option ->
            DropdownMenuItem(
                text = { Text(stringResource(option.label)) },
                onClick = {
                    onFilterChange(option)
                    onDismiss()
                },
                trailingIcon = if (option == filter) {
                    { Icon(Icons.Outlined.Check, contentDescription = stringResource(R.string.common_selected), tint = palette.accent) }
                } else {
                    null
                },
                contentPadding = PaddingValues(horizontal = TmSpacing.lg, vertical = TmSpacing.xs),
            )
        }
        if (unusedCount > 0) {
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(pluralStringResource(R.plurals.certs_remove_unused, unusedCount, unusedCount)) },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = palette.red) },
                contentPadding = PaddingValues(horizontal = TmSpacing.lg, vertical = TmSpacing.xs),
                onClick = {
                    onRemoveUnused()
                    onDismiss()
                },
            )
        }
        if (filter != CertFilter.All) {
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_clear_filters)) },
                leadingIcon = { Icon(Icons.Outlined.Close, contentDescription = null) },
                contentPadding = PaddingValues(horizontal = TmSpacing.lg, vertical = TmSpacing.xs),
                onClick = {
                    onFilterChange(CertFilter.All)
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun CertificateCard(
    cert: CertRow,
    verdict: CertVerdict?,
    removable: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTmPalette.current
    val clipboard = LocalClipboardManager.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val status = cert.health.asTmStatus()
    val statusColor = when (cert.health) {
        CertHealth.Healthy -> palette.green
        CertHealth.Expiring -> palette.yellow
        CertHealth.Critical -> palette.red
        CertHealth.Unknown -> palette.muted
    }

    TmCard(
        modifier = modifier.animateContentSize(),
        accent = if (cert.health == CertHealth.Critical) TmStatus.Error else null,
        accentColor = if (cert.health != CertHealth.Critical) statusColor else null,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TmSpacing.sm),
            modifier = Modifier.fillMaxWidth(),
        ) {
            IconTile(icon = Icons.Outlined.VerifiedUser, status = status)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = cert.title.asString(),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(TmSpacing.xs)) {
                    Text(
                        text = cert.resolverLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
                        color = palette.muted,
                    )
                    if (verdict?.unused == true) {
                        Text(
                            text = "unused",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.yellow,
                        )
                    }
                    if (verdict?.orphaned == true) {
                        Text(
                            text = stringResource(R.string.certs_badge_no_resolver),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.red,
                        )
                    }
                }
            }
            if (removable) {
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.certs_remove_one),
                        tint = palette.red,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            IconButton(
                onClick = {
                    val all = listOf(cert.main).plus(cert.extraDomains).filter { it.isNotEmpty() }
                    clipboard.setText(AnnotatedString(all.joinToString("\n")))
                },
            ) {
                Icon(
                    Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.certs_copy_domains),
                    tint = palette.muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        val shown = if (expanded) cert.extraDomains else cert.extraDomains.take(2)
        shown.forEach { domain ->
            ValueRow(icon = Icons.Outlined.Language, value = domain, color = palette.accent)
        }
        if (cert.extraDomains.size > 2) {
            Text(
                text = if (expanded) {
                    stringResource(R.string.common_show_less)
                } else {
                    stringResource(R.string.certs_more_domains, cert.extraDomains.size - 2)
                },
                style = MaterialTheme.typography.labelSmall,
                color = palette.accent,
                modifier = Modifier
                    .padding(top = TmSpacing.xs)
                    .clickable { expanded = !expanded },
            )
        }

        CardDivider(modifier = Modifier.padding(top = TmSpacing.sm))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = TmSpacing.xs),
        ) {
            Text(
                text = listOfNotNull(
                    cert.expiresOn?.let { stringResource(R.string.certs_expires, it) }
                        ?: stringResource(R.string.certs_expiry_unknown),
                    if (cert.domainCount > 1) {
                        pluralStringResource(R.plurals.certs_domains, cert.domainCount, cert.domainCount)
                    } else {
                        null
                    },
                    cert.origin,
                ).joinToString(UiText.SEPARATOR),
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            cert.daysLeftLabel?.let { label ->
                Text(
                    text = label.asString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CertificatesSearchBar(
    searchBarState: androidx.compose.material3.SearchBarState,
    queryState: TextFieldState,
    results: List<CertRow>,
) {
    val scope = rememberCoroutineScope()
    val palette = LocalTmPalette.current

    ExpandedFullScreenSearchBar(
        state = searchBarState,
        inputField = {
            SearchBarDefaults.InputField(
                textFieldState = queryState,
                searchBarState = searchBarState,
                onSearch = { scope.launch { searchBarState.animateToCollapsed() } },
                placeholder = { Text(stringResource(R.string.certs_search)) },
                leadingIcon = {
                    IconButton(onClick = { scope.launch { searchBarState.animateToCollapsed() } }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_close_search))
                    }
                },
                trailingIcon = {
                    if (queryState.text.isNotEmpty()) {
                        IconButton(onClick = { queryState.clearText() }) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.common_clear_search))
                        }
                    }
                },
            )
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (results.isEmpty()) {
                    stringResource(R.string.certs_no_search_match)
                } else {
                    pluralStringResource(R.plurals.common_matching, results.size, results.size)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.muted,
                modifier = Modifier.padding(TmSpacing.lg),
            )
        }
    }
}
