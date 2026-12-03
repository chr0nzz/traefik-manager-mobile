import XCTest
@testable import TraefikManager

final class LayoutWidthTests: XCTestCase {
    func testWideLayoutsFollowTheWidthBesideTheSidebar() {
        XCTAssertFalse(isWideContent(393))
        XCTAssertFalse(isWideContent(554))
        XCTAssertFalse(isWideContent(599))
        XCTAssertTrue(isWideContent(600))
        XCTAssertTrue(isWideContent(834))
    }

    func testCardColumnsFollowTheListWidth() {
        XCTAssertEqual(cardColumnCount(for: 393), 1)
        XCTAssertEqual(cardColumnCount(for: 620), 2)
        XCTAssertGreaterThanOrEqual(cardColumnCount(for: 1100), 3)
    }
}
