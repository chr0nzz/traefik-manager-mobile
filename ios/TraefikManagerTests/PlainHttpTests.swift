import XCTest
@testable import TraefikManager

final class PlainHttpTests: XCTestCase {
    func testPlainHttpWorksForEveryAddressIncludingTailscale() throws {
        let security = try XCTUnwrap(
            Bundle.main.object(forInfoDictionaryKey: "NSAppTransportSecurity") as? [String: Any]
        )
        XCTAssertEqual(security["NSAllowsArbitraryLoads"] as? Bool, true)
        let overrides = [
            "NSAllowsLocalNetworking",
            "NSAllowsArbitraryLoadsInWebContent",
            "NSAllowsArbitraryLoadsForMedia",
        ].filter { security[$0] != nil }
        XCTAssertEqual(overrides, [])
    }
}
