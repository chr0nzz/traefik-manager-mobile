import Foundation
import Observation

@MainActor
@Observable
final class LiveMapModel {
    var live = true
    var ready = false
    var missing = false
    var items: [LiveItem] = []
    var pulses: [LivePulse] = []
    var heat: [MapEdge: Int] = [:]
    var verdicts: [String: CsVerdict] = [:]
    var rps: Double = 0
    var unbanning: Int64?
    var unbanError: String?

    @ObservationIgnored private var seen: [String] = []
    @ObservationIgnored private var seenSet = Set<String>()
    @ObservationIgnored private var primed = false
    @ObservationIgnored private var csOff = false
    @ObservationIgnored private var pulseSeq = 0

    @ObservationIgnored private let key = "routemap.live"

    init() { live = UserDefaults.standard.object(forKey: "routemap.live") as? Bool ?? true }

    var errors: Int { items.filter { $0.kind == .error }.count }
    var blocked: Int { items.filter { $0.kind == .blocked }.count }

    static var now: Double { Date().timeIntervalSince1970 * 1000 }

    func toggle() {
        live.toggle()
        UserDefaults.standard.set(live, forKey: key)
        pulses = []
    }

    func reset() {
        seen = []
        seenSet = []
        primed = false
        csOff = false
        items = []
        pulses = []
        heat = [:]
        verdicts = [:]
        rps = 0
        ready = false
        missing = false
    }

    func run(service: TMService?, routes: @escaping () -> [Route], graph: @escaping () -> RouteMapGraph) async {
        guard let service else { return }
        while !Task.isCancelled && live {
            await poll(service: service, routes: routes(), graph: graph())
            try? await Task.sleep(for: .seconds(RouteMapLive.pollSeconds))
        }
    }

    func summary(for nodeId: String, graph: RouteMapGraph) -> LiveSummary {
        RouteMapLive.summarize(RouteMapLive.itemsThrough(items, nodeId: nodeId, graph: graph))
    }

    func recent(for nodeId: String, graph: RouteMapGraph, limit: Int = 8) -> [LiveItem] {
        Array(RouteMapLive.itemsThrough(items, nodeId: nodeId, graph: graph).suffix(limit).reversed())
    }

    func recentlyBlocked(for nodeId: String, graph: RouteMapGraph, limit: Int = 6) -> [LiveItem] {
        var seenIps = Set<String>()
        return RouteMapLive.itemsThrough(items, nodeId: nodeId, graph: graph)
            .filter { $0.kind == .blocked }
            .reversed()
            .filter { seenIps.insert($0.entry.ip).inserted }
            .prefix(limit)
            .map { $0 }
    }

    func unban(_ id: Int64, service: TMService?) async {
        guard let service, RouteMapLive.decisionId(id) != nil else { return }
        unbanning = id
        unbanError = nil
        do {
            _ = try await service.crowdSecDeleteDecision(id)
            verdicts = [:]
        } catch {
            unbanError = error.localizedDescription
        }
        unbanning = nil
    }

    private func poll(service: TMService, routes: [Route], graph: RouteMapGraph) async {
        let response: LogsResponse
        do {
            response = try await service.logs(lines: RouteMapLive.lines)
        } catch {
            missing = true
            ready = false
            return
        }
        if let error = response.error, !error.isEmpty {
            missing = true
            ready = false
            return
        }
        let fresh = RouteMapLive.fresh(response.lines ?? [], seen: &seen, seenSet: &seenSet).compactMap(LogParser.parse)
        let first = !primed
        primed = true
        var suspects: [String] = []
        for entry in fresh where (entry.status == 403 || entry.status == 429) && !entry.ip.isEmpty && !suspects.contains(entry.ip) {
            suspects.append(entry.ip)
        }
        await lookup(suspects, service: service)
        let now = Self.now
        let index = RouteMapLive.routeIndex(routes)
        let arrived = fresh.map { entry -> LiveItem in
            let route = RouteMapLive.resolve(entry, index)
            let banned = verdicts[entry.ip]?.banned == true
            let stamp = entry.timestamp.map { $0 < 1e11 ? $0 * 1000 : $0 }
            let at = first ? (stamp.flatMap { $0 <= now + 60_000 ? $0 : nil } ?? now) : now
            return LiveItem(entry: entry, route: route, kind: RouteMapLive.classify(entry, route: route, banned: banned), at: at)
        }
        let cut = now - RouteMapLive.windowMs
        items = Array((items + arrived).filter { $0.at >= cut }.suffix(RouteMapLive.itemsMax))
        let alive = pulses.filter { $0.startAt + Double($0.hops.count + 2) * RouteMapLive.hopMs > now }
        var spawned: [LivePulse] = []
        if !first {
            let room = max(RouteMapLive.maxDots - alive.count, 0)
            let chosen = RouteMapLive.pick(arrived, budget: min(RouteMapLive.maxSpawn, room)) { $0.kind != .ok }
            let gap = chosen.isEmpty ? 0 : RouteMapLive.pollSeconds * 1000 / Double(chosen.count)
            let byId = graph.byId
            for (i, item) in chosen.enumerated() {
                let path = RouteMapLive.hops(item, graph: graph, byId: byId).filter { byId[$0] != nil }
                guard path.count >= 2 else { continue }
                pulseSeq += 1
                spawned.append(LivePulse(id: pulseSeq, hops: path, kind: item.kind, startAt: now + Double(i) * gap))
            }
        }
        pulses = alive + spawned
        heat = RouteMapLive.heat(items, graph: graph, now: now)
        rps = Double(items.filter { now - $0.at <= RouteMapLive.rateMs }.count) / (RouteMapLive.rateMs / 1000)
        ready = true
        missing = false
    }

    private func lookup(_ ips: [String], service: TMService) async {
        guard !csOff, !ips.isEmpty else { return }
        let now = Self.now
        let todo = ips.filter { ip in verdicts[ip].map { now - $0.at > RouteMapLive.csTtlMs } ?? true }.prefix(RouteMapLive.csPerPoll)
        for ip in todo {
            do {
                let page = try await service.crowdSecSearch(CsDecisionQuery(ip: ip), page: 1, per: 5)
                let hit = page.rows.first { $0.value == ip && ($0.type == "ban" || $0.type == "captcha") }
                verdicts = verdicts.filter { now - $0.value.at <= RouteMapLive.csTtlMs * 3 }
                verdicts[ip] = CsVerdict(
                    at: Self.now,
                    banned: hit != nil,
                    id: hit.flatMap { RouteMapLive.decisionId($0.id) },
                    scenario: hit?.scenario ?? "",
                    type: hit?.type ?? ""
                )
            } catch let APIError.http(status, _) where [401, 403, 404, 503].contains(status) {
                csOff = true
                return
            } catch {
                return
            }
        }
    }
}
