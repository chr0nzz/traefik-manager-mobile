package dev.chr0nzz.traefikmanager.data.api

import dev.chr0nzz.traefikmanager.data.model.MirrorChild
import dev.chr0nzz.traefikmanager.data.model.Confirmation
import dev.chr0nzz.traefikmanager.data.model.MirroringService
import dev.chr0nzz.traefikmanager.data.model.Agent
import dev.chr0nzz.traefikmanager.data.model.AgentHealth
import dev.chr0nzz.traefikmanager.data.model.AgentConfig
import dev.chr0nzz.traefikmanager.data.model.AgentMutationResponse
import dev.chr0nzz.traefikmanager.data.model.AgentConfigsResponse
import dev.chr0nzz.traefikmanager.data.model.AgentUrl
import dev.chr0nzz.traefikmanager.data.model.AgentsResponse
import dev.chr0nzz.traefikmanager.data.model.CreateAgentRequest
import dev.chr0nzz.traefikmanager.data.model.ApiKeyEntry
import dev.chr0nzz.traefikmanager.data.model.ApiKeyStatus
import dev.chr0nzz.traefikmanager.data.model.AuthActionResponse
import dev.chr0nzz.traefikmanager.data.model.MarkReadRequest
import dev.chr0nzz.traefikmanager.data.model.NotificationState
import dev.chr0nzz.traefikmanager.data.model.AgentStaticStatus
import dev.chr0nzz.traefikmanager.data.model.ServiceOwnershipRequest
import dev.chr0nzz.traefikmanager.data.model.ServiceOwnershipResponse
import dev.chr0nzz.traefikmanager.data.model.ServicePayload
import dev.chr0nzz.traefikmanager.data.model.ServiceSaveResponse
import dev.chr0nzz.traefikmanager.data.model.RouteHealth
import dev.chr0nzz.traefikmanager.data.model.RouteHealthSaveResponse
import dev.chr0nzz.traefikmanager.data.model.RouteHealthSettings
import dev.chr0nzz.traefikmanager.data.model.RouteHealthSnapshot
import dev.chr0nzz.traefikmanager.data.model.RouteServerTally
import dev.chr0nzz.traefikmanager.data.model.PluginCatalog
import dev.chr0nzz.traefikmanager.data.model.PluginInstallRequest
import dev.chr0nzz.traefikmanager.data.model.PluginInstallResponse
import dev.chr0nzz.traefikmanager.data.model.StaticAvailable
import dev.chr0nzz.traefikmanager.data.model.StaticSaveRequest
import dev.chr0nzz.traefikmanager.data.model.StaticSectionRequest
import dev.chr0nzz.traefikmanager.data.model.StaticSectionResponse
import dev.chr0nzz.traefikmanager.data.model.ChannelListResponse
import dev.chr0nzz.traefikmanager.data.model.ChannelPayload
import dev.chr0nzz.traefikmanager.data.model.ChannelSaveResponse
import dev.chr0nzz.traefikmanager.data.model.ChannelTestResult
import dev.chr0nzz.traefikmanager.data.model.NotificationChannel
import dev.chr0nzz.traefikmanager.data.model.ChangePasswordRequest
import dev.chr0nzz.traefikmanager.data.model.GenerateKeyRequest
import dev.chr0nzz.traefikmanager.data.model.GenerateKeyResponse
import dev.chr0nzz.traefikmanager.data.model.OtpStatus
import dev.chr0nzz.traefikmanager.data.model.RevokeKeyRequest
import dev.chr0nzz.traefikmanager.data.model.ConfigError
import dev.chr0nzz.traefikmanager.data.model.ConfigFile
import dev.chr0nzz.traefikmanager.data.model.ConfigsResponse
import dev.chr0nzz.traefikmanager.data.model.TlsOptionProfile
import okhttp3.RequestBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import dev.chr0nzz.traefikmanager.data.model.Entrypoint
import dev.chr0nzz.traefikmanager.data.model.EntrypointHttp
import dev.chr0nzz.traefikmanager.data.model.EntrypointTls
import dev.chr0nzz.traefikmanager.data.model.ManagerVersion
import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.model.DigestRequest
import dev.chr0nzz.traefikmanager.data.model.HtpasswdRequest
import dev.chr0nzz.traefikmanager.data.model.HtpasswdResponse
import dev.chr0nzz.traefikmanager.data.model.MiddlewareTemplate
import dev.chr0nzz.traefikmanager.data.model.MiddlewareTemplatesResponse
import dev.chr0nzz.traefikmanager.data.model.OkResponse
import dev.chr0nzz.traefikmanager.data.model.TemplateBody
import dev.chr0nzz.traefikmanager.data.model.PingResult
import dev.chr0nzz.traefikmanager.data.model.RawRoute
import dev.chr0nzz.traefikmanager.data.model.RawRouteSave
import dev.chr0nzz.traefikmanager.data.model.Overview
import dev.chr0nzz.traefikmanager.data.model.OverviewCounts
import dev.chr0nzz.traefikmanager.data.model.OverviewSection
import dev.chr0nzz.traefikmanager.data.model.CertDeleteRequest
import dev.chr0nzz.traefikmanager.data.model.CertDeleteResponse
import dev.chr0nzz.traefikmanager.data.model.CertEntry
import dev.chr0nzz.traefikmanager.data.model.CertManageState
import dev.chr0nzz.traefikmanager.data.model.CertUsage
import dev.chr0nzz.traefikmanager.data.model.AddDecisionRequest
import dev.chr0nzz.traefikmanager.data.model.CertsResponse
import dev.chr0nzz.traefikmanager.data.model.ClientIpDiagnostic
import dev.chr0nzz.traefikmanager.data.model.CsAlert
import dev.chr0nzz.traefikmanager.data.model.CsAlertsSummary
import dev.chr0nzz.traefikmanager.data.model.CsDecision
import dev.chr0nzz.traefikmanager.data.model.CsDecisionPage
import dev.chr0nzz.traefikmanager.data.model.CsDecisionsSummary
import dev.chr0nzz.traefikmanager.data.model.CsSummary
import dev.chr0nzz.traefikmanager.data.model.CsMetaEntry
import dev.chr0nzz.traefikmanager.data.model.CsSource
import retrofit2.Response
import dev.chr0nzz.traefikmanager.data.model.GeoLookupRequest
import dev.chr0nzz.traefikmanager.data.model.GeoLookupResponse
import dev.chr0nzz.traefikmanager.data.model.GeoStatus
import dev.chr0nzz.traefikmanager.data.model.LogsResponse
import dev.chr0nzz.traefikmanager.data.model.PluginEntry
import dev.chr0nzz.traefikmanager.data.model.PluginsResponse
import dev.chr0nzz.traefikmanager.data.model.ProtoEnvelope
import dev.chr0nzz.traefikmanager.data.model.ServiceEnvelope
import dev.chr0nzz.traefikmanager.data.model.ServiceLoadBalancer
import dev.chr0nzz.traefikmanager.data.model.ServiceServer
import dev.chr0nzz.traefikmanager.data.model.TraefikService
import dev.chr0nzz.traefikmanager.data.model.WeightedChild
import dev.chr0nzz.traefikmanager.data.model.WeightedService
import kotlinx.serialization.json.JsonObject
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.RoutesResponse
import dev.chr0nzz.traefikmanager.data.model.CertResolversResponse
import dev.chr0nzz.traefikmanager.data.model.DashboardConfig
import dev.chr0nzz.traefikmanager.data.model.UiPrefs
import dev.chr0nzz.traefikmanager.data.model.UiPrefsRequest
import dev.chr0nzz.traefikmanager.data.model.UiPrefsResponse
import dev.chr0nzz.traefikmanager.data.model.SaveSettingsResponse
import dev.chr0nzz.traefikmanager.data.model.ServerSettings
import dev.chr0nzz.traefikmanager.data.model.DeleteNotificationRequest
import dev.chr0nzz.traefikmanager.data.model.AgentBackup
import dev.chr0nzz.traefikmanager.data.model.AgentBackupsResponse
import dev.chr0nzz.traefikmanager.data.model.CreateBackupResponse
import dev.chr0nzz.traefikmanager.data.model.GitCommit
import dev.chr0nzz.traefikmanager.data.model.GitDiff
import dev.chr0nzz.traefikmanager.data.model.GitDiffFile
import dev.chr0nzz.traefikmanager.data.model.GitPushRequest
import dev.chr0nzz.traefikmanager.data.model.GitStatus
import dev.chr0nzz.traefikmanager.data.model.HubBackup
import dev.chr0nzz.traefikmanager.data.model.RestoreResponse
import dev.chr0nzz.traefikmanager.data.model.TmNotification
import dev.chr0nzz.traefikmanager.data.model.WebhookTestRequest
import dev.chr0nzz.traefikmanager.data.model.WebhookTestResult
import dev.chr0nzz.traefikmanager.data.model.TestConnectionRequest
import dev.chr0nzz.traefikmanager.data.model.TestConnectionResult
import dev.chr0nzz.traefikmanager.data.model.fail
import dev.chr0nzz.traefikmanager.R
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import dev.chr0nzz.traefikmanager.data.model.StaticConfigResponse
import dev.chr0nzz.traefikmanager.data.model.ToggleRequest
import dev.chr0nzz.traefikmanager.data.model.TraefikObject
import dev.chr0nzz.traefikmanager.data.model.TraefikVersion
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray

