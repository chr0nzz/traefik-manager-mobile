import XCTest
@testable import TraefikManager

final class PlainHttpTests: XCTestCase {
    func testPlainHttpIsOnlyOpenedForLocalAndTailscaleAddresses() throws {
        let security = try XCTUnwrap(
            Bundle.main.object(forInfoDictionaryKey: "NSAppTransportSecurity") as? [String: Any]
        )
        XCTAssertEqual(security["NSAllowsLocalNetworking"] as? Bool, true)
        XCTAssertEqual(Set(security.keys), ["NSAllowsArbitraryLoads", "NSAllowsLocalNetworking", "NSExceptionDomains"])
        let domains = try XCTUnwrap(security["NSExceptionDomains"] as? [String: [String: Bool]])
        XCTAssertEqual(domains, [
            "100.64.0.0/10": ["NSExceptionAllowsInsecureHTTPLoads": true],
            "fd7a:115c:a1e0::/48": ["NSExceptionAllowsInsecureHTTPLoads": true],
            "ts.net": ["NSExceptionAllowsInsecureHTTPLoads": true, "NSIncludesSubdomains": true],
        ])
    }

    func testAPublicAddressIsRefusedBeforeAnythingIsSent() async {
        for address in ["http://192.0.2.1/", "http://100.63.255.255/", "http://100.128.0.0/", "http://[2001:db8::1]/"] {
            do {
                _ = try await URLSession(configuration: .ephemeral).data(from: URL(string: address)!)
                XCTFail(address)
            } catch {
                XCTAssertEqual((error as? URLError)?.code, .appTransportSecurityRequiresSecureConnection, address)
            }
        }
    }
}
