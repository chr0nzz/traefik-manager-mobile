package dev.chr0nzz.traefikmanager.ui.routemap

import dev.chr0nzz.traefikmanager.data.model.RouteKey
import dev.chr0nzz.traefikmanager.data.model.key
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.chr0nzz.traefikmanager.data.model.LiveItem
import dev.chr0nzz.traefikmanager.data.model.LiveKind
import dev.chr0nzz.traefikmanager.data.model.RouteMapLive
import dev.chr0nzz.traefikmanager.ui.components.asString
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chr0nzz.traefikmanager.data.model.MapNode
import dev.chr0nzz.traefikmanager.data.model.MapNodeKind
import dev.chr0nzz.traefikmanager.data.model.RouteMapGraph
import dev.chr0nzz.traefikmanager.ui.components.DetailRow
import dev.chr0nzz.traefikmanager.ui.components.TmCard
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.MonoFamily
import dev.chr0nzz.traefikmanager.ui.theme.TmSpacing
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.chr0nzz.traefikmanager.R
import dev.chr0nzz.traefikmanager.data.model.fmt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeSheet(
    node: MapNode,
    graph: RouteMapGraph,
    onDismiss: () -> Unit,
    onEdit: (RouteKey) -> Unit,
    live: RouteMapUiState? = null,
    onUnban: (Long) -> Unit = {},
) {
    var confirm by remember { mutableStateOf<Pair<String, Long>?>(null) }
    val palette = LocalTmPalette.current
    val sheetState = rememberModalBottomSheetState()
    val feeds = graph.edges.filter { it.to == node.id }.mapNotNull { graph.byId[it.from] }
    val serves = graph.edges.filter { it.from == node.id }.mapNotNull { graph.byId[it.to] }
    val routes = graph.subgraph(node.id).let { chain ->
        chain.nodes.count { it.kind == MapNodeKind.Route } +
            chain.nodes.filter { it.kind == MapNodeKind.Group }.sumOf { it.members.size }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = TmSpacing.lg)
                .padding(bottom = TmSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(TmSpacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TmSpacing.sm),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = kindLabel(node),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
                    color = palette.muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.bg)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
                Text(
                    text = node.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            TmCard {
                val none = stringResource(R.string.common_none)
                when (node.kind) {
                    MapNodeKind.Client -> {
                        Text(
                            text = stringResource(R.string.routemap_client_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted,
                            modifier = Modifier.padding(vertical = TmSpacing.sm),
                        )
                        DetailRow(stringResource(R.string.common_label_entry_points), serves.joinToString(", ") { it.label }.ifEmpty { none }, last = true)
                    }
                    MapNodeKind.Route -> {
                        val route = node.route
                        DetailRow(stringResource(R.string.common_label_protocol), route?.protocol?.uppercase().orEmpty().ifEmpty { "HTTP" })
                        if (node.detail.isNotEmpty()) DetailRow(stringResource(R.string.common_label_host), node.detail, mono = true)
                        route?.rule?.takeIf { it.isNotEmpty() }?.let { DetailRow(stringResource(R.string.common_label_rule), it, mono = true) }
                        DetailRow(stringResource(R.string.common_label_entry_points), feeds.joinToString(", ") { it.label }.ifEmpty { none })
                        val middlewares = serves.filter { it.kind == MapNodeKind.Middleware }
                        DetailRow(
                            label = stringResource(R.string.common_label_middlewares),
                            value = middlewares.joinToString(", ") { it.label }.ifEmpty { none },
                        )
                        DetailRow(
                            label = stringResource(R.string.common_label_service),
                            value = route?.serviceName.orEmpty().ifEmpty { none },
                            mono = true,
                        )
                        DetailRow(stringResource(R.string.common_label_provider), route?.provider.orEmpty().ifEmpty { "file" }, last = true)
                    }
                    MapNodeKind.Middleware -> {
                        if (RouteMapLive.isCrowdSec(node.label)) {
                            Text(
                                text = stringResource(R.string.routemap_crowdsec_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted,
                                modifier = Modifier.padding(vertical = TmSpacing.sm),
                            )
                        }
                        DetailRow(stringResource(R.string.common_label_used_by), pluralStringResource(R.plurals.common_routes_count, routes, routes))
                        DetailRow(
                            label = stringResource(R.string.common_label_routers),
                            value = feeds.joinToString(", ") { it.label }.ifEmpty { none },
                            last = true,
                        )
                    }
                    MapNodeKind.Service -> {
                        if (node.detail.isNotEmpty()) DetailRow(stringResource(R.string.common_label_target), node.detail, mono = true)
                        DetailRow(stringResource(R.string.common_label_routes), routes.toString())
                        DetailRow(
                            label = stringResource(R.string.routemap_reached_via),
                            value = feeds.joinToString(", ") { it.label }.ifEmpty { stringResource(R.string.routemap_reached_directly) },
                            last = true,
                        )
                    }
                    MapNodeKind.EntryPoint -> {
                        DetailRow(stringResource(R.string.common_label_routers), serves.size.fmt())
                        DetailRow(stringResource(R.string.common_label_routes), routes.toString(), last = true)
                    }
                    MapNodeKind.Group -> {
                        DetailRow(stringResource(R.string.common_label_provider), node.label)
                        DetailRow(stringResource(R.string.common_label_routes), node.members.size.fmt())
                        DetailRow(
                            label = stringResource(R.string.common_label_services),
                            value = serves.joinToString(", ") { it.label }.ifEmpty { none },
                            last = true,
                        )
                    }
                }
            }

            if (live != null && node.kind != MapNodeKind.Group) {
                LiveSection(
                    node = node,
                    state = live,
                    onUnban = { ip, id -> confirm = ip to id },
                )
            }

            if (node.kind == MapNodeKind.Route && node.route != null) {
                OutlinedButton(
                    onClick = { onEdit(node.route.key) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.routemap_edit_route)) }
            }
        }
    }

    confirm?.let { (ip, id) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.routemap_unban_title, ip)) },
            text = { Text(stringResource(R.string.routemap_unban_body, id)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    onUnban(id)
                }) { Text(stringResource(R.string.routemap_unban)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

@Composable
private fun LiveSection(node: MapNode, state: RouteMapUiState, onUnban: (String, Long) -> Unit) {
    val palette = LocalTmPalette.current
    val label: @Composable (Int) -> Unit = { id ->
        Text(
            text = stringResource(id).uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
            color = palette.muted,
            modifier = Modifier.padding(top = TmSpacing.sm),
        )
    }
    when {
        !state.live -> {
            Text(stringResource(R.string.routemap_live_paused), style = MaterialTheme.typography.bodySmall, color = palette.muted)
            return
        }
        state.liveMissing -> {
            Text(stringResource(R.string.routemap_live_missing), style = MaterialTheme.typography.bodySmall, color = palette.muted)
            return
        }
    }
    val sum = state.summaryFor(node.id)
    label(R.string.routemap_last_minutes)
    TmCard {
        DetailRow(stringResource(R.string.routemap_requests), sum.requests.fmt())
        DetailRow(stringResource(R.string.routemap_error_rate), if (sum.requests == 0) "0%" else "${sum.errors * 100 / sum.requests}%")
        DetailRow("p50", formatMs(sum.p50))
        DetailRow("p95", formatMs(sum.p95), last = sum.pq.tls == 0 && sum.blocked == 0 && sum.stopped == 0)
        sum.pq.percent?.let { DetailRow(stringResource(R.string.routemap_pq), "$it%", last = sum.blocked == 0 && sum.stopped == 0) }
        if (sum.blocked > 0) DetailRow(stringResource(R.string.routemap_blocked), sum.blocked.fmt(), valueColor = palette.red, last = sum.stopped == 0)
        if (sum.stopped > 0) DetailRow(stringResource(R.string.routemap_stopped), sum.stopped.fmt(), valueColor = palette.orange, last = true)
    }
    if (sum.topClients.isNotEmpty() && node.kind in setOf(MapNodeKind.Client, MapNodeKind.EntryPoint, MapNodeKind.Middleware)) {
        label(R.string.routemap_top_clients)
        TmCard {
            sum.topClients.forEachIndexed { i, (ip, n) ->
                DetailRow(ip, n.fmt(), last = i == sum.topClients.lastIndex)
            }
        }
    }
    val blocked = state.blockedFor(node.id)
    if (blocked.isNotEmpty() && node.kind in setOf(MapNodeKind.Client, MapNodeKind.Middleware, MapNodeKind.Route)) {
        label(R.string.routemap_recently_blocked)
        TmCard {
            blocked.forEach { item ->
                val verdict = state.verdicts[item.entry.ip]
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = TmSpacing.xs),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.entry.ip, style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily), color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            text = listOf(verdict?.scenario?.substringAfterLast('/').orEmpty(), item.entry.path).filter(String::isNotEmpty).joinToString("  "),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
                            color = palette.red,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val id = verdict?.id
                    if (verdict?.banned == true && id != null) {
                        Spacer(Modifier.width(TmSpacing.sm))
                        TextButton(onClick = { onUnban(item.entry.ip, id) }, enabled = state.unbanning == null) {
                            Text(stringResource(R.string.routemap_unban))
                        }
                    }
                }
            }
        }
        state.unbanError?.let { Text(it.asString(), style = MaterialTheme.typography.bodySmall, color = palette.red) }
    }
    val recent = state.recentFor(node.id)
    label(R.string.routemap_recent_requests)
    if (recent.isEmpty()) {
        Text(stringResource(R.string.routemap_no_requests), style = MaterialTheme.typography.bodySmall, color = palette.muted)
    } else {
        TmCard {
            recent.forEachIndexed { i, item -> RequestRow(item, last = i == recent.lastIndex) }
        }
    }
}