class DemoApi : TmApi {

    private val disabled = mutableSetOf("routes.yml::old-blog")

    override suspend fun apiKeyStatus(): ApiKeyStatus = ApiKeyStatus(
        enabled = true,
        count = 1,
        keys = listOf(ApiKeyEntry("This phone", "abcd1234...ef56", "2026-08-01 09:14")),
    )

    override suspend fun changePassword(body: ChangePasswordRequest) = AuthActionResponse(success = true)

    override suspend fun otpStatus() = OtpStatus(otpEnabled = false)

    override suspend fun generateApiKey(body: GenerateKeyRequest) =
        GenerateKeyResponse(ok = true, key = "demo-key-not-a-real-secret-000000000000000")

    override suspend fun revokeApiKey(body: RevokeKeyRequest) = AuthActionResponse(ok = true)

    override suspend fun revokeSessions() = AuthActionResponse(ok = true)

    override suspend fun certUsage(server: String?, exclude: List<String>?) =
        retrofit2.Response.success(CertUsage(unusedKnown = true, resolversKnown = true))

    override suspend fun certManage(server: String?) =
        retrofit2.Response.success(CertManageState(reason = "Demo mode does not change certificates"))

    override suspend fun deleteCerts(body: CertDeleteRequest) =
        retrofit2.Response.success(CertDeleteResponse(ok = true, removed = body.certs.size, restarted = true))

    override suspend fun clientIpDiagnostic() = ClientIpDiagnostic(
        effectiveIp = "203.0.113.7",
        effectiveClass = "public",
        socketPeer = "172.18.0.1",
        socketPeerClass = "private",
        headers = mapOf(
            "X-Forwarded-For" to "203.0.113.7, 172.18.0.1",
            "X-Real-IP" to "203.0.113.7",
            "CF-Connecting-IP" to "",
            "X-Forwarded-Proto" to "https",
            "X-Forwarded-Host" to "manager.example.com",
        ),
        forwardedForChain = listOf("203.0.113.7", "172.18.0.1"),
        proxyHops = 1,
        classes = mapOf("203.0.113.7" to "public", "172.18.0.1" to "private"),
    )

    override suspend fun managerVersion() = ManagerVersion(version = "1.16.0", repo = "chr0nzz/traefik-manager")

    override suspend fun traefikVersion() = TraefikVersion(version = DEMO_TRAEFIK_VERSION, codename = "salers")

    override suspend fun overview(): Overview {
        settle()
        return Overview(
            http = OverviewSection(
                routers = OverviewCounts(8, 1, 1),
                services = OverviewCounts(11, 0, 1),
                middlewares = OverviewCounts(7, 0, 0),
            ),
            tcp = OverviewSection(
                routers = OverviewCounts(2, 0, 0),
                services = OverviewCounts(2, 0, 0),
            ),
            udp = OverviewSection(
                routers = OverviewCounts(1, 0, 0),
                services = OverviewCounts(1, 0, 0),
            ),
            providers = listOf("File", "Docker", "Internal"),
        )
    }

