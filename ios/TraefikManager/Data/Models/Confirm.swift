import Foundation

enum ConfirmAction {
    static let apikeyCreate = "apikey_create"
    static let agentCreate = "agent_create"
    static let agentDelete = "agent_delete"
    static let agentRotateKey = "agent_rotate_key"
}

enum ConfirmCode {
    static let required = "confirm_required"
    static let otpRequired = "confirm_otp_required"
    static let invalid = "confirm_invalid"
    static let unavailable = "confirm_unavailable"
    static let rateLimited = "confirm_rate_limited"

    static let all: Set<String> = [required, otpRequired, invalid, unavailable, rateLimited]

    static func asksAgain(_ code: String) -> Bool { code == required || code == otpRequired || code == invalid }
}

struct ConfirmCapability: Decodable, Equatable, Sendable {
    var version = 0
    var required = false
    var password = false
    var otp = false
    var actions: [String] = []

    private enum CodingKeys: String, CodingKey { case version, required, password, otp, actions }

    init(version: Int = 0, required: Bool = false, password: Bool = false, otp: Bool = false, actions: [String] = []) {
        self.version = version
        self.required = required
        self.password = password
        self.otp = otp
        self.actions = actions
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = c.lenientInt(.version)
        required = c.value(.required, default: false)
        password = c.value(.password, default: false)
        otp = c.value(.otp, default: false)
        actions = c.value(.actions, default: [])
    }

    func asks(_ action: String) -> Bool { version >= 1 && password && actions.contains(action) }
}

struct Confirmation: Encodable, Equatable, Sendable {
    var password: String
    var otp: String?

    private enum CodingKeys: String, CodingKey {
        case password = "confirm_password"
        case otp = "confirm_otp"
    }
}

struct ConfirmPrompt: Equatable {
    var otp: Bool
    var error: String?
}

@MainActor
final class ConfirmGate {
    var capability: ConfirmCapability?
    private var pending: ((Confirmation?) -> Void)?
    private var otp = false
    private var action: String?

    func start(_ action: String, _ run: @escaping (Confirmation?) -> Void) -> ConfirmPrompt? {
        pending = run
        self.action = action
        guard let capability, capability.asks(action) else { return nil }
        otp = capability.otp
        return ConfirmPrompt(otp: otp)
    }

    func take(password: String, code: String) -> (run: (Confirmation?) -> Void, confirmation: Confirmation)? {
        guard let pending, !password.isEmpty else { return nil }
        let trimmed = code.trimmingCharacters(in: .whitespaces)
        return (pending, Confirmation(password: password, otp: otp && !trimmed.isEmpty ? trimmed : nil))
    }

    func refused(code: String, message: String, capability refreshed: ConfirmCapability?) -> ConfirmPrompt? {
        if let refreshed { capability = refreshed }
        guard ConfirmCode.asksAgain(code), pending != nil, let capability, let action, capability.asks(action) else {
            clear()
            return nil
        }
        otp = capability.otp || code == ConfirmCode.otpRequired
        return ConfirmPrompt(otp: otp, error: message)
    }

    func clear() {
        pending = nil
        action = nil
    }

    @discardableResult
    func load(from service: TMService) async throws -> ApiKeyStatus {
        do {
            let status = try await service.apiKeyStatus()
            capability = status.confirm
            return status
        } catch {
            capability = nil
            throw error
        }
    }
}