@Composable
private fun RequestRow(item: LiveItem, last: Boolean) {
    val palette = LocalTmPalette.current
    val e = item.entry
    val colour = when {
        e.status >= 500 -> palette.red
        e.status >= 400 -> palette.orange
        else -> palette.green
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TmSpacing.sm),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Text(e.status.toString(), style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily), color = colour)
        Text(e.method, style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily), color = palette.muted)
        Text(
            text = e.path.ifEmpty { "/" },
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily),
            color = if (item.kind == LiveKind.Blocked) palette.red else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(e.duration, style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFamily), color = palette.muted)
    }
}

private fun formatMs(value: Double?): String = when {
    value == null -> "-"
    value >= 1000 -> "%.2fs".format(value / 1000)
    else -> "${value.toInt()}ms"
}

@Composable
private fun kindLabel(node: MapNode): String = stringResource(
    when (node.kind) {
        MapNodeKind.Client -> R.string.routemap_kind_client
        MapNodeKind.EntryPoint -> R.string.common_label_entry_point
        MapNodeKind.Route -> R.string.common_label_router
        MapNodeKind.Group -> R.string.common_label_provider
        MapNodeKind.Middleware -> R.string.common_label_middleware
        MapNodeKind.Service -> R.string.common_label_service
    },
).uppercase()