    override suspend fun entrypoints(): List<Entrypoint> {
        settle()
        return listOf(
            Entrypoint(
                name = "web",
                address = ":80",
            ),
            Entrypoint(
                name = "websecure",
                address = ":443",
                asDefault = true,
                http = EntrypointHttp(
                    middlewares = listOf("crowdsec@file"),
                    tls = EntrypointTls(certResolver = "letsencrypt"),
                ),
            ),
            Entrypoint(name = "wireguard", address = ":51820/udp"),
        )
    }

    override suspend fun routers(): ProtoEnvelope {
        settle()
        return ProtoEnvelope(
            http = DEMO_ROUTES.filter { it.protocol == "http" }.map { route ->
                TraefikObject(
                    name = "${route.name}@file",
                    provider = "file",
                    status = if (route.name == "broken-app") "disabled" else "enabled",
                    rule = route.rule,
                    service = route.serviceName,
                    using = route.entryPointNames,
                    entryPoints = route.entryPointNames,
                )
            },
            tcp = listOf(
                TraefikObject("postgres@file", "file", "enabled", using = listOf("postgres")),
                TraefikObject("redis@file", "file", "enabled", using = listOf("redis")),
            ),
            udp = listOf(TraefikObject("wireguard@file", "file", "enabled", using = listOf("wireguard"))),
        )
    }

    override suspend fun services(agentId: String?): ServiceEnvelope {
        settle()
        return ServiceEnvelope(
            http = DEMO_ROUTES.filter { it.protocol == "http" }.map { route ->
                val servers = if (route.name == "media") {
                    listOf("http://10.0.0.9:8096", "http://10.0.0.10:8096")
                } else {
                    listOf(route.target)
                }
                TraefikService(
                    name = "${route.serviceName}@file",
                    provider = "file",
                    status = if (route.name == "broken-app") "disabled" else "enabled",
                    type = "loadbalancer",
                    usedBy = listOf("${route.name}@file"),
                    serverStatus = if (route.name == "media") mapOf(
                        "http://10.0.0.9:8096" to "UP",
                        "http://10.0.0.10:8096" to "DOWN",
                    ) else mapOf(route.target to "UP"),
                    loadBalancer = ServiceLoadBalancer(
                        servers = servers.map { ServiceServer(url = it) },
                        passHostHeader = true,
                        healthCheck = if (route.name == "media") JsonObject(emptyMap()) else null,
                    ),
                )
            } + TraefikService(
                name = "media-pool@file",
                provider = "file",
                status = "enabled",
                type = "weighted",
                usedBy = listOf("media@file"),
                weighted = WeightedService(
                    services = listOf(
                        WeightedChild("media@file", 3),
                        WeightedChild("media-backup@file", 1),
                    ),
                ),
            ) + TraefikService(
                name = "api-mirror@file",
                provider = "file",
                status = "enabled",
                type = "mirroring",
                mirroring = MirroringService(
                    service = "api-service@file",
                    mirrors = listOf(MirrorChild("git@file", 10)),
                    streamBody = true,
                ),
            ) + TraefikService(
                name = "audit@file",
                provider = "file",
                status = "enabled",
                type = "loadbalancer",
                serverStatus = mapOf("http://10.0.0.22:8080" to "UP"),
                loadBalancer = ServiceLoadBalancer(
                    servers = listOf(ServiceServer(url = "http://10.0.0.22:8080")),
                    passHostHeader = true,
                ),
            ),
            tcp = listOf(
                TraefikService(
                    name = "postgres@file",
                    provider = "file",
                    status = "enabled",
                    type = "loadbalancer",
                    usedBy = listOf("postgres@file"),
                    serverStatus = mapOf("10.0.0.20:5432" to "UP"),
                    loadBalancer = ServiceLoadBalancer(
                        servers = listOf(ServiceServer(address = "10.0.0.20:5432")),
                    ),
                ),
            ),
        )
    }

    override suspend fun middlewares(): ProtoEnvelope {
        settle()
        return ProtoEnvelope(
            http = listOf(
                TraefikObject("crowdsec@file", "file", "enabled", type = "plugin", usedBy = listOf("dashboard@file")),
                TraefikObject("secure-headers@file", "file", "enabled", type = "headers", usedBy = listOf("media@file")),
                TraefikObject("basic-auth@file", "file", "enabled", type = "basicauth"),
                TraefikObject("rate-limit@file", "file", "enabled", type = "ratelimit", usedBy = listOf("api@file")),
                TraefikObject("redirect-https@file", "file", "enabled", type = "redirectscheme", usedBy = listOf("blog@file")),
                TraefikObject("audit-tap@file", "file", "enabled", type = "tap", usedBy = listOf("api@file")),
                TraefikObject("upload-stream@file", "file", "enabled", type = "buffering", usedBy = listOf("photos@file")),
            ),
        )
    }

    private val demoDecisions = listOf(
        CsDecision(1, "213.209.159.154", "ban", "Ip", "cscli", "manual ban from Traefik Manager", "590h47m11s"),
        CsDecision(2, "45.148.10.238", "ban", "Ip", "crowdsec", "crowdsecurity/http-probing", "3h57m11s"),
        CsDecision(3, "62.210.142.174", "ban", "Ip", "CAPI", "community blocklist", "167h2m4s"),
        CsDecision(4, "185.220.101.0/24", "ban", "Range", "lists", "firehol_level1", "23h11m9s"),
    )

    override suspend fun crowdSecDecisions(full: String?): Response<List<CsDecision>> {
        settle()
        return Response.success(demoDecisions)
    }

    override suspend fun crowdSecAlerts(full: String?): Response<List<CsAlert>> {
        settle()
        return Response.success(demoAlerts())
    }

    override suspend fun crowdSecSummary(version: String?, full: String?): Response<CsSummary> {
        settle()
        val current = "demo-crowdsec-1"
        if (version == current) return Response.success(CsSummary(version = current, unchanged = true))
        val banned = demoDecisions.filter { it.scope == "Ip" || it.scope == "Range" }.map { it.value }.toSet()
        val own = demoDecisions.filter { it.own }
        return Response.success(
            CsSummary(
                version = current,
                decisions = CsDecisionsSummary(
                    ok = true,
                    total = demoDecisions.size,
                    own = own.size,
                    subscribed = demoDecisions.size - own.size,
                    wide = demoDecisions.count { it.scope != "Ip" },
                    origins = demoDecisions.groupingBy { it.originKey }.eachCount(),
                    types = demoDecisions.groupingBy { it.type.lowercase() }.eachCount(),
                    rows = own.filter { it.originKey != "crowdsec" }.sortedByDescending { it.id },
                ),
                alerts = CsAlertsSummary(
                    ok = true,
                    status = 200,
                    limit = 500,
                    rows = demoAlerts().map { it.copy(handled = it.ip in banned) },
                ),
            ),
        )
    }

