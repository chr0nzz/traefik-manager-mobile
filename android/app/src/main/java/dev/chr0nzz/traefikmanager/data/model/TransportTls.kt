package dev.chr0nzz.traefikmanager.data.model

import dev.chr0nzz.traefikmanager.R
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class TransportTlsGate(
    val versions: Boolean = false,
    val curves: Boolean = false,
    val sans: Boolean = false,
    val tcp: Boolean = false,
)

enum class PqClass { Default, Classic, Preferred, Strict }

data class PqShare(val tls: Int = 0, val pq: Int = 0) {
    val classic: Int get() = tls - pq
    val percent: Int? get() = if (tls > 0) Math.round(pq * 100f / tls) else null
}

data class TransportTlsForm(
    val minVersion: String = "",
    val maxVersion: String = "",
    val cipherSuites: String = "",
    val curves: String = "",
) {
    val pqClass: PqClass get() = TransportTls.pqClass(curves)

    fun pqCompatible(): TransportTlsForm = copy(curves = "")

    fun pqStrict(): TransportTlsForm = copy(
        minVersion = "VersionTLS13",
        maxVersion = if (maxVersion.isNotEmpty() && maxVersion != "VersionTLS13") "" else maxVersion,
        curves = TransportTls.PQ_HYBRIDS.joinToString("\n"),
    )

    fun strict(withCurves: Boolean): Boolean {
        if (minVersion == "VersionTLS13") return true
        if (!withCurves) return false
        val list = TransportTls.lines(curves)
        return list.isNotEmpty() && list.all { it in TransportTls.POST_QUANTUM_CURVES }
    }

    fun problem(withCurves: Boolean, needsMax: Boolean): UiText? {
        val min = minVersion.trim()
        val max = maxVersion.trim()
        if (min.isNotEmpty() && min !in TransportTls.VERSIONS) {
            return UiText.of(R.string.tls_error_unknown, "minVersion", min.take(80))
        }
        if (max.isNotEmpty() && max !in TransportTls.VERSIONS) {
            return UiText.of(R.string.tls_error_unknown, "maxVersion", max.take(80))
        }
        val badCipher = TransportTls.lines(cipherSuites).firstOrNull { it !in TransportTls.CIPHER_SUITES }
        if (badCipher != null) return UiText.of(R.string.tls_error_unknown, "cipherSuites", badCipher.take(80))
        if (withCurves) {
            val badCurve = TransportTls.lines(curves).firstOrNull { it !in TransportTls.CURVES }
            if (badCurve != null) return UiText.of(R.string.tls_error_unknown, "curvePreferences", badCurve.take(80))
        }
        if (min.isNotEmpty() && max.isNotEmpty() &&
            TransportTls.VERSIONS.indexOf(min) > TransportTls.VERSIONS.indexOf(max)
        ) {
            return UiText.of(R.string.tls_error_min_above_max)
        }
        if (needsMax && min.isNotEmpty() && max.isEmpty()) return UiText.of(R.string.tls_error_max_needed)
        return null
    }

    fun fields(prefix: String, withCurves: Boolean): List<Pair<String, String>> = buildList {
        add("${prefix}MinVersion" to minVersion.trim())
        add("${prefix}MaxVersion" to maxVersion.trim())
        add("${prefix}CipherSuites" to TransportTls.lines(cipherSuites).joinToString("\n"))
        if (withCurves) add("${prefix}CurvePreferences" to TransportTls.lines(curves).joinToString("\n"))
    }

    fun json(prefix: String): Map<String, JsonElement> = mapOf(
        "${prefix}_min_version" to JsonPrimitive(minVersion.trim()),
        "${prefix}_max_version" to JsonPrimitive(maxVersion.trim()),
        "${prefix}_cipher_suites" to JsonArray(TransportTls.lines(cipherSuites).map { JsonPrimitive(it) }),
        "${prefix}_curve_preferences" to JsonArray(TransportTls.lines(curves).map { JsonPrimitive(it) }),
    )

    companion object {
        fun of(min: String?, max: String?, ciphers: List<String>, curves: List<String>) = TransportTlsForm(
            minVersion = min.orEmpty(),
            maxVersion = max.orEmpty(),
            cipherSuites = ciphers.joinToString("\n"),
            curves = curves.joinToString("\n"),
        )

        fun read(block: JsonObject?): TransportTlsForm {
            val min = (block?.get("minVersion") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val max = (block?.get("maxVersion") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val ciphers = (block?.get("cipherSuites") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()
            val curves = (block?.get("curvePreferences") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()
            return of(min, max, ciphers, curves)
        }
    }
}

object TransportTls {
    val VERSIONS = listOf("VersionTLS10", "VersionTLS11", "VersionTLS12", "VersionTLS13")

    val CIPHER_SUITES = listOf(
        "TLS_RSA_WITH_RC4_128_SHA",
        "TLS_RSA_WITH_3DES_EDE_CBC_SHA",
        "TLS_RSA_WITH_AES_128_CBC_SHA",
        "TLS_RSA_WITH_AES_256_CBC_SHA",
        "TLS_RSA_WITH_AES_128_CBC_SHA256",
        "TLS_RSA_WITH_AES_128_GCM_SHA256",
        "TLS_RSA_WITH_AES_256_GCM_SHA384",
        "TLS_ECDHE_ECDSA_WITH_RC4_128_SHA",
        "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA",
        "TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA",
        "TLS_ECDHE_RSA_WITH_RC4_128_SHA",
        "TLS_ECDHE_RSA_WITH_3DES_EDE_CBC_SHA",
        "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA",
        "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA",
        "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256",
        "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256",
        "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
        "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256",
        "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
        "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384",
        "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305",
        "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256",
        "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305",
        "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256",
        "TLS_AES_128_GCM_SHA256",
        "TLS_AES_256_GCM_SHA384",
        "TLS_CHACHA20_POLY1305_SHA256",
        "TLS_FALLBACK_SCSV",
    )

    val PQ_HYBRIDS = listOf("X25519MLKEM768", "SecP256r1MLKEM768", "SecP384r1MLKEM1024")

    fun isPqCurve(curve: String): Boolean = curve.contains("mlkem", ignoreCase = true)

    fun pqClass(curves: String): PqClass {
        val list = lines(curves)
        if (list.isEmpty()) return PqClass.Default
        val pq = list.count { it in POST_QUANTUM_CURVES }
        return when {
            pq == list.size -> PqClass.Strict
            pq > 0 -> PqClass.Preferred
            else -> PqClass.Classic
        }
    }

    fun pqShare(curves: List<String>): PqShare {
        val tls = curves.filter { it.isNotEmpty() }
        return PqShare(tls = tls.size, pq = tls.count { isPqCurve(it) })
    }

    val POST_QUANTUM_CURVES = listOf(
        "X25519MLKEM768", "x25519mlkem768",
        "SecP256r1MLKEM768", "secp256r1mlkem768",
        "SecP384r1MLKEM1024", "secp384r1mlkem1024",
        "MLKEM1024", "mlkem1024",
    )

    val CURVES = listOf(
        "X25519", "x25519",
        "CurveP256", "secp256r1",
        "CurveP384", "secp384r1",
        "CurveP521", "secp521r1",
    ) + POST_QUANTUM_CURVES

    val CURVE_CHOICES = listOf(
        "X25519MLKEM768", "SecP256r1MLKEM768", "SecP384r1MLKEM1024", "MLKEM1024",
        "X25519", "CurveP256", "CurveP384", "CurveP521",
    )

    private val split = Regex("""[\s,]+""")
    private val semver = Regex("""(\d+)\.(\d+)\.(\d+)""")

    fun gate(traefikVersion: String?, managerVersion: String?): TransportTlsGate {
        val manager = atLeast(managerVersion, 1, 16, 3)
        return TransportTlsGate(
            sans = atLeast(traefikVersion, 3, 8, 0),
            tcp = TcpTransport.supported(managerVersion),
            versions = manager && atLeast(traefikVersion, 3, 7, 0),
            curves = manager && (
                atLeast(traefikVersion, 3, 8, 2) ||
                    (atLeast(traefikVersion, 3, 7, 22) && !atLeast(traefikVersion, 3, 8, 0))
                ),
        )
    }

    fun lines(text: String): List<String> {
        val out = mutableListOf<String>()
        for (item in text.split(split)) {
            val value = item.trim()
            if (value.isNotEmpty() && value !in out) out.add(value)
        }
        return out
    }

    fun label(version: String): String = when (version) {
        "VersionTLS10" -> "TLS 1.0"
        "VersionTLS11" -> "TLS 1.1"
        "VersionTLS12" -> "TLS 1.2"
        "VersionTLS13" -> "TLS 1.3"
        else -> version
    }

    private fun atLeast(version: String?, major: Int, minor: Int, patch: Int): Boolean {
        val match = semver.find(version.orEmpty()) ?: return false
        val found = match.groupValues.drop(1).map { it.toIntOrNull() ?: 0 }
        if (found[0] != major) return found[0] > major
        if (found[1] != minor) return found[1] > minor
        return found[2] >= patch
    }
}
