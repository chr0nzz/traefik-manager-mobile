import SwiftUI

/// Entry point → router → middleware → service graph with pinch, pan and tap-to-focus. Port of `RouteMapScreen`.
struct RouteMapView: View {
    @Environment(AppModel.self) private var app
    @Kept("routemap.protocol") private var proto: String? = nil
    @Kept("routemap.provider") private var provider: String? = nil
    @Kept("routemap.entrypoint") private var entryPoint: String? = nil
    @Kept("routemap.query") private var query = ""
    @State private var focus: MapNode?
    @State private var editing: String?
    @State private var message: String?
    @State private var live = LiveMapModel()

    private var routes: [Route] { app.routes.routes }
    private var currentGraph: RouteMapGraph {
        RouteMapBuilder.build(routes: routes, protocol: proto, provider: provider, entryPoint: entryPoint, query: query.trimmed)
    }
    private var filtered: Bool { proto != nil || provider != nil || entryPoint != nil || !query.isEmpty }

    var body: some View {
        let graph = RouteMapBuilder.build(routes: routes, protocol: proto, provider: provider, entryPoint: entryPoint, query: query.trimmed)
        content(graph)
            .background(Palette.bg)
            .navigationTitle("Route map")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query)
            .toolbar {
                ToolbarItemGroup(placement: .primaryAction) {
                    filterMenu
                    Button { Task { await app.refreshRoutes() } } label: { Image(systemName: "arrow.clockwise") }
                        .accessibilityLabel("Refresh the map")
                }
            }
            .onChange(of: [proto, provider, entryPoint, query].map { $0 ?? "" }) { focus = nil }
            .safeAreaInset(edge: .top, spacing: 0) {
                if !graph.nodes.isEmpty { LiveBar(live: live) }
            }
            .task(id: "\(app.generation)-\(live.live)") {
                guard live.live else { return }
                await live.run(service: app.service, routes: { routes }, graph: { currentGraph })
            }
            .onChange(of: app.generation) { live.reset() }
            .sheet(item: $focus) { node in
                NodeSheet(node: node, graph: graph, live: live, onUnban: { id in
                    Task { await live.unban(id, service: app.service) }
                }) { routeId in
                    focus = nil
                    Task {
                        // The editor is presented from the shell, which can't present while this sheet is still leaving.
                        try? await Task.sleep(for: .milliseconds(400))
                        editing = routeId
                    }
                }
                .presentationDetents([.medium, .large])
            }
            .shellSheet(item: $editing) { id in
                NavigationStack {
                    RouteFormView(routeId: id) { message = String(localized: "\($0) saved", locale: NumberFormat.locale) }
                }
            }
            .task(id: app.generation) { await app.refreshRoutes() }
            .toast($message)
    }

    @ViewBuilder
    private func content(_ graph: RouteMapGraph) -> some View {
        if app.routes.snapshot == nil && app.routes.loading {
            ProgressView("Reading the routes").frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if app.routes.snapshot == nil, let error = app.routes.error {
            ContentUnavailableView {
                Label("Could not read the routes", systemImage: "exclamationmark.triangle")
            } description: {
                Text(error)
            } actions: {
                Button("Retry") { Task { await app.refreshRoutes() } }.buttonStyle(.borderedProminent)
            }
        } else if graph.nodes.isEmpty {
            ContentUnavailableView {
                Label(filtered ? "Nothing matches" : "No routes yet", systemImage: "point.3.connected.trianglepath.dotted")
            } description: {
                Text(filtered ? "Try a different filter." : "Routes you create appear here as a map.")
            } actions: {
                if filtered { Button("Clear filters", action: clearFilters) }
            }
        } else {
            RouteMapCanvas(
                graph: graph,
                focusIds: focus.map { graph.connected($0.id) } ?? [],
                pulses: live.live ? live.pulses : [],
                heat: live.live ? live.heat : [:]
            ) { node in
                focus = node?.id == focus?.id ? nil : node
            }
            .ignoresSafeArea(edges: .bottom)
        }
    }

    private var filterMenu: some View {
        let protocols = Array(Set(routes.map(\.protocol))).sorted()
        let providers = Array(Set(routes.map(\.provider).filter { !$0.isEmpty })).sorted()
        let entryPoints = Array(Set(routes.flatMap(\.entryPointNames))).sorted()
        return Menu {
            Picker("Protocol", selection: $proto) {
                Text("All").tag(String?.none)
                ForEach(protocols, id: \.self) { Text($0.uppercased()).tag(Optional($0)) }
            }
            Picker("Provider", selection: $provider) {
                Text("All").tag(String?.none)
                ForEach(providers, id: \.self) { Text($0).tag(Optional($0)) }
            }
            Picker("Entry point", selection: $entryPoint) {
                Text("All").tag(String?.none)
                ForEach(entryPoints, id: \.self) { Text($0).tag(Optional($0)) }
            }
            if filtered { Button("Clear filters", role: .destructive, action: clearFilters) }
        } label: {
            Image(systemName: filtered ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
        }
        .accessibilityLabel("Filters")
    }

    private func clearFilters() {
        proto = nil
        provider = nil
        entryPoint = nil
        query = ""
    }
}

struct LiveBar: View {
    let live: LiveMapModel

    var body: some View {
        HStack(spacing: Spacing.md) {
            if live.live && live.missing {
                Text("Live traffic needs the access log. Set it up on the Logs tab.")
                    .font(.caption.monospaced())
                    .foregroundStyle(Palette.yellow)
                    .lineLimit(2)
                Spacer(minLength: 0)
            } else {
                let ready = live.live && live.ready
                stat("req/s", ready ? String(format: "%.1f", live.rps) : "-")
                stat("errors", ready ? String(live.errors) : "-")
                stat("blocked", ready ? String(live.blocked) : "-")
                Spacer(minLength: 0)
            }
            Button { live.toggle() } label: {
                HStack(spacing: 6) {
                    Circle().fill(live.live ? Palette.green : Palette.muted).frame(width: 7, height: 7)
                    Text(live.live ? LocalizedStringKey("Live") : LocalizedStringKey("Paused")).font(.caption.monospaced())
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 4)
                .background(Palette.bg, in: RoundedRectangle(cornerRadius: 8))
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.border, lineWidth: 1))
            }
            .buttonStyle(.plain)
            .accessibilityHint("Show live traffic from the access log")
        }
        .padding(.horizontal, Spacing.lg)
        .padding(.vertical, Spacing.xs)
        .background(Palette.bg)
    }

    private func stat(_ label: LocalizedStringKey, _ value: String) -> some View {
        HStack(spacing: 4) {
            Text(label).foregroundStyle(Palette.muted)
            Text(value).fontWeight(.semibold).foregroundStyle(Palette.text)
        }
        .font(.caption.monospaced())
    }
}