    override suspend fun crowdSecDecisionsSearch(
        q: String?,
        origin: String?,
        type: String?,
        ip: String?,
        scenario: String?,
        page: Int,
        per: Int,
    ): Response<CsDecisionPage> {
        settle()
        val needle = q?.trim()?.lowercase().orEmpty()
        val originKey = origin?.trim()?.lowercase().orEmpty()
        val rows = demoDecisions.filter { decision ->
            val originOk = when (originKey) {
                "" -> true
                "subscribed" -> !decision.own
                "own" -> decision.own
                "byhand" -> decision.originKey == "cscli" || decision.originKey == "manual"
                else -> decision.originKey == originKey
            }
            val hay = listOf(decision.value, decision.scenario, decision.originKey, decision.scope, decision.type)
                .joinToString(" ")
                .lowercase()
            originOk &&
                (type.isNullOrEmpty() || decision.type.lowercase() == type.lowercase()) &&
                (ip.isNullOrEmpty() || decision.value == ip) &&
                (scenario.isNullOrEmpty() || decision.scenario == scenario) &&
                (needle.isEmpty() || hay.contains(needle))
        }.sortedWith(compareByDescending<CsDecision> { it.own }.thenByDescending { it.id })
        val size = per.coerceIn(1, 200)
        val pages = maxOf(1, (rows.size + size - 1) / size)
        val current = page.coerceIn(1, pages)
        return Response.success(
            CsDecisionPage(
                rows = rows.drop((current - 1) * size).take(size),
                total = rows.size,
                page = current,
                pages = pages,
                per = size,
                facetTotals = mapOf("origin" to rows.size, "type" to rows.size),
            ),
        )
    }

    private fun demoAlerts(): List<CsAlert> {
        val now = java.time.Instant.now()
        return listOf(
            demoAlert(1, "45.148.10.125", "crowdsecurity/http-sensitive-files", "NL", "Techoff Srv Limited", 5, now.minusSeconds(120), listOf("/.env"), router = "dashboard@file", host = "dash.example.com"),
            demoAlert(2, "62.210.142.174", "crowdsecurity/http-technology-probing", "FR", "Scaleway S.a.s.", 1, now.minusSeconds(1440), listOf("/remote/login")),
            demoAlert(3, "212.87.212.246", "crowdsecurity/http-probing", "DE", "ITP-Solutions GmbH", 11, now.minusSeconds(3600), listOf("/"), router = "dashboard@file", host = "dash.example.com", leaf = true),
            demoAlert(4, "45.142.193.221", "crowdsecurity/http-cve-probing", "RO", "Skynet Network", 1, now.minusSeconds(25200), listOf("/global-protect/login.esp"), router = "api@file", host = "api.example.com"),
        )
    }

    private fun demoAlert(
        id: Long,
        ip: String,
        scenario: String,
        country: String,
        asName: String,
        events: Int,
        at: java.time.Instant,
        uris: List<String>,
        router: String? = null,
        host: String? = null,
        leaf: Boolean = false,
    ) = CsAlert(
        uuid = "demo-$id",
        id = id,
        scenario = scenario,
        eventsCount = events,
        capacity = 5,
        leakspeed = "10s",
        machineId = "demo-machine",
        startAt = at.toString(),
        source = CsSource(ip = ip, value = ip, scope = "Ip", cn = country, asName = asName, asNumber = "12876"),
        meta = listOf(
            CsMetaEntry("target_uri", uris.joinToString(prefix = "[\"", postfix = "\"]", separator = "\",\"")),
            CsMetaEntry("method", "GET"),
            CsMetaEntry("user_agent", "Mozilla/5.0 (compatible; scanner)"),
        ) + listOfNotNull(
            router?.let { CsMetaEntry(if (leaf) "traefik_router_name_leaf" else "traefik_router_name", it) },
            host?.let { CsMetaEntry("target_fqdn", it) },
        ),
    )

    override suspend fun crowdSecAddDecision(body: AddDecisionRequest): Response<OkResponse> {
        settle()
        return Response.success(OkResponse(ok = true))
    }

    override suspend fun crowdSecDeleteDecision(id: Long): Response<OkResponse> {
        settle()
        return Response.success(OkResponse(ok = true))
    }

    override suspend fun logs(lines: Int): LogsResponse {
        settle()
        val now = java.time.Instant.now()
        val sample = listOf(
            Triple("GET", "/", 200),
            Triple("GET", "/api/routes", 200),
            Triple("POST", "/api/crowdsec/decisions", 201),
            Triple("GET", "/.env", 404),
            Triple("GET", "/favicon.ico", 404),
            Triple("HEAD", "/", 403),
            Triple("GET", "/api/health", 200),
            Triple("GET", "/media/stream/12345", 206),
            Triple("GET", "/wp-admin/setup-config.php", 404),
            Triple("GET", "/api/agents/proxy/1/traefik/overview", 502),
        )
        val ips = listOf("62.210.142.174", "18.218.118.203", "212.87.212.246", "100.87.28.37", "45.148.10.125")
        val services = listOf("tma@docker", "dash-service@file", "gk-auth-service@file")
        val generated = (0 until minOf(lines, 120)).map { index ->
            val (method, path, status) = sample[index % sample.size]
            val stamp = now.minusSeconds((120L - index) * 37)
            val durationNs = listOf(421_000L, 1_200_000L, 2_400_000L, 96_000_000L, 3_570_000_000L)[index % 5]
            """{"ClientHost":"${ips[index % ips.size]}","RequestMethod":"$method","RequestPath":"$path",""" +
                """"DownstreamStatus":$status,"OriginStatus":${if (status == 404) 0 else status},""" +
                """"Duration":$durationNs,"DownstreamContentSize":${status * 7},""" +
                """"RequestHost":"kwa.xyzlab.app","RequestScheme":"https","entryPointName":"websecure",""" +
                """"RouterName":"tma@docker","ServiceName":"${services[index % services.size]}",""" +
                """"ServiceURL":"http://172.18.0.3:8090","TLSVersion":"1.3","RetryAttempts":0,""" +
                """"StartUTC":"$stamp"}"""
        }
        return LogsResponse(lines = generated)
    }

