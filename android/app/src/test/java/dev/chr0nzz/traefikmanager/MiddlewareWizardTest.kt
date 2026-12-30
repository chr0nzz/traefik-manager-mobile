package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.MiddlewareDef
import dev.chr0nzz.traefikmanager.data.model.MiddlewareTemplates
import dev.chr0nzz.traefikmanager.data.model.MiddlewareUsage
import dev.chr0nzz.traefikmanager.data.model.Route
import dev.chr0nzz.traefikmanager.data.model.WizardValues
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiddlewareWizardTest {

    private fun build(
        id: String,
        text: Map<String, String> = emptyMap(),
        toggles: Map<String, Boolean> = emptyMap(),
    ): String {
        val wizard = MiddlewareTemplates.byId(id) ?: error("no wizard $id")
        return wizard.build(WizardValues(text, toggles, wizard.fields))
    }

    @Test
    fun `all built-in templates exist and are grouped`() {
        assertEquals(31, MiddlewareTemplates.all.size)
        assertEquals(
            listOf("Auth", "Security", "Routing", "Advanced"),
            MiddlewareTemplates.categories,
        )
        MiddlewareTemplates.all.forEach { wizard ->
            assertTrue(wizard.id, wizard.category in MiddlewareTemplates.categories)
            assertTrue(wizard.id, wizard.fields.isNotEmpty())
        }
    }

    @Test
    fun `basic auth matches the web output`() {
        assertEquals(
            "basicAuth:\n  users:\n    - \"admin:\$apr1\$x\$y\"\n  realm: \"My Area\"",
            build(
                "basicAuth",
                mapOf("users" to "admin:\$apr1\$x\$y", "realm" to "My Area"),
            ),
        )
    }

    @Test
    fun `basic auth omits the realm when blank`() {
        assertEquals(
            "basicAuth:\n  users:\n    - \"a:b\"",
            build("basicAuth", mapOf("users" to "a:b")),
        )
    }

    @Test
    fun `forward auth defaults trust to true and omits an invalid max body`() {
        assertEquals(
            "forwardAuth:\n  address: \"http://auth:4181\"\n  trustForwardHeader: true" +
                "\n  maxResponseBodySize: 4096",
            build("forwardAuth", mapOf("address" to "http://auth:4181")),
        )
        val withBody = build(
            "forwardAuth",
            mapOf("address" to "http://a", "maxBody" to "not-a-number"),
        )
        assertTrue(withBody, !withBody.contains("maxResponseBodySize"))
    }

    @Test
    fun `the authentik variant prefills its address and headers`() {
        val yaml = build("forwardAuthAuthentik")
        assertTrue(yaml, yaml.contains("outpost.goauthentik.io"))
        assertTrue(yaml, yaml.contains("X-authentik-username"))
    }

    @Test
    fun `gatekeeper composes the verify url and pins Authorization first`() {
        val yaml = build(
            "forwardAuthGatekeeper",
            text = mapOf("url" to "https://auth.example.com/", "rule" to "admin", "headers" to "X-User"),
            toggles = mapOf("authorization" to true),
        )
        assertTrue(yaml, yaml.contains("\"https://auth.example.com/auth/verify?rule=admin\""))
        val authIndex = yaml.indexOf("Authorization")
        val userIndex = yaml.indexOf("X-User")
        assertTrue("Authorization must come first", authIndex in 1..<userIndex)
    }

    @Test
    fun `ip allow list honours the strategy`() {
        assertEquals(
            "ipAllowList:\n  sourceRange:\n    - \"10.0.0.0/8\"",
            build("ipAllowList", mapOf("cidrs" to "10.0.0.0/8")),
        )
        assertTrue(
            build("ipAllowList", mapOf("cidrs" to "10.0.0.0/8", "strategy" to "depth", "depth" to "2"))
                .endsWith("ipStrategy:\n    depth: 2"),
        )
        assertTrue(
            build("ipAllowList", mapOf("cidrs" to "10.0.0.0/8", "strategy" to "depth", "depth" to "0"))
                .endsWith("depth: 1"),
        )
        assertTrue(
            build(
                "ipAllowList",
                mapOf("cidrs" to "10.0.0.0/8", "strategy" to "excluded", "excluded" to "1.1.1.1/32"),
            ).contains("excludedIPs:\n      - \"1.1.1.1/32\""),
        )
    }

    @Test
    fun `the private ranges variant prefills the RFC1918 blocks`() {
        val yaml = build("ipAllowListPrivate")
        assertTrue(yaml, yaml.contains("10.0.0.0/8"))
        assertTrue(yaml, yaml.contains("192.168.0.0/16"))
    }

    @Test
    fun `secure headers emit only the ticked options`() {
        assertEquals(
            "headers:\n  sslRedirect: true\n  contentTypeNosniff: true",
            build(
                "secureHeaders",
                toggles = mapOf(
                    "ssl" to true, "hsts" to false, "nosniff" to true,
                    "xss" to false, "frame" to false, "referrer" to false,
                ),
            ),
        )
    }

    @Test
    fun `hsts sub-options only appear when hsts is on`() {
        val yaml = build(
            "secureHeaders",
            toggles = mapOf(
                "ssl" to false, "hsts" to true, "subdomains" to true, "preload" to false,
                "nosniff" to false, "xss" to false, "frame" to false, "referrer" to false,
            ),
        )
        assertTrue(yaml, yaml.contains("stsSeconds: 315360000"))
        assertTrue(yaml, yaml.contains("stsIncludeSubdomains: true"))
        assertTrue(yaml, !yaml.contains("stsPreload"))
    }

    @Test
    fun `encoded characters collapses to an empty map when nothing is ticked`() {
        assertEquals("encodedCharacters: {}", build("encodedCharacters"))
        assertEquals(
            "encodedCharacters:\n  allowEncodedSlash: true",
            build("encodedCharacters", toggles = mapOf("allowEncodedSlash" to true)),
        )
    }

    @Test
    fun `chain and scopes are unquoted lists`() {
        assertEquals(
            "chain:\n  middlewares:\n    - redirect-https\n    - secure-headers",
            build("chain", mapOf("middlewares" to "redirect-https\nsecure-headers")),
        )
    }

    @Test
    fun `numeric defaults are applied when a field is left blank`() {
        assertEquals("inFlightReq:\n  amount: 10", build("inFlightReq"))
        assertEquals("compress:\n  minResponseBodyBytes: 1200", build("compress"))
        assertEquals("retry:\n  attempts: 4\n  initialInterval: 100ms", build("retry"))
        assertEquals(
            "rateLimit:\n  average: 100\n  burst: 50\n  period: 1s",
            build("rateLimit"),
        )
    }

    @Test
    fun `oidc builds the plugin block with claim headers`() {
        val yaml = build(
            "oidcAuth",
            mapOf(
                "providerUrl" to "https://idp.example.com",
                "clientId" to "abc",
                "headers" to "X-User: preferred_username",
            ),
        )
        assertTrue(yaml, yaml.startsWith("plugin:\n  traefik-oidc-auth:"))
        assertTrue(yaml, yaml.contains("Url: \"https://idp.example.com\""))
        assertTrue(yaml, yaml.contains("MaxAge: 86400"))
        assertTrue(yaml, yaml.contains(".claims.preferred_username"))
    }

    @Test
    fun `quotes and backslashes are escaped rather than breaking the yaml`() {
        val yaml = build("addPrefix", mapOf("prefix" to """/a"b\c"""))
        assertEquals("""addPrefix:
  prefix: "/a\"b\\c"""", yaml)
    }

    @Test
    fun `every wizard produces something parseable-looking for its defaults`() {
        MiddlewareTemplates.all.forEach { wizard ->
            val yaml = wizard.build(WizardValues(emptyMap(), emptyMap(), wizard.fields))
            assertTrue("${wizard.id} produced blank yaml", yaml.isNotBlank())
            assertTrue("${wizard.id} has no top-level key", yaml.trimStart().contains(":"))
            assertTrue("${wizard.id} must not nest under http:", !yaml.startsWith("http:"))
        }
    }

    @Test
    fun `the kind is read from the first yaml key`() {
        assertEquals("forwardAuth", MiddlewareTemplates.kindOf("forwardAuth:\n  address: \"x\""))
        assertEquals("headers", MiddlewareTemplates.kindOf("# comment\nheaders:\n  frameDeny: true"))
        assertEquals("middleware", MiddlewareTemplates.kindOf(""))
    }

    @Test
    fun `usage counts routes, entry points and chain members`() {
        val routes = listOf(
            Route(
                id = "r1",
                name = "a",
                middlewares = JsonArray(listOf(JsonPrimitive("auth@file"))),
                entrypointMiddlewares = listOf("crowdsec@file"),
            ),
            Route(id = "r2", name = "b", middlewares = JsonArray(listOf(JsonPrimitive("bundle")))),
        )
        val middlewares = listOf(
            MiddlewareDef(name = "auth", yaml = "forwardAuth:\n  address: \"x\"\n"),
            MiddlewareDef(name = "crowdsec", yaml = "plugin:\n  crowdsec: {}\n"),
            MiddlewareDef(name = "bundle", yaml = "chain:\n  middlewares:\n    - inner\n"),
            MiddlewareDef(name = "inner", yaml = "headers:\n  frameDeny: true\n"),
            MiddlewareDef(name = "orphan", yaml = "compress: {}\n"),
        )

        val counts = MiddlewareUsage.countsFor(routes, middlewares)

        assertEquals(1, counts["http:auth"])
        assertEquals(1, counts["http:crowdsec"])
        assertEquals(1, counts["http:bundle"])
        assertEquals(1, counts["http:inner"])
        assertEquals(0, counts["http:orphan"])
        assertNotNull(counts["http:orphan"])
    }
}

class NewWizardYamlTest {

    private fun build(id: String, text: Map<String, String> = emptyMap(), toggles: Map<String, Boolean> = emptyMap()): String {
        val wizard = MiddlewareTemplates.all.first { it.id == id }
        return wizard.build(WizardValues(text, toggles, wizard.fields))
    }

    @Test
    fun `strip prefix regex lists every line`() {
        assertEquals(
            "stripPrefixRegex:\n  regex:\n    - \"^/api/v[0-9]+\"\n    - \"^/legacy\"",
            build("stripPrefixRegex", mapOf("regex" to "^/api/v[0-9]+\n^/legacy")),
        )
    }

    @Test
    fun `replace path regex always emits both keys`() {
        assertEquals(
            "replacePathRegex:\n  regex: \"^/foo/(.*)\"\n  replacement: \"/bar/\$1\"",
            build("replacePathRegex", mapOf("regex" to "^/foo/(.*)", "replacement" to "/bar/\$1")),
        )
    }

    @Test
    fun `errors omits the query when it is blank`() {
        assertEquals(
            "errors:\n  status:\n    - \"500-599\"\n  service: \"error-pages\"",
            build("errors", mapOf("status" to "500-599", "service" to "error-pages")),
        )
    }

    @Test
    fun `errors keeps the query when it is set`() {
        assertEquals(
            "errors:\n  status:\n    - \"404\"\n  service: \"pages\"\n  query: \"/{status}.html\"",
            build("errors", mapOf("status" to "404", "service" to "pages", "query" to "/{status}.html")),
        )
    }

    @Test
    fun `content type writes the flag either way`() {
        assertEquals("contentType:\n  autoDetect: false", build("contentType"))
        assertEquals(
            "contentType:\n  autoDetect: true",
            build("contentType", toggles = mapOf("autoDetect" to true)),
        )
    }

    @Test
    fun `grpc web lists the origins`() {
        assertEquals(
            "grpcWeb:\n  allowOrigins:\n    - \"https://app.example.com\"\n    - \"*\"",
            build("grpcWeb", mapOf("allowOrigins" to "https://app.example.com\n*")),
        )
    }

    @Test
    fun `pass tls client cert omits the info block until it is asked for`() {
        assertEquals("passTLSClientCert:\n  pem: true", build("passTLSClientCert"))
    }

    @Test
    fun `pass tls client cert nests the info fields in the server's order`() {
        val yaml = build(
            "passTLSClientCert",
            toggles = mapOf(
                "info" to true,
                "serial" to true,
                "notAfter" to true,
                "subjectCN" to true,
                "issuerCN" to true,
            ),
        )
        assertEquals(
            "passTLSClientCert:\n  pem: true\n  info:\n    serialNumber: true\n    notAfter: true" +
                "\n    subject:\n      commonName: true\n    issuer:\n      commonName: true",
            yaml,
        )
    }

    @Test
    fun `pass tls client cert defaults to the subject common name`() {
        assertEquals(
            "passTLSClientCert:\n  pem: true\n  info:\n    subject:\n      commonName: true",
            build("passTLSClientCert", toggles = mapOf("info" to true)),
        )
    }
}

class ForwardAuthBodyLimitTest {

    private fun build(
        id: String,
        text: Map<String, String> = emptyMap(),
        toggles: Map<String, Boolean> = emptyMap(),
    ): String {
        val wizard = MiddlewareTemplates.byId(id) ?: error("no wizard $id")
        return wizard.build(WizardValues(text, toggles, wizard.fields))
    }

    private val variants = listOf(
        "forwardAuth" to mapOf("address" to "http://auth:4181"),
        "forwardAuthAuthentik" to emptyMap(),
        "forwardAuthAuthelia" to emptyMap(),
        "forwardAuthGatekeeper" to mapOf("url" to "https://auth.example.com"),
    )

    @Test
    fun `every forward auth wizard sets the limit by default`() {
        variants.forEach { (id, text) ->
            val yaml = build(id, text)
            assertTrue("$id: $yaml", yaml.contains("maxResponseBodySize: 4096"))
        }
    }

    @Test
    fun `a typed value wins over the default`() {
        val yaml = build("forwardAuth", mapOf("address" to "http://a", "maxBody" to "8192"))
        assertTrue(yaml, yaml.contains("maxResponseBodySize: 8192"))
    }

    @Test
    fun `clearing the field omits the key`() {
        val yaml = build("forwardAuth", mapOf("address" to "http://a", "maxBody" to ""))
        assertTrue(yaml, !yaml.contains("maxResponseBodySize"))
    }

    @Test
    fun `a non-numeric value is still refused`() {
        val yaml = build("forwardAuth", mapOf("address" to "http://a", "maxBody" to "lots"))
        assertTrue(yaml, !yaml.contains("maxResponseBodySize"))
    }
}
