package dev.chr0nzz.traefikmanager.data.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import dev.chr0nzz.traefikmanager.R

object StaticSections {

    const val ENTRYPOINTS = "entrypoints"
    const val RESOLVERS = "resolvers"
    const val PROVIDERS = "providers"
    const val API = "api"
    const val LOG = "log"
    const val OBSERVABILITY = "observability"
    const val SYSTEM = "system"
    const val PLUGINS = "plugins"
}

private fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject

private fun JsonObject?.str(key: String): String =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

private fun JsonObject?.bool(key: String, fallback: Boolean = false): Boolean =
    (this?.get(key) as? JsonPrimitive)?.booleanOrNull ?: fallback

private fun JsonObject?.lines(key: String): String =
    (this?.get(key) as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?.joinToString("\n")
        .orEmpty()

private fun JsonObject?.csv(key: String): String =
    (this?.get(key) as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?.joinToString(", ")
        .orEmpty()

private fun JsonObject?.has(key: String): Boolean = this?.containsKey(key) == true

enum class HeaderStrategy(val key: String) {
    ALIAS("aliasHeadersStrategy"),
    UNDERSCORE("underscoreHeadersStrategy"),
    UNSUPPORTED("underscoreHeadersStrategy"),
    UNKNOWN("underscoreHeadersStrategy");

    val editable: Boolean get() = this == ALIAS || this == UNDERSCORE

    val options: List<Pair<String, UiText>>
        get() = listOf(
            "" to UiText.of(R.string.static_option_keep_default),
            "delete" to UiText.of(
                if (this == ALIAS) R.string.static_option_alias_delete else R.string.static_option_underscore_delete,
            ),
            "reject" to UiText.of(
                if (this == ALIAS) R.string.static_option_alias_reject else R.string.static_option_underscore_reject,
            ),
        )

    fun options(globalValue: String, current: String): List<Pair<String, UiText>> {
        val inherited = this == ALIAS && globalValue.isNotEmpty()
        return buildList {
            add(
                "" to if (inherited) {
                    UiText.of(R.string.static_option_use_global_default, globalValue)
                } else {
                    UiText.of(R.string.static_option_keep_default)
                },
            )
            if (inherited || current == "keep") add("keep" to UiText.of(R.string.static_option_alias_keep))
            addAll(options.drop(1))
        }
    }

    companion object {
        const val GLOBAL_KEY = "aliasHeadersStrategy"

        private val semver = Regex("""(\d+)\.(\d+)\.(\d+)""")

        fun supportsGlobal(version: String?): Boolean {
            val parts = semver.find(version.orEmpty())?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: return false }
                ?: return false
            val (major, minor, patch) = parts
            return major > 3 || (major == 3 && (minor > 7 || (minor == 7 && patch >= 17)))
        }

        fun forVersion(version: String?): HeaderStrategy {
            val parts = semver.find(version.orEmpty())?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: return UNKNOWN }
                ?: return UNKNOWN
            val (major, minor, patch) = parts
            return when {
                major > 3 || (major == 3 && minor > 7) -> ALIAS
                major < 3 || minor < 7 -> UNSUPPORTED
                patch >= 12 -> ALIAS
                patch >= 6 -> UNDERSCORE
                else -> UNSUPPORTED
            }
        }
    }
}

