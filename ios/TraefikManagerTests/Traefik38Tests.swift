import XCTest
@testable import TraefikManager

final class Traefik38Tests: XCTestCase {
    func testVersions() {
        for version in ["3.8.0", "v3.8.0-rc.1", "3.10.2", "4.0.0"] { XCTAssertTrue(Traefik38.traefik(version), version) }
        for version in ["3.7.20", "2.11.64", ""] { XCTAssertFalse(Traefik38.traefik(version), version) }
        XCTAssertFalse(Traefik38.traefik(nil))
        XCTAssertTrue(Traefik38.supported(traefik: "3.8.0", manager: "1.16.0"))
        XCTAssertFalse(Traefik38.supported(traefik: "3.8.0", manager: "1.15.9"))
        XCTAssertFalse(Traefik38.supported(traefik: "3.7.20", manager: "1.16.0"))
    }

    func testDetailTimeouts() {
        XCTAssertNil(Traefik38.timeouts(nil, nil))
        XCTAssertNil(Traefik38.timeouts("", " "))
        XCTAssertEqual(Traefik38.timeouts("30s", "0s")?.read, "30s")
        XCTAssertEqual(Traefik38.timeouts("30s", "0s")?.write, "0s")
        XCTAssertEqual(Traefik38.timeouts(nil, "60s")?.read, "-")
        XCTAssertEqual(Traefik38.timeouts("5s", "")?.write, "-")
    }

