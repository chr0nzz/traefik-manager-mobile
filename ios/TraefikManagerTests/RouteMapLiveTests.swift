import XCTest
@testable import TraefikManager

final class RouteMapLiveTests: XCTestCase {
    private func route(_ name: String, middlewares: [String] = [], provider: String = "file", entryPoints: [String] = ["websecure"]) -> Route {
        var route = Route(id: name, name: name)
        route.provider = provider
        route.serviceName = "\(name)-service"
        route.target = "http://10.0.0.1:80"
        route.entryPoints = .array(entryPoints.map(JSONValue.string))
        route.middlewares = .array(middlewares.map(JSONValue.string))
        return route
    }

    private func entry(router: String = "jellyfin@file", status: Int = 200, origin: Int?? = nil, serviceUrl: String = "http://x", ip: String = "1.2.3.4", durMs: Double? = 10) -> LogEntry {
        var entry = LogEntry(format: .json)
        entry.ip = ip
        entry.status = status
        entry.origin = origin ?? status
        entry.router = router
        entry.serviceUrl = serviceUrl
        entry.entryPoint = "websecure"
        entry.durMs = durMs
        return entry
    }

    private lazy var jellyfin = route("jellyfin", middlewares: ["crowdsec", "compress"])
    private lazy var grafana = route("grafana", middlewares: ["authelia"])

    func testTheMapStartsWithOneInternetNodeFeedingEveryEntryPoint() {
        let graph = RouteMapBuilder.build(routes: [jellyfin, route("ssh", entryPoints: ["tcp"])])
        let client = graph.byId[RouteMapBuilder.clientId]
        XCTAssertEqual(client?.kind, .client)
        XCTAssertTrue(graph.edges.contains(MapEdge(from: RouteMapBuilder.clientId, to: "ep:websecure")))
        XCTAssertTrue(graph.edges.contains(MapEdge(from: RouteMapBuilder.clientId, to: "ep:tcp")))
        XCTAssertEqual(graph.nodes.filter { $0.kind == .client }.count, 1)
        XCTAssertLessThan(client!.x, graph.byId["ep:websecure"]!.x)
    }

    func testLogLinesResolveToTheirRouter() {
        let index = RouteMapLive.routeIndex([jellyfin, grafana])
        XCTAssertEqual(RouteMapLive.resolve(entry(router: "jellyfin@file"), index)?.id, "jellyfin")
        XCTAssertEqual(RouteMapLive.resolve(entry(router: "jellyfin"), index)?.id, "jellyfin")
        XCTAssertNil(RouteMapLive.resolve(entry(router: "nope@file"), index))
        XCTAssertNil(RouteMapLive.resolve(entry(router: ""), index))
    }

    func testRequestsAreClassifiedLikeTheWebMap() {
        let stopped = entry(status: 403, origin: .some(0), serviceUrl: "")
        XCTAssertEqual(RouteMapLive.classify(stopped, route: jellyfin, banned: true), .blocked)
        XCTAssertEqual(RouteMapLive.classify(stopped, route: jellyfin, banned: false), .rejected)
        XCTAssertEqual(RouteMapLive.classify(entry(status: 401, origin: .some(0), serviceUrl: ""), route: grafana, banned: false), .rejected)
        XCTAssertEqual(RouteMapLive.classify(entry(status: 403), route: jellyfin, banned: false), .ok)
        XCTAssertEqual(RouteMapLive.classify(entry(status: 502), route: jellyfin, banned: false), .error)
        XCTAssertEqual(RouteMapLive.classify(entry(), route: nil, banned: false), .unmatched)
    }