data class EntrypointForm(
    val name: String = "",
    val address: String = "",
    val redirectTo: String = "",
    val http3: Boolean = false,
    val headersStrategy: String = "",
    val headersStrategyKey: String = "",
    val trustedIps: String = "",
    val proxyTrustedIps: String = "",
    val forwardedInsecure: Boolean = false,
    val proxyInsecure: Boolean = false,
    val middlewares: String = "",
    val tlsEnabled: Boolean = false,
    val tlsCertResolver: String = "",
    val tlsOptions: String = "",
    val asDefault: Boolean = false,
    val readTimeout: String = "",
    val writeTimeout: String = "",
    val idleTimeout: String = "",
) {
    fun data(strategy: HeaderStrategy): JsonObject = buildJsonObject {
        put("address", JsonPrimitive(address.trim()))
        put("redirect_to", JsonPrimitive(redirectTo.trim()))
        put("http3", JsonPrimitive(http3))
        put("underscore_headers", JsonPrimitive(if (strategy == HeaderStrategy.UNSUPPORTED) "" else headersStrategy))
        put(
            "headers_strategy_key",
            JsonPrimitive(if (strategy == HeaderStrategy.UNKNOWN) headersStrategyKey.ifEmpty { strategy.key } else strategy.key),
        )
        put("trusted_ips", JsonPrimitive(trustedIps))
        put("forwarded_insecure", JsonPrimitive(forwardedInsecure))
        put("proxy_trusted_ips", JsonPrimitive(proxyTrustedIps))
        put("proxy_insecure", JsonPrimitive(proxyInsecure))
        put("middlewares", JsonPrimitive(middlewares))
        put("tls_enabled", JsonPrimitive(tlsEnabled))
        put("tls_cert_resolver", JsonPrimitive(tlsCertResolver.trim()))
        put("tls_options", JsonPrimitive(tlsOptions.trim()))
        put("as_default", JsonPrimitive(asDefault))
        put("read_timeout", JsonPrimitive(readTimeout.trim()))
        put("write_timeout", JsonPrimitive(writeTimeout.trim()))
        put("idle_timeout", JsonPrimitive(idleTimeout.trim()))
    }

    companion object {
        fun read(name: String, entry: JsonObject?): EntrypointForm {
            val http = entry.obj("http")
            val tls = http.obj("tls")
            val forwarded = entry.obj("forwardedHeaders")
            val proxy = entry.obj("proxyProtocol")
            val timeouts = entry.obj("transport").obj("respondingTimeouts")
            val strategyKey = listOf(HeaderStrategy.ALIAS.key, HeaderStrategy.UNDERSCORE.key)
                .firstOrNull { http.str(it).isNotEmpty() }
                .orEmpty()
            return EntrypointForm(
                name = name,
                address = entry.str("address"),
                redirectTo = http.obj("redirections").obj("entryPoint").str("to"),
                http3 = entry.has("http3"),
                headersStrategy = http.str(strategyKey),
                headersStrategyKey = strategyKey,
                trustedIps = forwarded.lines("trustedIPs"),
                proxyTrustedIps = proxy.lines("trustedIPs"),
                forwardedInsecure = forwarded.bool("insecure"),
                proxyInsecure = proxy.bool("insecure"),
                middlewares = http.csv("middlewares"),
                tlsEnabled = http.has("tls"),
                tlsCertResolver = tls.str("certResolver"),
                tlsOptions = tls.str("options"),
                asDefault = entry.bool("asDefault"),
                readTimeout = timeouts.str("readTimeout"),
                writeTimeout = timeouts.str("writeTimeout"),
                idleTimeout = timeouts.str("idleTimeout"),
            )
        }
    }
}

data class ResolverForm(
    val name: String = "",
    val email: String = "",
    val storage: String = "/acme.json",
    val challengeType: String = "dnsChallenge",
    val provider: String = "",
    val httpEntrypoint: String = "web",
    val caServer: String = "",
    val keyType: String = "",
    val eabKid: String = "",
    val eabHmac: String = "",
    val dnsResolvers: String = "",
    val dnsDelay: String = "",
    val dnsDisableChecks: Boolean = false,
    val reuseKey: Boolean = true,
) {
    fun shows38(supported: Boolean): Boolean = supported || !reuseKey

    fun data(send38: Boolean = false): JsonObject = buildJsonObject {
        if (send38) put("reuse_private_key", JsonPrimitive(reuseKey))
        put("email", JsonPrimitive(email.trim()))
        put("storage", JsonPrimitive(storage.trim()))
        put("challenge_type", JsonPrimitive(challengeType))
        put("provider", JsonPrimitive(provider.trim()))
        put("http_entrypoint", JsonPrimitive(httpEntrypoint.trim()))
        put("ca_server", JsonPrimitive(caServer.trim()))
        put("key_type", JsonPrimitive(keyType))
        put("eab_kid", JsonPrimitive(eabKid.trim()))
        put("eab_hmac", JsonPrimitive(eabHmac.trim()))
        put("dns_resolvers", JsonPrimitive(dnsResolvers))
        put("dns_delay", JsonPrimitive(dnsDelay.trim()))
        put("dns_disable_checks", JsonPrimitive(dnsDisableChecks))
    }

    companion object {
        fun read(name: String, entry: JsonObject?): ResolverForm {
            val acme = entry.obj("acme")
            val dns = acme.obj("dnsChallenge")
            val challenge = when {
                acme.has("httpChallenge") -> "httpChallenge"
                acme.has("tlsChallenge") -> "tlsChallenge"
                else -> "dnsChallenge"
            }
            return ResolverForm(
                name = name,
                email = acme.str("email"),
                storage = acme.str("storage").ifEmpty { "/acme.json" },
                challengeType = challenge,
                provider = dns.str("provider"),
                httpEntrypoint = acme.obj("httpChallenge").str("entryPoint").ifEmpty { "web" },
                caServer = acme.str("caServer"),
                keyType = acme.str("keyType"),
                eabKid = acme.obj("eab").str("kid"),
                eabHmac = acme.obj("eab").str("hmacEncoded"),
                dnsResolvers = dns.lines("resolvers"),
                dnsDelay = dns.obj("propagation").str("delayBeforeChecks"),
                dnsDisableChecks = dns.obj("propagation").bool("disableChecks"),
                reuseKey = acme.bool("reusePrivateKey", true),
            )
        }

        val challengeOptions = listOf(
            "dnsChallenge" to UiText.of(R.string.static_option_challenge_dns),
            "httpChallenge" to UiText.of(R.string.static_option_challenge_http),
            "tlsChallenge" to UiText.of(R.string.static_option_challenge_tls),
        )

        val keyTypeOptions = listOf(
            "" to UiText.of(R.string.static_option_key_default),
            "EC256" to UiText.Raw("EC256"),
            "EC384" to UiText.Raw("EC384"),
            "RSA2048" to UiText.Raw("RSA2048"),
            "RSA3072" to UiText.Raw("RSA3072"),
            "RSA4096" to UiText.Raw("RSA4096"),
            "RSA8192" to UiText.Raw("RSA8192"),
        )
    }
}

