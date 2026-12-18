import SwiftUI

/// The dashboard: verdict, providers, the four signal cards, entry points and runtime. Port of `DashboardScreen`.
struct HomeView: View {
    @Environment(AppModel.self) private var app
    @State private var providerFilter: String?
    @State private var editingApp: LauncherApp?
    @State private var infoRoute: String?
    @State private var showSettings = false
    @State private var showNotifications = DebugLaunch.form == "history"
    @State private var message: String?
    @State private var dismissedAdvisory = 0
    @State private var pq = PqShare()
    @State private var pqLines = 0
    @State private var pqSteps = LineSteps.fallback
    @State private var pqPicked = 0
    @State private var pqKey: String?

    private var store: DashboardStore { app.dashboard }
    @State private var wide = false

    private var compact: Bool { !wide }

    var body: some View {
        Group {
            if let raw = store.raw {
                content(DashboardBuilder.build(raw, providerFilter: providerFilter))
            } else if let error = store.error {
                ContentUnavailableView {
                    Label("Could not load the overview", systemImage: "exclamationmark.triangle")
                } description: {
                    Text(error)
                } actions: {
                    Button("Retry") { Task { await app.refreshDashboard() } }
                        .buttonStyle(.borderedProminent)
                }
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .measuringWideContent($wide)
        .background(Palette.bg)
        .navigationTitle("Dashboard")
        .toolbar {
            ToolbarItemGroup(placement: .primaryAction) {
                if !app.launcher.groups.isEmpty {
                    Button { showSettings = true } label: { Image(systemName: "slider.horizontal.3") }
                        .accessibilityLabel("Dashboard settings")
                }
                Button { showNotifications = true } label: {
                    Image(systemName: app.notifications.unread > 0 ? "bell.badge" : "bell")
                        .symbolRenderingMode(app.notifications.unread > 0 ? .multicolor : .monochrome)
                }
                .accessibilityLabel(app.notifications.unread > 0
                    ? String(localized: "Notifications, \(app.notifications.unread) unread", locale: NumberFormat.locale)
                    : String(localized: "Notifications"))
                Button {
                    Task { await refreshAll() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .accessibilityLabel("Refresh overview")
            }
        }
        .shellSheet(item: $editingApp) { item in
            CardSettingsSheet(item: item) { message = $0 }
        }
        .navigationDestination(isPresented: $showNotifications) { NotificationHistoryView() }
        .shellSheet(isPresented: $showSettings) {
            DashboardSettingsSheet { message = $0 }
        }
        .navigationDestination(item: $infoRoute) { id in
            RouteDetailView(routeId: id, message: $message)
        }
        .toast($message)
        .task(id: app.generation) { await refreshAll() }
        .onChange(of: app.routes.changes) { Task { await refreshAll() } }
    }

    private var advisoryNotice: AdvisoryNotice? {
        _ = dismissedAdvisory
        guard let raw = store.raw else { return nil }
        return TraefikAdvisories.notice(
            version: raw.version?.version,
            middlewares: raw.middlewares?.all ?? [],
            dismissed: { TraefikAdvisories.dismissed($0) }
        )
    }

    private func content(_ snapshot: DashboardSnapshot) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.md) {
                if app.isDemo && !DebugLaunch.cleanShots { DemoBanner() }

                if let notice = advisoryNotice {
                    AdvisoryCard(notice: notice) {
                        TraefikAdvisories.dismiss(notice)
                        dismissedAdvisory += 1
                    }
                }

                VerdictCard(verdict: snapshot.verdict)

                if !snapshot.providers.isEmpty {
                    ProvidersBar(providers: snapshot.providers, active: providerFilter) { name in
                        providerFilter = providerFilter == name ? nil : name
                    }
                }

                ForEach(Array(stride(from: 0, to: snapshot.cards.count, by: 2)), id: \.self) { start in
                    HStack(alignment: .top, spacing: Spacing.md) {
                        ForEach(snapshot.cards[start..<min(start + 2, snapshot.cards.count)]) { card in
                            SignalCardView(card: card, compact: compact)
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                }

                if pq.tls > 0 {
                    PqDashCard(share: pq, lines: pqLines, steps: pqSteps, picked: pqPicked) { pickPq($0) }
                }

                if !snapshot.entrypoints.isEmpty {
                    EntrypointsCard(rows: snapshot.entrypoints)
                }

                RuntimeFooter(runtime: snapshot.runtime)

                if !app.launcher.groups.isEmpty {
                    LauncherSection(
                        columns: compact ? 1 : 2,
                        onEdit: { editingApp = $0 },
                        onInfo: { infoRoute = $0.id }
                    )
                }
            }
            .padding(Spacing.lg)
            .frame(maxWidth: 1100)
            .frame(maxWidth: .infinity)
        }
        .refreshable { await refreshAll() }
        .defaultScrollAnchor(DebugLaunch.scrollToBottom ? .bottom : .top)
    }

    private func refreshAll() async {
        async let dashboard: Void = app.refreshDashboard()
        async let launcher: Void = app.refreshLauncher()
        async let bell: Void = refreshBell()
        restorePq()
        async let share: Void = refreshPq()
        _ = await (dashboard, launcher, bell, share)
    }

    private func pickPq(_ lines: Int) {
        guard pqSteps.contains(lines), lines != pqPicked else { return }
        pqPicked = lines
        Task {
            _ = try? await app.hostService?.saveLinePrefs(LinePrefs(pqLines: lines))
            await refreshPq(lines)
        }
    }

    private func restorePq() {
        guard pqKey != app.cacheKey || pq.tls == 0 else { return }
        pqKey = app.cacheKey
        pq = PqShare()
        pqLines = 0
        guard let key = app.cacheKey, let cached = SnapshotStore.read(PqCardCache.self, name: "pq-card", key: key) else { return }
        pq = PqShare(tls: cached.tls, pq: cached.pq)
        pqLines = cached.lines
        pqSteps = LineSteps.clean(cached.steps)
        pqPicked = cached.picked
    }

    private func refreshPq(_ picked: Int? = nil) async {
        guard let service = app.service else { return }
        var count = picked ?? 0
        if picked == nil {
            let steps = await LineSteps.load(app.hostService)
            pqSteps = steps.steps
            pqPicked = steps.pqOrLast
            count = steps.pqOrLast
        }
        guard let response = try? await service.logs(lines: count), response.error == nil else { return }
        let lines = response.lines ?? []
        pq = TransportTls.pqShare(lines.compactMap { LogParser.parse($0)?.tlsCurve })
        pqLines = lines.count
        if let key = app.cacheKey {
            SnapshotStore.write(PqCardCache(tls: pq.tls, pq: pq.pq, lines: pqLines, steps: pqSteps, picked: count), name: "pq-card", key: key)
        }
    }

    private func refreshBell() async {
        guard let service = app.hostService else { return }
        await app.notifications.refresh(service)
    }
}

private struct PqDashCard: View {
    let share: PqShare
    let lines: Int
    let steps: [Int]
    let picked: Int
    let onPick: (Int) -> Void

    var body: some View {
        Card(accent: share.classic > 0 ? Palette.yellow : nil, spacing: Spacing.xs) {
            HStack {
                SectionLabel(text: String(localized: "Post-quantum"))
                Spacer()
                Image(systemName: "checkmark.shield").font(.system(size: 12)).foregroundStyle(Palette.purple)
            }
            HStack(alignment: .lastTextBaseline) {
                Text("\(share.percent ?? 0)%").font(.title2.weight(.semibold)).monospacedDigit()
                Spacer()
                if share.classic > 0 {
                    Text("\(share.classic.fmt) \(String(localized: "classic"))").font(.caption2).foregroundStyle(Palette.yellow)
                } else {
                    Text("all post-quantum").font(.caption2).foregroundStyle(Palette.muted)
                }
            }
            Text(String(localized: "\(share.pq.fmt) of \(share.tls.fmt) TLS requests used a post-quantum key exchange", locale: NumberFormat.locale)
                + " · " + String(localized: "last \(lines.fmt) log lines", locale: NumberFormat.locale))
                .font(.caption2.monospaced())
                .foregroundStyle(Palette.muted)
            HStack(spacing: Spacing.sm) {
                SectionLabel(text: String(localized: "Log lines"))
                ForEach(steps, id: \.self) { step in
                    let active = step == picked
                    Button { onPick(step) } label: {
                        Text(step.fmt)
                            .fontWeight(.bold)
                            .foregroundStyle(active ? Palette.blue : Palette.text)
                            .font(.caption2.monospaced())
                            .padding(.horizontal, Spacing.sm)
                            .padding(.vertical, 3)
                            .background(active ? Palette.blue.opacity(0.14) : .clear, in: RoundedRectangle(cornerRadius: Radius.sm))
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(active ? .isSelected : [])
                }
            }
            .padding(.top, Spacing.xs)
        }
    }
}

private struct DemoBanner: View {
    var body: some View {
        Label("Demo mode — nothing you change is saved", systemImage: "play.rectangle")
            .font(.footnote.weight(.medium))
            .foregroundStyle(Palette.onSecondaryContainer)
            .padding(.horizontal, Spacing.md)
            .padding(.vertical, Spacing.sm)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.secondaryContainer, in: RoundedRectangle(cornerRadius: Radius.md))
    }
}

private struct AdvisoryCard: View {
    let notice: AdvisoryNotice
    let onDismiss: () -> Void

    var body: some View {
        Card(accent: Palette.red, spacing: Spacing.xs) {
            HStack(spacing: Spacing.sm) {
                Image(systemName: "exclamationmark.shield").foregroundStyle(Palette.red)
                Text("Traefik security advisory").font(.subheadline.weight(.semibold))
            }
            Text(notice.message)
                .font(.footnote)
                .foregroundStyle(Palette.muted)
            HStack {
                Spacer()
                Button("Dismiss", action: onDismiss)
                Link("Details", destination: notice.advisory.url)
            }
            .font(.footnote.weight(.semibold))
        }
    }
}

private struct VerdictCard: View {
    let verdict: Verdict

    var body: some View {
        Card(accent: verdict.status.color, spacing: 2) {
            HStack(spacing: Spacing.sm) {
                StatusDot(status: verdict.status)
                Text(verdict.headline).font(.subheadline.weight(.semibold))
            }
            Text(verdict.detail)
                .font(.footnote)
                .foregroundStyle(Palette.muted)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct ProvidersBar: View {
    let providers: [ProviderCount]
    let active: String?
    let onSelect: (String) -> Void

    var body: some View {
        HStack(spacing: Spacing.sm) {
            SectionLabel(text: String(localized: "Providers"))
            ProviderChips(providers: providers, active: active, onSelect: onSelect)
        }
    }
}

struct ProviderChips: View {
    let providers: [ProviderCount]
    var active: String?
    var onSelect: ((String) -> Void)?

    /// Wraps rather than scrolls: in narrow cards (Dashboard tiles, unfolded iPhone Duo) a scroller
    /// clipped the last chips with nothing to show there was more.
    var body: some View {
        FlowLayout(spacing: Spacing.sm, lineSpacing: 2) {
            ForEach(providers) { provider in
                chip(provider)
            }
        }
    }

    @ViewBuilder
    private func chip(_ provider: ProviderCount) -> some View {
        let isActive = provider.name == active
        let tint: Color = provider.worst == .error ? Palette.red
            : provider.worst == .warn ? Palette.yellow
            : isActive ? Palette.blue : Palette.muted
        let label = HStack(spacing: 4) {
            Image(systemName: Self.icon(for: provider.name))
                .font(.system(size: 11))
                .foregroundStyle(tint)
            Text(provider.name)
                .foregroundStyle(isActive ? Palette.blue : Palette.muted)
            Text(provider.count.fmt)
                .fontWeight(.bold)
                .foregroundStyle(isActive ? Palette.blue : Palette.text)
        }
        .font(.caption2.monospaced())
        .padding(.horizontal, Spacing.sm)
        .padding(.vertical, 3)
        .background(isActive ? Palette.blue.opacity(0.14) : .clear, in: RoundedRectangle(cornerRadius: Radius.sm))

        if let onSelect {
            Button { onSelect(provider.name) } label: { label }
                .buttonStyle(.plain)
                .accessibilityAddTraits(isActive ? .isSelected : [])
        } else {
            label
        }
    }

    static func icon(for name: String) -> String {
        if name.hasPrefix("docker") || name.hasPrefix("swarm") { return "shippingbox" }
        if name.hasPrefix("kubernetes") { return "circle.hexagongrid" }
        if name.hasPrefix("file") { return "doc.text" }
        if name.hasPrefix("internal") { return "gearshape" }
        if name.hasPrefix("http") { return "link" }
        if ["consul", "redis", "etcd", "zookeeper"].contains(where: name.hasPrefix) { return "cylinder.split.1x2" }
        if name.hasPrefix("plugin") { return "puzzlepiece.extension" }
        return "powerplug"
    }
}

private struct SignalCardView: View {
    @Environment(\.layoutDirection) private var direction
    let card: SignalCard
    let compact: Bool

    private var glyph: (String, Color) {
        switch card.kind {
        case .http: ("arrow.triangle.branch", Palette.blue)
        case .stream: ("arrow.left.arrow.right", Palette.teal)
        case .services: ("server.rack", Palette.green)
        case .middlewares: ("puzzlepiece.extension", Palette.purple)
        }
    }

    var body: some View {
        Card(accent: card.health == .ok ? nil : card.health.color, spacing: Spacing.xs) {
            HStack {
                SectionLabel(text: card.title)
                Spacer(minLength: 4)
                Image(systemName: glyph.0)
                    .font(.system(size: 13))
                    .foregroundStyle(glyph.1)
            }
            HStack(alignment: .firstTextBaseline) {
                Text(card.total?.fmt ?? "-")
                    .font(compact ? .title2.weight(.semibold) : .title.weight(.semibold))
                    .monospacedDigit()
                Spacer(minLength: 4)
                if card.flags.isEmpty {
                    HealthLabel(status: card.health, text: card.healthLabel)
                } else {
                    HStack(spacing: Spacing.xs) {
                        ForEach(card.flags.prefix(compact ? 1 : 3), id: \.self) { flag in
                            CountChip(flag: flag, showLabel: !compact)
                        }
                    }
                }
            }
            Text(Bidi.list(card.sub, direction: direction))
                .font(.caption.monospaced())
                .foregroundStyle(Palette.muted)
                .lineLimit(1)
            SignalStrip(
                cells: card.cells,
                cellSize: compact ? 4 : 6,
                maxCells: compact ? 60 : 150,
                emptyLabel: card.stripEmptyLabel
            )
            .padding(.top, compact ? 2 : Spacing.xs)
            if !card.providers.isEmpty {
                Divider().overlay(Palette.border).padding(.top, Spacing.xs)
                ProviderChips(providers: card.providers)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

private struct CountChip: View {
    let flag: SignalFlag
    let showLabel: Bool

    var body: some View {
        HStack(spacing: 3) {
            Text(flag.count.fmt).fontWeight(.bold)
            if showLabel { Text(flag.label) }
        }
        .font(.caption2.monospaced())
        .foregroundStyle(flag.status.color)
        .padding(.horizontal, 6)
        .padding(.vertical, 2)
        .background(flag.status.color.opacity(0.14), in: Capsule())
    }
}

private struct EntrypointsCard: View {
    let rows: [EntrypointRow]

    var body: some View {
        Card(spacing: 0) {
            HStack(spacing: Spacing.sm) {
                Image(systemName: "door.left.hand.open")
                    .font(.system(size: 12))
                    .foregroundStyle(Palette.muted)
                SectionLabel(text: String(localized: "Entry Points"))
                Text(rows.count.fmt)
                    .font(.caption.monospaced())
                    .foregroundStyle(Palette.muted)
            }
            ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                if index > 0 { Divider().overlay(Palette.border).padding(.top, Spacing.sm) }
                EntrypointRowView(row: row)
            }
        }
    }
}

private struct EntrypointRowView: View {
    @Environment(\.layoutDirection) private var direction
    let row: EntrypointRow
    private let protoWidth: CGFloat = 50

    private var protoColor: Color {
        switch row.proto {
        case "UDP": Palette.orange
        case "TCP": Palette.teal
        default: Palette.blue
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack {
                Text(row.proto)
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(protoColor)
                    .frame(width: protoWidth, alignment: .leading)
                Text(row.name)
                    .font(.subheadline.monospaced())
                    .lineLimit(1)
                Spacer()
                Text(row.routerCount?.fmt ?? "-")
                    .font(.caption.monospaced())
                    .foregroundStyle((row.routerCount ?? 0) == 0 ? Palette.muted : Palette.text)
                if row.idle {
                    Text("idle")
                        .font(.caption2.monospaced())
                        .foregroundStyle(Palette.muted)
                } else {
                    StatusDot(status: row.health, size: 6)
                }
            }
            HStack(spacing: Spacing.sm) {
                Text(Bidi.ltr(row.address))
                    .font(.caption2.monospaced())
                    .foregroundStyle(Palette.muted)
                SignalStrip(cells: row.cells, cellSize: 4)
            }
            .padding(.leading, protoWidth + Spacing.sm)
            Text(Bidi.list(row.facts, direction: direction))
                .font(.caption2.monospaced())
                .foregroundStyle(Palette.muted)
                .lineLimit(1)
                .padding(.leading, protoWidth + Spacing.sm)
        }
        .padding(.top, Spacing.sm)
        .opacity(row.idle ? 0.55 : 1)
        .accessibilityElement(children: .combine)
    }
}

private struct RuntimeFooter: View {
    let runtime: RuntimeInfo

    var body: some View {
        Text(parts.joined(separator: "  ·  "))
            .font(.caption2.monospaced())
            .foregroundStyle(Palette.muted)
            .padding(.horizontal, Spacing.xs)
    }

    private var parts: [String] {
        var parts: [String] = []
        if let version = runtime.version {
            parts.append("v\(version)" + (runtime.codename.map { " \($0)" } ?? ""))
        }
        if let metrics = runtime.metrics, !metrics.isEmpty {
            parts.append(String(localized: "metrics \(metrics)", locale: NumberFormat.locale))
        } else {
            parts.append(String(localized: "metrics off"))
        }
        parts.append(runtime.accessLog == true ? String(localized: "access log on") : String(localized: "access log off"))
        if let tracing = runtime.tracing, !tracing.isEmpty {
            parts.append(String(localized: "tracing \(tracing)", locale: NumberFormat.locale))
        } else {
            parts.append(String(localized: "tracing off"))
        }
        return parts
    }
}
