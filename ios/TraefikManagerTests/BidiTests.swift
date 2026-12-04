import SwiftUI
import XCTest
@testable import TraefikManager

final class BidiTests: XCTestCase {
    func testPortsAndCountsStayLeftToRight() {
        XCTAssertEqual(Bidi.ltr(":443"), "\u{2066}:443\u{2069}")
        XCTAssertEqual(Bidi.ltr("+2"), "\u{2066}+2\u{2069}")
    }

    func testValuesFollowTheirOwnTextOrLeftToRight() {
        XCTAssertEqual(Bidi.contentOrLtr("*.example.com"), "\u{2068}*.example.com\u{2069}")
    }

    func testListsReadRightToLeftOnlyInRightToLeftLayouts() {
        let facts = "asDefault · TLS via le"
        XCTAssertEqual(Bidi.list(facts, direction: .leftToRight), facts)
        XCTAssertEqual(Bidi.list(facts, direction: .rightToLeft), "\u{2067}asDefault\u{2069} \u{2022} \u{2067}TLS via le\u{2069}")
        XCTAssertEqual(Bidi.list("single", direction: .rightToLeft), "\u{2067}single\u{2069}")
    }
}