    func testRouteFields() throws {
        var form = RouteForm()
        form.name = "a"
        form.backends = [BackendServer(scheme: "http", host: "h", port: "80")]
        form.options38.routerRead = " 5s "
        form.options38.certNames = "a.b\nc.d"
        let sent = { RouteFormEncoder.fields(form, agentId: nil) }
        let value = { (key: String) in sent().first { $0.0 == key }?.1 }
        for key in ["routerReadTimeout", "routerWriteTimeout", "backendReadTimeout", "backendWriteTimeout", "peerCertSans"] {
            XCTAssertNil(value(key), key)
        }
        form.options38.routerShown = true
        form.options38.backendShown = true
        XCTAssertEqual(value("routerReadTimeout"), "5s")
        XCTAssertEqual(value("backendWriteTimeout"), "")
        XCTAssertEqual(value("peerCertSans"), "a.b\nc.d")

        let route = try JSONDecoder().decode(Route.self, from: Data(#"{"id":"a","name":"a","routerReadTimeout":"","peerCertSans":["a.b","c.d"]}"#.utf8))
        let old = Route38Form.from(route, supported: false)
        XCTAssertFalse(old.routerShown)
        XCTAssertTrue(old.backendShown)
        XCTAssertEqual(old.certNames, "a.b\nc.d")
        XCTAssertFalse(Route38Form.from(nil, supported: false).backendShown)
        XCTAssertTrue(Route38Form.from(nil, supported: true).routerShown)
    }

    func testDemoShowsTheOptions() async throws {
        let demo = DemoService()
        let supported = await demo.supports38()
        XCTAssertTrue(supported)
        let routes = try await demo.routes()
        let api = try XCTUnwrap(routes.apps.first { $0.name == "api" })
        let form = RouteFormParsing.form(from: api, knownDomains: [])
        XCTAssertFalse(form.usesSharedService)
        XCTAssertTrue(Route38Form.from(api, supported: false).routerShown)
        XCTAssertEqual(api.peerCertSans.count, 2)
        XCTAssertTrue(routes.middlewares.contains { MiddlewareTemplates.kind(of: $0.yaml) == "tap" })
        let services = try await demo.serviceEnvelope().http
        XCTAssertTrue(services.contains { $0.mirroring?.streamBody == true })
        XCTAssertTrue(services.contains { $0.name == "api-service@file" })
        let parsed = try await demo.staticConfig().parsed
        XCTAssertEqual(SystemForm.read(parsed).pluginRuntime, "v2")
        XCTAssertFalse(ResolverForm.read("letsencrypt", StaticEntries.resolvers(parsed).first?.entry).reuseKey)
    }

    func testStreamBody() throws {
        let decode = { (json: String) in try JSONDecoder().decode(TraefikService.self, from: Data(json.utf8)) }
        var draft = ServiceDraft.from(name: "m@file", service: try decode(#"{"name":"m@file","mirroring":{"service":"a"}}"#))
        XCTAssertNil(draft.payload(agentId: nil).streamBody)
        XCTAssertFalse(String(decoding: try JSONEncoder().encode(draft.payload(agentId: nil)), as: UTF8.self).contains("streamBody"))
        draft.streamBodyShown = true
        XCTAssertEqual(draft.payload(agentId: nil).streamBody, false)
        draft.type = "weighted"
        XCTAssertNil(draft.payload(agentId: nil).streamBody)
        let on = ServiceDraft.from(name: "m@file", service: try decode(#"{"name":"m@file","mirroring":{"service":"a","streamBody":true}}"#))
        XCTAssertEqual(on.payload(agentId: nil).streamBody, true)
    }

    func testStaticSections() {
        let off = ResolverForm.read("le", ["acme": .object(["reusePrivateKey": .bool(false)])])
        XCTAssertFalse(off.reuseKey)
        XCTAssertTrue(off.shows38(false))
        XCTAssertEqual(off.data(send38: true)["reuse_private_key"], .bool(false))
        let plain = ResolverForm.read("le", [:])
        XCTAssertTrue(plain.reuseKey)
        XCTAssertFalse(plain.shows38(false))
        XCTAssertNil(plain.data(send38: false)["reuse_private_key"])
        let system = SystemForm.read(["experimental": .object(["defaultRuntimeVersion": .string("v2")])])
        XCTAssertTrue(system.shows38(false))
        XCTAssertEqual(system.data(send38: true)["plugin_runtime"], .string("v2"))
        XCTAssertNil(SystemForm.read([:]).data(send38: false)["plugin_runtime"])
    }

    private func build(_ id: String, _ text: [String: String], _ toggles: [String: Bool]) -> String {
        let wizard = MiddlewareTemplates.byId(id)!
        return wizard.build(WizardValues(text: text, toggles: toggles, fields: wizard.fields))
    }

    func testWizards() {
        XCTAssertEqual(
            build("buffering", ["request": "1", "response": "2"], ["noRequest": true, "noResponse": true]),
            "buffering:\n  maxRequestBodyBytes: 1\n  maxResponseBodyBytes: 2\n  disableRequestBuffer: true\n  disableResponseBuffer: true"
        )
        XCTAssertEqual(
            build("tap", ["req.service": "audit", "req.path": "/r", "req.body": "4096", "res.service": "audit2", "res.timeout": "5s", "res.headers": "X-Request-Id\nX-B"],
                  ["req": true, "req.reject": true, "res": true]),
            "tap:\n  request:\n    service: \"audit\"\n    path: \"/r\"\n    recordBody: true\n    maxRecordBodySize: 4096\n    rejectOnRecordError: true"
                + "\n  response:\n    service: \"audit2\"\n    timeout: \"5s\"\n    requestHeaders:\n      - \"X-Request-Id\"\n      - \"X-B\""
        )
        XCTAssertNotNil(MiddlewareTemplates.problem("buffering", text: ["retry": "x"], toggles: ["noResponse": true]))
        XCTAssertNil(MiddlewareTemplates.problem("buffering", text: ["retry": "x"], toggles: [:]))
        XCTAssertNotNil(MiddlewareTemplates.problem("tap", text: [:], toggles: ["req": false]))
        XCTAssertNotNil(MiddlewareTemplates.problem("tap", text: [:], toggles: ["req": true]))
        XCTAssertNil(MiddlewareTemplates.problem("tap", text: ["req.service": "a"], toggles: ["req": true]))
        let tap = MiddlewareTemplates.byId("tap")!
        XCTAssertFalse(MiddlewareTemplates.offered(tap, traefik38: false))
        XCTAssertEqual(MiddlewareTemplates.visibleFields(tap, toggles: [:], traefik38: true).map(\.key), ["req", "res"])
        let buffering = MiddlewareTemplates.byId("buffering")!
        XCTAssertEqual(MiddlewareTemplates.visibleFields(buffering, toggles: [:], traefik38: false).count, 3)
        XCTAssertEqual(MiddlewareTemplates.visibleFields(buffering, toggles: [:], traefik38: true).count, 5)
    }
}
