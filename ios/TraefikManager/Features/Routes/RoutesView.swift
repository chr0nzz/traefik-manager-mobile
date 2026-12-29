import SwiftUI

enum ProtocolFilter: String, CaseIterable, Identifiable {
    case all, http, tcp, udp

    var id: String { rawValue }

    var label: String {
        self == .all ? String(localized: "All") : rawValue.uppercased()
    }
}

enum StatusFilter: String, CaseIterable, Identifiable {
    case all, active, inactive

    var id: String { rawValue }

    var label: String {
        switch self {
        case .all: String(localized: "All")
        case .active: String(localized: "Active")
        case .inactive: String(localized: "Inactive")
        }
    }
}

/// Routes list with search and filters. Port of `RoutesScreen` / `RoutesViewModel`.
struct RoutesView: View {
    @Environment(AppModel.self) private var app
    @Kept("routes.query") private var query = ""
    @Kept("routes.protocol") private var protocolFilter: ProtocolFilter = .all
    @Kept("routes.status") private var statusFilter: StatusFilter = .all
    @State private var message: String?
    @State private var columns = 1
    @State private var opened: RouteKey? = DebugLaunch.route.map { RouteKey(routeId: $0, proto: "http", enabled: true) }
    @State private var creating = DebugLaunch.form == "new"
    @State private var debugEdit: RouteKey? = DebugLaunch.form.flatMap { $0 == "new" ? nil : RouteKey(routeId: $0, proto: "http", enabled: true, configFile: $0.contains("::") ? $0.components(separatedBy: "::")[0] : "") }
    @State private var offered: CertOffer?

    private var store: RoutesStore { app.routes }

    private var visible: [Route] {
        let needle = query.trimmingCharacters(in: .whitespaces).lowercased()
        return store.routes.filter { route in
            let matchesProtocol = protocolFilter == .all || route.protocol == protocolFilter.rawValue
            let matchesStatus = statusFilter == .all || (statusFilter == .active) == route.enabled
            let matchesQuery = needle.isEmpty || [route.name, route.rule, route.target, route.serviceName]
                .contains { $0.lowercased().contains(needle) }
            return matchesProtocol && matchesStatus && matchesQuery
        }
    }

    var body: some View {
        content
            .background(Palette.bg)
            .navigationTitle("Routes")
            .searchable(text: $query, prompt: Text("Search routes"))
            .toolbar {
                ToolbarItemGroup(placement: .primaryAction) {
                    filterMenu
                    Button { creating = true } label: { Image(systemName: "plus") }
                        .accessibilityLabel("New route")
                }
            }
            .shellSheet(item: $debugEdit) { id in
                NavigationStack { RouteFormView(routeKey: id) }
            }
            .shellSheet(isPresented: $creating) {
                NavigationStack {
                    RouteFormView(routeKey: nil) { name in message = String(localized: "\(name) saved", locale: NumberFormat.locale) }
                }
            }
            .navigationDestination(for: RouteKey.self) { id in
                RouteDetailView(routeKey: id, message: $message)
            }
            .navigationDestination(item: $opened) { id in
                RouteDetailView(routeKey: id, message: $message)
            }
            .task(id: app.generation) { await app.refreshRoutes() }
            .task(id: app.generation) {
                if let service = app.service { await store.loadIcons(service: service) }
            }
            .refreshable { await app.refreshRoutes() }
            .onChange(of: store.certOffer?.id) { if let offer = store.certOffer { offered = offer } }
            .typedConfirm(
                isPresented: certOfferShown,
                title: certOfferTitle,
                message: certOfferMessage,
                actionLabel: String(localized: "Remove"),
                onConfirm: removeOfferedCerts
            )
            .toast($message)
    }

    private var certOfferShown: Binding<Bool> {
        Binding { store.certOffer != nil } set: { if !$0 { store.certOffer = nil } }
    }

    private var shownOffer: CertOffer? { store.certOffer ?? offered }

    private var certOfferTitle: String {
        let count = shownOffer?.certs.count ?? 0
        return String(localized: "Remove its \(count) certificates too?", locale: NumberFormat.locale)
    }

    private var certOfferMessage: String {
        guard let offer = shownOffer else { return "" }
        let names = offer.certs.map(\.main).joined(separator: ", ")
        return String(localized: "Nothing else uses \(names) now that \(offer.routeName) is gone. Removing restarts Traefik, and a copy of acme.json is saved to Backups first.", locale: NumberFormat.locale)
    }