    override suspend fun geoStatus(): GeoStatus = GeoStatus(
        enabled = true,
        available = true,
        dbPath = "/app/geoip/dbip-country-lite.mmdb",
        dbDate = "2026-08-01",
    )

    override suspend fun geoLookup(body: GeoLookupRequest): GeoLookupResponse {
        val codes = body.ips.associateWith { ip ->
            when ((ip.substringBefore('.').toIntOrNull() ?: 0) % 5) {
                0 -> "US"
                1 -> "DE"
                2 -> "FR"
                3 -> "NL"
                else -> "RO"
            }
        }
        return GeoLookupResponse(enabled = true, available = true, codes = codes)
    }

    override suspend fun certs(): CertsResponse {
        settle()
        return CertsResponse(
            certs = listOf(
                CertEntry(
                    resolver = "letsencrypt",
                    main = "example.com",
                    sans = listOf("example.com", "www.example.com", "api.example.com", "blog.example.com"),
                    notAfter = isoDaysFromNow(64),
                    source = "acme.json",
                ),
                CertEntry(
                    resolver = "letsencrypt",
                    main = "media.example.com",
                    notAfter = isoDaysFromNow(21),
                    source = "acme.json",
                ),
                CertEntry(
                    resolver = "cloudflare",
                    main = "vpn.example.com",
                    notAfter = isoDaysFromNow(3),
                    source = "cloudflare.json",
                ),
                CertEntry(
                    resolver = "file",
                    main = "chain.pem",
                    certFile = "/etc/traefik/certs/chain.pem",
                ),
            ),
        )
    }

    override suspend fun plugins(): PluginsResponse {
        settle()
        return PluginsResponse(
            plugins = listOf(
                PluginEntry(
                    name = "crowdsec-bouncer",
                    moduleName = "github.com/maxlerebourg/crowdsec-bouncer-traefik-plugin",
                    version = "v1.3.5",
                ),
                PluginEntry(name = "geoblock", moduleName = "plugins-local/geoblock", version = ""),
            ),
        )
    }

    override suspend fun routes(): RoutesResponse {
        settle()
        return RoutesResponse(
            apps = DEMO_ROUTES.map { it.copy(enabled = it.id !in disabled) },
            middlewares = listOf(
                MiddlewareDef("crowdsec", "http", "plugin:\n  crowdsec-bouncer:\n    enabled: true\n", "routes.yml"),
                MiddlewareDef("secure-headers", "http", "headers:\n  frameDeny: true\n  stsSeconds: 31536000\n", "routes.yml"),
                MiddlewareDef("basic-auth", "http", "basicAuth:\n  users:\n    - admin:\$apr1\$demo\n", "routes.yml"),
                MiddlewareDef("audit-tap", "http", "tap:\n  request:\n    service: \"audit\"\n    path: \"/requests\"\n    recordBody: true\n    maxRecordBodySize: 4096\n  response:\n    service: \"audit\"\n    requestHeaders:\n      - \"X-Request-Id\"\n", "routes.yml"),
                MiddlewareDef("upload-stream", "http", "buffering:\n  maxRequestBodyBytes: 10485760\n  maxResponseBodyBytes: 10485760\n  disableRequestBuffer: true\n  disableResponseBuffer: true\n", "routes.yml"),
            ),
            configErrors = emptyList<ConfigError>(),
        )
    }

    override suspend fun agentRoutes(agentId: String): RoutesResponse = routes()

    override suspend fun toggleRoute(routeId: String, body: ToggleRequest): OkResponse {
        settle()
        if (body.enable) disabled.remove(routeId) else disabled.add(routeId)
        return OkResponse(ok = true)
    }

    override suspend fun saveRoute(body: RequestBody): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun deleteRoute(routeId: String, body: RequestBody): OkResponse {
        settle()
        disabled.remove(routeId)
        return OkResponse(ok = true)
    }

    override suspend fun agentCertResolvers(agentId: String) =
        CertResolversResponse(resolvers = listOf("letsencrypt"))

    override suspend fun staticConfig(server: String?) = StaticConfigResponse(
        path = "/app/traefik.yml",
        raw = DEMO_STATIC,
        parsed = DEMO_STATIC_PARSED,
    )

    override suspend fun staticAvailable() = StaticAvailable(available = true)

    override suspend fun agentStaticStatus() =
        AgentStaticStatus(configured = true, path = "/etc/traefik/traefik.yml", restartMethod = "proxy")

    override suspend fun saveService(body: ServicePayload): ServiceSaveResponse {
        settle()
        return ServiceSaveResponse(ok = true, name = body.name)
    }

    override suspend fun deleteService(
        name: String,
        agentId: String?,
        force: String?,
    ): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun setServiceOwnership(
        name: String,
        body: ServiceOwnershipRequest,
        agentId: String?,
    ): ServiceOwnershipResponse {
        settle()
        return ServiceOwnershipResponse(ok = true, owned = body.adopt)
    }

    override suspend fun routeHealth(agentId: String?): RouteHealthSnapshot {
        settle()
        return RouteHealthSnapshot(
            enabled = true,
            interval = 300,
            checkedAt = System.currentTimeMillis() / 1000.0,
            routes = mapOf(
                "media" to RouteHealth(state = "up", source = "ping", latencyMs = 42),
                "backup" to RouteHealth(
                    state = "degraded",
                    source = "servers",
                    servers = RouteServerTally(up = 1, total = 2),
                    downServers = listOf("http://10.0.0.12:8080"),
                ),
                "bin" to RouteHealth(state = "down", source = "ping", error = "Connection refused"),
            ),
        )
    }

    override suspend fun saveRouteHealth(body: RouteHealthSettings): RouteHealthSaveResponse {
        settle()
        return RouteHealthSaveResponse(ok = true, enabled = body.enabled, interval = body.interval)
    }

    override suspend fun pluginCatalog() = PluginCatalog(
        plugins = mapOf("github.com/maxlerebourg/crowdsec-bouncer-traefik-plugin" to "v1.4.6"),
    )

    override suspend fun installPlugin(body: PluginInstallRequest): PluginInstallResponse {
        settle()
        return PluginInstallResponse(ok = true, plugins = listOf("demoPlugin"))
    }

