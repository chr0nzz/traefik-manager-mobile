package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.api.IconCallFactory
import dev.chr0nzz.traefikmanager.data.api.IconServer
import dev.chr0nzz.traefikmanager.data.api.IconTooLarge
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class IconBodyLimitTest {

    private lateinit var tm: MockWebServer
    private val max = IconCallFactory.MAX_ICON_BYTES

    @Before
    fun setUp() {
        tm = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        tm.shutdown()
    }

    private fun factory(key: String? = null) = IconCallFactory(OkHttpClient()) {
        IconServer(tm.url("/").toString(), key)
    }

    private fun fetch(path: String, key: String? = null): Long =
        factory(key).newCall(Request.Builder().url(tm.url(path)).build()).execute().use { it.body.source().readAll(okio.blackholeSink()) }

    private fun zeros(size: Long) = Buffer().write(ByteArray(size.toInt()))

    @Test
    fun `a body at the limit loads`() {
        tm.enqueue(MockResponse().setBody(zeros(max)))
        assertEquals(max, fetch("/icon.png"))
    }

    @Test
    fun `a body over the limit with a content length is refused`() {
        tm.enqueue(MockResponse().setBody(zeros(max + 1)))
        assertThrows(IconTooLarge::class.java) { fetch("/icon.png") }
    }

    @Test
    fun `a chunked body over the limit is refused`() {
        tm.enqueue(MockResponse().setChunkedBody(zeros(max + 1), 64 * 1024))
        assertThrows(IconTooLarge::class.java) { fetch("/icon.png") }
    }

    @Test
    fun `a gzip body is limited after decoding`() {
        val packed = Buffer()
        GzipSink(packed).buffer().use { it.write(ByteArray((max * 2).toInt())) }
        assertEquals(true, packed.size < max)
        tm.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(packed))
        assertThrows(IconTooLarge::class.java) { fetch("/icon.svg") }
    }

    @Test
    fun `keyed icon calls are limited too`() {
        tm.enqueue(MockResponse().setChunkedBody(zeros(max + 1), 64 * 1024))
        assertThrows(IconTooLarge::class.java) { fetch("/api/dashboard/icon/a", "secret") }
        assertEquals("secret", tm.takeRequest().getHeader("X-Api-Key"))
    }
}
