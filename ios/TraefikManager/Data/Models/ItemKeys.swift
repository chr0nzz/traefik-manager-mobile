import Foundation

struct RouteKey: Hashable, Codable, Sendable, Identifiable {
    var routeId: String
    var proto: String
    var enabled: Bool
    var configFile = ""

    var id: String { "\(proto)|\(enabled)|\(configFile)|\(routeId)" }
    var name: String { routeId.components(separatedBy: "::").dropFirst().joined(separator: "::").ifEmpty(routeId) }

    func inAnotherFile(_ other: RouteKey) -> Bool {
        var moved = self
        moved.configFile = other.configFile
        return configFile != other.configFile && moved == other
    }
}

extension Route {
    var key: RouteKey { RouteKey(routeId: id, proto: self.protocol.lowercased(), enabled: enabled, configFile: configFile) }

    var place: String { [self.protocol.uppercased(), configFile].filter { !$0.isEmpty }.joined(separator: " · ") }
}

extension Array where Element == Route {
    func exactly(_ key: RouteKey) -> Route? { first { $0.key == key } }

    func chosen(_ key: RouteKey) -> Route? {
        if let exact = exactly(key) { return exact }
        let near = filter {
            $0.id == key.routeId && $0.key.proto == key.proto && (key.configFile.isEmpty || $0.configFile == key.configFile)
        }
        return near.count == 1 ? near[0] : nil
    }

    func copy(of key: RouteKey) -> Route? { filter { $0.isFileRoute && $0.key == key }.dropFirst().first }

    func twins(of key: RouteKey) -> [Route] {
        [copy(of: key)].compactMap { $0 } + filter { $0.isFileRoute && $0.id == key.routeId && $0.key != key }
    }
}

struct SavedItem: Equatable {
    var name: String
    var type: String
    var configFile: String

    private func here(_ file: String) -> Bool { configFile.isEmpty || file.isEmpty || file == configFile }

    func route(in all: [Route], before: RouteKey) -> Route? {
        let same = all.filter { $0.isFileRoute && $0.name == name && $0.key.proto == type && here($0.configFile) }
        return same.exactly(before) ?? (same.count == 1 ? same[0] : nil)
    }

    func middleware(in all: [MiddlewareDef]) -> MiddlewareDef? {
        let same = all.filter { $0.name == name && $0.key.type == type && here($0.configFile) }
        return same.count == 1 ? same[0] : nil
    }
}

struct MiddlewareKey: Hashable, Codable, Sendable, Identifiable {
    var type: String
    var name: String
    var configFile: String

    var id: String { "\(type)|\(configFile)|\(name)" }
    var used: String { "\(type):\(name)" }
}

extension MiddlewareDef {
    var key: MiddlewareKey { MiddlewareKey(type: proto.rawValue, name: name, configFile: configFile) }

    var place: String { [key.type.uppercased(), configFile].filter { !$0.isEmpty }.joined(separator: " · ") }
}

extension Array where Element == MiddlewareDef {
    func requireOne(_ key: MiddlewareKey) throws {
        let same = filter { $0.key == key }
        guard let first = same.first else { throw ServerRules.gone(key.name) }
        if same.count > 1 { throw MiddlewareTwins.refusal(first) }
    }

    func chosen(_ key: MiddlewareKey) -> MiddlewareDef? {
        if let exact = first(where: { $0.key == key }) { return exact }
        let near = filter { $0.key.used == key.used }
        return near.count == 1 ? near[0] : nil
    }
}

enum MiddlewareTwins {
    static func requireFree(_ form: MiddlewareForm, edited: MiddlewareKey?, in all: [MiddlewareDef]) throws {
        let target = MiddlewareKey(type: blockType(form.yaml) ?? form.protocol.rawValue, name: form.name.trimmed, configFile: form.configFile)
        let taken = target != edited && all.contains { other in
            other.key != edited && other.key.used == target.used
                && (other.configFile == target.configFile || other.configFile.isEmpty || target.configFile.isEmpty)
        }
        if taken { throw APIError.server(String(localized: "A middleware named \(target.name) already exists")) }
    }

