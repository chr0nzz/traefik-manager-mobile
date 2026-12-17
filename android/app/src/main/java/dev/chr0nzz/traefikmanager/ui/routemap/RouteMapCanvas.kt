package dev.chr0nzz.traefikmanager.ui.routemap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameMillis
import dev.chr0nzz.traefikmanager.data.model.LiveKind
import dev.chr0nzz.traefikmanager.data.model.MapEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import dev.chr0nzz.traefikmanager.data.model.MapHealth
import dev.chr0nzz.traefikmanager.data.model.MapNode
import dev.chr0nzz.traefikmanager.data.model.MapNodeKind
import dev.chr0nzz.traefikmanager.data.model.RouteMapGraph
import dev.chr0nzz.traefikmanager.ui.theme.LocalTmPalette
import dev.chr0nzz.traefikmanager.ui.theme.MonoFamily
import kotlin.math.max
import kotlin.math.min
import dev.chr0nzz.traefikmanager.data.model.fmt

@Composable
fun RouteMapCanvas(
    graph: RouteMapGraph,
    focusIds: Set<String>,
    onTap: (MapNode?) -> Unit,
    modifier: Modifier = Modifier,
    highlight: String? = null,
    interactive: Boolean = true,
    pulses: List<LivePulse> = emptyList(),
    heat: Map<MapEdge, Int> = emptyMap(),
) {
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pulses) {
        while (pulses.any { it.startAt + (it.hops.size + 2) * RouteMapViewModel.PULSE_HOP_MS > System.currentTimeMillis() }) {
            withFrameMillis { clock = System.currentTimeMillis() }
        }
        clock = System.currentTimeMillis()
    }
    val palette = LocalTmPalette.current
    val measurer = rememberTextMeasurer()
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val fitted = remember(graph, viewport) {
        if (viewport.width == 0 || graph.width <= 0f) {
            1f
        } else {
            min(viewport.width / graph.width, viewport.height / max(graph.height, 1f))
                .coerceIn(0.3f, 2.5f)
        }
    }
    var zoom by remember(graph) { mutableFloatStateOf(1f) }
    var offset by remember(graph) { mutableStateOf(Offset.Zero) }
    val scale = fitted * zoom
    val liveFit by rememberUpdatedState(fitted)

    val nodeColour: (MapNode) -> Color = { node ->
        when (node.kind) {
            MapNodeKind.Client -> palette.blue
            MapNodeKind.EntryPoint -> palette.teal
            MapNodeKind.Route -> when (node.route?.protocol?.lowercase()) {
                "tcp" -> palette.green
                "udp" -> palette.yellow
                else -> palette.blue
            }
            MapNodeKind.Group -> palette.muted
            MapNodeKind.Middleware -> palette.purple
            MapNodeKind.Service -> palette.orange
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it }
            .pointerInput(graph, interactive) {
                if (!interactive) return@pointerInput
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    val before = liveFit * zoom
                    val next = (zoom * gestureZoom).coerceIn(0.4f, 6f)
                    val after = liveFit * next
                    offset = (offset + centroid) * (after / before) - centroid - pan * (after / before)
                    zoom = next
                }
            }
            .pointerInput(graph, interactive) {
                if (!interactive) return@pointerInput
                detectTapGestures { position ->
                    val live = liveFit * zoom
                    val centreX = ((size.width - graph.width * live) / 2f).coerceAtLeast(0f)
                    val centreY = ((size.height - graph.height * live) / 2f).coerceAtLeast(0f)
                    val world = (position + offset - Offset(centreX, centreY)) / live
                    val hit = graph.nodes.lastOrNull { node ->
                        Rect(node.x, node.y, node.x + node.width, node.y + node.height)
                            .contains(Offset(world.x, world.y))
                    }
                    onTap(hit)
                }
            },
    ) {
        if (graph.nodes.isEmpty()) return@Canvas

        val centreX = ((size.width - graph.width * scale) / 2f).coerceAtLeast(0f)
        val centreY = ((size.height - graph.height * scale) / 2f).coerceAtLeast(0f)
        translate(left = centreX - offset.x, top = centreY - offset.y) {
            scale(scale = scale, pivot = Offset.Zero) {
                graph.edges.forEach { edge ->
                    val from = graph.byId[edge.from] ?: return@forEach
                    val to = graph.byId[edge.to] ?: return@forEach
                    val lit = focusIds.isEmpty() || (edge.from in focusIds && edge.to in focusIds)
                    val colour = when (to.kind) {
                        MapNodeKind.Middleware -> palette.purple
                        MapNodeKind.Service -> palette.orange
                        else -> palette.teal
                    }
                    drawEdge(from, to, colour, palette.border, lit, to.kind == MapNodeKind.Service, heat[edge] ?: 0)
                }
                val now = clock
                val flashes = mutableMapOf<String, Color>()
                pulses.forEach { pulse ->
                    val elapsed = now - pulse.startAt
                    if (elapsed < 0) return@forEach
                    val hop = RouteMapViewModel.PULSE_HOP_MS
                    val segments = pulse.hops.size - 1
                    val colour = pulseColour(pulse.kind, palette.blue, palette.red, palette.orange, palette.muted)
                    if (elapsed >= segments * hop) {
                        if (elapsed < segments * hop + FLASH_MS && pulse.kind != LiveKind.Ok && pulse.kind != LiveKind.Unmatched) {
                            flashes[pulse.hops.last()] = colour
                        }
                        return@forEach
                    }
                    val index = (elapsed / hop).toInt()
                    val from = graph.byId[pulse.hops[index]] ?: return@forEach
                    val to = graph.byId[pulse.hops[index + 1]] ?: return@forEach
                    val point = edgePoint(from, to, (elapsed % hop) / hop.toFloat())
                    if (pulse.kind == LiveKind.Error) {
                        drawCircle(color = palette.card, radius = 3.4f, center = point)
                        drawCircle(color = colour, radius = 3.4f, center = point, style = Stroke(width = 1.5f))
                    } else {
                        drawCircle(color = colour.copy(alpha = 0.25f), radius = 6f, center = point)
                        drawCircle(color = colour, radius = 3.2f, center = point)
                    }
                }
                graph.nodes.forEach { node ->
                    val lit = focusIds.isEmpty() || node.id in focusIds
                    drawNode(
                        highlighted = node.id == highlight,
                        node = node,
                        accent = nodeColour(node),
                        measurer = measurer,
                        text = palette.text,
                        muted = palette.muted,
                        card = palette.card,
                        border = palette.border,
                        health = when (node.health) {
                            MapHealth.Down -> palette.red
                            MapHealth.Warn -> palette.yellow
                            MapHealth.Idle -> palette.muted
                            MapHealth.Quiet -> palette.green
                        },
                        lit = lit,
                    )
                    flashes[node.id]?.let { colour ->
                        drawRoundRect(
                            color = colour,
                            topLeft = Offset(node.x - 2f, node.y - 2f),
                            size = Size(node.width + 4f, node.height + 4f),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(11f, 11f),
                            style = Stroke(width = 2f),
                        )
                    }
                }
            }
        }
    }
}

