import Foundation
import Observation

struct RoutesSnapshot: Codable, Sendable {
    var routes: [Route]
    var middlewares: [MiddlewareDef]
    var configErrors: [ConfigError]
    var services = ServicesByProtocol()

    var forDisk: RoutesSnapshot {
        var copy = self
        copy.routes = routes.map(\.forDisk)
        copy.middlewares = middlewares.map { middleware in
            var stripped = middleware
            stripped.yaml = ""
            return stripped
        }
        copy.configErrors = []
        return copy
    }
}

enum URLUserInfo {
    static func strip(_ url: String) -> String {
        url.replacingOccurrences(of: #"([A-Za-z][A-Za-z0-9+.-]*://)[^/?#\s]*@"#, with: "$1", options: .regularExpression)
    }
}

extension Route {
    var forDisk: Route {
        var copy = self
        copy.target = URLUserInfo.strip(target)
        copy.servers = servers.map(URLUserInfo.strip)
        copy.compositeChildren = compositeChildren.map { child in
            var stripped = child
            stripped.url = URLUserInfo.strip(child.url)
            return stripped
        }
        return copy
    }
}

/// Shared route list for the active server, port of `RoutesRepository` + the list half of `RoutesViewModel`.
@MainActor
@Observable
final class RoutesStore {
    private(set) var snapshot: RoutesSnapshot?
    private(set) var live = false
    private(set) var health: [String: RouteHealth] = [:]
    private(set) var loading = false
    private(set) var error: String?
    /// Bumped after any write so dependent screens (dashboard, launcher) reload.
    private(set) var changes = 0
    private(set) var icons = RouteIconContext()
    var certOffer: CertOffer?

    private var generation = 0

    var routes: [Route] { snapshot?.routes ?? [] }

    var liveMiddlewares: [MiddlewareDef]? { live ? snapshot?.middlewares : nil }

    func reset() {
        generation += 1
        snapshot = nil
        live = false
        health = [:]
        error = nil
        loading = false
        certOffer = nil
        icons = RouteIconContext()
    }

    func loadIcons(service: TMService) async {
        let started = generation
        let prefs = try? await service.uiPrefs()
        guard prefs?.uiPrefs.showRouteIcons == true else {
            if generation == started { icons = RouteIconContext() }
            return
        }
        let config = (try? await service.dashboardConfig()) ?? DashboardConfig()
        guard generation == started else { return }
        icons = RouteIconContext(enabled: true, config: config)
    }

    func restore(cacheKey: String?) {
        guard snapshot == nil, let cacheKey else { return }
        snapshot = SnapshotStore.read(RoutesSnapshot.self, name: "routes", key: cacheKey)?.forDisk
        live = false
    }

    func load(service: TMService, cacheKey: String?, health wanted: Bool = true) async {
        let started = generation
        restore(cacheKey: cacheKey)
        loading = snapshot == nil
        error = nil
        do {
            let fetched = try await Self.fetch(service: service)
            guard generation == started else { return }
            snapshot = fetched
            live = true
            if let cacheKey { SnapshotStore.write(fetched.forDisk, name: "routes", key: cacheKey) }
        } catch {
            guard generation == started else { return }
            if case let APIError.decoding(detail) = error {
                self.error = String(localized: "The server sent a route the app could not read: \(detail)", locale: NumberFormat.locale)
            } else {
                self.error = error.localizedDescription
            }
        }
        loading = false
        if wanted, let fetched = try? await service.routeHealth(), generation == started {
            health = fetched.routes
        }
    }

    /// Agents only expose their file routes through the hub; the host lists everything.
    static func fetch(service: TMService) async throws -> RoutesSnapshot {
        let response: RoutesResponse
        if let agentId = service.agentId {
            response = try await service.scoped(to: nil).agentRoutes(agentId)
        } else {
            response = try await service.routes()
        }
        let apps = service.agentId != nil ? response.apps.filter(\.isFileRoute) : response.apps
        return RoutesSnapshot(
            routes: apps,
            middlewares: response.middlewares,
            configErrors: response.configErrors,
            services: response.services
        )
    }

    // MARK: - Writes

    private static func fresh(_ key: RouteKey, service: TMService) async throws -> [Route] {
        let routes = try await fetch(service: service).routes
        guard routes.exactly(key) != nil else { throw ServerRules.gone(key.name) }
        if let copy = routes.copy(of: key) { throw ServerRules.refusal(key.name, copy) }
        return routes
    }

    private static func knowsType(_ service: TMService) async -> Bool {
        ServerRules.knowsRouteType(try? await service.apiDescription(), hostVersion: await hostVersion(service))
    }

    private static func hitBesides(_ key: RouteKey, in routes: [Route], service: TMService, keepsFile: Bool) async -> Route? {
        guard ServerRules.editHits(key, in: routes, typed: false, keepsFile: keepsFile) != nil else { return nil }
        let text = try? await service.apiDescription()
        let version = await hostVersion(service)
        return ServerRules.editHits(
            key, in: routes,
            typed: ServerRules.knowsRouteType(text, hostVersion: version),
            filed: ServerRules.knowsRouteFile(text, hostVersion: version),
            keepsFile: keepsFile
        )
    }

