import SwiftUI
import XCTest
@testable import TraefikManager

private struct KeptProbe: View {
    @Kept("probe.query") var query = ""
    @Kept("probe.provider") var provider: String? = nil
    let write: Bool

    var body: some View {
        Text(query + (provider ?? "-"))
            .onAppear {
                if write {
                    query = "web"
                    provider = "docker"
                }
            }
    }
}

@MainActor
final class KeptTests: XCTestCase {
    private func show(_ view: some View, app: AppModel) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 480))
        window.rootViewController = UIHostingController(rootView: view.environment(app))
        window.makeKeyAndVisible()
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(0.3))
        window.isHidden = true
    }

    func testValuesOutliveTheViewThatSetThem() {
        let app = AppModel()
        show(KeptProbe(write: true), app: app)
        XCTAssertEqual(app.kept["probe.query"] as? String, "web")
        XCTAssertEqual(app.kept["probe.provider"] as? String?, "docker")

        let second = AppModel()
        second.kept = app.kept
        show(KeptProbe(write: false), app: second)
        XCTAssertEqual(second.kept["probe.query"] as? String, "web")
    }

    func testAServerChangeClearsKeptValues() async {
        let app = AppModel()
        app.kept["routes.query"] = "web"
        await app.disconnect()
        XCTAssertTrue(app.kept.isEmpty)
    }
}