    func testEachKindStopsWhereTheWebMapStopsIt() {
        let graph = RouteMapBuilder.build(routes: [jellyfin, grafana])
        func hops(_ kind: LiveKind, _ route: Route?) -> [String] {
            RouteMapLive.hops(LiveItem(entry: entry(), route: route, kind: kind, at: 0), graph: graph)
        }
        XCTAssertEqual(hops(.ok, jellyfin), ["client:internet", "ep:websecure", "route:jellyfin", "mw:crowdsec", "svc:jellyfin-service"])
        XCTAssertEqual(hops(.blocked, jellyfin), ["client:internet", "ep:websecure", "route:jellyfin", "mw:crowdsec"])
        XCTAssertEqual(hops(.rejected, grafana), ["client:internet", "ep:websecure", "route:grafana", "mw:authelia"])
        XCTAssertEqual(hops(.unmatched, nil), ["client:internet", "ep:websecure"])
    }

    func testACollapsedProviderIsCrossedThroughItsGroupNode() {
        let docker = (1...6).map { route("app\($0)", provider: "docker") }
        let graph = RouteMapBuilder.build(routes: docker)
        let hops = RouteMapLive.hops(LiveItem(entry: entry(router: "app1@docker"), route: docker[0], kind: .ok, at: 0), graph: graph)
        XCTAssertEqual(hops, ["client:internet", "ep:websecure", "group:docker", "svc:app1-service"])
    }

    func testSeenLinesAreSkippedAndTheMemoryStaysBounded() {
        var seen: [String] = []
        var set = Set<String>()
        XCTAssertEqual(RouteMapLive.fresh(["a", "b"], seen: &seen, seenSet: &set).count, 2)
        XCTAssertEqual(RouteMapLive.fresh(["a", "b", "c"], seen: &seen, seenSet: &set), ["c"])
        var big: [String] = []
        var bigSet = Set<String>()
        _ = RouteMapLive.fresh((0..<5000).map { "l\($0)" }, seen: &big, seenSet: &bigSet)
        XCTAssertLessThanOrEqual(big.count, RouteMapLive.seenMax)
        XCTAssertEqual(big.count, bigSet.count)
        XCTAssertTrue(RouteMapLive.fresh(["l4999"], seen: &big, seenSet: &bigSet).isEmpty)
    }

    func testSamplingKeepsTheBudgetAndEveryBlockedOrFailedRequest() {
        let items = Array(repeating: LiveKind.ok, count: 100) + [.blocked, .error]
        let picked = RouteMapLive.pick(items, budget: 10) { $0 != .ok }
        XCTAssertEqual(picked.count, 10)
        XCTAssertTrue(picked.contains(.blocked) && picked.contains(.error))
        XCTAssertEqual(RouteMapLive.pick(Array(items.prefix(3)), budget: 10) { $0 != .ok }.count, 3)
    }

    func testTheSummaryCountsRequestsFailuresLatencyAndClients() {
        let items = [1.0, 2, 3, 4, 100].enumerated().map { i, d in
            LiveItem(entry: entry(ip: i < 3 ? "9.9.9.9" : "8.8.8.8", durMs: d), route: jellyfin, kind: i == 4 ? .error : .ok, at: 0)
        }
        let sum = RouteMapLive.summarize(items)
        XCTAssertEqual(sum.requests, 5)
        XCTAssertEqual(sum.errors, 1)
        XCTAssertEqual(sum.p50, 3)
        XCTAssertEqual(sum.p95, 100)
        XCTAssertEqual(sum.topClients.first?.0, "9.9.9.9")
        XCTAssertEqual(sum.topClients.first?.1, 3)
    }

    func testOnlyPositiveWholeNumbersAreAcceptedAsDecisionIds() {
        XCTAssertEqual(RouteMapLive.decisionId("42"), 42)
        XCTAssertEqual(RouteMapLive.decisionId(7), 7)
        for value in ["../x", "1/2", "-3", "1.5", "", "0", "01", "99999999999999999999", "４２"] {
            XCTAssertNil(RouteMapLive.decisionId(value), value)
        }
        XCTAssertNil(RouteMapLive.decisionId(1.5))
        XCTAssertNil(RouteMapLive.decisionId(-4))
        XCTAssertNil(RouteMapLive.decisionId(nil))
        XCTAssertFalse(RouteMapLive.isCrowdSec("authelia"))
        XCTAssertTrue(RouteMapLive.isCrowdSec("My-CrowdSec-Bouncer@file"))
    }
}
