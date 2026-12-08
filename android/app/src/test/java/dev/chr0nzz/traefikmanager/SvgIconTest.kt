package dev.chr0nzz.traefikmanager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.asImage
import coil3.request.ErrorResult
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import com.caverock.androidsvg.SVG
import dev.chr0nzz.traefikmanager.data.api.IconCallFactory
import dev.chr0nzz.traefikmanager.data.api.IconImageLoader
import dev.chr0nzz.traefikmanager.data.api.SvgRefused
import dev.chr0nzz.traefikmanager.widget.LauncherWidgetSource
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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

    private fun load(url: String, size: Int? = null, error: coil3.Image? = null): ImageResult = runBlocking {
        loader.execute(
            ImageRequest.Builder(context)
                .data(url)
                .apply { if (error != null) error(error) }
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
                    """<style>rect { fill: url(${ext}b.svg#g); }</style>""" +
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

    private fun png(width: Int, height: Int): ByteArray {
        fun chunk(out: DataOutputStream, type: String, data: ByteArray) {
            out.writeInt(data.size)
            val body = type.toByteArray() + data
            out.write(body)
            out.writeInt(CRC32().apply { update(body) }.value.toInt())
        }
        val pixels = ByteArrayOutputStream()
        DeflaterOutputStream(pixels).use { z ->
            val row = ByteArray(width + 1)
            repeat(height) { z.write(row) }
        }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
            val header = ByteArrayOutputStream()
            DataOutputStream(header).use { it.writeInt(width); it.writeInt(height); it.write(byteArrayOf(8, 0, 0, 0, 0)) }
            chunk(out, "IHDR", header.toByteArray())
            chunk(out, "IDAT", pixels.toByteArray())
            chunk(out, "IEND", ByteArray(0))
        }
        return bytes.toByteArray()
    }

    private fun dataImage(width: Int, height: Int) =
        """<image width="48" height="48" href="data:image/png;base64,${Base64.getEncoder().encodeToString(png(width, height))}"/>"""

    private fun doc(body: String) =
        """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="48" height="48">$body</svg>"""

    private fun refused(body: String): ImageResult {
        server.enqueue(svg(doc(body)))
        return load(server.url("/r.svg").toString())
    }

    private fun assertRefused(result: ImageResult) {
        assertTrue(result.toString(), result is ErrorResult && result.throwable is SvgRefused)
    }

    private fun assertDecodedOrBudget(result: ImageResult) {
        val budget = result is ErrorResult && result.throwable is SvgRefused && result.throwable.message.orEmpty().contains("render")
        assertTrue(result.toString(), result is SuccessResult || budget)
    }

    private fun decodes(body: String) {
        server.enqueue(svg(doc(body)))
        val result = load(server.url("/ok.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `a normal icon with gradients, uses and a small embedded png decodes`() {
        server.enqueue(
            svg(
                doc(
                    """<defs><linearGradient id="g"><stop offset="0" stop-color="#000"/></linearGradient>""" +
                        """<linearGradient id="g2" xlink:href="#g"/><path id="p" d="M0 0h4v4z" style="fill:url(#g2)"/></defs>""" +
                        (1..40).joinToString("") { """<use href="#p" x="$it"/>""" } +
                        dataImage(32, 32),
                ),
            ),
        )
        val result = load(server.url("/ok.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `an svgz that inflates over the limit is refused`() {
        val packed = Buffer()
        GzipSink(packed).buffer().use {
            it.writeUtf8("""<svg xmlns="http://www.w3.org/2000/svg" width="48" height="48"><!--""")
            it.writeUtf8(" ".repeat(3 * 1024 * 1024))
            it.writeUtf8("""--><rect width="48" height="48"/></svg>""")
        }
        server.enqueue(MockResponse().setHeader("Content-Type", "image/svg+xml").setBody(packed))
        assertRefused(load(server.url("/bomb.svgz").toString()))
    }

    @Test
    fun `many use elements decode or stop at the budget`() {
        assertDecodedOrBudget(refused("""<rect id="a" width="1" height="1"/>""" + """<use href="#a"/>""".repeat(501)))
    }

    @Test
    fun `a use cycle is refused`() {
        assertRefused(refused("""<g id="a"><g id="b"><use xlink:href="#a"/></g></g>"""))
    }

    @Test
    fun `use references nested too deep are refused`() {
        val chain = (1..40).joinToString("") { """<g id="g$it"><use href="#g${it - 1}"/></g>""" }
        assertRefused(refused("""<defs><rect id="g0" width="1" height="1"/>$chain</defs><use href="#g40"/>"""))
    }

    @Test
    fun `use fan out is refused`() {
        val levels = (1..3).joinToString("") { level -> """<g id="l$level">""" + """<use href="#l${level - 1}"/>""".repeat(70) + "</g>" }
        assertRefused(refused("""<defs><rect id="l0" width="1" height="1"/>$levels</defs><use href="#l3"/>"""))
    }

    @Test
    fun `large content behind uses is refused`() {
        assertRefused(refused("""<defs><g id="a">""" + "<g/>".repeat(1000) + "</g></defs>" + """<use href="#a"/>""".repeat(300)))
    }

    @Test
    fun `tiny pattern tiles decode or stop at the budget`() {
        assertDecodedOrBudget(
            refused(
                """<defs><pattern id="p" width="0.01" height="0.01"><rect width="1" height="1"/></pattern></defs>""" +
                    """<rect width="48" height="48" fill="url(#p)"/>""",
            ),
        )
    }

    @Test
    fun `user space patterns decode or stop at the budget`() {
        assertDecodedOrBudget(
            refused(
                """<defs><pattern id="p" patternUnits="userSpaceOnUse" width="1" height="1"><rect width="1" height="1"/></pattern></defs>""" +
                    """<rect width="48" height="48" fill="url(#p)"/>""",
            ),
        )
    }

    @Test
    fun `an exported icon with an image pattern decodes`() {
        server.enqueue(
            svg(
                doc(
                    """<rect width="48" height="48" fill="url(#pattern0)"/><defs>""" +
                        """<pattern id="pattern0" patternContentUnits="objectBoundingBox" width="1" height="1"><use xlink:href="#image0" transform="scale(0.03125)"/></pattern>""" +
                        dataImage(32, 32).replace("<image ", "<image id=\"image0\" ") + "</defs>",
                ),
            ),
        )
        val result = load(server.url("/figma.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `markers decode or stop at the budget`() {
        assertDecodedOrBudget(
            refused(
                """<defs><marker id="m"><circle r="1"/></marker></defs>""" +
                    """<path d="M0 0L1 1L2 2" stroke="#000" marker-mid="url(#m)"/>""",
            ),
        )
    }

    @Test
    fun `a style reference to its own pattern stops`() {
        assertRefused(
            refused(
                """<style>.x{fill:url(#p)}</style><defs><pattern id="p" width="1" height="1"><rect class="x" width="1" height="1"/></pattern></defs>""" +
                    """<rect class="x" width="48" height="48"/>""",
            ),
        )
    }

    @Test
    fun `a style reference to a gradient decodes`() {
        server.enqueue(
            svg(
                doc(
                    """<style>.x{fill:url(#g)}</style><defs><linearGradient id="g"><stop offset="0" stop-color="#000"/></linearGradient></defs>""" +
                        """<rect class="x" width="48" height="48"/>""",
                ),
            ),
        )
        val result = load(server.url("/style.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `an inherited pattern cycle is refused`() {
        assertRefused(refused("""<g fill="url(#p)"><pattern id="p" width="1" height="1"><rect width="1" height="1"/></pattern><rect width="48" height="48"/></g>"""))
    }

    @Test
    fun `nested pattern tiles stop at the render budget`() {
        val chain = (1..6).joinToString("") {
            """<pattern id="p$it" x="0.1" width="0.5" height="0.5"><rect width="1" height="1" fill="url(#p${it + 1})"/></pattern>"""
        }
        val result = refused("""<defs>$chain<pattern id="p7" width="1" height="1"><rect width="1" height="1"/></pattern></defs><rect width="48" height="48" fill="url(#p1)"/>""")
        assertRefused(result)
        assertTrue((result as ErrorResult).throwable.message.orEmpty(), result.throwable.message.orEmpty().contains("render"))
    }

    @Test
    fun `an inherited pattern fill over many paths stops at the render budget`() {
        val result = refused(
            """<defs><pattern id="p" width="1" height="1">""" + """<rect width="1" height="1"/>""".repeat(100) + "</pattern></defs>" +
                """<g fill="url(#p)">""" + """<path d="M0 0h48v48z"/>""".repeat(2000) + "</g>",
        )
        assertRefused(result)
        assertTrue((result as ErrorResult).throwable.message.orEmpty(), result.throwable.message.orEmpty().contains("render"))
    }

    @Test
    fun `a style reference hidden by a css comment is refused`() {
        assertRefused(
            refused(
                """<style>path{fill:url(/**/#p)}</style><defs><pattern id="p" width="1" height="1"><path d="M0 0h1v1z"/></pattern></defs>""" +
                    """<path d="M0 0h48v48z"/>""",
            ),
        )
    }

    @Test
    fun `a duplicate id cannot hide a pattern behind a gradient`() {
        assertRefused(
            refused(
                """<style>*{fill:url(#x)}</style><defs><pattern id="x" width="1" height="1"><rect width="1" height="1"/></pattern>""" +
                    """<linearGradient id="x"/></defs><rect width="48" height="48"/>""",
            ),
        )
    }

    @Test
    fun `a gradient defined inside the group it fills decodes`() {
        server.enqueue(
            svg(
                doc(
                    """<g fill="url(#a)"><linearGradient id="a"><stop offset="0" stop-color="#000"/></linearGradient>""" +
                        """<rect width="48" height="48"/></g>""",
                ),
            ),
        )
        val result = load(server.url("/grad.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `a descendant css selector over deep nesting is refused`() {
        val selector = "q " + "g ".repeat(20) + "rect"
        val result = refused("<style>$selector{fill:#000}</style>" + "<g>".repeat(120) + """<rect width="1" height="1"/>""" + "</g>".repeat(120))
        assertRefused(result)
    }

    @Test
    fun `nested css not selectors are refused`() {
        assertRefused(refused("<style>" + ":not(".repeat(1000) + "a" + ")".repeat(1000) + "{fill:#000}</style><rect width=\"1\" height=\"1\"/>"))
    }

    @Test
    fun `an exported icon with class styles and a clip path decodes`() {
        server.enqueue(
            svg(
                doc(
                    "<defs><style>.cls-1{fill:#fff;}.cls-2,.cls-3{fill:url(#g);}/* note */</style>" +
                        """<linearGradient id="g"><stop offset="0" stop-color="#000"/></linearGradient>""" +
                        """<clipPath id="c"><rect width="40" height="40"/></clipPath></defs>""" +
                        """<g clip-path="url(#c)"><rect class="cls-1" width="48" height="48"/><circle class="cls-2" cx="24" cy="24" r="10"/></g>""",
                ),
            ),
        )
        val result = load(server.url("/ai.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `css text inside an element in style is refused`() {
        assertRefused(refused("<style><g>q g g rect{fill:#000}</g></style><rect width=\"1\" height=\"1\"/>"))
    }

    @Test
    fun `an empty style is refused`() {
        assertRefused(refused("<style/><text>q g g rect{fill:#000}</text><style>.a{fill:#000}</style><rect width=\"1\" height=\"1\"/>"))
    }

    @Test
    fun `css over the limit across many style elements is refused`() {
        val block = "<style>" + (".a" + "b".repeat(1200) + "{fill:#000}").repeat(10) + "</style>"
        assertRefused(refused(block.repeat(6) + """<rect class="a" width="1" height="1"/>"""))
    }

    @Test
    fun `too many css selectors are refused`() {
        assertRefused(refused("<style>" + "a,".repeat(256) + "a{fill:#000}</style>" + """<rect width="1" height="1"/>"""))
    }

    @Test
    fun `css pseudo classes decode or stop at the budget`() {
        assertDecodedOrBudget(refused("<style>" + "rect:last-child{fill:#000}".repeat(10) + "</style>" + """<rect width="1" height="1"/>"""))
    }

    @Test
    fun `a large clip path is refused`() {
        assertRefused(
            refused(
                """<defs><clipPath id="c">""" + """<rect width="1" height="1"/>""".repeat(300) + "</clipPath></defs>" +
                    """<rect width="48" height="48" clip-path="url(#c)"/>""",
            ),
        )
    }

    @Test
    fun `an unreadable embedded image is skipped`() {
        server.enqueue(svg(doc("""<image width="8" height="8" href="data:image/png;base64,AAAA"/><rect width="48" height="48"/>""")))
        val result = load(server.url("/bad-embed.svg").toString())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `a huge embedded image is refused`() {
        assertRefused(refused(dataImage(5000, 5000)))
    }

    @Test
    fun `a refused svg leaves the placeholder`() {
        val placeholder = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).asImage()
        server.enqueue(svg(doc(dataImage(5000, 5000))))
        val result = load(server.url("/big-embed.svg").toString(), error = placeholder)
        assertTrue(result.toString(), result is ErrorResult)
        assertSame(placeholder, (result as ErrorResult).image)
    }

    @Test
    fun `a css import is never fetched`() {
        server.enqueue(svg(doc("""<style>@import url(${other.url("/a.css")});</style><rect width="48" height="48"/>""")))
        assertTrue(load(server.url("/import.svg").toString()) is SuccessResult)
        assertEquals(0, other.requestCount)
    }

    @Test(timeout = 120_000)
    fun `a path with a number after close is refused`() {
        assertRefused(refused("""<path d="M0 0z1"/>"""))
        assertRefused(refused("""<path d="M0 0 L4 4 Z , 2"/>"""))
        assertRefused(refused("""<path d="M0 0z,,a"/>"""))
    }

    @Test
    fun `junk after an invalid path letter loads`() {
        decodes("""<path d="M0 0h4v4z x 1 2 z3"/><path d="M0 0h4v4zM8 8h4v4Z"/>""")
    }

    @Test
    fun `an icon with a media block loads`() {
        decodes("<style>.a{fill:#000}@media (prefers-color-scheme: dark){.a{fill:#fff}}@keyframes k{0%,100%{opacity:1}}</style>" + """<rect class="a" width="48" height="48"/>""")
    }

    @Test
    fun `a complex selector inside a media block is refused`() {
        assertRefused(refused("<style>@media screen{q g g rect{fill:#000}}</style>" + """<rect width="48" height="48"/>"""))
    }

    @Test
    fun `an icon with one combinator loads`() {
        decodes("<style>.a *{fill:#000} svg>rect{stroke:#fff} :root{color:#000}</style>" + """<g class="a"><rect width="48" height="48"/></g>""")
    }

    @Test
    fun `a css referenced filter loads`() {
        decodes("""<style>.a{filter:url(#f)}</style><defs><filter id="f"><feGaussianBlur stdDeviation="1"/></filter></defs><rect class="a" width="48" height="48"/>""")
    }

    @Test
    fun `a css reference to a clip path is refused`() {
        assertRefused(refused("""<style>.a{clip-path:url(#c)}</style><defs><clipPath id="c"><rect width="4" height="4"/></clipPath></defs><rect class="a" width="48" height="48"/>"""))
    }

    @Test
    fun `a clip path on a group containing its own clip path loads`() {
        decodes("""<g id="g" clip-path="url(#c)"><clipPath id="c"><rect width="40" height="40"/></clipPath><rect width="48" height="48"/></g>""")
    }

    @Test
    fun `real icons load`() {
        listOf("ca-node-icon", "gatekeeper-favicon", "kurrent-favicon", "homarr-kitchenowl", "homarr-pulse").forEach { name ->
            val body = javaClass.getResourceAsStream("/icons/$name.svg")!!.use { it.readBytes() }
            server.enqueue(MockResponse().setHeader("Content-Type", "image/svg+xml").setBody(Buffer().write(body)))
            val result = load(server.url("/$name.svg").toString())
            assertTrue("$name: $result", result is SuccessResult)
        }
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
