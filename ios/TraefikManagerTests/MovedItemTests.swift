import XCTest
@testable import TraefikManager

@MainActor
final class MovedItemTests: OpenPageCase {
    private let first = PlacedManagerProtocol.Row(id: "a.yml::web", file: "a.yml")
    private let other = PlacedManagerProtocol.Row(id: "a.yml::other", file: "a.yml", target: "10.0.0.2:80", name: "other")

    private func until(_ what: String, _ done: () -> Bool) async throws {
        for _ in 0 ..< 200 where !done() { try await Task.sleep(for: .milliseconds(50)) }
        if !done() { throw NotReached(errorDescription: "\(what), shown: \(texts)") }
    }

    private func service(_ name: String, _ provider: String = "file") -> String {
        #"{"name":"\#(name)@\#(provider)","provider":"\#(provider)","status":"enabled","loadBalancer":{"servers":[{"url":"http://10.0.0.1:80"}]}}"#
    }

    private func middleware(_ name: String, _ type: String = "http") -> String {
        #"{"name":"\#(name)","type":"\#(type)","configFile":"a.yml","yaml":"headers: {}"}"#
    }

    private func save(_ menu: String, _ now: String, _ text: String) async throws {
        try await choose(menu)
        try await until("the form") { canSave }
        try await Task.sleep(for: .milliseconds(700))
        try fill(now, text)
        try await Task.sleep(for: .milliseconds(300))
        try pressSave()
    }

    private func renameRoute(_ after: [PlacedManagerProtocol.Row]) async throws {
        Fake.rows = [first, other]
        Fake.typed = true
        Fake.placed = true
        try await show(.routes)
        try await open("10.0.0.1")
        Fake.onWrite = { Fake.rows = after }
        try await save("Edit route", "web", "shop")
    }

    func testARenamedRouteStaysOpenUnderItsNewName() async throws {
        try await renameRoute([other, .init(id: "a.yml::shop", file: "a.yml", name: "shop")])
        try await until("the page of the renamed route") { app.sheet == nil && pages == 2 && title == "shop" && shows("Actions") }
    }

    func testASavedRouteMissingFromTheListGoesBack() async throws {
        try await renameRoute([other])
        try await until("the list with the message") { app.sheet == nil && shows("New route") && !shows("Select a route") && times("shop saved") == 1 }
    }

    private func renameRaw(_ delay: Double) async throws {
        Fake.rows = [first, other]
        Fake.typed = true
        Fake.placed = true
        try await show(.routes)
        try await openRow("10.0.0.1")
        Fake.onWrite = {
            Fake.rows = [self.other, .init(id: "a.yml::shop", file: "a.yml", name: "shop")]
            Fake.healthDelay = delay
        }
        try await choose("Edit raw YAML")
        try await until("the editor") { canSave }
        try await Task.sleep(for: .milliseconds(700))
        try pressSave()
        try await until("the list with the message") { app.sheet == nil && shows("New route") && !shows("Select a route") && times("Saved") == 1 }
    }

    func testARawSaveThatRenamesTheRouteGoesBack() async throws { try await renameRaw(0) }

    func testARawSaveDoesNotWaitForTheHealthCheck() async throws { try await renameRaw(5) }

    func testARenamedMiddlewareStaysOpen() async throws {
        Fake.middlewares = [middleware("allow")]
        try await show(.middlewares)
        try await open("allow")
        Fake.onWrite = { Fake.middlewares = [self.middleware("deny"), self.middleware("deny", "tcp")] }
        try await save("Edit middleware", "allow", "deny")
        try await until("the renamed page") { app.sheet == nil && pages == 2 && title == "deny" && shows("Actions") }
    }

    func testASavedMiddlewareMissingFromTheListGoesBack() async throws {
        Fake.middlewares = [middleware("allow")]
        try await show(.middlewares)
        try await open("allow")
        Fake.onWrite = { Fake.middlewares = [self.middleware("other")] }
        try await save("Edit middleware", "allow", "deny")
        try await until("the list with the message") { app.sheet == nil && shows("Add middleware") && !shows("Select a middleware") && times("deny saved") == 1 }
    }

    private func renameService(_ after: String, beside: [String] = []) async throws {
        Fake.services = [service("api")]
        try await show(.services)
        try await open("api")
        Fake.onWrite = { Fake.services = [self.service(after)] + beside }
        try await save("Edit service", "api", "shop")
    }

    func testARenamedServiceStaysOpen() async throws {
        try await renameService("shop")
        try await until("the renamed page") { app.sheet == nil && pages == 3 && title == "shop" && shows("Actions") }
    }

    func testARenamedServiceTraefikDoesNotKnowYetGoesBack() async throws {
        try await renameService("api")
        try await until("the list with the message") { app.sheet == nil && shows("Add a service") && !shows("Select a service") && texts.contains { $0.hasPrefix("Service ") && $0.hasSuffix(" saved") } }
    }

    func testARenamedServiceNeverOpensOneOfAnotherProvider() async throws {
        try await renameService("api", beside: [service("shop", "docker")])
        try await until("the list with the message") { app.sheet == nil && shows("Add a service") && texts.contains { $0.hasPrefix("Service ") && $0.hasSuffix(" saved") } }
    }

    func testTheSavedRouteIsFoundOnlyWhenItIsCertain() async throws {
        let routes = try JSONDecoder().decode([Route].self, from: Data(#"""
        [{"id":"a.yml::web","name":"web","protocol":"http","enabled":true,"configFile":"a.yml","provider":"file"},
         {"id":"c.yml::web","name":"web","protocol":"http","enabled":true,"configFile":"c.yml","provider":"file"},
         {"id":"c.yml::web","name":"web","protocol":"tcp","enabled":true,"configFile":"c.yml","provider":"file"},
         {"id":"a.yml::two","name":"two","protocol":"http","enabled":true,"configFile":"a.yml","provider":"file"},
         {"id":"a.yml::two","name":"two","protocol":"http","enabled":true,"configFile":"a.yml","provider":"file"},
         {"id":"web@docker","name":"far","protocol":"http","enabled":true,"provider":"docker"}]
        """#.utf8))
        let before = routes[0].key
        func found(_ name: String, _ type: String, _ file: String) -> RouteKey? {
            SavedItem(name: name, type: type, configFile: file).route(in: routes, before: before)?.key
        }
        XCTAssertEqual(found("web", "http", "c.yml"), routes[1].key)
        XCTAssertEqual(found("web", "tcp", "c.yml"), routes[2].key)
        XCTAssertEqual(found("web", "http", "a.yml"), before)
        XCTAssertNil(found("two", "http", "a.yml"))
        XCTAssertNil(found("far", "http", ""))
        XCTAssertNil(found("web", "udp", "c.yml"))
    }
}
