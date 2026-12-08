package dev.chr0nzz.traefikmanager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import com.caverock.androidsvg.SVG
import dev.chr0nzz.traefikmanager.data.api.IconCallFactory
import dev.chr0nzz.traefikmanager.data.api.IconImageLoader
import dev.chr0nzz.traefikmanager.widget.LauncherWidgetSource
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SvgIconTest {

    private lateinit var server: MockWebServer
    private lateinit var other: MockWebServer
    private lateinit var loader: ImageLoader
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        other = MockWebServer().apply { start() }
        val calls = IconCallFactory(OkHttpClient()) { null }
        loader = IconImageLoader.build(context) { calls }
    }

    @After
    fun tearDown() {
        loader.shutdown()
        server.shutdown()
        other.shutdown()
    }

    private fun svg(body: String, type: String = "image/svg+xml") =
        MockResponse().setHeader("Content-Type", type).setBody(body)

    private fun load(url: String, size: Int? = null): ImageResult = runBlocking {
        loader.execute(
            ImageRequest.Builder(context)
                .data(url)
                .apply { if (size != null) size(size).precision(Precision.INEXACT) }
                .allowHardware(false)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build(),
        )
    }

    private val icon = """<svg xmlns="http://www.w3.org/2000/svg" width="48" height="48" viewBox="0 0 48 48"><circle cx="24" cy="24" r="20" fill="#2f80ed"/></svg>"""

    @Test
    fun `an svg icon decodes`() {
        server.enqueue(svg(icon))
        val result = load(server.url("/icon.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
        assertEquals(48, (result as SuccessResult).image.width)
    }

    @Test
    fun `an svg icon with a generic content type decodes`() {
        server.enqueue(svg(icon, "application/octet-stream"))
        val result = load(server.url("/favicon").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `a huge svg is rasterized at the widget size`() {
        server.enqueue(svg("""<svg xmlns="http://www.w3.org/2000/svg" width="100000" height="100000" viewBox="0 0 10 10"><rect width="10" height="10" fill="#000"/></svg>"""))
        val result = load(server.url("/big.svg").toString(), LauncherWidgetSource.WIDGET_ICON_PX)
        assertTrue(result.toString(), result is SuccessResult)
        val image = (result as SuccessResult).image
        assertTrue("${image.width}x${image.height}", maxOf(image.width, image.height) <= LauncherWidgetSource.WIDGET_ICON_PX)
    }

    @Test
    fun `an svg never fetches external resources`() {
        val ext = other.url("/").toString()
        server.enqueue(
            svg(
                """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="48" height="48">""" +
                    """<style>@import url(${ext}a.css); rect { fill: url(${ext}b.svg#g); }</style>""" +
                    """<image href="${ext}c.png" width="48" height="48"/>""" +
                    """<image xlink:href="${ext}d.png" width="48" height="48"/>""" +
                    """<use xlink:href="${ext}e.svg#x"/>""" +
                    """<rect width="48" height="48" fill="url(${ext}f.svg#g)"/></svg>""",
            ),
        )
        val result = load(server.url("/hostile.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
        assertEquals(0, other.requestCount)
    }

    @Test
    fun `svg entities are never expanded`() {
        assertFalse(SVG.isInternalEntitiesEnabled())
        val lol = (1..9).joinToString("") { i -> "<!ENTITY l$i \"" + "&l${i - 1};".repeat(10) + "\">" }
        server.enqueue(
            svg(
                """<?xml version="1.0"?><!DOCTYPE svg [<!ENTITY l0 "lol">$lol]>""" +
                    """<svg xmlns="http://www.w3.org/2000/svg" width="48" height="48"><text>&l9;</text><rect width="48" height="48"/></svg>""",
            ),
        )
        val result = load(server.url("/lol.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `a png icon behind a public redirect decodes`() {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        other.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(png)))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/icon.png").toString()))
        val result = load(server.url("/icon.png").toString())
        assertTrue(result.toString(), result is SuccessResult)
        assertEquals(16, (result as SuccessResult).image.width)
        assertNull(other.takeRequest().getHeader("X-Api-Key"))
    }
}
