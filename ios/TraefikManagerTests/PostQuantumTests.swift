import XCTest
@testable import TraefikManager

final class PostQuantumTests: XCTestCase {
    func testCurveListsAreClassifiedLikeTheWeb() {
        XCTAssertEqual(TransportTls.pqClass(""), .default)
        XCTAssertEqual(TransportTls.pqClass("X25519\nCurveP256"), .classic)
        XCTAssertEqual(TransportTls.pqClass("X25519MLKEM768\nX25519"), .preferred)
        XCTAssertEqual(TransportTls.pqClass("X25519MLKEM768\nSecP256r1MLKEM768"), .strict)
    }

    func testTheStrictPresetSetsTls13AndTheHybrids() {
        let strict = TransportTlsForm(minVersion: "VersionTLS12", maxVersion: "VersionTLS12", curves: "X25519").pqStrict()
        XCTAssertEqual(strict.minVersion, "VersionTLS13")
        XCTAssertEqual(strict.maxVersion, "")
        XCTAssertEqual(TransportTls.lines(strict.curves), TransportTls.pqHybrids)
        XCTAssertEqual(strict.pqClass, .strict)
        XCTAssertEqual(TransportTlsForm(maxVersion: "VersionTLS13").pqStrict().maxVersion, "VersionTLS13")
    }

    func testTheCompatiblePresetOnlyRemovesTheCurves() {
        let form = TransportTlsForm(minVersion: "VersionTLS13", cipherSuites: "TLS_AES_128_GCM_SHA256", curves: "X25519")
        var expected = form
        expected.curves = ""
        XCTAssertEqual(form.pqCompatible(), expected)
    }

    func testTheShareCountsOnlyTlsRequests() {
        let share = TransportTls.pqShare(["X25519MLKEM768", "X25519", "", "SecP384r1MLKEM1024"])
        XCTAssertEqual(share.tls, 3)
        XCTAssertEqual(share.pq, 2)
        XCTAssertEqual(share.classic, 1)
        XCTAssertEqual(share.percent, 67)
        XCTAssertNil(TransportTls.pqShare([]).percent)
    }

    func testTheLogWindowNamesRoutersWithClassicKeyExchanges() {
        func row(_ curve: String, _ router: String) -> LogEntry {
            var e = LogEntry(format: .json)
            e.status = 200
            e.router = router
            e.tlsCurve = curve
            e.tls = curve.isEmpty ? "" : "1.3"
            return e
        }
        let window = LogAnalytics.build([row("X25519MLKEM768", "a@file"), row("X25519", "b@file"), row("X25519", "b@file"), row("", "c@file")], fetched: 4, unparsed: 0)
        XCTAssertEqual(window.pq.tls, 3)
        XCTAssertEqual(window.pqClassicRouters, ["b@file"])
        XCTAssertEqual(window.pqTopCurve, "X25519")
    }

    func testTheKeyExchangeFilterIgnoresPlainHttp() {
        func entry(_ curve: String) -> LogEntry { var e = LogEntry(format: .json); e.tlsCurve = curve; return e }
        XCTAssertTrue(LogFacet.pq.hit("pq", entry("X25519MLKEM768")))
        XCTAssertFalse(LogFacet.pq.hit("pq", entry("X25519")))
        XCTAssertTrue(LogFacet.pq.hit("classic", entry("X25519")))
        XCTAssertFalse(LogFacet.pq.hit("classic", entry("")))
    }
}
