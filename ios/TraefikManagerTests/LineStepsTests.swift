import XCTest
@testable import TraefikManager

final class LineStepsTests: XCTestCase {
    func testServerStepsAreUsedWhenValid() {
        XCTAssertEqual(LineSteps.clean([20000, 250, 5000, 1000]), [250, 1000, 5000, 20000])
        XCTAssertEqual(LineSteps.clean([]), LineSteps.fallback)
        XCTAssertEqual(LineSteps.clean([100, 100, 200, 300]), LineSteps.fallback)
        XCTAssertEqual(LineSteps.clean([0, 100, 200, 300]), LineSteps.fallback)
        XCTAssertEqual(LineSteps.clean([100, 200, 300, 60000]), LineSteps.fallback)
    }

    func testStartingCounts() {
        let steps = [100, 500, 5000, 20000]
        XCTAssertEqual(LineSteps(steps: steps, logLines: 500).logOrFirst, 500)
        XCTAssertEqual(LineSteps(steps: steps, logLines: 777).logOrFirst, 100)
        XCTAssertEqual(LineSteps(steps: steps, pqLines: 5000).pqOrLast, 5000)
        XCTAssertEqual(LineSteps(steps: steps).pqOrLast, 20000)
    }

    func testSavingOneCountSendsOnlyThatKey() throws {
        let data = try JSONEncoder().encode(LinePrefsRequest(uiPrefs: LinePrefs(pqLines: 1000)))
        XCTAssertEqual(String(decoding: data, as: UTF8.self), #"{"ui_prefs":{"pqLines":1000}}"#)
    }

    func testTheResponseCarriesStepsAndCounts() throws {
        let raw = #"{"ok":true,"ui_prefs":{"logLines":200,"pqLines":1000},"log_line_steps":[100,200,500,1000]}"#
        let response = try JSONDecoder().decode(UIPrefsResponse.self, from: Data(raw.utf8))
        XCTAssertEqual(response.logLineSteps, [100, 200, 500, 1000])
        XCTAssertEqual(response.uiPrefs.logLines, 200)
        XCTAssertEqual(response.uiPrefs.pqLines, 1000)
    }
}
