import XCTest
@testable import TraefikManager

final class ConfirmStubProtocol: URLProtocol {
    nonisolated(unsafe) static var reply: (status: Int, body: String) = (200, #"{"ok":true}"#)
    nonisolated(unsafe) static var seen: [(method: String, path: String, body: Data)] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        var body = request.httpBody ?? Data()
        if body.isEmpty, let stream = request.httpBodyStream {
            stream.open()
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let read = stream.read(&buffer, maxLength: buffer.count)
                if read <= 0 { break }
                body.append(buffer, count: read)
            }
            stream.close()
        }
        Self.seen.append((request.httpMethod ?? "", request.url?.path ?? "", body))
        let response = HTTPURLResponse(url: request.url!, statusCode: Self.reply.status, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(Self.reply.body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

private let supported = ConfirmCapability(version: 1, password: true, actions: [
    ConfirmAction.apikeyCreate, ConfirmAction.agentCreate, ConfirmAction.agentDelete, ConfirmAction.agentRotateKey,
])

@MainActor
final class ConfirmRulesTests: XCTestCase {
    private func json(_ value: some Encodable) throws -> [String: Any] {
        try JSONSerialization.jsonObject(with: JSONEncoder().encode(value)) as? [String: Any] ?? [:]
    }

    func testOlderServersHaveNoCapabilityAndAreNeverAsked() throws {
        let status = try JSONDecoder().decode(ApiKeyStatus.self, from: Data(#"{"enabled":true,"count":1,"keys":[]}"#.utf8))
        XCTAssertNil(status.confirm)
        let gate = ConfirmGate()
        gate.capability = status.confirm
        XCTAssertNil(gate.start(ConfirmAction.agentDelete) { _ in })
    }

    func testTheCapabilityIsReadFromTheKeyStatus() throws {
        let body = #"{"enabled":true,"confirm":{"version":1,"required":false,"password":true,"otp":true,"recent_sign_in":false,"recent_seconds":300,"actions":["agent_delete"]}}"#
        let confirm = try XCTUnwrap(try JSONDecoder().decode(ApiKeyStatus.self, from: Data(body.utf8)).confirm)
        XCTAssertTrue(confirm.otp)
        XCTAssertTrue(confirm.asks(ConfirmAction.agentDelete))
        XCTAssertFalse(confirm.asks(ConfirmAction.apikeyCreate))
    }

    func testNoPromptWhenThePasswordCannotBeUsedOrTheActionIsNotChecked() {
        var noPassword = supported
        noPassword.password = false
        XCTAssertFalse(noPassword.asks(ConfirmAction.agentDelete))
        var old = supported
        old.version = 0
        XCTAssertFalse(old.asks(ConfirmAction.agentDelete))
    }

    func testConfirmationFieldsAreLeftOutUnlessAPasswordIsSent() throws {
        XCTAssertEqual(Set(try json(GenerateKeyRequest(deviceName: "phone")).keys), ["device_name"])
        XCTAssertEqual(Set(try json(CreateAgentRequest(name: "edge", url: "http://edge:8090")).keys), ["name", "url"])
        let sent = try json(GenerateKeyRequest(deviceName: "phone", confirmPassword: "pw", confirmOtp: "123456"))
        XCTAssertEqual(sent["confirm_password"] as? String, "pw")
        XCTAssertEqual(sent["confirm_otp"] as? String, "123456")
        XCTAssertEqual(Set(try json(Confirmation(password: "pw")).keys), ["confirm_password"])
    }

    func testTheGateAsksSendsTheCodeOnlyWhenNeededAndNeedsAPassword() throws {
        let gate = ConfirmGate()
        gate.capability = supported
        XCTAssertEqual(gate.start(ConfirmAction.agentDelete) { _ in }, ConfirmPrompt(otp: false))
        XCTAssertNil(gate.take(password: "", code: ""))
        XCTAssertEqual(gate.take(password: "pw", code: "123456")?.confirmation, Confirmation(password: "pw"))

        var otp = supported
        otp.otp = true
        gate.capability = otp
        XCTAssertEqual(gate.start(ConfirmAction.agentDelete) { _ in }, ConfirmPrompt(otp: true))
        XCTAssertEqual(gate.take(password: "pw", code: " 123456 ")?.confirmation, Confirmation(password: "pw", otp: "123456"))
    }

    func testAWrongPasswordAsksAgainARateLimitStops() {
        let gate = ConfirmGate()
        gate.capability = supported
        _ = gate.start(ConfirmAction.agentDelete) { _ in }
        XCTAssertEqual(gate.refused(code: ConfirmCode.invalid, message: "wrong", capability: nil), ConfirmPrompt(otp: false, error: "wrong"))
        XCTAssertNil(gate.refused(code: ConfirmCode.rateLimited, message: "later", capability: nil))
        XCTAssertNil(gate.take(password: "pw", code: ""))
    }

    func testARequiredConfirmationOnAnUnknownServerOpensThePrompt() {
        let gate = ConfirmGate()
        XCTAssertNil(gate.start(ConfirmAction.agentDelete) { _ in })
        var required = supported
        required.required = true
        XCTAssertEqual(gate.refused(code: ConfirmCode.required, message: "enter", capability: required), ConfirmPrompt(otp: false, error: "enter"))
    }

    func testARefusalOnlyAsksAgainWhenTheServerChecksThatAction() {
        let notListed = ConfirmGate()
        XCTAssertNil(notListed.start(ConfirmAction.agentDelete) { _ in })
        var other = supported
        other.actions = [ConfirmAction.apikeyCreate]
        XCTAssertNil(notListed.refused(code: ConfirmCode.required, message: "enter", capability: other))
        XCTAssertNil(notListed.take(password: "pw", code: ""))

        let oldVersion = ConfirmGate()
        XCTAssertNil(oldVersion.start(ConfirmAction.agentDelete) { _ in })
        var old = supported
        old.version = 0
        XCTAssertNil(oldVersion.refused(code: ConfirmCode.invalid, message: "wrong", capability: old))

        let dropped = ConfirmGate()
        dropped.capability = supported
        _ = dropped.start(ConfirmAction.agentRotateKey) { _ in }
        var none = supported
        none.actions = []
        XCTAssertNil(dropped.refused(code: ConfirmCode.invalid, message: "wrong", capability: none))
    }

    func testNoPromptWhenTheServerCannotTakeAPassword() {
        let gate = ConfirmGate()
        XCTAssertNil(gate.start(ConfirmAction.agentDelete) { _ in })
        let unavailable = ConfirmCapability(version: 1, required: true, password: false, actions: supported.actions)
        XCTAssertNil(gate.refused(code: ConfirmCode.unavailable, message: "web", capability: unavailable))
    }

    func testATwoFactorRefusalAsksAgainWithTheCodeField() {
        let gate = ConfirmGate()
        gate.capability = supported
        _ = gate.start(ConfirmAction.apikeyCreate) { _ in }
        XCTAssertEqual(gate.refused(code: ConfirmCode.otpRequired, message: "code", capability: nil)?.otp, true)
    }
}

final class ConfirmRequestTests: XCTestCase {
    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ConfirmStubProtocol.self]
        let client = APIClient(baseURL: URL(string: "https://tm.example.com")!, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    override func setUp() {
        super.setUp()
        ConfirmStubProtocol.seen = []
        ConfirmStubProtocol.reply = (200, #"{"ok":true}"#)
    }

    private func body(_ index: Int) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: ConfirmStubProtocol.seen[index].body)) as? [String: Any] ?? [:]
    }

    func testDeleteSendsThePasswordInAJsonBodyOnlyWhenConfirming() async throws {
        _ = try await service().deleteAgent("a1", confirmation: nil)
        _ = try await service().deleteAgent("a1", confirmation: Confirmation(password: "pw", otp: "123456"))
        XCTAssertEqual(ConfirmStubProtocol.seen.map(\.method), ["DELETE", "DELETE"])
        XCTAssertEqual(ConfirmStubProtocol.seen[1].path, "/api/agents/a1")
        XCTAssertTrue(ConfirmStubProtocol.seen[0].body.isEmpty)
        XCTAssertEqual(body(1)["confirm_password"] as? String, "pw")
        XCTAssertEqual(body(1)["confirm_otp"] as? String, "123456")
    }

    func testRotateCreateAndNewKeyCarryThePassword() async throws {
        ConfirmStubProtocol.reply = (200, #"{"ok":true,"key":"k","agent":{"id":"a1","api_key_raw":"new"}}"#)
        _ = try await service().rotateAgentKey("a1", confirmation: Confirmation(password: "pw"))
        _ = try await service().createAgent(name: "edge", url: "http://edge:8090/", confirmation: Confirmation(password: "pw"))
        _ = try await service().generateApiKey(deviceName: "phone", confirmation: Confirmation(password: "pw"))
        XCTAssertEqual(ConfirmStubProtocol.seen.map(\.path), ["/api/agents/a1/rotate-key", "/api/agents", "/api/auth/apikey/generate"])
        for index in 0..<3 { XCTAssertEqual(body(index)["confirm_password"] as? String, "pw") }
        XCTAssertEqual(body(1)["url"] as? String, "http://edge:8090")
    }

    func testAConfirmationRefusalKeepsItsCodeTextAndCapability() async {
        ConfirmStubProtocol.reply = (403, #"{"ok":false,"code":"confirm_otp_required","error":"Enter your two-factor code to confirm this action.","confirm":{"version":1,"password":true,"otp":true,"actions":["agent_delete"]}}"#)
        do {
            _ = try await service().deleteAgent("a1", confirmation: Confirmation(password: "pw"))
            XCTFail("expected a refusal")
        } catch let APIError.confirm(code, message, capability) {
            XCTAssertEqual(code, ConfirmCode.otpRequired)
            XCTAssertEqual(message, "Enter your two-factor code to confirm this action.")
            XCTAssertEqual(capability?.otp, true)
        } catch {
            XCTFail("unexpected \(error)")
        }
    }

    func testOtherErrorsStillShowTheServersText() async {
        ConfirmStubProtocol.reply = (404, #"{"error":"Agent not found"}"#)
        do {
            _ = try await service().rotateAgentKey("a1", confirmation: nil)
            XCTFail("expected an error")
        } catch {
            XCTAssertEqual(error as? APIError, .http(status: 404, message: "Agent not found"))
        }
    }
}

final class RedirectStubProtocol: URLProtocol {
    nonisolated(unsafe) static var status = 307
    nonisolated(unsafe) static var seen: [(host: String, path: String, body: Data)] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        var body = request.httpBody ?? Data()
        if body.isEmpty, let stream = request.httpBodyStream {
            stream.open()
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let read = stream.read(&buffer, maxLength: buffer.count)
                if read <= 0 { break }
                body.append(buffer, count: read)
            }
            stream.close()
        }
        let url = request.url!
        Self.seen.append((url.host ?? "", url.path, body))
        if url.host == "tm.example.com" {
            let target = URL(string: "https://other.example.net\(url.path)")!
            let response = HTTPURLResponse(url: url, statusCode: Self.status, httpVersion: "HTTP/1.1",
                                           headerFields: ["Location": target.absoluteString])!
            var next = URLRequest(url: target)
            next.httpMethod = request.httpMethod
            next.httpBody = body
            next.allHTTPHeaderFields = request.allHTTPHeaderFields
            client?.urlProtocol(self, wasRedirectedTo: next, redirectResponse: response)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data())
            client?.urlProtocolDidFinishLoading(self)
            return
        }
        let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1",
                                       headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(#"{"ok":true,"key":"k","agent":{"id":"a1","api_key_raw":"new"}}"#.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class RedirectRefusalTests: XCTestCase {
    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [RedirectStubProtocol.self]
        let client = APIClient(baseURL: URL(string: "https://tm.example.com")!, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    override func setUp() {
        super.setUp()
        RedirectStubProtocol.seen = []
    }

    func testARedirectIsAnErrorAndThePasswordStaysOnTheServer() async {
        for status in [301, 302, 307, 308] {
            RedirectStubProtocol.seen = []
            RedirectStubProtocol.status = status
            do {
                _ = try await service().deleteAgent("a1", confirmation: Confirmation(password: "pw"))
                XCTFail("expected an error for \(status)")
            } catch let APIError.http(code, _) {
                XCTAssertEqual(code, status)
            } catch {
                XCTFail("unexpected \(error)")
            }
            XCTAssertEqual(RedirectStubProtocol.seen.map(\.host), ["tm.example.com"])
        }
    }

    func testARedirectedNewKeyIsNotTakenAsASuccess() async {
        RedirectStubProtocol.status = 308
        do {
            _ = try await service().generateApiKey(deviceName: "phone", confirmation: Confirmation(password: "pw"))
            XCTFail("expected an error")
        } catch {
            XCTAssertEqual(error as? APIError, .http(status: 308, message: nil))
        }
        XCTAssertFalse(RedirectStubProtocol.seen.contains { $0.host != "tm.example.com" })
    }
}

@MainActor
final class ConfirmReloadTests: XCTestCase {
    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ConfirmStubProtocol.self]
        let client = APIClient(baseURL: URL(string: "https://tm.example.com")!, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    override func setUp() {
        super.setUp()
        ConfirmStubProtocol.seen = []
    }

    func testTheCapabilityIsDroppedWhenALaterStatusHasNone() async throws {
        let gate = ConfirmGate()
        gate.capability = supported
        ConfirmStubProtocol.reply = (200, #"{"enabled":true,"count":0,"keys":[]}"#)
        try await gate.load(from: service())
        XCTAssertNil(gate.capability)
        XCTAssertNil(gate.start(ConfirmAction.agentDelete) { _ in })
    }

    func testTheCapabilityIsDroppedWhenTheStatusCannotBeRead() async {
        let gate = ConfirmGate()
        gate.capability = supported
        ConfirmStubProtocol.reply = (500, #"{"error":"down"}"#)
        do {
            try await gate.load(from: service())
            XCTFail("expected an error")
        } catch {}
        XCTAssertNil(gate.capability)
        XCTAssertNil(gate.start(ConfirmAction.apikeyCreate) { _ in })
    }

    func testANewCapabilityIsKept() async throws {
        let gate = ConfirmGate()
        ConfirmStubProtocol.reply = (200, #"{"enabled":true,"confirm":{"version":1,"password":true,"otp":false,"actions":["agent_delete"]}}"#)
        try await gate.load(from: service())
        XCTAssertNotNil(gate.start(ConfirmAction.agentDelete) { _ in })
    }
}
