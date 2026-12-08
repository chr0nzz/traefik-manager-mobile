import Foundation
import Observation

/// Shared dashboard data for the active server, port of `DashboardRepository`.
/// Restores the last snapshot from disk, then refreshes all six endpoints in parallel.
@MainActor
@Observable
final class DashboardStore {
    private(set) var raw: RawDashboard?
    private(set) var loading = false
    private(set) var error: String?

    private var inFlight: Task<Void, Never>?
    private var generation = 0

    func reset() {
        generation += 1
        inFlight?.cancel()
        inFlight = nil
        raw = nil
        error = nil
        loading = false
    }

    /// Fills `raw` from the on-disk snapshot when nothing is loaded yet. Demo mode never caches.
    func restore(cacheKey: String?) {
        guard raw == nil, let cacheKey else { return }
        raw = SnapshotStore.read(RawDashboard.self, name: "dashboard", key: cacheKey)?.forDisk
    }

    /// Coalesces concurrent refreshes into one fetch, like the Android in-flight `Deferred`.
    func refresh(service: TMService, cacheKey: String?) async {
        if let inFlight {
            await inFlight.value
            return
        }
        let started = generation
        let task = Task { await fetch(service: service, cacheKey: cacheKey, started: started) }
        inFlight = task
        await task.value
        if generation == started { inFlight = nil }
    }

    private func fetch(service: TMService, cacheKey: String?, started: Int) async {
        loading = raw == nil
        error = nil
        async let overview = try? service.overview()
        async let entrypoints = try? service.entrypoints()
        async let routers = try? service.routers()
        async let services = try? service.services()
        async let middlewares = try? service.middlewares()
        async let version = try? service.traefikVersion()
        async let health = try? service.routeHealth()
        let fetched = await RawDashboard(
            overview: overview,
            entrypoints: entrypoints,
            routers: routers,
            services: services,
            middlewares: middlewares,
            version: version,
            routeHealth: health?.routes
        )
        guard generation == started, !Task.isCancelled else { return }
        loading = false
        let nothing = fetched.overview == nil && fetched.routers == nil && fetched.services == nil
            && fetched.middlewares == nil && fetched.entrypoints == nil
        if nothing {
            error = String(localized: "Could not load the overview")
            return
        }
        raw = fetched
        if let cacheKey { SnapshotStore.write(fetched.forDisk, name: "dashboard", key: cacheKey) }
    }
}

extension RawDashboard {
    var forDisk: RawDashboard {
        var copy = self
        copy.routers = routers.map(\.forDisk)
        copy.services = services.map(\.forDisk)
        copy.middlewares = middlewares.map(\.forDisk)
        copy.routeHealth = routeHealth?.mapValues { health in
            var stripped = health
            stripped.downServers = health.downServers.map(URLUserInfo.strip)
            stripped.error = health.error.map(URLUserInfo.strip)
            return stripped
        }
        return copy
    }
}

extension ProtoEnvelope {
    var forDisk: ProtoEnvelope {
        ProtoEnvelope(
            http: http.map(\.forDisk),
            tcp: tcp.map(\.forDisk),
            udp: udp.map(\.forDisk),
            reachable: reachable
        )
    }
}

extension TraefikObject {
    var forDisk: TraefikObject {
        var copy = self
        copy.plugin = nil
        if let serverStatus {
            copy.serverStatus = Dictionary(serverStatus.map { (URLUserInfo.strip($0.key), $0.value) }, uniquingKeysWith: { first, _ in first })
        }
        return copy
    }
}
