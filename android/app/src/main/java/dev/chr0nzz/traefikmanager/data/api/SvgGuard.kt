package dev.chr0nzz.traefikmanager.data.api

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Xml
import coil3.annotation.ExperimentalCoilApi
import coil3.svg.Svg
import java.io.ByteArrayInputStream
import java.io.IOException
import okio.Buffer
import okio.BufferedSource
import okio.GzipSource
import okio.Source
import okio.buffer
import org.xmlpull.v1.XmlPullParser

class SvgRefused(reason: String) : IOException("svg refused: $reason")

object SvgGuard {

    const val MAX_USES = 500
    const val MAX_REFS = 5_000
    const val MAX_DEPTH = 32
    const val MAX_NESTING = 128
    const val MAX_EXPANDED = 250_000L
    const val MAX_PIXELS = 4096L * 4096L
    const val PIXELS_PER_ELEMENT = 4096L
    const val MIN_PATTERN_TILE = 0.5
    const val MAX_STYLE_CHARS = 65_536
    const val MAX_SELECTORS = 256
    const val MAX_CLIP_WEIGHT = 256L

    private val cssComment = Regex("""/\*[\s\S]*?(\*/|$)""")
    private val cssBlock = Regex("""\{[^{}]*\}""")
    private val cssCombinator = Regex("""[>+~@:]|\S\s+\S""")
    private val urlRef = Regex("""url\(\s*['"]?#([^)'"\s]+)""")
    private val gradients = setOf("linearGradient", "radialGradient")

    private class Open(val id: String?, val name: String, val start: Long, val urls: List<String>)

    @OptIn(ExperimentalCoilApi::class)
    val parser = Svg.Parser { source -> SvgBudget(Svg.Parser.DEFAULT.parse(Buffer().write(check(read(source))))) }

    fun read(source: BufferedSource): ByteArray {
        val raw = bounded(source)
        if (!gzipped(raw)) return raw
        val inflated = GzipSource(Buffer().write(raw)).buffer().use { bounded(it) }
        if (gzipped(inflated)) throw SvgRefused("nested gzip")
        return inflated
    }

    private fun gzipped(bytes: ByteArray) =
        bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()

    private fun bounded(source: Source): ByteArray {
        val out = Buffer()
        while (out.size <= IconCallFactory.MAX_ICON_BYTES) {
            if (source.read(out, 8192) == -1L) return out.readByteArray()
        }
        throw SvgRefused("too large")
    }

    fun check(bytes: ByteArray): ByteArray {
        val xml = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(ByteArrayInputStream(bytes), null)
        }
        val open = ArrayList<Open>()
        val counts = HashMap<String, HashMap<String, Int>>()
        val inheritedCounts = HashMap<String, HashMap<String, Int>>()
        val style = StringBuilder()
        var styleChars = 0
        var selectors = 0
        val root = HashMap<String, Int>()
        val sizes = HashMap<String, Long>()
        val kinds = HashMap<String, String>()
        val fromStyle = HashSet<String>()
        var elements = 0L
        var uses = 0
        var refs = 0

        fun count() {
            if (++refs > MAX_REFS) throw SvgRefused("too many references")
        }

        fun ref(target: String) {
            count()
            root.merge(target, 1, Int::plus)
            open.forEach { o -> if (o.id != null) counts.getOrPut(o.id) { HashMap() }.merge(target, 1, Int::plus) }
        }