/// Draws the graph and handles pinch, pan and taps. Port of `RouteMapCanvas`.
struct RouteMapCanvas: View {
    let graph: RouteMapGraph
    let focusIds: Set<String>
    var pulses: [LivePulse] = []
    var heat: [MapEdge: Int] = [:]
    let onTap: (MapNode?) -> Void

    @State private var zoom: CGFloat = 1
    @State private var offset: CGSize = .zero
    @GestureState private var pinch: CGFloat = 1
    @GestureState private var drag: CGSize = .zero

    var body: some View {
        GeometryReader { proxy in
            let fit = fitted(proxy.size)
            let scale = fit * zoom * pinch
            let pan = CGSize(width: offset.width + drag.width, height: offset.height + drag.height)
            let origin = CGPoint(
                x: max((proxy.size.width - graph.width * scale) / 2, 0) + pan.width,
                y: max((proxy.size.height - graph.height * scale) / 2, 0) + pan.height
            )
            TimelineView(.animation(paused: pulses.isEmpty)) { timeline in
                let now = timeline.date.timeIntervalSince1970 * 1000
                Canvas { context, _ in
                    context.translateBy(x: origin.x, y: origin.y)
                    context.scaleBy(x: scale, y: scale)
                    draw(into: &context, now: now)
                }
            }
            .contentShape(Rectangle())
            .gesture(
                SimultaneousGesture(
                    MagnifyGesture()
                        .updating($pinch) { value, state, _ in state = value.magnification }
                        .onEnded { value in zoom = min(max(zoom * value.magnification, 0.4), 6) },
                    DragGesture(minimumDistance: 4)
                        .updating($drag) { value, state, _ in state = value.translation }
                        .onEnded { value in
                            offset.width += value.translation.width
                            offset.height += value.translation.height
                        }
                )
            )
            .simultaneousGesture(
                SpatialTapGesture().onEnded { value in
                    let world = CGPoint(x: (value.location.x - origin.x) / scale, y: (value.location.y - origin.y) / scale)
                    onTap(graph.nodes.last { $0.frame.contains(world) })
                }
            )
            .onTapGesture(count: 2) {
                withAnimation {
                    zoom = 1
                    offset = .zero
                }
            }
            .onChange(of: graph.nodes.count) {
                zoom = 1
                offset = .zero
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(String(localized: "Route map"))
            .accessibilityValue(graph.nodes.map(\.label).joined(separator: ", "))
        }
    }

    private func fitted(_ size: CGSize) -> CGFloat {
        guard graph.width > 0, size.width > 0 else { return 1 }
        return min(max(min(size.width / graph.width, size.height / max(graph.height, 1)), 0.3), 2.5)
    }

    private func accent(_ node: MapNode) -> Color {
        switch node.kind {
        case .client: Palette.blue
        case .entryPoint: Palette.teal
        case .route:
            switch node.route?.protocol.lowercased() {
            case "tcp": Palette.green
            case "udp": Palette.yellow
            default: Palette.blue
            }
        case .group: Palette.muted
        case .middleware: Palette.purple
        case .service: Palette.orange
        }
    }

    private func pulseColour(_ kind: LiveKind) -> Color {
        switch kind {
        case .ok: Palette.blue
        case .blocked, .error: Palette.red
        case .rejected: Palette.orange
        case .unmatched: Palette.muted
        }
    }

    private func edgePoint(_ from: MapNode, _ to: MapNode, _ t: CGFloat) -> CGPoint {
        let x0 = from.x + from.width, y0 = from.centreY, x3 = to.x, y3 = to.centreY
        let control = (x3 - x0) / 2
        let x1 = x0 + control, x2 = x3 - control
        let u = 1 - t
        let x = u * u * u * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3
        let y = u * u * u * y0 + 3 * u * u * t * y0 + 3 * u * t * t * y3 + t * t * t * y3
        return CGPoint(x: x, y: y)
    }

    private func draw(into context: inout GraphicsContext, now: Double) {
        let byId = graph.byId
        for edge in graph.edges {
            guard let from = byId[edge.from], let to = byId[edge.to] else { continue }
            let lit = focusIds.isEmpty || (focusIds.contains(edge.from) && focusIds.contains(edge.to))
            let colour: Color = to.kind == .middleware ? Palette.purple : to.kind == .service ? Palette.orange : Palette.teal
            let start = CGPoint(x: from.x + from.width, y: from.centreY)
            let end = CGPoint(x: to.x, y: to.centreY)
            let control = (end.x - start.x) / 2
            var path = Path()
            path.move(to: start)
            path.addCurve(to: end, control1: CGPoint(x: start.x + control, y: start.y), control2: CGPoint(x: end.x - control, y: end.y))
            let traffic = heat[edge] ?? 0
            context.stroke(
                path,
                with: .color(lit ? colour.opacity(traffic > 0 ? 0.85 : to.kind == .service ? 0.5 : 0.6) : Palette.border.opacity(0.2)),
                lineWidth: traffic > 0 ? min(5, 1.5 + log2(1 + CGFloat(traffic)) * 0.7) : 1.5
            )
        }
        var flashes: [String: Color] = [:]
        for pulse in pulses {
            let elapsed = now - pulse.startAt
            guard elapsed >= 0 else { continue }
            let segments = Double(pulse.hops.count - 1)
            let colour = pulseColour(pulse.kind)
            if elapsed >= segments * RouteMapLive.hopMs {
                if elapsed < segments * RouteMapLive.hopMs + RouteMapLive.flashMs, pulse.kind != .ok, pulse.kind != .unmatched {
                    flashes[pulse.hops[pulse.hops.count - 1]] = colour
                }
                continue
            }
            let index = Int(elapsed / RouteMapLive.hopMs)
            guard let from = byId[pulse.hops[index]], let to = byId[pulse.hops[index + 1]] else { continue }
            let point = edgePoint(from, to, CGFloat(elapsed.truncatingRemainder(dividingBy: RouteMapLive.hopMs) / RouteMapLive.hopMs))
            if pulse.kind == .error {
                let dot = CGRect(x: point.x - 3.4, y: point.y - 3.4, width: 6.8, height: 6.8)
                context.fill(Circle().path(in: dot), with: .color(Palette.card))
                context.stroke(Circle().path(in: dot), with: .color(colour), lineWidth: 1.5)
            } else {
                context.fill(Circle().path(in: CGRect(x: point.x - 6, y: point.y - 6, width: 12, height: 12)), with: .color(colour.opacity(0.25)))
                context.fill(Circle().path(in: CGRect(x: point.x - 3.2, y: point.y - 3.2, width: 6.4, height: 6.4)), with: .color(colour))
            }
        }
        for node in graph.nodes {
            drawNode(node, lit: focusIds.isEmpty || focusIds.contains(node.id), into: &context)
            if let colour = flashes[node.id] {
                context.stroke(RoundedRectangle(cornerRadius: 11).path(in: node.frame.insetBy(dx: -2, dy: -2)), with: .color(colour), lineWidth: 2)
            }
        }
    }

    private func drawNode(_ node: MapNode, lit: Bool, into context: inout GraphicsContext) {
        let alpha = lit ? 1.0 : 0.22
        let tint = accent(node)
        let shape = RoundedRectangle(cornerRadius: 9).path(in: node.frame)
        context.fill(shape, with: .color(Palette.card.opacity(alpha)))
        context.stroke(shape, with: .color(tint.opacity(alpha * 0.55)), lineWidth: 1.2)

        var cursor = node.x + 8
        let midY = node.centreY
        if node.kind != .route {
            drawGlyph(node.kind, left: cursor, centreY: midY, colour: tint.opacity(alpha), into: &context)
            cursor += 17
        }
        if let chip = chip(node) {
            let resolved = context.resolve(Text(chip).font(.system(size: 8, design: .monospaced)).foregroundStyle(tint.opacity(alpha)))
            let size = resolved.measure(in: CGSize(width: 100, height: 20))
            let box = CGRect(x: cursor, y: midY - 8, width: size.width + 8, height: 16)
            context.fill(RoundedRectangle(cornerRadius: 4).path(in: box), with: .color(tint.opacity(alpha * 0.16)))
            context.draw(resolved, at: CGPoint(x: box.midX, y: midY), anchor: .center)
            cursor += box.width + 6
        }
        let dotRoom: CGFloat = node.kind == .route ? 12 : 0
        let available = max(node.x + node.width - 8 - dotRoom - cursor, 1)
        context.draw(fitted(node.label, width: available, alpha: alpha, in: context), at: CGPoint(x: cursor, y: midY), anchor: .leading)
        if node.kind == .route {
            let colour: Color = switch node.health {
            case .down: Palette.red
            case .warn: Palette.yellow
            case .idle: Palette.muted
            case .quiet: Palette.green
            }
            let dot = CGRect(x: node.x + node.width - 12, y: midY - 3, width: 6, height: 6)
            context.fill(Circle().path(in: dot), with: .color(colour.opacity(alpha)))
        }
    }

    private func chip(_ node: MapNode) -> String? {
        switch node.kind {
        case .route: node.route?.protocol.uppercased() ?? "HTTP"
        case .group: node.members.count.fmt
        case .middleware: node.uses > 1 ? "\(node.uses)×" : nil
        case .service, .entryPoint, .client: nil
        }
    }

    private func drawGlyph(_ kind: MapNodeKind, left: CGFloat, centreY: CGFloat, colour: Color, into context: inout GraphicsContext) {
        let style = StrokeStyle(lineWidth: 1.1)
        switch kind {
        case .entryPoint:
            context.stroke(Path(CGRect(x: left + 1, y: centreY - 6, width: 9, height: 12)), with: .color(colour), style: style)
            context.fill(Circle().path(in: CGRect(x: left + 6.4, y: centreY - 1.1, width: 2.2, height: 2.2)), with: .color(colour))
        case .middleware:
            for dy in [-4.0, 0, 4] {
                var line = Path()
                line.move(to: CGPoint(x: left, y: centreY + dy))
                line.addLine(to: CGPoint(x: left + 11, y: centreY + dy))
                context.stroke(line, with: .color(colour), lineWidth: 1.4)
            }
        case .service:
            for dy in [-6.0, 0.5] {
                context.stroke(Path(CGRect(x: left, y: centreY + dy, width: 11, height: 5.5)), with: .color(colour), style: style)
            }
        case .group:
            for (dx, dy) in [(0.0, 0.0), (6, 0), (0, 6), (6, 6)] {
                context.stroke(Path(CGRect(x: left + dx, y: centreY - 6 + dy, width: 4.5, height: 4.5)), with: .color(colour), style: style)
            }
        case .client:
            context.stroke(Circle().path(in: CGRect(x: left, y: centreY - 5.5, width: 11, height: 11)), with: .color(colour), style: style)
            var line = Path()
            line.move(to: CGPoint(x: left, y: centreY))
            line.addLine(to: CGPoint(x: left + 11, y: centreY))
            context.stroke(line, with: .color(colour), lineWidth: 1)
        case .route:
            break
        }
    }

    /// The label, shortened with an ellipsis until it measures within `width`.
    private func fitted(_ text: String, width: CGFloat, alpha: Double, in context: GraphicsContext) -> GraphicsContext.ResolvedText {
        func resolve(_ value: String) -> GraphicsContext.ResolvedText {
            context.resolve(Text(value).font(.system(size: 11)).foregroundStyle(Palette.text.opacity(alpha)))
        }
        let bounds = CGSize(width: CGFloat.greatestFiniteMagnitude, height: 40)
        var resolved = resolve(text)
        var count = text.count
        while resolved.measure(in: bounds).width > width && count > 1 {
            count -= 1
            resolved = resolve(String(text.prefix(count)) + "…")
        }
        return resolved
    }
}

/// Details for a tapped node. Port of `NodeSheet`.
private struct NodeSheet: View {
    let node: MapNode
    let graph: RouteMapGraph
    let live: LiveMapModel
    let onUnban: (Int64) -> Void
    let onEdit: (String) -> Void
    @State private var confirm: (ip: String, id: Int64)?