    private func removeOfferedCerts() {
        guard let offer = shownOffer else { return }
        store.certOffer = nil
        offered = nil
        Task {
            do {
                let response = try await store.removeOffered(offer, now: app.service)
                message = response.outcome(asked: offer.certs.count)
            } catch {
                message = error.localizedDescription
            }
        }
    }

    @ViewBuilder
    private var content: some View {
        if store.snapshot == nil && store.loading {
            ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if store.snapshot == nil, let error = store.error {
            ContentUnavailableView {
                Label("Could not load routes", systemImage: "exclamationmark.triangle")
            } description: {
                Text(error)
            } actions: {
                Button("Retry") { Task { await app.refreshRoutes() } }.prominentButton()
            }
        } else if visible.isEmpty {
            ContentUnavailableView {
                Label(store.routes.isEmpty ? "No routes yet" : "No routes match", systemImage: "arrow.triangle.branch")
            } description: {
                Text(store.routes.isEmpty ? "Routes you create in Traefik Manager appear here." : "Try a different search or filter.")
            }
        } else {
            List {
                if let errors = store.snapshot?.configErrors, !errors.isEmpty {
                    Text(errors.map { "\($0.file): \($0.error)" }.joined(separator: "; "))
                        .font(.footnote)
                        .foregroundStyle(Palette.red)
                        .listRowBackground(Color.clear)
                }
                if columns > 1 {
                    CardRows(visible.listed(by: \.listKey), id: \.id, columns: columns) { row in
                        let route = row.item
                        Button { opened = route.key } label: { RouteCard(route: route, health: store.health(of: route), iconURLs: iconURLs(route)) }
                            .buttonStyle(.plain)
                            .contextMenu {
                                if route.isFileRoute {
                                    Button(route.enabled ? "Disable" : "Enable") { toggle(route) }
                                }
                            }
                    }
                } else {
                    ForEach(visible.listed(by: \.listKey)) { row in
                        let route = row.item
                        // Hidden link behind the card so the row has no disclosure chevron.
                        ZStack {
                            NavigationLink(value: route.key) { EmptyView() }.opacity(0).accessibilityHidden(true)
                            RouteCard(route: route, health: store.health(of: route), iconURLs: iconURLs(route))
                                .opensPage { opened = route.key }
                        }
                        .listRowBackground(Color.clear)
                        .listRowSeparator(.hidden)
                        .listRowInsets(EdgeInsets(top: Spacing.xs, leading: Spacing.lg, bottom: Spacing.xs, trailing: Spacing.lg))
                        .swipeActions(edge: .leading) {
                            if route.isFileRoute {
                                Button(route.enabled ? "Disable" : "Enable") { toggle(route) }
                                    .tint(route.enabled ? Palette.muted : Palette.green)
                            }
                        }
                    }
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .measuringCardColumns($columns)
        }
    }

    private func iconURLs(_ route: Route) -> [URL] {
        RouteIcons.rowURLs(for: route, context: store.icons, connection: app.connection)
    }

    private var filterMenu: some View {
        Menu {
            Picker("Protocol", selection: $protocolFilter) {
                ForEach(ProtocolFilter.allCases) { Text($0.label).tag($0) }
            }
            Picker("Status", selection: $statusFilter) {
                ForEach(StatusFilter.allCases) { Text($0.label).tag($0) }
            }
            if protocolFilter != .all || statusFilter != .all {
                Button("Clear filters", role: .destructive) {
                    protocolFilter = .all
                    statusFilter = .all
                }
            }
        } label: {
            Image(systemName: protocolFilter == .all && statusFilter == .all
                ? "line.3.horizontal.decrease.circle"
                : "line.3.horizontal.decrease.circle.fill")
        }
        .accessibilityLabel("Filters")
    }

    private func toggle(_ route: Route) {
        guard let service = app.service else { return }
        Task {
            do {
                try await store.toggle(route, service: service)
                message = route.enabled
                    ? String(localized: "\(route.name) disabled", locale: NumberFormat.locale)
                    : String(localized: "\(route.name) enabled", locale: NumberFormat.locale)
                await app.refreshRoutes()
            } catch {
                message = error.localizedDescription
            }
        }
    }
}

private extension Route {
    /// Two providers can expose a route with the same id, so the list key includes the protocol.
    var listKey: String { "\(key.id):\(provider)" }
}

/// One route row. Port of `RouteCard`.
struct RouteCard: View {
    let route: Route
    var health: RouteHealth?
    var iconURLs: [URL] = []

    var body: some View {
        let status = route.status(health: health)
        Card(accent: status == .ok ? nil : status.color, spacing: Spacing.xs) {
            HStack(spacing: Spacing.sm) {
                RouteLeading(status: status, name: route.name, iconURLs: iconURLs)
                if route.protocol != "http" {
                    Text(route.protocol.uppercased())
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(route.protocol == "udp" ? Palette.orange : Palette.teal)
                }
                Text(route.name)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                Spacer(minLength: 0)
                if route.insecureSkipVerify {
                    glyph("arrow.up.right", Palette.orange).accessibilityLabel("Skip TLS verification")
                }
                if route.protocol != "udp" {
                    (route.tlsEnabled ? glyph("lock", Palette.muted) : glyph("lock.open", Palette.yellow))
                        .accessibilityLabel(route.tlsEnabled ? "TLS" : "No TLS")
                }
            }

            let hosts = route.hosts
            if let first = hosts.first {
                valueRow("globe", first, Palette.accent, extra: hosts.count > 1 ? "+\(hosts.count - 1)" : nil)
            } else if !route.rule.isEmpty {
                valueRow("globe", route.rule, Palette.muted)
            }
            valueRow(
                "arrow.turn.down.right",
                route.target,
                route.target == "N/A" ? Palette.red : Palette.green,
                extra: route.backendCount > 1 ? "+\(route.backendCount - 1)" : nil
            )

            let meta = route.entryPointNames + route.middlewareNames + (route.serviceName.isEmpty ? [] : [route.serviceName])
            if !meta.isEmpty {
                Divider().overlay(Palette.border).padding(.top, Spacing.xs)
                Text(meta.joined(separator: " · "))
                    .font(.caption2)
                    .foregroundStyle(Palette.muted)
                    .lineLimit(1)
            }
        }
        .opacity(route.enabled ? 1 : 0.5)
        .accessibilityElement(children: .combine)
        .accessibilityValue(status.label)
    }

    private func glyph(_ name: String, _ tint: Color) -> some View {
        Image(systemName: name).font(.system(size: 12)).foregroundStyle(tint)
    }

    private func valueRow(_ icon: String, _ value: String, _ color: Color, extra: String? = nil) -> some View {
        HStack(spacing: Spacing.xs) {
            Image(systemName: icon).font(.system(size: 11)).foregroundStyle(Palette.muted)
                .flipsForRightToLeftLayoutDirection(icon == "arrow.turn.down.right")
            Text(Bidi.contentOrLtr(value)).font(.caption.monospaced()).foregroundStyle(color).lineLimit(1)
            if let extra {
                Text(Bidi.ltr(extra)).font(.caption2.monospaced()).foregroundStyle(Palette.muted)
            }
        }
    }
}

struct RouteLeading: View {
    @Environment(AppModel.self) private var app
    let status: TMStatus
    var name = ""
    let iconURLs: [URL]

    @State private var image: UIImage?

    var body: some View {
        Group {
            if iconURLs.isEmpty {
                StatusDot(status: status)
            } else {
                ZStack(alignment: .bottomTrailing) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 4).fill(Palette.bg)
                        if let image {
                            Image(uiImage: image)
                                .resizable()
                                .scaledToFit()
                                .clipShape(RoundedRectangle(cornerRadius: 4))
                        } else {
                            Monogram(name: name, size: 8)
                        }
                    }
                    .frame(width: 20, height: 20)
                    .frame(width: 22, height: 22, alignment: .topLeading)
                    .accessibilityHidden(true)
                    StatusDot(status: status, size: 7)
                }
                .frame(width: 22, height: 22)
            }
        }
        .task(id: iconURLs) {
            image = nil
            guard !iconURLs.isEmpty else { return }
            let loaded = await ImageLoader.shared.image(for: iconURLs, auth: app.connection)
            guard !Task.isCancelled else { return }
            image = loaded
        }
    }
}