    static func blockType(_ yaml: String) -> String? {
        let content = yaml.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .drop { $0.isEmpty || $0.hasPrefix("#") || $0 == "---" || $0.hasPrefix("--- #") }
            .joined(separator: "\n")
        return content.prefixMatch(of: #/(?:---[ \t]+)?\{?\s*["']?(http|tcp)["']?[ \t]*:/#).map { String($0.1) }
    }

    static func refusal(_ other: MiddlewareDef) -> APIError {
        .server(String(localized: "Another middleware named \(other.name) exists (\(other.place)). The server cannot tell them apart, so nothing was done. Rename one of them in its config file first."))
    }
}

enum ServerRules {
    static func knowsRouteType(_ description: String?, hostVersion: String?) -> Bool {
        guard let description, let hostVersion, !hostVersion.isBlank,
              description.firstMatch(of: #/^[ \t]+originalProtocol:/#.anchorsMatchLineEndings()) != nil,
              let info = description.firstMatch(of: #/^info:[ \t]*\n(?:[ \t][^\n]*\n)*?[ \t]+version:[ \t]*(\S+)[ \t]*$/#.anchorsMatchLineEndings())
        else { return false }
        return info.1 == hostVersion
    }

    static func knowsRouteFile(_ description: String?, hostVersion: String?) -> Bool {
        description?.firstMatch(of: #/^[ \t]+originalConfigFile:/#.anchorsMatchLineEndings()) != nil
            && knowsRouteType(description, hostVersion: hostVersion)
    }

    static func editHits(_ chosen: RouteKey, in routes: [Route], typed: Bool, filed: Bool = false, keepsFile: Bool = false) -> Route? {
        routes.twins(of: chosen).first { twin in
            let sameType = twin.key.proto == chosen.proto
            if filed { return sameType && twin.configFile == chosen.configFile }
            if twin.key.inAnotherFile(chosen) { return !keepsFile }
            return !typed || sameType
        }
    }

    static func moveHits(_ chosen: RouteKey, form: RouteForm, in routes: [Route]) -> Route? {
        if form.configFile.isEmpty || form.configFile == chosen.configFile { return nil }
        return routes.first {
            $0.isFileRoute && $0.configFile == form.configFile && $0.key != chosen
                && [form.originalName, form.name].contains($0.name)
                && [chosen.proto, form.protocol.rawValue].contains($0.key.proto)
        }
    }

    private static func atLeast(_ version: String?, _ wanted: [Int]) -> Bool {
        guard let version, let match = version.trimmed.wholeMatch(of: #/v?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?/#),
              let a = Int(match.1), let b = Int(match.2), let c = Int(match.3) else { return false }
        return ![a, b, c].lexicographicallyPrecedes(wanted)
    }

    static func routeDeleteHits(_ version: String?, _ route: Route, in routes: [Route]) -> Route? {
        if atLeast(version, [2, 0, 0]) { return nil }
        let others = routes.filter { other in
            other.isFileRoute && other.key != route.key && (route.configFile.isEmpty || !other.key.inAnotherFile(route.key)) &&
                (other.id == route.id || route.configFile.isEmpty && other.name == route.name)
        }
        return atLeast(version, [1, 17, 2]) ? others.first { route.enabled && $0.enabled } : others.first
    }

    static func middlewareDeleteHits(_ version: String?, _ chosen: MiddlewareDef, in all: [MiddlewareDef]) -> MiddlewareDef? {
        if atLeast(version, [1, 17, 3]) { return nil }
        return all.first { other in
            other.key != chosen.key && other.name == chosen.name &&
                (chosen.configFile.isEmpty || other.configFile == chosen.configFile)
        }
    }

    static func toggleHits(_ route: Route, in routes: [Route]) -> Route? {
        routes.twins(of: route.key).first { route.enabled || $0.enabled && $0.key.proto == route.key.proto }
    }

    static func refusal(_ route: String, _ twin: Route) -> APIError {
        .server(String(localized: "Another route named \(route) exists (\(twin.place)). The server cannot tell them apart, so nothing was done. Rename one of them in its config file first."))
    }

    static func refusal(_ middleware: String, _ twin: MiddlewareDef) -> APIError {
        .server(String(localized: "Another middleware named \(middleware) exists (\(twin.place)). This server version cannot tell them apart, so nothing was deleted. Update Traefik Manager first."))
    }

    static func gone(_ name: String) -> APIError {
        .server(String(localized: "\(name) has changed on the server or is gone, so nothing was done. Refresh and try again."))
    }

    static var serverChanged: APIError {
        .server(String(localized: "The active server has changed, so nothing was done. Open it again on the right server."))
    }
}
