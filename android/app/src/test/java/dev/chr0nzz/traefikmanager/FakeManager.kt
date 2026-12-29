package dev.chr0nzz.traefikmanager

import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

data class FakeRoute(val name: String, val protocol: String, val enabled: Boolean = true, val file: String = "a.yml", val host: String = "", val bare: Boolean = false) {
    val id: String get() = if (bare || file.isEmpty()) name else "$file::$name"
    val json: String
        get() = """{"id":"$id","name":"$name","protocol":"$protocol","enabled":$enabled,"configFile":"$file","provider":"file","tls":${host.isNotEmpty()},"rule":"${if (host.isEmpty()) "R-$protocol" else "Host(`$host`)"}","target":"t-$protocol-${if (enabled) "on" else "off"}"}"""
}

data class FakeMiddleware(val name: String, val type: String, val file: String = "a.yml") {
    val json: String get() = """{"name":"$name","type":"$type","configFile":"$file","yaml":"$name-$type: {}"}"""
}

class FakeManager(private val version: String?) {
    val routes = CopyOnWriteArrayList<FakeRoute>()
    val middlewares = CopyOnWriteArrayList<FakeMiddleware>()
    val writes = CopyOnWriteArrayList<String>()
    val forms = CopyOnWriteArrayList<Map<String, String>>()
    val bodies = CopyOnWriteArrayList<String>()
    val reads = CopyOnWriteArrayList<String>()

    @Volatile
    var typed = false

    @Volatile
    var placed = false

    @Volatile
    var spec: (() -> MockResponse)? = null

    @Volatile
    var describes: String? = null

    @Volatile
    var saving: (() -> MockResponse)? = null

    @Volatile
    var dashboard: MockResponse? = null

    @Volatile
    var dashboardStore: String? = null

    @Volatile
    var dashboardDelay = 0L

    val dashboardFailures = AtomicInteger()

    @Volatile
    var deleting: (() -> MockResponse?)? = null

    @Volatile
    var before: ((RecordedRequest) -> MockResponse?)? = null

    @Volatile
    var installing: (() -> MockResponse)? = null
    var raw: (String) -> MockResponse = { ok("""{"ok":true}""") }
    val server = MockWebServer()
    val url: String get() = server.url("/").toString()

