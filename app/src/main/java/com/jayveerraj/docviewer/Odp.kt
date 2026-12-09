package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/**
 * Turns an OpenDocument presentation (`content.xml`) into slides. Frames are placed from their
 * `svg:x/y/width/height`, in percent of the slide size ([width] × [height] in CSS pixels).
 * [masters] gives the page style of each master page, for slides without their own background.
 */
class OdpConverter(
    private val styles: OdfStyles,
    private val media: MediaList,
    private val width: Float,
    private val height: Float,
    private val masters: Map<String, String?>,
) {
    private val text = OdtConverter(styles, media, slides = true)

    /** The number of slides written so far. */
    var slides = 0
        private set

    fun convert(parser: XmlPullParser, out: HtmlOut) {
        if (!parser.toRoot()) return
        parser.forEachChild {
            when (odfTag) {
                "office:automatic-styles" -> styles.read(this)
                "office:body" -> forEachChild {
                    if (odfTag == "office:presentation") forEachChild { if (odfTag == "draw:page") page(this, out) }
                }
            }
        }
    }

    private fun page(p: XmlPullParser, out: HtmlOut) {
        val background = styles.get("drawing-page", p.getAttributeValue(DRAW, "style-name")) { it.background }
            ?: p.getAttributeValue(DRAW, "master-page-name")?.let(masters::get)?.let { styles.get("drawing-page", it) { style -> style.background } }
        val boxes = out.child()
        p.forEachChild { shape(this, boxes) }
        slides++
        out.addChild(SlideHtml.slide(slides, width / height, background, boxes.toString()))
    }

    private fun shape(p: XmlPullParser, out: HtmlOut) {
        when (val tag = p.odfTag) {
            "draw:frame" -> frame(p, out)
            "draw:g" -> group(p, out)
            "draw:custom-shape", "draw:rect", "draw:ellipse", "draw:circle", "draw:polygon", "draw:regular-polygon", "draw:path" ->
                customShape(p, out, tag)
        }
    }

    private fun rect(p: XmlPullParser): SlideRect? {
        val w = OdfStyles.lengthPx(p.getAttributeValue(SVG, "width")) ?: return null
        val h = OdfStyles.lengthPx(p.getAttributeValue(SVG, "height")) ?: return null
        return SlideRect(OdfStyles.lengthPx(p.getAttributeValue(SVG, "x")) ?: 0f, OdfStyles.lengthPx(p.getAttributeValue(SVG, "y")) ?: 0f, w, h)
    }

    private fun position(rect: SlideRect) = rect.css(width, height)

    /** The text style and fill of a frame or shape, from its presentation and graphic styles. */
    private fun frameStyle(p: XmlPullParser): Pair<RunStyle, String?> {
        val presentation = p.getAttributeValue(PRESENTATION, "style-name")
        val graphic = p.getAttributeValue(DRAW, "style-name")
        val run = styles.run("presentation", presentation) + styles.run("graphic", graphic)
        val fill = styles.get("graphic", graphic) { it.background } ?: styles.get("presentation", presentation) { it.background }
        return run to fill
    }

    private fun frame(p: XmlPullParser, out: HtmlOut) {
        val rect = rect(p) ?: return
        // Empty layout placeholders ("Click to add text") aren't shown.
        if (p.getAttributeValue(PRESENTATION, "placeholder") == "true") return
        val kind = p.getAttributeValue(PRESENTATION, "class")
        val (base, fill) = frameStyle(p)
        val content = out.child()
        var picture: Int? = null
        var hasImage = false
        var isObject = false
        var isTable = false
        var alt: String? = null
        p.forEachChild {
            when (odfTag) {
                "draw:text-box" -> text.textBlocks(this, content, base)
                "draw:image" -> {
                    hasImage = true
                    if (picture == null) picture = media.add(attr("href")?.let { DocPaths.resolve(CONTENT, it)?.path })
                }
                "draw:object", "draw:object-ole" -> isObject = true
                "table:table" -> {
                    isTable = true
                    text.textBlock(this, content, base)
                }
                "svg:title", "svg:desc" -> if (alt == null) alt = textContent()
            }
        }
        val number = picture
        when {
            isObject -> out.raw(SlideHtml.placeholder(position(rect), if (kind == "chart") "Chart" else "Embedded object"))
            isTable -> out.addChild(SlideHtml.table(position(rect), content.toString()))
            number != null -> out.raw(SlideHtml.image(position(rect), number, alt))
            hasImage -> out.raw(SlideHtml.placeholder(position(rect), "Image"))
            else -> out.addChild(SlideHtml.textBox(position(rect), fill, null, content.toString()))
        }
    }

    /** A drawn shape: its text, and its fill if it is a rectangle; other outlines aren't drawn. */
    private fun customShape(p: XmlPullParser, out: HtmlOut, tag: String) {
        val rect = rect(p) ?: return
        val (base, fill) = frameStyle(p)
        val content = out.child()
        var geometry = if (tag == "draw:rect") "rectangle" else null
        p.forEachChild {
            if (odfTag == "draw:enhanced-geometry") geometry = attr("type") else text.textBlock(this, content, base)
        }
        content.closeLists()
        val boxFill = fill.takeIf { geometry == "rectangle" || geometry == "round-rectangle" }
        if (content.out.isEmpty() && Html.color(boxFill) == null) return
        out.addChild(SlideHtml.textBox(position(rect), boxFill, "ctr", content.toString()))
    }

    /** Groups are shown as one placeholder covering their contents. */
    private fun group(p: XmlPullParser, out: HtmlOut) {
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        p.forEachDescendant {
            val r = rect(this) ?: return@forEachDescendant
            left = minOf(left, r.x)
            top = minOf(top, r.y)
            right = maxOf(right, r.x + r.width)
            bottom = maxOf(bottom, r.y + r.height)
        }
        if (right > left && bottom > top) out.raw(SlideHtml.placeholder(position(SlideRect(left, top, right - left, bottom - top)), "Group"))
    }

    companion object {
        private const val CONTENT = "content.xml"
        const val DRAW = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
        const val SVG = "urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
        const val PRESENTATION = "urn:oasis:names:tc:opendocument:xmlns:presentation:1.0"
        const val STYLE = "urn:oasis:names:tc:opendocument:xmlns:style:1.0"

        /** Text sizes in `vw` for a slide [widthPx] CSS pixels wide that fills the screen. */
        fun vwPerPt(widthPx: Float): Float = 100f / (widthPx / OdfStyles.PX_PER_PT)
    }
}