    override suspend fun staticSection(body: StaticSectionRequest): StaticSectionResponse {
        settle()
        return StaticSectionResponse(ok = true, raw = DEMO_STATIC, parsed = DEMO_STATIC_PARSED)
    }

    override suspend fun saveStaticConfig(body: StaticSaveRequest) = OkResponse(ok = true)

    override suspend fun saveAgentStaticConfig(body: StaticSaveRequest) = OkResponse(ok = true)

    private val demoTemplates = mutableListOf(
        MiddlewareTemplate(id = "demo-1", name = "Secure Headers", yaml = "headers:\n  frameDeny: true\n"),
    )

    override suspend fun saveMiddleware(body: RequestBody) = OkResponse(ok = true)

    override suspend fun deleteMiddleware(name: String, body: RequestBody) = OkResponse(ok = true)

    override suspend fun middlewareTemplates() = MiddlewareTemplatesResponse(demoTemplates.toList())

    override suspend fun createMiddlewareTemplate(body: TemplateBody): OkResponse {
        demoTemplates += MiddlewareTemplate(id = "demo-${demoTemplates.size + 1}", name = body.name, yaml = body.yaml)
        return OkResponse(ok = true)
    }

    override suspend fun updateMiddlewareTemplate(id: String, body: TemplateBody): OkResponse {
        val index = demoTemplates.indexOfFirst { it.id == id }
        if (index >= 0) demoTemplates[index] = MiddlewareTemplate(id, body.name, body.yaml)
        return OkResponse(ok = true)
    }

    override suspend fun deleteMiddlewareTemplate(id: String): OkResponse {
        demoTemplates.removeAll { it.id == id }
        return OkResponse(ok = true)
    }

    override suspend fun htpasswd(body: HtpasswdRequest) =
        HtpasswdResponse(ok = true, entry = "${body.username}:\$apr1\$demo\$hash")

    override suspend fun digestAuth(body: DigestRequest) =
        HtpasswdResponse(ok = true, entry = "${body.username}:${body.realm}:demodigesthash")

    override suspend fun description(): ResponseBody = "".toResponseBody()

    override suspend fun routeRaw(routeId: String, protocol: String, configFile: String?) = RawRoute(
        raw = "$protocol:\n  routers:\n    demo:\n      rule: Host(`demo.example.com`)\n      service: demo\n",
        configFile = "routes.yml",
        proto = protocol,
    )

    override suspend fun saveRouteRaw(routeId: String, body: RawRouteSave) = OkResponse(ok = true)

    override suspend fun ping(url: String, fallback: String?, servers: List<String>?) =
        PingResult(ok = true, latencyMs = 24, statusCode = 200)

    override suspend fun uiPrefs() = UiPrefsResponse(uiPrefs = UiPrefs(showRouteIcons = true))

    override suspend fun dashboardConfig(server: String?) = DashboardConfig()

    override suspend fun settings(): ServerSettings = ServerSettings(
        domains = listOf("example.com", "xyzlab.dev"),
        certResolver = "letsencrypt,cloudflare",
        visibleTabs = mapOf("certs" to true, "plugins" to true, "logs" to true, "crowdsec" to true),
        crowdsecEnabled = true,
    )

    override suspend fun createAgent(body: CreateAgentRequest): AgentMutationResponse {
        settle()
        return AgentMutationResponse(
            ok = true,
            agent = AgentConfig(
                id = "demo-agent",
                name = body.name,
                url = body.url,
                apiKeyRaw = "demo-key-not-a-real-secret-0000000000000",
            ),
        )
    }

    override suspend fun updateAgent(agentId: String, body: JsonObject): OkResponse {
        settle()
        val url = (body["url"] as? JsonPrimitive)?.contentOrNull
        val stored = agentConfigs().agents.firstOrNull { it.id == agentId }?.url
        val key = (body["current_api_key"] as? JsonPrimitive)?.contentOrNull
        if (url != null && stored != null && AgentUrl.changed(url, stored) && key.isNullOrBlank()) {
            fail(null, R.string.agent_error_current_key)
        }
        return OkResponse(ok = true)
    }

    override suspend fun deleteAgent(agentId: String): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun deleteAgentConfirmed(agentId: String, body: Confirmation): OkResponse = deleteAgent(agentId)

    override suspend fun rotateAgentKeyConfirmed(agentId: String, body: Confirmation): AgentMutationResponse =
        rotateAgentKey(agentId)

    override suspend fun rotateAgentKey(agentId: String): AgentMutationResponse {
        settle()
        return AgentMutationResponse(
            ok = true,
            agent = AgentConfig(id = agentId, apiKeyRaw = "demo-rotated-key-0000000000000000000000"),
        )
    }

    override suspend fun agentConfigs() = AgentConfigsResponse(
        agents = listOf(
            AgentConfig(
                id = "demo-agent-1",
                name = "vps-frankfurt",
                url = "https://agent-fra.example.com:8090",
                traefikApiUrl = "http://traefik:8080",
                configPath = "/app/config",
                restartMethod = "proxy",
                traefikContainer = "traefik",
            ),
            AgentConfig(
                id = "demo-agent-2",
                name = "vps-nyc",
                url = "https://agent-nyc.example.com:8090",
                configPath = "/app/config",
                restartMethod = "socket",
                traefikContainer = "traefik",
            ),
        ),
    )

    override suspend fun saveUiPrefs(body: UiPrefsRequest): UiPrefsResponse {
        settle()
        return UiPrefsResponse(ok = true, uiPrefs = body.uiPrefs)
    }

    override suspend fun saveDashboardConfig(body: DashboardConfig, server: String?): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun hubBackups(): List<HubBackup> {
        settle()
        return listOf(
            HubBackup("dynamic.yml.20260812_143001.bak", 2048, "2026-08-12 14:30:01", "routes"),
            HubBackup("traefik.yml.20260812_090012.bak", 1104, "2026-08-12 09:00:12", "static"),
            HubBackup("acme.json.20260812_080000.bak", 5120, "2026-08-12 08:00:00", "certs"),
            HubBackup("dynamic.yml.20260811_221500.bak", 1990, "2026-08-11 22:15:00", "routes"),
        )
    }

    override suspend fun agentBackups(): AgentBackupsResponse {
        settle()
        return AgentBackupsResponse(
            backups = listOf(AgentBackup("dynamic.yml.20260812_143001.bak", 2048, "2026-08-12T14:30:01Z", "routes")),
            staticConfigured = true,
        )
    }

