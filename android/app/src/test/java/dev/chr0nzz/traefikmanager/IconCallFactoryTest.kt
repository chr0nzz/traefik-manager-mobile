package dev.chr0nzz.traefikmanager

import dev.chr0nzz.traefikmanager.data.api.IconCallFactory
import dev.chr0nzz.traefikmanager.data.api.IconServer
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class IconCallFactoryTest {

    private lateinit var tm: MockWebServer
    private lateinit var other: MockWebServer

    @Before
    fun setUp() {
        tm = MockWebServer().apply { start() }
        other = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        tm.shutdown()
        other.shutdown()
    }

    private fun key(url: String, base: String) =
        IconCallFactory.keyFor(url.toHttpUrl(), IconServer(base, "secret"))

    private fun factory() = IconCallFactory(OkHttpClient()) {
        IconServer(tm.url("/").toString(), "secret")
    }

    @Test
    fun `key only for the same scheme host and port`() {
        assertEquals("secret", key("https://tm.example/api/dashboard/icon/a", "https://tm.example"))
        assertEquals("secret", key("https://TM.example:443/x.png", "https://tm.example/"))
        assertEquals("secret", key("http://tm.example/x.png", "http://tm.example:80"))
        assertEquals("secret", key("https://tm.example:5955/sub/x.png", "https://tm.example:5955/sub/"))
        assertNull(key("http://tm.example/x.png", "https://tm.example"))
        assertNull(key("https://tm.example:8443/x.png", "https://tm.example"))
        assertNull(key("https://tm.example/x.png", "https://tm.example:5955"))
        assertNull(key("https://tm.example.evil.test/x.png", "https://tm.example"))
        assertNull(key("https://other.example/x.png", "https://tm.example"))
    }

    @Test
    fun `key only under the server base path`() {
        assertEquals("secret", key("https://h.example/tm/api/dashboard/icon/a", "https://h.example/tm"))
        assertEquals("secret", key("https://h.example/tm/x.png", "https://h.example/tm/"))
        assertEquals("secret", key("https://h.example/tm", "https://h.example/tm/"))
        assertEquals("secret", key("https://h.example/a/b/x.png", "https://h.example/a/b"))
        assertEquals("secret", key("https://h.example/any/x.png", "https://h.example/"))
        assertNull(key("https://h.example/other/x.png", "https://h.example/tm"))
        assertNull(key("https://h.example/tmx/x.png", "https://h.example/tm"))
        assertNull(key("https://h.example/x.png", "https://h.example/tm/"))
        assertNull(key("https://h.example/a/x.png", "https://h.example/a/b"))
        assertNull(key("https://h.example/tm/../other/x.png", "https://h.example/tm"))
        assertNull(key("https://h.example/tm/%2e%2e/other/x.png", "https://h.example/tm"))
        assertNull(key("https://h.example/tm/..%2Fother/x.png", "https://h.example/tm"))
        assertNull(key("https://h.example/tm/..%5Cother/x.png", "https://h.example/tm"))
        assertNull(key("https://h.example/TM/x.png", "https://h.example/tm"))
        assertNull(key("https://h.example//tm/x.png", "https://h.example/tm"))
        assertNull(key("https://h.example/tm//x.png", "https://h.example/tm"))
        assertEquals("secret", key("https://h.example/x.png", "https://h.example"))
    }

    @Test
    fun `icon outside the base path on the same origin gets no key`() {
        tm.enqueue(MockResponse().setBody("png"))
        tm.enqueue(MockResponse().setBody("png"))
        val calls = IconCallFactory(OkHttpClient()) { IconServer(tm.url("/tm/").toString(), "secret") }
        calls.newCall(Request.Builder().url(tm.url("/other/x.png")).build()).execute().close()
        calls.newCall(Request.Builder().url(tm.url("/tm/x.png")).build()).execute().close()
        assertNull(tm.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("X-Api-Key"))
        assertEquals("secret", tm.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("X-Api-Key"))
    }

    @Test
    fun `no key without a server or key`() {
        assertNull(IconCallFactory.keyFor("https://tm.example/x.png".toHttpUrl(), null))
        assertNull(IconCallFactory.keyFor("https://tm.example/x.png".toHttpUrl(), IconServer("https://tm.example", "")))
        assertNull(IconCallFactory.keyFor("https://tm.example/x.png".toHttpUrl(), IconServer("https://tm.example", null)))
    }

    @Test
    fun `same host on another port gets no key`() {
        other.enqueue(MockResponse().setBody("png"))
        val url = other.url("/icon.png")
        factory().newCall(Request.Builder().url(url).build()).execute().close()
        assertNull(other.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("X-Api-Key"))
    }

    @Test
    fun `keyed request is sent with the key and does not follow redirects`() {
        tm.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/steal").toString()))
        other.enqueue(MockResponse().setBody("png"))
        val code = factory().newCall(Request.Builder().url(tm.url("/api/dashboard/icon/a")).build())
            .execute().use { it.code }
        assertEquals(302, code)
        assertEquals("secret", tm.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("X-Api-Key"))
        assertEquals(0, other.requestCount)
    }

    @Test
    fun `public icon redirects are followed without the key`() {
        other.enqueue(MockResponse().setResponseCode(301).setHeader("Location", tm.url("/final.png").toString()))
        tm.enqueue(MockResponse().setBody("png"))
        val code = factory().newCall(Request.Builder().url(other.url("/icon.png")).build())
            .execute().use { it.code }
        assertEquals(200, code)
        assertNull(other.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("X-Api-Key"))
        assertNull(tm.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("X-Api-Key"))
    }
}