data class StaticPluginForm(
    val name: String = "",
    val moduleName: String = "",
    val version: String = "",
    val local: Boolean = false,
) {
    fun data(): JsonObject = buildJsonObject {
        put("moduleName", JsonPrimitive(moduleName.trim()))
        put("version", JsonPrimitive(version.trim()))
        put("local", JsonPrimitive(local))
    }
}

data class ProvidersForm(
    val docker: Boolean = false,
    val dockerEndpoint: String = "",
    val dockerExposedByDefault: Boolean = true,
    val dockerWatch: Boolean = true,
    val file: Boolean = false,
    val fileDirectory: String = "",
    val fileWatch: Boolean = true,
    val throttle: String = "",
) {
    fun data(): JsonObject = buildJsonObject {
        put("docker", JsonPrimitive(docker))
        put("dockerEndpoint", JsonPrimitive(dockerEndpoint.trim()))
        put("dockerExposedByDefault", JsonPrimitive(dockerExposedByDefault))
        put("dockerWatch", JsonPrimitive(dockerWatch))
        put("file", JsonPrimitive(file))
        put("fileDirectory", JsonPrimitive(fileDirectory.trim()))
        put("fileWatch", JsonPrimitive(fileWatch))
        put("providers_throttle", JsonPrimitive(throttle.trim()))
    }

    companion object {
        fun read(providers: JsonObject?): ProvidersForm {
            val docker = providers.obj("docker")
            val file = providers.obj("file")
            return ProvidersForm(
                docker = providers.has("docker"),
                dockerEndpoint = docker.str("endpoint"),
                dockerExposedByDefault = docker.bool("exposedByDefault", true),
                dockerWatch = docker.bool("watch", true),
                file = providers.has("file"),
                fileDirectory = file.str("directory"),
                fileWatch = file.bool("watch", true),
                throttle = providers.str("providersThrottleDuration"),
            )
        }

        fun others(providers: JsonObject?): List<String> =
            providers?.keys.orEmpty()
                .filterNot { it == "docker" || it == "file" || it == "providersThrottleDuration" }
                .sorted()
    }
}

data class ApiForm(
    val enabled: Boolean = false,
    val dashboard: Boolean = true,
    val insecure: Boolean = false,
    val debug: Boolean = false,
) {
    fun data(): JsonObject = buildJsonObject {
        put("enabled", JsonPrimitive(enabled))
        put("dashboard", JsonPrimitive(dashboard))
        put("insecure", JsonPrimitive(insecure))
        put("debug", JsonPrimitive(debug))
    }

    companion object {
        fun read(root: JsonObject?): ApiForm {
            val api = root.obj("api")
            return ApiForm(
                enabled = root.has("api"),
                dashboard = api?.get("dashboard")?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: true,
                insecure = api.bool("insecure"),
                debug = api.bool("debug"),
            )
        }
    }
}