    static func editHits(_ key: RouteKey, in routes: [Route], service: TMService) async -> Route? {
        await hitBesides(key, in: routes, service: service, keepsFile: true)
    }

    static func requireChosen(_ key: RouteKey, service: TMService) async throws {
        let routes = try await fresh(key, service: service)
        if let twin = await hitBesides(key, in: routes, service: service, keepsFile: false) { throw ServerRules.refusal(key.name, twin) }
    }

    static func requireEdit(_ key: RouteKey, form: RouteForm, service: TMService) async throws {
        let routes = try await fresh(key, service: service)
        if let twin = await editHits(key, in: routes, service: service) { throw ServerRules.refusal(key.name, twin) }
        guard let taken = ServerRules.moveHits(key, form: form, in: routes) else { return }
        let version = await hostVersion(service)
        guard ServerRules.knowsRouteFile(try? await service.apiDescription(), hostVersion: version) else {
            throw ServerRules.refusal(taken.name, taken)
        }
    }

    static func hostVersion(_ service: TMService) async -> String? {
        try? await service.scoped(to: nil).managerVersion().version
    }

    func toggle(_ route: Route, service: TMService) async throws {
        let started = generation
        let now = try await Self.fresh(route.key, service: service)
        if ServerRules.toggleHits(route, in: now) != nil,
           let twin = await Self.hitBesides(route.key, in: now, service: service, keepsFile: false) {
            throw ServerRules.refusal(route.name, twin)
        }
        let result = try await service.toggleRoute(route.key)
        guard result.worked else {
            throw APIError.server(result.message ?? result.error ?? String(localized: "Could not toggle the route"))
        }
        guard generation == started else { return }
        if var current = snapshot, let index = current.routes.firstIndex(where: { $0.key == route.key }) {
            current.routes[index].enabled.toggle()
            snapshot = current
        }
        changes += 1
    }

    @discardableResult
    func delete(_ route: Route, service: TMService) async throws -> [CertEntry] {
        let started = generation
        let now = try await Self.fresh(route.key, service: service)
        if ServerRules.routeDeleteHits(nil, route, in: now) != nil, await !Self.knowsType(service),
           let twin = ServerRules.routeDeleteHits(await Self.hostVersion(service), route, in: now) {
            throw ServerRules.refusal(route.name, twin)
        }
        let freed = now.twins(of: route.key).isEmpty ? await CertCleanup.offer(for: route, service: service) : []
        let result = try await service.deleteRoute(route)
        guard result.worked else {
            throw APIError.server(result.message ?? result.error ?? String(localized: "Could not delete the route"))
        }
        guard generation == started else { return freed }
        snapshot?.routes.removeAll { $0.key == route.key }
        changes += 1
        return freed
    }

    func raw(_ key: RouteKey, service: TMService) async throws -> RawRoute {
        try await Self.requireChosen(key, service: service)
        let raw = try await service.routeRaw(key)
        guard raw.proto.isBlank || raw.proto.lowercased() == key.proto else { throw ServerRules.gone(key.name) }
        return raw
    }

    func saveRaw(_ key: RouteKey, save: RawRouteSave, service: TMService) async throws {
        try await Self.requireChosen(key, service: service)
        var typed = save
        typed.protocol = key.proto
        typed.configFile = key.configFile.isEmpty ? nil : key.configFile
        let result = try await service.saveRouteRaw(key.routeId, save: typed)
        guard result.worked else {
            throw APIError.server(result.error ?? result.message ?? String(localized: "Could not save the YAML"))
        }
        changes += 1
    }

    func delete(_ middleware: MiddlewareDef, force: Bool, service: TMService) async throws -> OkResponse {
        let all = try await Self.fetch(service: service).middlewares
        try all.requireOne(middleware.key)
        if ServerRules.middlewareDeleteHits(nil, middleware, in: all) != nil,
           let twin = ServerRules.middlewareDeleteHits(await Self.hostVersion(service), middleware, in: all) {
            throw ServerRules.refusal(middleware.name, twin)
        }
        return try await service.deleteMiddleware(middleware, force: force)
    }

    func health(of route: Route) -> RouteHealth? {
        routes.twins(of: route.key).isEmpty ? health[route.id] : nil
    }

    func offer(_ certs: [CertEntry], routeName: String, from service: TMService, now: TMService?) {
        guard !certs.isEmpty, AppModel.same(service, now) else { return }
        certOffer = CertOffer(service: service, routeName: routeName, certs: certs)
    }

    func removeOffered(_ offer: CertOffer, now: TMService?) async throws -> CertDeleteResponse {
        guard AppModel.same(offer.service, now) else { throw ServerRules.serverChanged }
        return try await offer.service.deleteCerts(offer.certs.map { CertRef(resolver: $0.resolver, main: $0.main) })
    }

    func noteExternalChange() { changes += 1 }
}
