import XCTest
@testable import TraefikManager

@MainActor
final class PageMessageTests: OpenPageCase {
    private let no = "The server said no"
    private let service = #"{"name":"api@file","provider":"file","status":"enabled","loadBalancer":{"servers":[{"url":"http://10.0.0.1:80"}]}}"#

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        if !done() { throw NotReached(errorDescription: "\(what), shown: \(texts)") }
    }

    private func refuse() { Fake.answer = (409, #"{"ok":false,"error":"\#(no)","message":"\#(no)"}"#) }

    private func openRoute() async throws {
        Fake.rows = [.init(id: "a.yml::web", file: "a.yml")]
        try await show(.routes)
        try await open("10.0.0.1")
    }

    private func delete(_ title: String) async throws {
        try await choose(title)
        try await until("the question") { times("Delete") == 1 }
        try press("Delete")
    }

    func testARefusedSwitchSaysWhyOnThePage() async throws {
        try await openRoute()
        refuse()
        try press("Disable web")
        try await until("why not") { times(no) == 1 }
        XCTAssertGreaterThan(pages, 1)
    }

    func testARefusedDeleteSaysWhyOnThePage() async throws {
        try await openRoute()
        refuse()
        try await delete("Delete route")
        try await until("why not") { times(no) == 1 }
        XCTAssertGreaterThan(pages, 1)
    }

    func testADeletedRouteIsToldOnTheList() async throws {
        try await openRoute()
        Fake.onWrite = { Fake.rows = [.init(id: "a.yml::other", file: "a.yml", target: "10.0.0.2:80", name: "other")] }
        try await delete("Delete route")
        try await until("the message on the list") { shows("New route") && times("web deleted") == 1 }
    }

    func testAnAcceptedSwitchIsToldOnThePageOnce() async throws {
        try await openRoute()
        try press("Disable web")
        try await until("the request") { !Fake.writes.isEmpty }
        try await until("it worked") { times("web disabled") == 1 }
        try await until("the message goes") { times("web disabled") == 0 }
        back()
        try await until("the list") { pages == 1 }
        XCTAssertEqual(times("web disabled"), 0)
    }

    func testAMessageStillOpenWhenThePageClosesIsToldOnTheList() async throws {
        try await openRoute()
        try press("Disable web")
        try await until("the request") { !Fake.writes.isEmpty }
        try await until("it worked") { times("web disabled") == 1 }
        back()
        try await until("the message on the list") { shows("New route") && times("web disabled") == 1 }
    }

    private func leaveForAnotherPage(_ start: () async throws -> Void) async throws {
        let other = PlacedManagerProtocol.Row(id: "a.yml::other", file: "a.yml", target: "10.0.0.2:80", name: "other")
        Fake.rows = [.init(id: "a.yml::web", file: "a.yml"), other]
        try await show(.routes)
        try await open("10.0.0.1")
        Fake.writeDelay = 3
        try await start()
        try await until("the request") { !Fake.writes.isEmpty }
        back()
        try await until("the list") { shows("New route") }
        try await open("10.0.0.2")
    }

    private func toldOnlyOnTheList(_ words: String) async throws {
        for _ in 0 ..< 100 {
            XCTAssertEqual(times(words), 0, "on the page of another route")
            if times(words) > 0 { return }
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTAssertTrue(shows("Disable other"), "the other page is still open: \(texts)")
        back()
        try await until("the message on the list") { shows("New route") && times(words) == 1 }
    }

    func testALateRefusalIsNotToldOnAnotherPage() async throws {
        refuse()
        try await leaveForAnotherPage { try press("Disable web") }
        try await toldOnlyOnTheList(no)
    }

    func testALateDeleteIsNotToldOnAnotherPage() async throws {
        try await leaveForAnotherPage { try await delete("Delete route") }
        try await toldOnlyOnTheList("web deleted")
    }

    func testAMiddlewarePageTellsItsMessages() async throws {
        Fake.middlewares = [#"{"name":"allow","type":"http","configFile":"a.yml","yaml":"headers: {}"}"#]
        try await show(.middlewares)
        try await open("allow")
        try await choose("Copy YAML")
        try await until("copied") { times("Copied") == 1 }
        refuse()
        try await delete("Delete middleware")
        try await until("why not") { times(no) == 1 }
        XCTAssertGreaterThan(pages, 1)
    }

    func testAServicePageTellsItsMessages() async throws {
        Fake.services = [service]
        try await show(.services)
        try await open("api")
        try await choose("Copy backend URLs")
        try await until("copied") { times("Copied") == 1 }
        let before = pages
        refuse()
        try await delete("Delete service")
        try await until("why not") { times(no) == 1 }
        XCTAssertEqual(pages, before)
    }
}
