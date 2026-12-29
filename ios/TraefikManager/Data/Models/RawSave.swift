import Foundation

struct RawRoute: Decodable, Sendable {
    var raw = ""
    var configFile = ""
    var proto = ""
    var error: String?
    var fingerprints: JSONObject = [:]

    private enum CodingKeys: String, CodingKey { case raw, configFile, proto, error, fingerprints }

    init(raw: String, configFile: String, proto: String) {
        self.raw = raw
        self.configFile = configFile
        self.proto = proto
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        raw = c.value(.raw, default: "")
        configFile = c.value(.configFile, default: "")
        proto = c.value(.proto, default: "")
        error = c.optional(.error)
        fingerprints = c.value(.fingerprints, default: [:])
    }
}

struct RawRouteSave: Encodable, Sendable {
    var content: String
    var applyShared = false
    var applyRename = false
    var fingerprints: JSONObject = [:]
    var `protocol`: String?
    var configFile: String?
}

struct DefinitionUsers: Decodable, Hashable, Sendable {
    var count = 0
    var routes: [String] = []

    private enum CodingKeys: String, CodingKey { case count, routes }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        count = c.value(.count, default: 0)
        routes = c.value(.routes, default: [])
    }
}

struct SharedChange: Decodable, Hashable, Sendable {
    var name = ""
    var file = ""
    var usedBy = DefinitionUsers()

    private enum CodingKeys: String, CodingKey { case name, file, usedBy }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = c.value(.name, default: "")
        file = c.value(.file, default: "")
        usedBy = c.value(.usedBy, default: DefinitionUsers())
    }

    var note: String {
        let count = usedBy.count
        let routes = usedBy.routes.joined(separator: ", ")
        if count == 0 { return String(localized: "\(name), defined in \(file)") }
        if count > usedBy.routes.count {
            return String(localized: "\(name), defined in \(file), used by \(count) routes including \(routes)", locale: NumberFormat.locale)
        }
        return String(localized: "\(name), defined in \(file), used by \(count) routes: \(routes)", locale: NumberFormat.locale)
    }
}

struct RenamedCopy: Decodable, Hashable, Sendable {
    var from = ""
    var to = ""
    var file = ""
    var usedBy = DefinitionUsers()

    private enum CodingKeys: String, CodingKey { case from, to, file, usedBy }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        from = c.value(.from, default: "")
        to = c.value(.to, default: "")
        file = c.value(.file, default: "")
        usedBy = c.value(.usedBy, default: DefinitionUsers())
    }

    var notes: [String] {
        var out = [
            String(localized: "\(from) stays as it is in \(file)"),
            String(localized: "\(to) is created in this route's own file"),
        ]
        if usedBy.count > 0 {
            let routes = usedBy.routes.joined(separator: ", ")
            out.append(String(localized: "\(usedBy.count) other routes still use \(from): \(routes)", locale: NumberFormat.locale))
        }
        return out
    }
}

enum RawSaveQuestion: Hashable, Sendable {
    case shared([SharedChange])
    case copy(RenamedCopy)

    private struct Refusal: Decodable {
        var needsConfirm = false
        var sharedChanges: [SharedChange]?
        var renamedCopy: RenamedCopy?

        private enum CodingKeys: String, CodingKey { case needsConfirm, sharedChanges, renamedCopy }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            needsConfirm = c.value(.needsConfirm, default: false)
            sharedChanges = c.optional(.sharedChanges)
            renamedCopy = c.optional(.renamedCopy)
        }
    }

    init?(refusal data: Data) {
        guard let refusal = try? JSONDecoder().decode(Refusal.self, from: data) else { return nil }
        if let copy = refusal.renamedCopy {
            self = .copy(copy)
        } else if refusal.needsConfirm, let changes = refusal.sharedChanges {
            self = .shared(changes)
        } else {
            return nil
        }
    }

    var title: String {
        switch self {
        case .shared: String(localized: "Save changes to shared definitions?")
        case .copy: String(localized: "Rename it everywhere, or copy it for this route?")
        }
    }

    var confirmLabel: String {
        switch self {
        case .shared: String(localized: "Save everywhere")
        case .copy: String(localized: "Create the copy")
        }
    }

    var text: String {
        let body: String
        let notes: [String]
        switch self {
        case let .shared(changes):
            body = String(localized: "Other routes use these too, so saving changes them for every route that uses them. Cancel to go back to the editor, nothing is saved.")
            notes = changes.map(\.note)
        case let .copy(copy):
            body = String(localized: "This looks like a rename, but the definition it came from lives in another file and saving here does not rename it there. To rename it everywhere, cancel and use the Middlewares tab.")
            notes = copy.notes
        }
        return ([body] + notes).joined(separator: "\n\n")
    }
}

@MainActor
@Observable
final class RawSaveFlow {
    static let maxAttempts = 3
    static let alertDismissal = Duration.milliseconds(700)

    private(set) var saving = false
    private(set) var question: RawSaveQuestion?
    var error: String?
    private var pending: RawRouteSave?
    private var attempts = 0

    typealias Send = (RawRouteSave) async throws -> Void

    func start(_ save: RawRouteSave, send: Send) async -> Bool {
        guard !saving else { return false }
        attempts = 0
        return await run(save, send: send)
    }

    func confirm(_ answered: RawSaveQuestion, send: Send) async -> Bool {
        guard var save = pending, question == answered else { return false }
        switch answered {
        case .shared: save.applyShared = true
        case .copy: save.applyRename = true
        }
        return await run(save, send: send)
    }

    func cancel() {
        pending = nil
        question = nil
        saving = false
    }

    private func run(_ save: RawRouteSave, send: Send) async -> Bool {
        pending = save
        attempts += 1
        saving = true
        let dismissed = ContinuousClock.now + (question == nil ? .zero : Self.alertDismissal)
        question = nil
        error = nil
        do {
            try await send(save)
            saving = false
            return true
        } catch let APIError.rawSave(asked) where attempts < Self.maxAttempts {
            try? await Task.sleep(until: dismissed)
            question = asked
        } catch APIError.rawSave, APIError.inUse(nil, _, _, _) {
            saving = false
            error = String(localized: "Could not save the YAML")
        } catch {
            saving = false
            self.error = error.localizedDescription
        }
        return false
    }
}