    fun ok(body: String, code: Int = 200): MockResponse =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private val order = listOf("http", "tcp", "udp")

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = before?.invoke(request) ?: answer(request)
        }
        server.start()
    }

    private fun answer(request: RecordedRequest): MockResponse {
        val path = URLDecoder.decode(request.path.orEmpty().substringBefore('?'), "UTF-8")
        if (request.method != "GET") writes += path else reads += request.path.orEmpty()
        return when {
            path.endsWith("/routes") && request.method == "GET" ->
                ok("""{"apps":[${routes.joinToString(",") { it.json }}],"middlewares":[${middlewares.joinToString(",") { it.json }}],"configErrors":[]}""")
            path == "/api/manager/version" -> version?.let { ok("""{"version":"$it"}""") } ?: ok("{}", 500)
            path == "/api/plugins/install" -> installing?.invoke() ?: ok("{}")
            path == "/api/agents" -> ok("""{"agents":[{"id":"a1","name":"Edge","url":"http://edge:8090"}]}""")
            path.startsWith("/delete") && deleting != null ->
                deleting?.invoke() ?: ok("""{"ok":true}""")
            path == "/api/certs/manage" -> ok("""{"available":true,"writable":true}""")
            path == "/api/certs/usage" -> ok("""{"unused_known":true,"certs":[{"key":"le|x.example.com","resolver":"le","main":"x.example.com","unused":true}]}""")
            path.endsWith("/traefik/certs") -> ok("""{"certs":[{"resolver":"le","main":"x.example.com"}]}""")
            path.startsWith("/delete/") -> deleteRoute(path.removePrefix("/delete/"), request.formFields().also { forms += it })
            path.startsWith("/delete-middleware/") ->
                deleteMiddleware(path.removePrefix("/delete-middleware/"), request.formFields().also { forms += it })
            path.endsWith("/toggle") -> toggle(path.removePrefix("/api/routes/").removeSuffix("/toggle"), request.body.readUtf8())
            path == "/openapi.yaml" -> spec?.invoke() ?: ok("openapi: 3\ninfo:\n  title: API\n  version: ${describes ?: version}\n  description: no originalProtocol: here\n" + (if (typed) "                originalProtocol: { type: string }\n" else "") + if (placed) "                originalConfigFile: { type: string }\n" else "")
            path == "/save" -> {
                forms += request.formFields()
                saving?.invoke() ?: ok("""{"ok":true}""")
            }
            path.endsWith("/raw") && request.method == "GET" -> rawOf(path, request.requestUrl?.queryParameter("protocol"), request.requestUrl?.queryParameter("configFile"))
            path.endsWith("/raw") -> request.body.readUtf8().let { bodies += it; raw(it) }
            path == "/api/dashboard/config" && request.method == "GET" -> {
                val now = if (dashboardFailures.getAndUpdate { maxOf(0, it - 1) } > 0) ok("{}", 500) else dashboard?.clone() ?: ok(dashboardStore ?: "{}")
                Thread.sleep(dashboardDelay)
                now
            }
            path == "/api/dashboard/config" -> {
                val body = request.body.readUtf8()
                if (dashboardStore != null) dashboardStore = body
                bodies += body
                ok("""{"ok":true}""")
            }
            else -> ok("{}")
        }
    }

    private fun rawOf(path: String, sent: String?, file: String?): MockResponse {
        val id = path.substringAfter("/api/").removeSuffix("/raw").substringAfterLast("routes/")
        val live = routes.filter { it.id == id && it.enabled && (!placed || file == null || it.file == file) }.sortedBy { order.indexOf(it.protocol) }
        val hit = if (typed && sent != null) live.firstOrNull { it.protocol == sent } else live.firstOrNull()
        if (hit == null && routes.isNotEmpty()) return ok("""{"error":"Route not found"}""", 404)
        val proto = hit?.protocol ?: "http"
        return ok("""{"raw":"$proto: {}","configFile":"${hit?.file ?: "a.yml"}","proto":"$proto","fingerprints":{}}""")
    }

    private fun namesProtocol(): Boolean = typed || version?.startsWith("2.") == true

    private fun deleteRoute(id: String, form: Map<String, String>): MockResponse {
        val same = routes.filter { it.id == id && it.file == form["configFile"] }
        val live = same.filter { it.enabled }.sortedBy { order.indexOf(it.protocol) }
        val named = if (namesProtocol()) live.filter { it.protocol == form["protocol"] } else live
        val hit = if (form["enabled"] == "false") same.firstOrNull { !it.enabled } else named.firstOrNull()
        hit ?: return ok("""{"ok":false,"message":"not found"}""", 404)
        routes.remove(hit)
        return ok("""{"ok":true}""")
    }

    private fun deleteMiddleware(name: String, form: Map<String, String>): MockResponse {
        val same = middlewares.filter { it.name == name && it.file == form["configFile"] }.sortedBy { order.indexOf(it.type) }
        val knows = version != "1.17.2" && version != null
        val hit = same.firstOrNull { !knows || it.type == form["mwProtocol"] } ?: return ok("""{"ok":false}""", 404)
        middlewares.remove(hit)
        return ok("""{"ok":true}""")
    }

    private fun toggle(id: String, body: String): MockResponse {
        bodies += body
        val sent = Json.parseToJsonElement(body).jsonObject
        val enable = sent["enable"]?.jsonPrimitive?.boolean ?: true
        val file = sent["configFile"]?.jsonPrimitive?.content
        val hit = routes.filter { it.id == id && it.enabled != enable && (!placed || file == null || it.file == file) && (!typed || it.protocol == sent["protocol"]?.jsonPrimitive?.content) }
            .minByOrNull { order.indexOf(it.protocol) }
        if (hit != null) routes[routes.indexOf(hit)] = hit.copy(enabled = enable)
        return ok("""{"ok":true}""")
    }
}