        try {
            var event = xml.nextToken()
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        if (open.size >= MAX_NESTING) throw SvgRefused("nested too deep")
                        if (open.any { it.name == "style" }) throw SvgRefused("element inside style")
                        val name = xml.name
                        if (name == "marker") throw SvgRefused("marker")
                        if (name == "use" && ++uses > MAX_USES) throw SvgRefused("too many use elements")
                        if (name == "pattern") checkPattern(xml)
                        var id: String? = null
                        val hrefs = ArrayList<String>()
                        val urls = ArrayList<String>()
                        var extra = 0L
                        for (i in 0 until xml.attributeCount) {
                            val attr = xml.getAttributeName(i)
                            val value = xml.getAttributeValue(i)
                            if (attr == "id") id = value.trim()
                            if (attr == "href") {
                                val href = value.trim()
                                if (href.startsWith("#")) hrefs.add(href.substring(1))
                                if (href.startsWith("data:")) extra += dataWeight(href)
                            }
                            urlRef.findAll(value).forEach { urls.add(it.groupValues[1]) }
                        }
                        val start = elements
                        elements += 1 + extra
                        if (id != null) {
                            kinds.putIfAbsent(id, name)
                            val inherited = inheritedCounts.getOrPut(id) { HashMap() }
                            open.forEach { o -> o.urls.forEach { target -> count(); inherited.merge(target, 1, Int::plus) } }
                        }
                        open.add(Open(id, name, start, urls))
                        hrefs.forEach(::ref)
                        urls.forEach(::ref)
                    }
                    XmlPullParser.END_TAG -> {
                        val o = open.removeAt(open.lastIndex)
                        if (o.name == "style") {
                            if (style.isEmpty()) throw SvgRefused("empty style")
                            val css = style.toString().replace(cssComment, "")
                            selectors += checkCss(css)
                            if (selectors > MAX_SELECTORS) throw SvgRefused("too many css selectors")
                            urlRef.findAll(css).forEach {
                                fromStyle.add(it.groupValues[1])
                                ref(it.groupValues[1])
                            }
                            style.setLength(0)
                        }
                        if (o.id != null) sizes.merge(o.id, elements - o.start, ::maxOf)
                    }
                    XmlPullParser.TEXT, XmlPullParser.CDSECT ->
                        if (open.lastOrNull()?.name == "style") {
                            val text = xml.text.orEmpty()
                            style.append(text)
                            styleChars += text.length
                            if (styleChars > MAX_STYLE_CHARS) throw SvgRefused("style too long")
                        }
                }
                event = xml.nextToken()
            }
        } catch (e: SvgRefused) {
            throw e
        } catch (e: Exception) {
            throw SvgRefused("unreadable")
        }

        fromStyle.forEach { target ->
            val kind = kinds[target]
            if (kind != null && kind !in gradients) throw SvgRefused("style reference to $kind")
        }

        val weights = HashMap<String, Pair<Long, Int>>()
        val visiting = HashSet<String>()

        fun weigh(id: String): Pair<Long, Int> {
            weights[id]?.let { return it }
            val size = sizes[id] ?: return Pair(1L, 0)
            if (id in visiting) throw SvgRefused("reference cycle")
            if (visiting.size >= MAX_DEPTH) throw SvgRefused("references nest too deep")
            visiting.add(id)
            var weight = size
            var depth = 0
            val inherited = inheritedCounts[id].orEmpty().filterKeys { kinds[it] !in gradients }
            (counts[id].orEmpty().entries + inherited.entries).forEach { (target, n) ->
                val (w, d) = weigh(target)
                weight += w * n
                depth = maxOf(depth, d + 1)
                if (weight > MAX_EXPANDED) throw SvgRefused("expands too much")
                if (depth > MAX_DEPTH) throw SvgRefused("references nest too deep")
            }
            visiting.remove(id)
            return Pair(weight, depth).also { weights[id] = it }
        }

        var total = elements
        root.forEach { (target, n) ->
            val (w, d) = weigh(target)
            total += w * n
            if (total > MAX_EXPANDED) throw SvgRefused("expands too much")
            if (d + 1 > MAX_DEPTH) throw SvgRefused("references nest too deep")
        }
        if (total > MAX_EXPANDED) throw SvgRefused("expands too much")
        kinds.forEach { (id, kind) ->
            if (kind == "clipPath" && weigh(id).first > MAX_CLIP_WEIGHT) throw SvgRefused("clip path too large")
        }
        return bytes
    }

    private fun checkCss(css: String): Int {
        val selectors = css.replace(cssBlock, ",")
        if (selectors.contains('{') || selectors.contains('}')) throw SvgRefused("nested css")
        return selectors.split(',').map { it.trim() }.filter { it.isNotEmpty() }.onEach { selector ->
            if (cssCombinator.containsMatchIn(selector)) throw SvgRefused("complex css selector")
        }.size
    }

    private fun attr(xml: XmlPullParser, name: String): String? =
        (0 until xml.attributeCount).firstOrNull { xml.getAttributeName(it) == name }?.let { xml.getAttributeValue(it) }

    private fun checkPattern(xml: XmlPullParser) {
        if (attr(xml, "patternTransform") != null) throw SvgRefused("pattern transform")
        val units = attr(xml, "patternUnits")?.trim()
        if (units != null && units != "objectBoundingBox") throw SvgRefused("pattern units")
        listOf("width", "height").forEach { side ->
            val raw = attr(xml, side) ?: return@forEach
            val value = raw.trim().toDoubleOrNull()
            if (value == null || value.isInfinite() || !(value >= MIN_PATTERN_TILE)) throw SvgRefused("pattern tile size")
        }
    }

    private fun dataWeight(href: String): Long {
        val comma = href.indexOf(',')
        if (comma < 0 || !href.substring(0, comma).endsWith(";base64")) return 0
        val data = runCatching { Base64.decode(href.substring(comma + 1), Base64.DEFAULT) }.getOrNull() ?: return 0
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 0
        val pixels = bounds.outWidth.toLong() * bounds.outHeight.toLong()
        if (pixels > MAX_PIXELS) throw SvgRefused("embedded image too large")
        return pixels / PIXELS_PER_ELEMENT
    }
}
