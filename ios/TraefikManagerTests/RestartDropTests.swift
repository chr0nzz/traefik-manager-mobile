import XCTest
@testable import TraefikManager

final class RestartStubProtocol: URLProtocol {
    nonisolated(unsafe) static var reply: (status: Int, body: String, type: String)?
    nonisolated(unsafe) static var failure: URLError.Code?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        if let code = Self.failure {
            client?.urlProtocol(self, didFailWithError: URLError(code))
            return
        }
        let reply = Self.reply ?? (200, #"{"ok":true}"#, "application/json")
        let response = HTTPURLResponse(url: request.url!, statusCode: reply.status, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": reply.type])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(reply.body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

final class RestartDropTests: XCTestCase {
    private func service() -> LiveService {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [RestartStubProtocol.self]
        let client = APIClient(baseURL: URL(string: "https://tm.example.com")!, apiKey: "k", agentId: nil,
                               languageTag: { nil }, session: URLSession(configuration: configuration))
        return LiveService(client: client)
    }

    override func tearDown() {
        RestartStubProtocol.reply = nil
        RestartStubProtocol.failure = nil
        super.tearDown()
    }

    private func restartError() async -> Error? {
        do {
            try await service().restartTraefik()
            return nil
        } catch {
            return error
        }
    }

    func testTheManagersOwn502IsShown() async {
        RestartStubProtocol.reply = (502, #"{"error":"Cannot reach agent (connection refused)"}"#, "application/json")
        let error = await restartError()
        XCTAssertEqual(error?.localizedDescription, "Cannot reach agent (connection refused)")
    }

    func testTheManagersOwn504IsShown() async {
        RestartStubProtocol.reply = (504, #"{"error":"Agent timed out"}"#, "application/json")
        let error = await restartError()
        XCTAssertEqual(error?.localizedDescription, "Agent timed out")
    }

    func testAProxy502WithoutAManagerErrorIsTheExpectedRestart() async {
        RestartStubProtocol.reply = (502, "Bad Gateway", "text/plain")
        let error = await restartError()
        XCTAssertNil(error)
    }

    func testADroppedConnectionIsTheExpectedRestart() async {
        RestartStubProtocol.failure = .networkConnectionLost
        let error = await restartError()
        XCTAssertNil(error)
    }

    func testAServerThatCannotBeReachedIsAnError() async {
        RestartStubProtocol.failure = .cannotConnectToHost
        let error = await restartError()
        XCTAssertEqual(error as? APIError, .unreachable(URLError(.cannotConnectToHost).localizedDescription))
    }

    func testOnlyAPlain502Or504OrADropCountsAsTheRestart() {
        XCTAssertTrue(APIError.http(status: 502, message: nil).lostDuringRestart)
        XCTAssertTrue(APIError.http(status: 504, message: nil).lostDuringRestart)
        XCTAssertTrue(APIError.connectionLost("lost").lostDuringRestart)
        XCTAssertFalse(APIError.http(status: 502, message: "Cannot reach agent").lostDuringRestart)
        XCTAssertFalse(APIError.http(status: 500, message: nil).lostDuringRestart)
        XCTAssertFalse(APIError.unreachable("refused").lostDuringRestart)
    }
}
