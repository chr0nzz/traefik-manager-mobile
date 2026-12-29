import Foundation

struct MiddlewareTemplate: Codable, Hashable, Identifiable, Sendable {
    var id = ""
    var name = ""
    var yaml = ""

    init(id: String, name: String, yaml: String) {
        self.id = id
        self.name = name
        self.yaml = yaml
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = c.lenientString(.id)
        name = c.value(.name, default: "")
        yaml = c.value(.yaml, default: "")
    }
}

struct MiddlewareTemplatesResponse: Decodable, Sendable {
    var templates: [MiddlewareTemplate] = []

    private enum CodingKeys: String, CodingKey { case templates }

    init(templates: [MiddlewareTemplate]) { self.templates = templates }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        templates = c.value(.templates, default: [])
    }
}

struct TemplateBody: Encodable {
    var name: String
    var yaml: String
}

struct HtpasswdRequest: Encodable {
    var username: String
    var password: String
}

struct DigestRequest: Encodable {
    var username: String
    var password: String
    var realm: String
}

struct HtpasswdResponse: Decodable, Sendable {
    var ok = false
    var entry = ""
    var error: String?

    private enum CodingKeys: String, CodingKey { case ok, entry, error }

    init(ok: Bool, entry: String) {
        self.ok = ok
        self.entry = entry
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ok = c.value(.ok, default: false)
        entry = c.value(.entry, default: "")
        error = c.optional(.error)
    }
}

enum MiddlewareProtocol: String, CaseIterable, Identifiable, Sendable {
    case http, tcp

    var id: String { rawValue }

    init(wire: String) { self = MiddlewareProtocol(rawValue: wire.lowercased().ifEmpty("http")) ?? .http }
}

extension MiddlewareDef {
    var proto: MiddlewareProtocol { MiddlewareProtocol(wire: type) }
    var kind: String { MiddlewareTemplates.kind(of: yaml) }
    var key: MiddlewareKey { MiddlewareKey(type: proto.rawValue, name: name, configFile: configFile) }
}

struct MiddlewareKey: Hashable, Codable, Sendable, Identifiable {
    var type: String
    var name: String
    var configFile: String

    var id: String { "\(type)|\(configFile)|\(name)" }
    var used: String { "\(type):\(name)" }
}

extension Array where Element == MiddlewareDef {
    func chosen(_ key: MiddlewareKey) -> MiddlewareDef? {
        if let exact = first(where: { $0.key == key }) { return exact }
        let near = filter { $0.key.used == key.used }
        return near.count == 1 ? near[0] : nil
    }
}

enum MiddlewareTwins {
    static func requireOne(_ key: MiddlewareKey, deletedBy version: String?, in all: [MiddlewareDef]) throws {
        if let other = twin(of: key, in: all) ?? (tellsTypesApart(version) ? nil : all.first(where: { other in
            other.name == key.name && other.key != key && (key.configFile.isEmpty || other.configFile == key.configFile)
        })) {
            throw refusal(other)
        }
    }

    static func requireFree(_ form: MiddlewareForm, edited: MiddlewareKey?, in all: [MiddlewareDef]) throws {
        if let edited, let other = twin(of: edited, in: all) { throw refusal(other) }
        let target = MiddlewareKey(type: blockType(form.yaml) ?? form.protocol.rawValue, name: form.name.trimmed, configFile: form.configFile)
        let taken = target != edited && all.contains { other in
            other.key != edited && other.key.used == target.used
                && (other.configFile == target.configFile || other.configFile.isEmpty || target.configFile.isEmpty)
        }
        if taken { throw APIError.server(String(localized: "A middleware named \(target.name) already exists")) }
    }

