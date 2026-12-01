import XCTest
@testable import TraefikManager

final class SettingsTests: XCTestCase {
    func testApiOriginIgnoresDefaultPortsAndTrailingSlash() {
        XCTAssertTrue(ApiOrigin.same("http://traefik:8080/", "HTTP://Traefik:8080"))
        XCTAssertTrue(ApiOrigin.same("https://a.example.com", "https://a.example.com:443/"))
        XCTAssertTrue(ApiOrigin.same("http://user:pw@[::1]:80/api", "http://[::1]/api?x=1"))
        XCTAssertFalse(ApiOrigin.same("http://traefik:8080", "http://traefik:8081"))
        XCTAssertFalse(ApiOrigin.same("http://traefik", "https://traefik"))
        XCTAssertFalse(ApiOrigin.same("traefik:8080", "traefik:8080"))
    }

    func testAgentURLNormalisation() {
        XCTAssertEqual(AgentURL.normalized("  http://edge:8090//  "), "http://edge:8090")
        XCTAssertFalse(AgentURL.changed(" http://edge:8090/ ", from: "http://edge:8090"))
        XCTAssertFalse(AgentURL.changed("http://edge:8090", from: "http://edge:8090/"))
        XCTAssertTrue(AgentURL.changed("http://edge:9000", from: "http://edge:8090"))
        XCTAssertTrue(AgentURL.changed("https://edge:8090", from: "http://edge:8090"))
        XCTAssertTrue(AgentURL.changed("http://edge:8090/tm", from: "http://edge:8090"))
    }

    func testAgentChangesSendTheCurrentKeyOnlyWithANewURL() {
        let original = ["name": "Edge", "url": "http://edge:8090"]
        let keys = ["name", "url"]
        XCTAssertEqual(
            AgentEdit.textChanges(form: ["name": "Edge", "url": "http://edge:9000", "current_api_key": " k "], original: original, keys: keys),
            ["url": .string("http://edge:9000"), "current_api_key": .string("k")]
        )
        XCTAssertEqual(
            AgentEdit.textChanges(form: ["name": "Edge", "url": "http://edge:8090/", "current_api_key": "k"], original: original, keys: keys),
            ["url": .string("http://edge:8090/")]
        )
        XCTAssertEqual(
            AgentEdit.textChanges(form: ["name": "Core", "url": "http://edge:8090", "current_api_key": "k"], original: original, keys: keys),
            ["name": .string("Core")]
        )
    }