    var body: some View {
        let feeds = graph.edges.filter { $0.to == node.id }.compactMap { graph.byId[$0.from] }
        let serves = graph.edges.filter { $0.from == node.id }.compactMap { graph.byId[$0.to] }
        let chain = graph.subgraph(node.id)
        let routeCount = chain.nodes.filter { $0.kind == .route }.count
            + chain.nodes.filter { $0.kind == .group }.reduce(0) { $0 + $1.members.count }
        let none = String(localized: "none")
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.md) {
                    Card(spacing: 0) {
                        switch node.kind {
                        case .client:
                            Text("Every request that reached Traefik, read from the access log.")
                                .font(.footnote)
                                .foregroundStyle(Palette.muted)
                                .padding(.vertical, Spacing.sm)
                            DetailRow(label: String(localized: "Entry points"), value: serves.map(\.label).joined(separator: ", ").ifEmpty(none), last: true)
                        case .route:
                            let route = node.route
                            DetailRow(label: String(localized: "Protocol"), value: (route?.protocol.uppercased()).flatMap { $0.isEmpty ? nil : $0 } ?? "HTTP")
                            if !node.detail.isEmpty { DetailRow(label: String(localized: "Host"), value: node.detail, mono: true) }
                            if let rule = route?.rule, !rule.isEmpty { DetailRow(label: String(localized: "Rule"), value: rule, mono: true) }
                            DetailRow(label: String(localized: "Entry points"), value: feeds.map(\.label).joined(separator: ", ").ifEmpty(none))
                            DetailRow(
                                label: String(localized: "Middlewares"),
                                value: serves.filter { $0.kind == .middleware }.map(\.label).joined(separator: ", ").ifEmpty(none)
                            )
                            DetailRow(label: String(localized: "Service"), value: route.map { RouteDetailView.shortName($0.serviceName) }?.ifEmpty(none) ?? none, mono: true)
                            DetailRow(label: String(localized: "Provider"), value: route?.provider.ifEmpty("file") ?? "file", last: true)
                        case .middleware:
                            if RouteMapLive.isCrowdSec(node.label) {
                                Text("CrowdSec bouncer. Requests from banned addresses stop here.")
                                    .font(.footnote)
                                    .foregroundStyle(Palette.muted)
                                    .padding(.vertical, Spacing.sm)
                            }
                            DetailRow(label: String(localized: "Used by"), value: String(localized: "\(routeCount) routes", locale: NumberFormat.locale))
                            DetailRow(label: String(localized: "Routers"), value: feeds.map(\.label).joined(separator: ", ").ifEmpty(none), last: true)
                        case .service:
                            if !node.detail.isEmpty { DetailRow(label: String(localized: "Target"), value: node.detail, mono: true) }
                            DetailRow(label: String(localized: "Routes"), value: String(routeCount))
                            DetailRow(
                                label: String(localized: "Reached via"),
                                value: feeds.map(\.label).joined(separator: ", ").ifEmpty(String(localized: "directly")),
                                last: true
                            )
                        case .entryPoint:
                            DetailRow(label: String(localized: "Routers"), value: serves.count.fmt)
                            DetailRow(label: String(localized: "Routes"), value: String(routeCount), last: true)
                        case .group:
                            DetailRow(label: String(localized: "Provider"), value: node.label)
                            DetailRow(label: String(localized: "Routes"), value: node.members.count.fmt)
                            DetailRow(
                                label: String(localized: "Services"),
                                value: serves.map(\.label).joined(separator: ", ").ifEmpty(none),
                                last: true
                            )
                        }
                    }
                    if node.kind != .group { liveSection }
                    if node.kind == .route, let route = node.route, route.isFileRoute {
                        Button { onEdit(route.id) } label: {
                            Text("Edit route").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                    }
                }
                .padding(Spacing.lg)
            }
            .background(Palette.bg)
            .confirmationDialog(
                confirm.map { String(localized: "Unban \($0.ip)?") } ?? "",
                isPresented: Binding(get: { confirm != nil }, set: { if !$0 { confirm = nil } }),
                titleVisibility: .visible,
                presenting: confirm
            ) { target in
                Button("Unban", role: .destructive) { onUnban(target.id) }
                Button("Cancel", role: .cancel) {}
            } message: { target in
                Text("CrowdSec decision \(target.id) is deleted and the address can reach your routes again.")
            }
            .navigationTitle(node.label)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .principal) {
                    VStack(spacing: 0) {
                        Text(kindLabel).font(.caption2).foregroundStyle(Palette.muted)
                        Text(node.label).font(.headline)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var liveSection: some View {
        if !live.live {
            Text("Live traffic is paused.").font(.footnote).foregroundStyle(Palette.muted)
        } else if live.missing {
            Text("Live traffic needs the access log. Set it up on the Logs tab.").font(.footnote).foregroundStyle(Palette.muted)
        } else {
            let sum = live.summary(for: node.id, graph: graph)
            sectionLabel("Last 5 minutes")
            Card(spacing: 0) {
                DetailRow(label: String(localized: "Requests"), value: sum.requests.fmt)
                DetailRow(label: String(localized: "Errors"), value: sum.requests == 0 ? "0%" : "\(sum.errors * 100 / sum.requests)%")
                DetailRow(label: "p50", value: Self.ms(sum.p50))
                DetailRow(label: "p95", value: Self.ms(sum.p95), last: sum.pq.tls == 0 && sum.blocked == 0 && sum.stopped == 0)
                if let pct = sum.pq.percent {
                    DetailRow(label: String(localized: "post-quantum"), value: "\(pct)%", last: sum.blocked == 0 && sum.stopped == 0)
                }
                if sum.blocked > 0 { DetailRow(label: String(localized: "blocked"), value: sum.blocked.fmt, last: sum.stopped == 0) }
                if sum.stopped > 0 { DetailRow(label: String(localized: "Stopped"), value: sum.stopped.fmt, last: true) }
            }
            if !sum.topClients.isEmpty && [.client, .entryPoint, .middleware].contains(node.kind) {
                sectionLabel("Top clients")
                Card(spacing: 0) {
                    ForEach(Array(sum.topClients.enumerated()), id: \.offset) { i, client in
                        DetailRow(label: client.0, value: client.1.fmt, mono: true, last: i == sum.topClients.count - 1)
                    }
                }
            }
            let blocked = live.recentlyBlocked(for: node.id, graph: graph)
            if !blocked.isEmpty && [.client, .middleware, .route].contains(node.kind) {
                sectionLabel("Recently blocked")
                Card(spacing: Spacing.xs) {
                    ForEach(blocked) { item in
                        let verdict = live.verdicts[item.entry.ip]
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.entry.ip).font(.footnote.monospaced())
                                Text([verdict.map { String($0.scenario.split(separator: "/").last ?? "") } ?? "", item.entry.path].filter { !$0.isEmpty }.joined(separator: "  "))
                                    .font(.caption2.monospaced())
                                    .foregroundStyle(Palette.red)
                                    .lineLimit(1)
                            }
                            Spacer()
                            if let verdict, verdict.banned, let id = verdict.id {
                                Button("Unban") { confirm = (item.entry.ip, id) }
                                    .buttonStyle(.bordered)
                                    .controlSize(.small)
                                    .disabled(live.unbanning != nil)
                            }
                        }
                    }
                }
                if let error = live.unbanError { Text(error).font(.footnote).foregroundStyle(Palette.red) }
            }
            let recent = live.recent(for: node.id, graph: graph)
            sectionLabel("Recent requests")
            if recent.isEmpty {
                Text("No requests in this window yet.").font(.footnote).foregroundStyle(Palette.muted)
            } else {
                Card(spacing: Spacing.xs) {
                    ForEach(recent) { item in
                        HStack(spacing: Spacing.sm) {
                            Text(String(item.entry.status)).foregroundStyle(item.entry.status >= 500 ? Palette.red : item.entry.status >= 400 ? Palette.orange : Palette.green)
                            Text(item.entry.method).foregroundStyle(Palette.muted)
                            Text(item.entry.path.isEmpty ? "/" : item.entry.path)
                                .foregroundStyle(item.kind == .blocked ? Palette.red : Palette.text)
                                .lineLimit(1)
                                .truncationMode(.middle)
                            Spacer(minLength: 0)
                            Text(item.entry.duration).foregroundStyle(Palette.muted)
                        }
                        .font(.caption.monospaced())
                    }
                }
            }
        }
    }

    private func sectionLabel(_ text: LocalizedStringKey) -> some View {
        Text(text).font(.caption2.monospaced()).textCase(.uppercase).foregroundStyle(Palette.muted)
    }

    private static func ms(_ value: Double?) -> String {
        guard let value else { return "-" }
        return value >= 1000 ? String(format: "%.2fs", value / 1000) : "\(Int(value))ms"
    }

    private var kindLabel: String {
        switch node.kind {
        case .client: String(localized: "Internet")
        case .entryPoint: String(localized: "Entry point")
        case .route: String(localized: "Router")
        case .group: String(localized: "Provider")
        case .middleware: String(localized: "Middleware")
        case .service: String(localized: "Service")
        }
    }
}