    override suspend fun createBackup(): CreateBackupResponse {
        settle()
        return CreateBackupResponse(success = true, names = listOf("dynamic.yml.20260812_150000.bak"), count = 1)
    }

    override suspend fun createStaticBackup(): CreateBackupResponse {
        settle()
        return CreateBackupResponse(success = true, names = listOf("traefik.yml.20260812_150000.bak"), count = 1)
    }

    override suspend fun deleteBackup(filename: String): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun restoreBackup(filename: String): RestoreResponse {
        settle()
        return RestoreResponse(success = true, restarted = true)
    }

    override suspend fun restartTraefik(): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun gitStatus(agentId: String?): GitStatus {
        settle()
        return GitStatus(enabled = true, configured = true, lastSha = "a1b2c3d4", lastPush = "2026-08-12 05:15:00 +0000")
    }

    override suspend fun gitCommits(agentId: String?): List<GitCommit> {
        settle()
        return listOf(
            GitCommit("a1b2c3d4e5f6", "a1b2c3d4", "2026-08-12 05:15:00 +0000", "Config backup 2026-08-12 05:15"),
            GitCommit("99887766aabb", "99887766", "2026-08-11 05:15:00 +0000", "Config backup 2026-08-11 05:15"),
        )
    }

    override suspend fun gitDiff(sha: String, agentId: String?): GitDiff {
        settle()
        return GitDiff(
            stat = " config/dynamic.yml | 4 ++--\n 1 file changed, 2 insertions(+), 2 deletions(-)",
            files = listOf(
                GitDiffFile(
                    filename = "config/dynamic.yml",
                    status = "M",
                    old = "http:\n  routers:\n    blog:\n      rule: Host(`blog.example.com`)\n",
                    new = "http:\n  routers:\n    blog:\n      rule: Host(`blog.example.dev`)\n",
                ),
            ),
        )
    }

    override suspend fun gitPush(body: GitPushRequest, agentId: String?): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun gitRestore(sha: String, agentId: String?): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun deleteNotification(body: DeleteNotificationRequest): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun clearNotifications(): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun notifications(): List<TmNotification> {
        settle()
        return listOf(
            TmNotification("2026-08-12 10:31:04", "warning", "Ping all: 7/8 online - unreachable: bin", "traefik", 4, 1786026664),
            TmNotification("2026-08-12 09:12:44", "success", "Route media saved", "config", 3, 1786021964),
            TmNotification("2026-08-11 22:04:01", "info", "Traefik v$DEMO_TRAEFIK_VERSION is available - update now", "update", 2, 1785981841),
            TmNotification("2026-08-11 21:58:12", "error", "CrowdSec LAPI unreachable", "crowdsec", 1, 1785981492),
        )
    }

    override suspend fun notificationState(): NotificationState {
        settle()
        return NotificationState(readUntil = 0, count = 4, unread = 2)
    }

    override suspend fun markNotificationsRead(body: MarkReadRequest): OkResponse {
        settle()
        return OkResponse(ok = true)
    }

    override suspend fun testWebhook(body: WebhookTestRequest): WebhookTestResult {
        settle()
        return WebhookTestResult(ok = true)
    }

    override suspend fun notificationChannels(): ChannelListResponse {
        settle()
        return ChannelListResponse(channels = demoChannels.toList())
    }

    override suspend fun createNotificationChannel(body: ChannelPayload): ChannelSaveResponse {
        settle()
        val channel = body.toChannel("ch_" + (demoChannels.size + 1))
        demoChannels.add(channel)
        return ChannelSaveResponse(ok = true, channel = channel)
    }

    override suspend fun updateNotificationChannel(id: String, body: ChannelPayload): ChannelSaveResponse {
        settle()
        val index = demoChannels.indexOfFirst { it.id == id }
        if (index < 0) return ChannelSaveResponse(ok = false, error = "Channel not found")
        val channel = body.toChannel(id)
        demoChannels[index] = channel
        return ChannelSaveResponse(ok = true, channel = channel)
    }

    override suspend fun deleteNotificationChannel(id: String): OkResponse {
        settle()
        demoChannels.removeAll { it.id == id }
        return OkResponse(ok = true)
    }

    override suspend fun testNotificationChannel(id: String): ChannelTestResult {
        settle()
        return ChannelTestResult(ok = true)
    }

    private fun ChannelPayload.toChannel(id: String) = NotificationChannel(
        id = id,
        name = name.ifBlank { kind.replaceFirstChar { it.uppercase() } },
        kind = kind,
        enabled = enabled,
        url = url,
        token = if (token.isNotBlank()) "***" else "",
        token2 = if (token2.isNotBlank()) "***" else "",
        username = username,
        password = if (password.isNotBlank()) "***" else "",
        categories = categories,
        minSeverity = minSeverity,
        digest = digest,
        quietHours = quietHours,
        breakThrough = breakThrough,
    )

    private val demoChannels = mutableListOf(
        NotificationChannel(
            id = "ch_demo1",
            name = "Ops Discord",
            kind = "discord",
            url = "https://discord.com/api/webhooks/***",
            categories = listOf("config", "certs", "crowdsec"),
            minSeverity = "warning",
        ),
        NotificationChannel(
            id = "ch_demo2",
            name = "Phone",
            kind = "gotify",
            url = "https://gotify.example.com",
            token = "***",
            minSeverity = "error",
            quietHours = "23:00-07:00",
            breakThrough = true,
        ),
    )

    override suspend fun settingsRaw(): JsonObject = buildJsonObject {
        put("domains", buildJsonArray { add(JsonPrimitive("example.com")); add(JsonPrimitive("xyzlab.dev")) })
        put("cert_resolver", JsonPrimitive("letsencrypt,cloudflare"))
        put("traefik_api_url", JsonPrimitive("http://traefik:8080"))
        put("traefik_api_user", JsonPrimitive("admin"))
        put("traefik_api_password_set", JsonPrimitive(true))
        put("acme_json_path", JsonPrimitive("/app/acme.json"))
        put("access_log_path", JsonPrimitive("/app/logs/access.log"))
        put("static_config_path", JsonPrimitive("/app/traefik.yml"))
        put("crowdsec_enabled", JsonPrimitive(true))
    }

    override suspend fun saveSettings(body: JsonObject): SaveSettingsResponse {
        settle()
        return SaveSettingsResponse(success = true)
    }