    func testForbiddenAgentUpdateShowsTheServerMessage() {
        let body = Data(#"{"ok":false,"code":"agent_key_invalid","error":"That key is not right"}"#.utf8)
        let error = APIError.http(status: 403, message: APIClient.errorMessage(in: body))
        XCTAssertEqual(error.localizedDescription, "That key is not right")
    }

    func testDemoAgentUpdateNeedsTheCurrentKeyForANewURL() async throws {
        let demo = DemoService()
        do {
            _ = try await demo.updateAgent("demo-agent-1", changes: ["url": .string("http://other:8090")])
            XCTFail("expected a refusal")
        } catch let APIError.http(status, _) {
            XCTAssertEqual(status, 403)
        }
        let accepted = try await demo.updateAgent("demo-agent-1", changes: ["url": .string("http://other:8090"), "current_api_key": .string("k")])
        XCTAssertTrue(accepted.worked)
        let renamed = try await demo.updateAgent("demo-agent-1", changes: ["name": .string("edge")])
        XCTAssertTrue(renamed.worked)
        let slash = try await demo.updateAgent("demo-agent-1", changes: ["url": .string("https://agent-fra.example.com:8090/")])
        XCTAssertTrue(slash.worked)
    }

    func testComposeIncludesOnlyConfiguredOptions() {
        let agent = AgentConfig(raw: [
            "config_path": .string("/srv/dynamic"),
            "restart_method": .string("poison-pill"),
            "signal_file_path": .string("/signals/restart"),
            "traefik_container": .string("traefik"),
            "acme_json_path": .string("/letsencrypt/acme.json"),
            "tma_port": .string("9000"),
            "backup_keep_count": .string("0"),
        ])
        let env = AgentCompose.envLines(agent, apiKey: nil)
        XCTAssertEqual(env.first, "TMA_API_KEY=<your-api-key>")
        XCTAssertTrue(env.contains("CONFIG_PATH=/srv/dynamic"))
        XCTAssertTrue(env.contains("TMA_PORT=9000"))
        XCTAssertTrue(env.contains("SIGNAL_FILE_PATH=/signals/restart"))
        XCTAssertFalse(env.contains { $0.hasPrefix("DOCKER_HOST") })
        XCTAssertFalse(env.contains { $0.hasPrefix("BACKUP_KEEP_COUNT") })
        let volumes = AgentCompose.volumeLines(agent)
        XCTAssertEqual(volumes.first, "/srv/dynamic:/srv/dynamic")
        XCTAssertTrue(volumes.contains("tma_backups:/app/backups"))
        XCTAssertTrue(volumes.contains("/letsencrypt/acme.json:/letsencrypt/acme.json:ro"))
        XCTAssertTrue(volumes.contains("traefik-signals:/signals"))
        let compose = AgentCompose.compose(agent, apiKey: "k")
        XCTAssertTrue(compose.contains("\"9000:9000\""))
        XCTAssertTrue(compose.hasSuffix("volumes:\n  tma_backups:\n  traefik-signals:"))
    }

    func testChannelPayloadDropsUnusedFieldsAndSummarises() throws {
        var channel = NotificationChannel()
        channel.name = "  Phone "
        channel.kind = "telegram"
        channel.url = "https://leftover"
        channel.token = " bot "
        channel.username = "u"
        XCTAssertEqual(channel.missingFields, [String(localized: "Chat ID")])
        let payload = channel.payload
        XCTAssertEqual(payload.name, "Phone")
        XCTAssertEqual(payload.url, "")
        XCTAssertEqual(payload.token, "bot")
        XCTAssertEqual(payload.username, "")
        let json = try JSONSerialization.jsonObject(with: JSONEncoder().encode(payload)) as? [String: Any]
        XCTAssertNil(json?["id"])
        XCTAssertEqual(json?["min_severity"] as? String, "info")

        channel.categories = ["certs", "crowdsec"]
        channel.minSeverity = "warning"
        channel.digest = "daily"
        channel.quietHours = "23:00-07:00"
        channel.breakThrough = true
        XCTAssertEqual(channel.summary.components(separatedBy: " · ").count, 4)
        XCTAssertTrue(channel.summary.hasPrefix("Certificates, CrowdSec"))
    }

    @MainActor
    func testUnreadUsesServerMarkerWhenPresent() async {
        let store = NotificationsStore()
        store.reset(for: "test-\(UUID().uuidString)")
        await store.refresh(DemoService())
        XCTAssertEqual(store.items?.count, 4)
        XCTAssertEqual(store.readUntil, 2)
        XCTAssertEqual(store.unread, 2)
        await store.markRead(DemoService())
        XCTAssertEqual(store.unread, 0)
    }

    func testNotificationSinceAndDecoding() throws {
        let item = try JSONDecoder().decode(TmNotification.self, from: Data(#"{"ts":"2026-08-11 21:58:12","type":"ERROR","msg":"x","id":"7","at":0}"#.utf8))
        XCTAssertEqual(item.id, 7)
        XCTAssertEqual(item.severity, .error)
        XCTAssertNil(item.since())
        let recent = TmNotification(ts: "", type: "info", msg: "y", category: "", id: 1, at: Int64(Date().timeIntervalSince1970) - 125)
        XCTAssertEqual(recent.since(), String(localized: "2 min ago"))
    }
}

final class BackgroundAndWidgetTests: XCTestCase {
    func testFreshAlertsRespectMarkerAndSeverity() {
        let items = [
            TmNotification(ts: "", type: "error", msg: "a", category: "", id: 9, at: 0),
            TmNotification(ts: "", type: "info", msg: "b", category: "", id: 8, at: 0),
            TmNotification(ts: "", type: "warning", msg: "c", category: "", id: 5, at: 0),
            TmNotification(ts: "x", type: "warning", msg: "d", category: "", id: 0, at: 200),
            TmNotification(ts: "y", type: "error", msg: "e", category: "", id: 0, at: 50),
        ]
        XCTAssertEqual(NotificationAlerts.fresh(items, seenId: 6, seenAt: 100, minSeverity: "info").map(\.msg), ["a", "b", "d"])
        XCTAssertEqual(NotificationAlerts.fresh(items, seenId: 6, seenAt: 100, minSeverity: "warning").map(\.msg), ["a", "d"])
        XCTAssertEqual(NotificationAlerts.fresh(items, seenId: 6, seenAt: 100, minSeverity: "error").map(\.msg), ["a"])
    }

    func testDemoSnapshotHasEveryCardForTheHost() async {
        let connection = Connection(baseURL: ConnectionStore.demoBaseURL, apiKey: nil, demo: true)
        let snapshot = await WidgetPublisher.build(host: DemoService(), connection: connection)
        XCTAssertEqual(snapshot.servers.first?.id, "")
        for kind in WidgetCardKind.allCases {
            XCTAssertNotNil(snapshot.card(kind, server: ""), kind.rawValue)
        }
        XCTAssertEqual(snapshot.card(.certs, server: "")?.hero, "4")
        XCTAssertFalse(snapshot.launcher.isEmpty)
        let data = try? JSONEncoder().encode(snapshot)
        XCTAssertNotNil(data.flatMap { try? JSONDecoder().decode(WidgetSnapshot.self, from: $0) })
    }
}

final class BugFixTests: XCTestCase {
    func testDefaultEntryPointPrefersAsDefaultThenPort443ThenSecureName() {
        let web = Entrypoint(name: "web", address: ":80")
        let secure = Entrypoint(name: "https", address: ":8443")
        let tls443 = Entrypoint(name: "edge", address: ":443")
        let marked = Entrypoint(name: "public", address: ":8080", asDefault: true)
        let udp = Entrypoint(name: "dns", address: ":53/udp")
        XCTAssertEqual(RouteFormModel.defaultEntryPoint([web, secure, tls443, marked, udp]), "public")
        XCTAssertEqual(RouteFormModel.defaultEntryPoint([web, secure, tls443, udp]), "edge")
        XCTAssertEqual(RouteFormModel.defaultEntryPoint([web, secure, udp]), "https")
        XCTAssertEqual(RouteFormModel.defaultEntryPoint([udp, web]), "web")
        XCTAssertNil(RouteFormModel.defaultEntryPoint([]))
    }

    func testPluginUsersIncludeRuntimeMiddlewares() throws {
        let runtime = try JSONDecoder().decode([TraefikObject].self, from: Data(#"""
        [{"name":"bouncer@docker","provider":"docker","type":"plugin","plugin":{"crowdsec":{"enabled":true}}},
         {"name":"headers@file","provider":"file","type":"headers"}]
        """#.utf8))
        XCTAssertEqual(PluginUsage.userNames("crowdsec", config: [], runtime: runtime), ["bouncer@docker"])
        XCTAssertEqual(PluginUsage.userNames("other", config: [], runtime: runtime), [])
    }
}
