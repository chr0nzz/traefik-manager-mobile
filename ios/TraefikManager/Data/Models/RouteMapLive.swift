import Foundation

enum LiveKind: Sendable { case ok, blocked, rejected, error, unmatched }

struct LiveItem: Identifiable, Sendable {
    let id = UUID()
    let entry: LogEntry
    let route: Route?
    let kind: LiveKind
    let at: Double
}

struct LiveSummary: Equatable {
    var requests = 0
    var errors = 0
    var blocked = 0
    var stopped = 0
    var p50: Double?
    var p95: Double?
    var topClients: [(String, Int)] = []
    var pq = PqShare()

    static func == (lhs: LiveSummary, rhs: LiveSummary) -> Bool {
        lhs.requests == rhs.requests && lhs.errors == rhs.errors && lhs.blocked == rhs.blocked && lhs.stopped == rhs.stopped
    }
}

struct CsVerdict: Sendable {
    var at: Double
    var banned: Bool
    var id: Int64?
    var scenario = ""
    var type = ""
}

struct LivePulse: Identifiable, Sendable {
    let id: Int
    let hops: [String]
    let kind: LiveKind
    let startAt: Double
}

enum RouteMapLive {
    static let pollSeconds: Double = 3
    static let lines = 300
    static let windowMs: Double = 5 * 60 * 1000
    static let rateMs: Double = 30 * 1000
    static let heatMs: Double = 60 * 1000
    static let seenMax = 4000
    static let itemsMax = 5000
    static let csTtlMs: Double = 2 * 60 * 1000
    static let csPerPoll = 2
    static let maxDots = 60
    static let maxSpawn = 20
    static let hopMs: Double = 420
    static let flashMs: Double = 700

    static func isCrowdSec(_ name: String) -> Bool {
        (name.split(separator: "@").first.map(String.init) ?? name).localizedCaseInsensitiveContains("crowdsec")
    }

    static func routeIndex(_ routes: [Route]) -> [String: Route] {
        var index: [String: Route] = [:]
        for route in routes where !route.name.isEmpty {
            let provider = route.provider.isEmpty ? "file" : route.provider
            let bare = route.name.split(separator: "@").first.map(String.init) ?? route.name
            for key in [route.name, "\(bare)@\(provider)", bare, route.id] where !key.isEmpty && index[key] == nil {
                index[key] = route
            }
        }
        return index
    }

    static func resolve(_ entry: LogEntry, _ index: [String: Route]) -> Route? {
        guard !entry.router.isEmpty else { return nil }
        let bare = entry.router.split(separator: "@").first.map(String.init) ?? entry.router
        return index[entry.router] ?? index[bare]
    }

    static func reached(_ entry: LogEntry) -> Bool {
        if let origin = entry.origin { return origin > 0 }
        return !entry.serviceUrl.isEmpty
    }

    static func classify(_ entry: LogEntry, route: Route?, banned: Bool) -> LiveKind {
        guard route != nil else { return .unmatched }
        let status = entry.status
        if (status == 403 || status == 429) && banned { return .blocked }
        if [401, 403, 407, 429].contains(status) && !reached(entry) { return .rejected }
        if status >= 500 { return .error }
        return .ok
    }

    static func entryPoint(_ entry: LogEntry, route: Route?) -> String {
        let names = route?.entryPointNames ?? []
        if !entry.entryPoint.isEmpty && (names.isEmpty || names.contains(entry.entryPoint)) { return entry.entryPoint }
        return names.first ?? entry.entryPoint
    }

