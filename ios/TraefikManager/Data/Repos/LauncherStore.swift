import Foundation
import Observation

enum LauncherDensity: String { case list, icons }

struct LauncherCache: Codable, Sendable {
    var config: DashboardConfig
    var density: String
}

struct EditErrors {
    private(set) var text: String?

    mutating func started(others: Bool) {
        if !others { text = nil }
    }

    mutating func failed(_ reason: String) { text = reason }
}

/// Dashboard app launcher for the active server. Port of `LauncherRepository` + `LauncherViewModel`.
@MainActor
@Observable
final class LauncherStore {
    private(set) var groups: [LauncherGroup] = []
    private(set) var hidden: [LauncherApp] = []
    private(set) var config = DashboardConfig()
    private(set) var density: LauncherDensity = .list
    private var waiting = 0
    private var lastSave: Task<Void, Error>?
    private var generation = 0

    var saving: Bool { waiting > 0 }

    func reset() {
        generation += 1
        groups = []
        hidden = []
        config = DashboardConfig()
    }

    func restore(cacheKey: String?, routes: [Route]) {
        guard groups.isEmpty, !routes.isEmpty, let cacheKey,
              let cache = SnapshotStore.read(LauncherCache.self, name: Self.snapshotName, key: cacheKey)
        else { return }
        apply(config: cache.config, routes: routes)
        if let parsed = LauncherDensity(rawValue: cache.density) { density = parsed }
    }

    func load(service: TMService, cacheKey: String?, routes: @MainActor () async -> [Route]) async {
        let started = generation
        async let fetchedConfig = try? service.dashboardConfig()
        async let prefs = try? service.uiPrefs()
        let current = await routes()
        let loaded = await fetchedConfig
        let loadedPrefs = await prefs
        guard generation == started else { return }
        apply(config: loaded ?? config, routes: current)
        if let value = loadedPrefs?.uiPrefs.dashPodDensity, let parsed = LauncherDensity(rawValue: value) {
            density = parsed
        }
        if let cacheKey, let loaded, !service.isDemo {
            SnapshotStore.write(LauncherCache(config: loaded, density: density.rawValue), name: Self.snapshotName, key: cacheKey)
        }
    }

    static let snapshotName = "launcher"

    private func apply(config: DashboardConfig, routes: [Route]) {
        self.config = config
        groups = LauncherBuilder.build(routes: routes, config: config, includeHidden: false)
        hidden = routes.filter { config.routeOverrides[$0.id]?.hidden == true }.map { LauncherBuilder.app($0, config: config) }
    }

    // MARK: - Writes

    func saveOverride(_ override: RouteOverride, for routeId: String, service: TMService, routes: [Route]) async throws {
        try await save(service: service, routes: routes) { config in
            config.routeOverrides[routeId] = override == RouteOverride() ? nil : override
        }
    }

    func setHidden(_ isHidden: Bool, routeId: String, service: TMService, routes: [Route]) async throws {
        try await save(service: service, routes: routes) { config in
            var override = config.routeOverrides[routeId] ?? RouteOverride()
            override.hidden = isHidden
            config.routeOverrides[routeId] = override == RouteOverride() ? nil : override
        }
    }

    func addGroup(_ name: String, service: TMService, routes: [Route]) async throws {
        let trimmed = name.trimmed
        guard !trimmed.isEmpty else { return }
        try await save(service: service, routes: routes) { config in
            guard !config.customGroups.contains(where: { $0.name.caseInsensitiveCompare(trimmed) == .orderedSame }) else { return }
            config.customGroups.append(CustomGroup(name: trimmed))
        }
    }

    func removeGroup(_ name: String, service: TMService, routes: [Route]) async throws {
        try await save(service: service, routes: routes) { config in
            config.customGroups.removeAll { $0.name == name }
            for (id, override) in config.routeOverrides where override.group == name {
                config.routeOverrides[id]?.group = ""
            }
        }
    }

    func setDensity(_ value: LauncherDensity, service: TMService) async throws {
        let before = density
        density = value
        do {
            var prefs = try await service.uiPrefs().uiPrefs
            prefs.dashPodDensity = value.rawValue
            _ = try await service.saveUIPrefs(prefs)
        } catch {
            if density == value { density = before }
            throw error
        }
    }

    private func save(service: TMService, routes: [Route], change: @escaping (inout DashboardConfig) -> Void) async throws {
        let started = generation
        let before = lastSave
        let turn = Task {
            _ = await before?.result
            try await write(service: service, routes: routes, started: started, change: change)
        }
        lastSave = turn
        waiting += 1
        defer { waiting -= 1 }
        try await turn.value
    }

    private func write(
        service: TMService, routes: [Route], started: Int, change: (inout DashboardConfig) -> Void
    ) async throws {
        guard generation == started else { throw ServerRules.serverChanged }
        guard let saved = try? await service.dashboardConfig(), saved.readWhole else {
            throw APIError.server(String(localized: "The dashboard settings could not be read from the server, so nothing was saved. Refresh and try again."))
        }
        guard generation == started else { throw ServerRules.serverChanged }
        var next = saved
        change(&next)
        guard next != saved else { return }
        let response = try await service.saveDashboardConfig(next)
        guard response.worked else {
            throw APIError.server(response.error ?? response.message ?? String(localized: "Could not save the dashboard"))
        }
        if generation == started { apply(config: next, routes: routes) }
    }
}