data class LogForm(
    val level: String = "ERROR",
    val logFormat: String = "",
    val logFile: String = "",
    val maxSize: String = "",
    val maxBackups: String = "",
    val maxAge: String = "",
    val compress: Boolean = false,
    val accessLog: Boolean = false,
    val accessLogPath: String = "",
    val alFormat: String = "",
    val alStatusCodes: String = "",
    val alMinDuration: String = "",
    val alBuffering: String = "",
    val alHeadersMode: String = "",
    val alRetry: Boolean = false,
) {
    fun data(): JsonObject = buildJsonObject {
        put("level", JsonPrimitive(level))
        put("log_format", JsonPrimitive(logFormat))
        put("log_file", JsonPrimitive(logFile.trim()))
        put("log_max_size", JsonPrimitive(maxSize.trim()))
        put("log_max_backups", JsonPrimitive(maxBackups.trim()))
        put("log_max_age", JsonPrimitive(maxAge.trim()))
        put("log_compress", JsonPrimitive(compress))
        put("accessLog", JsonPrimitive(accessLog))
        put("accessLogPath", JsonPrimitive(accessLogPath.trim()))
        put("al_format", JsonPrimitive(alFormat))
        put("al_status_codes", JsonPrimitive(alStatusCodes))
        put("al_min_duration", JsonPrimitive(alMinDuration.trim()))
        put("al_buffering", JsonPrimitive(alBuffering.trim()))
        put("al_headers_mode", JsonPrimitive(alHeadersMode))
        put("al_retry", JsonPrimitive(alRetry))
    }

    companion object {
        fun read(root: JsonObject?): LogForm {
            val log = root.obj("log")
            val access = root.obj("accessLog")
            val filters = access.obj("filters")
            return LogForm(
                level = log.str("level").uppercase().ifEmpty { "ERROR" },
                logFormat = if (log.str("format").equals("json", true)) "json" else "",
                logFile = log.str("filePath"),
                maxSize = log.str("maxSize"),
                maxBackups = log.str("maxBackups"),
                maxAge = log.str("maxAge"),
                compress = log.bool("compress"),
                accessLog = root.has("accessLog"),
                accessLogPath = access.str("filePath"),
                alFormat = if (access.str("format").equals("json", true)) "json" else "",
                alStatusCodes = filters.csv("statusCodes"),
                alMinDuration = filters.str("minDuration"),
                alBuffering = access.str("bufferingSize"),
                alHeadersMode = access.obj("fields").obj("headers").str("defaultMode"),
                alRetry = filters.bool("retryAttempts"),
            )
        }

        val levels = listOf("DEBUG", "INFO", "WARN", "ERROR")
        val formats = listOf("" to UiText.of(R.string.static_option_format_text), "json" to UiText.Raw("JSON"))
        val accessFormats = listOf("" to UiText.of(R.string.static_option_format_clf), "json" to UiText.Raw("JSON"))
        val headerModes = listOf(
            "" to UiText.of(R.string.static_option_headers_drop),
            "keep" to UiText.of(R.string.static_option_headers_keep),
            "redact" to UiText.of(R.string.static_option_headers_redact),
        )
    }
}

data class ObservabilityForm(
    val ping: Boolean = false,
    val prometheus: Boolean = false,
    val promEpLabels: Boolean = true,
    val promRouterLabels: Boolean = false,
    val promSvcLabels: Boolean = true,
    val tracing: Boolean = false,
    val traceService: String = "",
    val traceSample: String = "",
    val traceEndpoint: String = "",
) {
    fun data(): JsonObject = buildJsonObject {
        put("ping", JsonPrimitive(ping))
        put("prometheus", JsonPrimitive(prometheus))
        put("prom_ep_labels", JsonPrimitive(promEpLabels))
        put("prom_router_labels", JsonPrimitive(promRouterLabels))
        put("prom_svc_labels", JsonPrimitive(promSvcLabels))
        put("tracing", JsonPrimitive(tracing))
        put("trace_service", JsonPrimitive(traceService.trim()))
        put("trace_sample", JsonPrimitive(traceSample.trim()))
        put("trace_endpoint", JsonPrimitive(traceEndpoint.trim()))
    }

    companion object {
        fun read(root: JsonObject?): ObservabilityForm {
            val prom = root.obj("metrics").obj("prometheus")
            val tracing = root.obj("tracing")
            return ObservabilityForm(
                ping = root.has("ping"),
                prometheus = root.obj("metrics").has("prometheus"),
                promEpLabels = prom.bool("addEntryPointsLabels", true),
                promRouterLabels = prom.bool("addRoutersLabels", false),
                promSvcLabels = prom.bool("addServicesLabels", true),
                tracing = root.has("tracing"),
                traceService = tracing.str("serviceName"),
                traceSample = tracing.str("sampleRate"),
                traceEndpoint = tracing.obj("otlp").obj("http").str("endpoint"),
            )
        }
    }
}

