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

    func load(service: TMService, cacheKey: String?) async {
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
        if let fetched = try? await service.routeHealth(), generation == started {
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

    static func delete(_ key: MiddlewareKey, force: Bool, service: TMService) async throws -> OkResponse {
        let named = try await fetch(service: service).middlewares.filter { $0.name == key.name }
        if named.contains(where: { $0.key != key }) || named.count > 1 {
            let version = try? await service.scoped(to: nil).managerVersion().version
            try MiddlewareTwins.requireOne(key, deletedBy: version, in: named)
        }
        return try await service.deleteMiddleware(key, force: force)
    }

    func toggle(_ route: Route, service: TMService) async throws {
        let result = try await service.toggleRoute(route.id, enable: !route.enabled)
        guard result.worked else {
            throw APIError.server(result.message ?? result.error ?? String(localized: "Could not toggle the route"))
        }
        if var current = snapshot, let index = current.routes.firstIndex(where: { $0.id == route.id }) {
            current.routes[index].enabled.toggle()
            snapshot = current
        }
        changes += 1
    }

    @discardableResult
    func delete(_ route: Route, service: TMService) async throws -> [CertEntry] {
        let freed = await CertCleanup.offer(for: route, service: service)
        let result = try await service.deleteRoute(route)
        guard result.worked else {
            throw APIError.server(result.message ?? result.error ?? String(localized: "Could not delete the route"))
        }
        snapshot?.routes.removeAll { $0.id == route.id }
        changes += 1
        return freed
    }

    func saveRaw(routeId: String, content: String, service: TMService) async throws {
        let result = try await service.saveRouteRaw(routeId, content: content)
        guard result.worked else {
            throw APIError.server(result.error ?? result.message ?? String(localized: "Could not save the YAML"))
        }
        changes += 1
    }

    func noteExternalChange() { changes += 1 }
}