    private static func blockType(_ yaml: String) -> String? {
        let content = yaml.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .drop { $0.isEmpty || $0.hasPrefix("#") || $0 == "---" || $0.hasPrefix("--- #") }
            .joined(separator: "\n")
        return content.prefixMatch(of: #/(?:---[ \t]+)?\{?\s*["']?(http|tcp)["']?[ \t]*:/#).map { String($0.1) }
    }

    private static func twin(of key: MiddlewareKey, in all: [MiddlewareDef]) -> MiddlewareDef? {
        all.filter { $0.key == key }.dropFirst().first
    }

    private static func tellsTypesApart(_ version: String?) -> Bool {
        guard let version, let match = version.trimmed.wholeMatch(of: #/v?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?/#),
              let major = Int(match.1), let minor = Int(match.2), let patch = Int(match.3) else { return false }
        return ![major, minor, patch].lexicographicallyPrecedes([1, 17, 3])
    }

    private static func refusal(_ other: MiddlewareDef) -> APIError {
        let place = [other.proto.rawValue.uppercased(), other.configFile].filter { !$0.isEmpty }.joined(separator: " · ")
        return .server(String(localized: "Another middleware named \(other.name) exists (\(place)). The server cannot tell them apart, so nothing was done. Rename one of them in its config file first."))
    }
}

/// The add/edit middleware form. Port of `MiddlewareForm`.
struct MiddlewareForm: Hashable, Sendable {
    var name = ""
    var `protocol`: MiddlewareProtocol = .http
    var yaml = ""
    var configFile = ""
    var isEdit = false
    var originalName = ""
    var originalProtocol: MiddlewareProtocol = .http

    var validationError: String? {
        if name.isBlank { return String(localized: "A middleware name is required.") }
        if let problem = EntityNames.problem(name) { return problem }
        if yaml.isBlank { return String(localized: "Middleware content cannot be empty.") }
        return nil
    }

    /// Fields for the legacy `/save-middleware` endpoint.
    func fields(agentId: String?) -> [(String, String)] {
        [
            ("middlewareName", name.trimmed),
            ("middlewareContent", yaml.trimmed),
            ("mwProtocol", self.protocol.rawValue),
            ("isMwEdit", String(isEdit)),
            ("originalMwId", originalName),
            ("originalMwProtocol", originalProtocol.rawValue),
            ("configFile", configFile),
            ("agent_id", agentId ?? ""),
        ]
    }
}

/// How many routes use each middleware, counting chains. Port of `MiddlewareUsage`.
enum MiddlewareUsage {
    static func counts(routes: [Route], middlewares: [MiddlewareDef]) -> [String: Int] {
        var referenced: [String: Int] = [:]
        for route in routes {
            for name in Set((route.middlewareNames + route.entrypointMiddlewares).map { "\(route.protocol.lowercased()):\(RouteDetailView.shortName($0))" }) {
                referenced[name, default: 0] += 1
            }
        }
        let chainMembers = middlewares.flatMap { middleware in
            chainRefs(middleware.yaml).map { ("\(middleware.key.type):\(RouteDetailView.shortName($0))", middleware.key.used) }
        }
        for (member, owner) in chainMembers {
            let ownerUses = referenced[owner] ?? 0
            if ownerUses > 0 { referenced[member, default: 0] += ownerUses }
        }
        return Dictionary(middlewares.map { ($0.key.used, referenced[$0.key.used] ?? 0) }, uniquingKeysWith: { first, _ in first })
    }

    /// Routers from other providers that use a file middleware, keyed `proto:name`.
    static func liveUsers(_ envelope: ProtoEnvelope) -> [String: [String]] {
        var out: [String: [String]] = [:]
        for (proto, items) in [("http", envelope.http), ("tcp", envelope.tcp)] {
            for item in items where item.name.hasSuffix("@file") {
                let users = (item.usedBy ?? []).filter { $0.contains("@") && !$0.hasSuffix("@file") }
                if !users.isEmpty { out["\(proto):\(RouteDetailView.shortName(item.name))"] = users }
            }
        }
        return out
    }

    static func externalUsers(live: [String: [String]], routes: [Route], middlewares: [MiddlewareDef]) -> [String: [String]] {
        let known = Set(routes.map(\.id))
        var out: [String: [String]] = [:]
        for middleware in middlewares {
            let users = (live["\(middleware.proto.rawValue):\(RouteDetailView.shortName(middleware.name))"] ?? [])
                .filter { !known.contains($0) }
                .sorted()
            if !users.isEmpty { out[middleware.key.used] = users }
        }
        return out
    }

    private static func chainRefs(_ yaml: String) -> [String] {
        guard let range = yaml.range(of: "chain:") else { return [] }
        return yaml[range.upperBound...]
            .components(separatedBy: "\n")
            .compactMap { line -> String? in
                let trimmed = line.trimmingCharacters(in: .whitespaces)
                guard trimmed.hasPrefix("-") else { return nil }
                let value = trimmed.dropFirst().trimmingCharacters(in: CharacterSet(charactersIn: "\"' "))
                return value.isEmpty ? nil : value
            }
    }
}