private const val FLASH_MS = 700L

private fun pulseColour(kind: LiveKind, ok: Color, bad: Color, stopped: Color, muted: Color): Color = when (kind) {
    LiveKind.Ok -> ok
    LiveKind.Blocked, LiveKind.Error -> bad
    LiveKind.Rejected -> stopped
    LiveKind.Unmatched -> muted
}

private fun edgePoint(from: MapNode, to: MapNode, t: Float): Offset {
    val x0 = from.x + from.width
    val y0 = from.centreY
    val x3 = to.x
    val y3 = to.centreY
    val control = (x3 - x0) / 2f
    val x1 = x0 + control
    val x2 = x3 - control
    val u = 1f - t
    val x = u * u * u * x0 + 3f * u * u * t * x1 + 3f * u * t * t * x2 + t * t * t * x3
    val y = u * u * u * y0 + 3f * u * u * t * y0 + 3f * u * t * t * y3 + t * t * t * y3
    return Offset(x, y)
}

private fun DrawScope.drawEdge(
    from: MapNode,
    to: MapNode,
    colour: Color,
    quiet: Color,
    lit: Boolean,
    toService: Boolean,
    traffic: Int = 0,
) {
    val startX = from.x + from.width
    val startY = from.centreY
    val endX = to.x
    val endY = to.centreY
    val control = (endX - startX) / 2f
    val path = Path().apply {
        moveTo(startX, startY)
        cubicTo(startX + control, startY, endX - control, endY, endX, endY)
    }
    drawPath(
        path = path,
        color = if (lit) colour.copy(alpha = if (traffic > 0) 0.85f else if (toService) 0.5f else 0.6f) else quiet.copy(alpha = 0.2f),
        style = Stroke(width = if (traffic > 0) minOf(5f, 1.5f + kotlin.math.log2(1f + traffic) * 0.7f) else 1.5f),
    )
}