    static func hops(_ item: LiveItem, graph: RouteMapGraph, byId: [String: MapNode]? = nil) -> [String] {
        let nodes = byId ?? graph.byId
        var out = [RouteMapBuilder.clientId]
        let ep = entryPoint(item.entry, route: item.route)
        if !ep.isEmpty { out.append("ep:\(ep)") }
        guard let route = item.route, item.kind != .unmatched else { return out }
        let grouped = nodes["route:\(route.id)"] == nil && nodes["group:\(route.provider)"] != nil
        out.append(grouped ? "group:\(route.provider)" : "route:\(route.id)")
        let middlewares = grouped ? [] : route.middlewareNames
        switch item.kind {
        case .blocked:
            if let mw = middlewares.first(where: isCrowdSec) { out.append("mw:\(mw)") }
        case .rejected:
            if let mw = middlewares.first(where: { !isCrowdSec($0) }) ?? middlewares.first { out.append("mw:\(mw)") }
        default:
            if let mw = middlewares.first { out.append("mw:\(mw)") }
            if !route.serviceName.isEmpty { out.append("svc:\(route.serviceName)") }
        }
        return out
    }

    static func fresh(_ lines: [String], seen: inout [String], seenSet: inout Set<String>) -> [String] {
        var out: [String] = []
        for line in lines where !line.isEmpty && seenSet.insert(line).inserted {
            seen.append(line)
            out.append(line)
        }
        if seen.count > seenMax {
            seen = Array(seen.suffix(seenMax / 2))
            seenSet = Set(seen)
        }
        return out
    }

    static func pick<T>(_ items: [T], budget: Int, loud: (T) -> Bool) -> [T] {
        guard items.count > budget else { return items }
        let noisy = items.filter(loud)
        let calm = items.filter { !loud($0) }
        var out = Array(noisy.prefix(budget))
        let room = budget - out.count
        if room > 0 && !calm.isEmpty {
            let step = Double(calm.count) / Double(room)
            for i in 0..<room { out.append(calm[min(calm.count - 1, Int(Double(i) * step))]) }
        }
        return out
    }

    static func percentile(_ values: [Double], _ p: Int) -> Double? {
        let sorted = values.filter(\.isFinite).sorted()
        guard !sorted.isEmpty else { return nil }
        return sorted[min(sorted.count - 1, Int(Double(p) / 100 * Double(sorted.count)))]
    }

    static func summarize(_ items: [LiveItem]) -> LiveSummary {
        var clients: [String: Int] = [:]
        for item in items where !item.entry.ip.isEmpty { clients[item.entry.ip, default: 0] += 1 }
        let durations = items.compactMap(\.entry.durMs)
        return LiveSummary(
            requests: items.count,
            errors: items.filter { $0.kind == .error }.count,
            blocked: items.filter { $0.kind == .blocked }.count,
            stopped: items.filter { $0.kind == .rejected }.count,
            p50: percentile(durations, 50),
            p95: percentile(durations, 95),
            topClients: clients.sorted { $0.value == $1.value ? $0.key < $1.key : $0.value > $1.value }.prefix(5).map { ($0.key, $0.value) },
            pq: TransportTls.pqShare(items.map(\.entry.tlsCurve))
        )
    }

    static func itemsThrough(_ items: [LiveItem], nodeId: String, graph: RouteMapGraph) -> [LiveItem] {
        guard nodeId != RouteMapBuilder.clientId else { return items }
        let byId = graph.byId
        return items.filter { hops($0, graph: graph, byId: byId).contains(nodeId) }
    }

    static func heat(_ items: [LiveItem], graph: RouteMapGraph, now: Double) -> [MapEdge: Int] {
        var out: [MapEdge: Int] = [:]
        let byId = graph.byId
        for item in items where now - item.at <= heatMs {
            let path = hops(item, graph: graph, byId: byId)
            for (a, b) in zip(path, path.dropFirst()) { out[MapEdge(from: a, to: b), default: 0] += 1 }
        }
        return out
    }

    static func decisionId(_ raw: Any?) -> Int64? {
        switch raw {
        case let value as Int64: return value > 0 ? value : nil
        case let value as Int: return value > 0 ? Int64(value) : nil
        case let value as Double:
            return value > 0 && value == value.rounded() && value < 9.2e18 ? Int64(value) : nil
        case let value as String:
            guard !value.isEmpty, value.count <= 19, value.first != "0", value.allSatisfy(\.isASCII), value.allSatisfy(\.isNumber) else { return nil }
            return Int64(value).flatMap { $0 > 0 ? $0 : nil }
        default: return nil
        }
    }
}
