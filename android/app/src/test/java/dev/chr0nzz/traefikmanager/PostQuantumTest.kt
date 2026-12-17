package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.model.LogEntry
import dev.chr0nzz.traefikmanager.data.model.LogFormat
import dev.chr0nzz.traefikmanager.data.model.LogAnalytics
import dev.chr0nzz.traefikmanager.data.model.PqClass
import dev.chr0nzz.traefikmanager.data.model.TransportTls
import dev.chr0nzz.traefikmanager.data.model.TransportTlsForm
import dev.chr0nzz.traefikmanager.ui.logs.LogFacet
import dev.chr0nzz.traefikmanager.ui.logs.LogFacets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostQuantumTest {

    @Test
    fun `curve lists are classified like the web`() {
        assertEquals(PqClass.Default, TransportTls.pqClass(""))
        assertEquals(PqClass.Classic, TransportTls.pqClass("X25519\nCurveP256"))
        assertEquals(PqClass.Preferred, TransportTls.pqClass("X25519MLKEM768\nX25519"))
        assertEquals(PqClass.Strict, TransportTls.pqClass("X25519MLKEM768\nSecP256r1MLKEM768"))
    }

    @Test
    fun `the strict preset sets TLS 1_3, the hybrids and drops a lower maximum`() {
        val strict = TransportTlsForm(minVersion = "VersionTLS12", maxVersion = "VersionTLS12", curves = "X25519").pqStrict()
        assertEquals("VersionTLS13", strict.minVersion)
        assertEquals("", strict.maxVersion)
        assertEquals(TransportTls.PQ_HYBRIDS, TransportTls.lines(strict.curves))
        assertEquals(PqClass.Strict, strict.pqClass)
        val kept = TransportTlsForm(maxVersion = "VersionTLS13").pqStrict()
        assertEquals("VersionTLS13", kept.maxVersion)
    }

    @Test
    fun `the compatible preset only removes the curves`() {
        val form = TransportTlsForm(minVersion = "VersionTLS13", cipherSuites = "TLS_AES_128_GCM_SHA256", curves = "X25519")
        assertEquals(form.copy(curves = ""), form.pqCompatible())
    }

    @Test
    fun `the share counts only TLS requests`() {
        val share = TransportTls.pqShare(listOf("X25519MLKEM768", "X25519", "", "SecP384r1MLKEM1024"))
        assertEquals(3, share.tls)
        assertEquals(2, share.pq)
        assertEquals(1, share.classic)
        assertEquals(67, share.percent)
        assertNull(TransportTls.pqShare(emptyList()).percent)
    }

    @Test
    fun `the log window names the routers that saw classic key exchanges`() {
        fun row(curve: String, router: String) = LogEntry(format = LogFormat.Json, status = 200, router = router, tlsCurve = curve, tls = if (curve.isEmpty()) "" else "1.3")
        val window = LogAnalytics.build(
            listOf(row("X25519MLKEM768", "a@file"), row("X25519", "b@file"), row("X25519", "b@file"), row("", "c@file")), 4, 0,
        )
        assertEquals(3, window.pq.tls)
        assertEquals(listOf("b@file"), window.pqClassicRouters)
        assertEquals("X25519", window.pqTopCurve)
    }

    @Test
    fun `the key exchange filter ignores plain HTTP`() {
        fun entry(curve: String) = LogEntry(format = LogFormat.Json, tlsCurve = curve)
        assertTrue(LogFacets.hit(LogFacet.Pq, "pq", entry("X25519MLKEM768")))
        assertFalse(LogFacets.hit(LogFacet.Pq, "pq", entry("X25519")))
        assertTrue(LogFacets.hit(LogFacet.Pq, "classic", entry("X25519")))
        assertFalse(LogFacets.hit(LogFacet.Pq, "classic", entry("")))
    }
}