private fun DrawScope.drawNode(
    highlighted: Boolean,
    node: MapNode,
    accent: Color,
    measurer: TextMeasurer,
    text: Color,
    muted: Color,
    card: Color,
    border: Color,
    health: Color,
    lit: Boolean,
) {
    val alpha = if (lit) 1f else 0.22f
    val radius = androidx.compose.ui.geometry.CornerRadius(9f, 9f)
    drawRoundRect(
        color = card.copy(alpha = alpha),
        topLeft = Offset(node.x, node.y),
        size = Size(node.width, node.height),
        cornerRadius = radius,
    )
    drawRoundRect(
        color = accent.copy(alpha = if (highlighted) 1f else alpha * 0.55f),
        topLeft = Offset(node.x, node.y),
        size = Size(node.width, node.height),
        cornerRadius = radius,
        style = Stroke(width = if (highlighted) 2.2f else 1.2f),
    )

    var cursor = node.x + 8f
    if (node.kind != MapNodeKind.Route) {
        drawGlyph(node.kind, cursor, node.y + node.height / 2f, accent.copy(alpha = alpha))
        cursor += 17f
    }
    val chip = chipFor(node)
    if (chip != null) {
        val chipText = measurer.measure(
            text = chip,
            style = TextStyle(
                color = accent.copy(alpha = alpha),
                fontSize = (8f / density).sp,
                fontFamily = MonoFamily,
            ),
            maxLines = 1,
        )
        val chipWidth = chipText.size.width + 8f
        drawRoundRect(
            color = accent.copy(alpha = alpha * 0.16f),
            topLeft = Offset(cursor, node.y + node.height / 2f - 8f),
            size = Size(chipWidth, 16f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
        )
        drawText(chipText, topLeft = Offset(cursor + 4f, node.y + node.height / 2f - chipText.size.height / 2f))
        cursor += chipWidth + 6f
    }

    val dotRoom = if (node.kind == MapNodeKind.Route) 12f else 0f
    val available = (node.x + node.width - 8f - dotRoom - cursor).toInt().coerceAtLeast(1)
    val label = measurer.measure(
        text = node.label,
        style = TextStyle(color = text.copy(alpha = alpha), fontSize = (11f / density).sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = available),
    )
    drawText(label, topLeft = Offset(cursor, node.y + node.height / 2f - label.size.height / 2f))

    if (node.kind == MapNodeKind.Route) {
        drawCircle(
            color = health.copy(alpha = alpha),
            radius = 3f,
            center = Offset(node.x + node.width - 9f, node.y + node.height / 2f),
        )
    }
}

private fun chipFor(node: MapNode): String? = when (node.kind) {
    MapNodeKind.Route -> node.route?.protocol?.uppercase() ?: "HTTP"
    MapNodeKind.Group -> node.members.size.fmt()
    MapNodeKind.Middleware -> node.uses.takeIf { it > 1 }?.let { "${it}\u00d7" }
    MapNodeKind.Service, MapNodeKind.EntryPoint, MapNodeKind.Client -> null
}

private fun DrawScope.drawGlyph(kind: MapNodeKind, left: Float, centreY: Float, colour: Color) {
    val stroke = Stroke(width = 1.1f)
    when (kind) {
        MapNodeKind.EntryPoint -> {
            drawRect(
                color = colour,
                topLeft = Offset(left + 1f, centreY - 6f),
                size = Size(9f, 12f),
                style = stroke,
            )
            drawCircle(color = colour, radius = 1.1f, center = Offset(left + 7.5f, centreY))
        }
        MapNodeKind.Middleware -> listOf(-4f, 0f, 4f).forEach { dy ->
            drawLine(
                color = colour,
                start = Offset(left, centreY + dy),
                end = Offset(left + 11f, centreY + dy),
                strokeWidth = 1.4f,
            )
        }
        MapNodeKind.Service -> listOf(-6f, 0.5f).forEach { dy ->
            drawRect(
                color = colour,
                topLeft = Offset(left, centreY + dy),
                size = Size(11f, 5.5f),
                style = stroke,
            )
        }
        MapNodeKind.Group -> listOf(0f to 0f, 6f to 0f, 0f to 6f, 6f to 6f).forEach { (dx, dy) ->
            drawRect(
                color = colour,
                topLeft = Offset(left + dx, centreY - 6f + dy),
                size = Size(4.5f, 4.5f),
                style = stroke,
            )
        }
        MapNodeKind.Client -> {
            drawCircle(color = colour, radius = 5.5f, center = Offset(left + 5.5f, centreY), style = stroke)
            drawLine(color = colour, start = Offset(left, centreY), end = Offset(left + 11f, centreY), strokeWidth = 1f)
        }
        MapNodeKind.Route -> Unit
    }
}