data class SystemForm(
    val checkNewVersion: Boolean = true,
    val sendUsage: Boolean = false,
    val globalAliasHeaders: String = "",
    val ruleSyntax: String = "",
    val stInsecure: Boolean = false,
    val stRootCAs: String = "",
    val stMaxIdle: String = "",
    val stDial: String = "",
    val stRespHeader: String = "",
    val stIdleConn: String = "",
    val pluginRuntime: String = "",
    val stTls: TransportTlsForm = TransportTlsForm(),
    val tcpStTls: TransportTlsForm = TransportTlsForm(),
    val strictHttpSt: Boolean = false,
) {
    fun shows38(supported: Boolean): Boolean = supported || pluginRuntime.isNotEmpty()

    fun tlsProblem(): UiText? =
        stTls.problem(withCurves = true, needsMax = false) ?: tcpStTls.problem(withCurves = true, needsMax = false)

    fun data(send38: Boolean = false, showGlobalAlias: Boolean = false, sendTls: Boolean = false): JsonObject = buildJsonObject {
        if (send38) put("plugin_runtime", JsonPrimitive(pluginRuntime))
        if (sendTls) {
            stTls.json("st").forEach { (key, value) -> put(key, value) }
            tcpStTls.json("tcp_st").forEach { (key, value) -> put(key, value) }
            put("strict_http_st", JsonPrimitive(strictHttpSt))
        }
        put("check_new_version", JsonPrimitive(checkNewVersion))
        put("send_usage", JsonPrimitive(sendUsage))
        if (showGlobalAlias) put("global_alias_headers", JsonPrimitive(globalAliasHeaders))
        put("rule_syntax", JsonPrimitive(ruleSyntax))
        put("st_insecure", JsonPrimitive(stInsecure))
        put("st_root_cas", JsonPrimitive(stRootCAs))
        put("st_max_idle", JsonPrimitive(stMaxIdle.trim()))
        put("st_dial", JsonPrimitive(stDial.trim()))
        put("st_resp_header", JsonPrimitive(stRespHeader.trim()))
        put("st_idle_conn", JsonPrimitive(stIdleConn.trim()))
    }

    companion object {
        fun read(root: JsonObject?): SystemForm {
            val global = root.obj("global")
            val transport = root.obj("serversTransport")
            val timeouts = transport.obj("forwardingTimeouts")
            return SystemForm(
                checkNewVersion = global.bool("checkNewVersion", true),
                sendUsage = global.bool("sendAnonymousUsage", false),
                globalAliasHeaders = global.str(HeaderStrategy.GLOBAL_KEY),
                ruleSyntax = root.obj("core").str("defaultRuleSyntax"),
                stInsecure = transport.bool("insecureSkipVerify"),
                stRootCAs = transport.lines("rootCAs"),
                stMaxIdle = transport.str("maxIdleConnsPerHost"),
                stDial = timeouts.str("dialTimeout"),
                stRespHeader = timeouts.str("responseHeaderTimeout"),
                stIdleConn = timeouts.str("idleConnTimeout"),
                pluginRuntime = root.obj("experimental").str("defaultRuntimeVersion").takeIf { it == "v2" }.orEmpty(),
                stTls = TransportTlsForm.read(transport),
                tcpStTls = TransportTlsForm.read(root.obj("tcpServersTransport").obj("tls")),
                strictHttpSt = (root.obj("core")?.get("strictHTTPServersTransport") as? JsonPrimitive)
                    ?.let { !it.isString && it.booleanOrNull == true } == true,
            )
        }

        val pluginRuntimeOptions = listOf(
            "" to UiText.Raw("Yaegi v1"),
            "v2" to UiText.Raw("Yaegi v2"),
        )

        val ruleSyntaxOptions = listOf(
            "" to UiText.of(R.string.static_option_syntax_v3),
            "v2" to UiText.of(R.string.static_option_syntax_v2),
        )
    }
}

object StaticEntries {

    fun entrypoints(root: JsonObject?): List<Pair<String, JsonObject>> = named(root.obj("entryPoints"))

    fun resolvers(root: JsonObject?): List<Pair<String, JsonObject>> =
        named(root.obj("certificatesResolvers"))

    fun plugins(root: JsonObject?): List<Triple<String, String, Boolean>> {
        val experimental = root.obj("experimental")
        val declared = named(experimental.obj("plugins")).map {
            Triple(it.first, it.second.str("moduleName"), false)
        }
        val local = named(experimental.obj("localPlugins")).map {
            Triple(it.first, it.second.str("moduleName"), true)
        }
        return declared + local
    }

    private fun named(section: JsonObject?): List<Pair<String, JsonObject>> =
        section?.entries.orEmpty().mapNotNull { (key, value) ->
            (value as? JsonObject)?.let { key to it }
        }
}
