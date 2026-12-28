import XCTest
@testable import TraefikManager

final class MiddlewareWizardTests: XCTestCase {
    private func build(_ id: String, text: [String: String] = [:], toggles: [String: Bool] = [:]) -> String {
        let wizard = MiddlewareTemplates.byId(id)!
        var values = wizard.defaultValues
        values.text.merge(text) { $1 }
        values.toggles.merge(toggles) { $1 }
        return wizard.build(values)
    }

    func testThirtyWizards() {
        XCTAssertEqual(MiddlewareTemplates.all.count, 31)
        XCTAssertEqual(Set(MiddlewareTemplates.all.map(\.id)).count, 31)
    }

    func testBasicAuthQuotesUsersAndRealm() {
        let yaml = build("basicAuth", text: ["users": "a:hash\nb:hash2", "realm": "Home \"lab\""])
        XCTAssertEqual(yaml, "basicAuth:\n  users:\n    - \"a:hash\"\n    - \"b:hash2\"\n  realm: \"Home \\\"lab\\\"\"")
    }

    func testForwardAuthAuthentikDefaults() {
        let yaml = build("forwardAuthAuthentik")
        XCTAssertTrue(yaml.contains("address: \"http://authentik-server:9000/outpost.goauthentik.io/auth/traefik\""))
        XCTAssertTrue(yaml.contains("trustForwardHeader: true"))
        XCTAssertTrue(yaml.contains("- \"X-authentik-uid\""))
        XCTAssertTrue(yaml.hasSuffix("maxResponseBodySize: 4096"))
    }

    func testIPAllowListDepthStrategy() {
        let yaml = build("ipAllowList", text: ["cidrs": "10.0.0.0/8", "strategy": "depth", "depth": "2"])
        XCTAssertEqual(yaml, "ipAllowList:\n  sourceRange:\n    - \"10.0.0.0/8\"\n  ipStrategy:\n    depth: 2")
    }

    func testEncodedCharactersEmpty() {
        XCTAssertEqual(build("encodedCharacters"), "encodedCharacters: {}")
    }

    func testGatekeeperAddressAndAuthorization() {
        let yaml = build("forwardAuthGatekeeper", text: ["url": "https://auth.example.com/", "rule": "admin"], toggles: ["authorization": true])
        XCTAssertTrue(yaml.contains("address: \"https://auth.example.com/auth/verify?rule=admin\""))
        XCTAssertTrue(yaml.contains("- \"Authorization\""))
    }

    func testKindOf() {
        XCTAssertEqual(MiddlewareTemplates.kind(of: "# note\nrateLimit:\n  average: 1"), "rateLimit")
        XCTAssertEqual(MiddlewareTemplates.kind(of: ""), "middleware")
    }
}

final class MiddlewareUsageTests: XCTestCase {
    private func middleware(_ name: String, _ yaml: String) throws -> MiddlewareDef {
        let data = try JSONSerialization.data(withJSONObject: ["name": name, "yaml": yaml])
        return try JSONDecoder().decode(MiddlewareDef.self, from: data)
    }

    func testChainMembersInheritOwnerUsage() throws {
        var route = Route(id: "r", name: "r")
        route.middlewares = .array([.string("secure@file")])
        let counts = MiddlewareUsage.counts(routes: [route], middlewares: [
            try middleware("secure", "chain:\n  middlewares:\n    - headers\n    - limit"),
            try middleware("headers", "headers: {}"),
            try middleware("limit", "rateLimit: {}"),
            try middleware("lonely", "compress: {}"),
        ])
        XCTAssertEqual(counts, ["http:secure": 1, "http:headers": 1, "http:limit": 1, "http:lonely": 0])
    }

    func testFormFields() {
        let form = MiddlewareForm(name: " auth ", protocol: .tcp, yaml: "ipAllowList: {}\n", configFile: "a.yml")
        let fields = Dictionary(form.fields(agentId: "edge").map { ($0.0, $0.1) }, uniquingKeysWith: { a, _ in a })
        XCTAssertEqual(fields["middlewareName"], "auth")
        XCTAssertEqual(fields["mwProtocol"], "tcp")
        XCTAssertEqual(fields["middlewareContent"], "ipAllowList: {}")
        XCTAssertEqual(fields["agent_id"], "edge")
    }
}

final class MiddlewareExternalUsageTests: XCTestCase {
    private let envelope = ProtoEnvelope(
        http: [
            TraefikObject("auth@file", "file", "enabled", usedBy: ["api@file", "web@docker", "dash@kubernetescrd"]),
            TraefikObject("auth@docker", "docker", "enabled", usedBy: ["other@docker"]),
            TraefikObject("unused@file", "file", "enabled", usedBy: ["api@file"]),
        ],
        tcp: [TraefikObject("ipallow@file", "file", "enabled", usedBy: ["db@docker"])]
    )

    private func middlewares(_ json: String) throws -> [MiddlewareDef] {
        try JSONDecoder().decode([MiddlewareDef].self, from: Data(json.utf8))
    }

    func testLiveUsersKeepOnlyRoutersFromOtherProviders() {
        XCTAssertEqual(MiddlewareUsage.liveUsers(envelope), [
            "http:auth": ["web@docker", "dash@kubernetescrd"],
            "tcp:ipallow": ["db@docker"],
        ])
    }

    func testExternalUsersMatchProtocolAndSkipKnownRoutes() throws {
        let external = MiddlewareUsage.externalUsers(
            live: MiddlewareUsage.liveUsers(envelope),
            routes: [Route(id: "web@docker", name: "web")],
            middlewares: try middlewares(#"[{"name":"auth","type":"http"},{"name":"ipallow","type":"http"},{"name":"unused","type":"http"}]"#)
        )
        XCTAssertEqual(external, ["http:auth": ["dash@kubernetescrd"]])
    }

    func testBlockedTextNamesRoutersFromOtherProviders() {
        let text = MiddlewareDetailView.blockedText("auth is still used by api, web@docker", routers: ["api", "web@docker"], external: ["web@docker"])
        XCTAssertTrue(text.contains("1 route in your config files"))
        XCTAssertTrue(text.contains("cannot edit web@docker"))
    }
}