    override suspend fun testTraefikConnection(body: TestConnectionRequest): TestConnectionResult {
        settle()
        return TestConnectionResult(ok = true, version = DEMO_TRAEFIK_VERSION)
    }

    override suspend fun configs(): ConfigsResponse = ConfigsResponse(
        files = listOf(
            ConfigFile(label = "routes.yml", path = "/app/config/routes.yml"),
            ConfigFile(label = "extra.yml", path = "/app/config/extra.yml"),
        ),
        configDirSet = true,
    )

    override suspend fun tlsOptions(server: String?): List<TlsOptionProfile> = listOf(
        TlsOptionProfile(name = "default", configFile = "routes.yml", minVersion = "VersionTLS12"),
        TlsOptionProfile(name = "modern", configFile = "routes.yml", minVersion = "VersionTLS13"),
    )

    override suspend fun agents(): AgentsResponse = AgentsResponse(
        agents = listOf(
            Agent(id = "demo-agent-1", name = "vps-frankfurt", url = "https://agent-fra.example.com:8090"),
            Agent(id = "demo-agent-2", name = "vps-nyc", url = "https://agent-nyc.example.com:8090"),
        ),
    )

    override suspend fun agentHealth(agentId: String) = AgentHealth(ok = true, version = "1.16.0", latencyMs = 12)

    private suspend fun settle() = delay(220)

    private companion object {
        fun route(
            name: String,
            host: String,
            target: String,
            protocol: String = "http",
            entryPoint: String = "websecure",
            middlewares: List<String> = emptyList(),
            tls: Boolean = true,
            servers: List<String> = emptyList(),
        ) = Route(
            id = "routes.yml::$name",
            name = name,
            rule = if (protocol == "udp") "" else "Host(`$host`)",
            serviceName = name,
            target = target,
            servers = servers.ifEmpty { listOf(target) },
            middlewares = JsonArray(middlewares.map { JsonPrimitive(it) }),
            entryPoints = JsonArray(listOf(JsonPrimitive(entryPoint))),
            protocol = protocol,
            tls = JsonPrimitive(tls),
            certResolver = if (tls) "letsencrypt" else "",
            configFile = "routes.yml",
        )

        val DEMO_ROUTES = listOf(
            route("dashboard", "dash.example.com", "http://10.0.0.4:3000", middlewares = listOf("crowdsec")),
            route("media", "media.example.com", "http://10.0.0.9:8096", middlewares = listOf("secure-headers"), servers = listOf("http://10.0.0.9:8096", "http://10.0.0.10:8096")),
            route("api", "api.example.com", "https://10.0.0.12:8443", middlewares = listOf("rate-limit", "audit-tap")).copy(
                serviceName = "api-service",
                serverName = "api.internal.example.com",
                routerReadTimeout = "30s",
                routerWriteTimeout = "1m",
                backendReadTimeout = "15s",
                backendWriteTimeout = "30s",
                peerCertSans = listOf("api.internal.example.com", "spiffe://example.com/api"),
            ),
            route("blog", "blog.example.com", "http://10.0.0.14:2368", middlewares = listOf("redirect-https")),
            route("git", "git.example.com", "http://10.0.0.16:3000"),
            route("photos", "photos.example.com", "http://10.0.0.18:2283", middlewares = listOf("upload-stream")),
            route("broken-app", "broken.example.com", "N/A"),
            route("old-blog", "old.example.com", "http://10.0.0.20:8080"),
            route("postgres", "", "10.0.0.30:5432", protocol = "tcp", entryPoint = "postgres", tls = false),
            route("redis", "", "10.0.0.31:6379", protocol = "tcp", entryPoint = "redis", tls = false),
            route("wireguard", "", "10.0.0.32:51820", protocol = "udp", entryPoint = "wireguard", tls = false),
        )
    }

    private fun isoDaysFromNow(days: Long): String = java.time.Instant.now()
        .plus(java.time.Duration.ofDays(days))
        .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
        .toString()
}

private const val DEMO_TRAEFIK_VERSION = "3.8.0"

private val DEMO_STATIC = """
    api:
      dashboard: true

    global:
      aliasHeadersStrategy: delete

    entryPoints:
      web:
        address: ":80"
      websecure:
        address: ":443"
        http:
          aliasHeadersStrategy: delete

    certificatesResolvers:
      letsencrypt:
        acme:
          email: admin@example.com
          storage: /acme.json
          dnsChallenge:
            provider: cloudflare
          reusePrivateKey: false

    providers:
      file:
        directory: /app/config/dynamic
        watch: true

    experimental:
      defaultRuntimeVersion: v2
      plugins:
        crowdsec-bouncer:
          moduleName: github.com/maxlerebourg/crowdsec-bouncer-traefik-plugin
          version: v1.3.5
""".trimIndent()

private val DEMO_STATIC_PARSED = buildJsonObject {
    put("api", buildJsonObject { put("dashboard", true) })
    put("global", buildJsonObject { put("aliasHeadersStrategy", "delete") })
    put(
        "entryPoints",
        buildJsonObject {
            put("web", buildJsonObject { put("address", ":80") })
            put(
                "websecure",
                buildJsonObject {
                    put("address", ":443")
                    put("http", buildJsonObject { put("aliasHeadersStrategy", "delete") })
                },
            )
        },
    )
    put(
        "certificatesResolvers",
        buildJsonObject {
            put(
                "letsencrypt",
                buildJsonObject {
                    put(
                        "acme",
                        buildJsonObject {
                            put("email", "admin@example.com")
                            put("storage", "/acme.json")
                            put("dnsChallenge", buildJsonObject { put("provider", "cloudflare") })
                            put("reusePrivateKey", false)
                        },
                    )
                },
            )
        },
    )
    put(
        "providers",
        buildJsonObject {
            put(
                "file",
                buildJsonObject {
                    put("directory", "/app/config/dynamic")
                    put("watch", true)
                },
            )
        },
    )
    put(
        "experimental",
        buildJsonObject {
            put("defaultRuntimeVersion", "v2")
            put(
                "plugins",
                buildJsonObject {
                    put(
                        "crowdsec-bouncer",
                        buildJsonObject {
                            put("moduleName", "github.com/maxlerebourg/crowdsec-bouncer-traefik-plugin")
                            put("version", "v1.3.5")
                        },
                    )
                },
            )
        },
    )
}
