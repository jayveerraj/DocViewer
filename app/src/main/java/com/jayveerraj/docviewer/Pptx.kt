package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/** The slide list (relationship ids, in order) and slide size in EMU from `ppt/presentation.xml`. */
class PptxPresentation(val slideIds: List<String>, val width: Float, val height: Float)

class PptxPlaceholder(val type: String?, val index: String?, val rect: SlideRect)

/** Where a slide layout or master puts its placeholders, and its solid background. */
class PptxLayout(val placeholders: List<PptxPlaceholder>, val background: String?) {
    fun byIndex(index: String?): SlideRect? = index?.let { i -> placeholders.firstOrNull { it.index == i }?.rect }

    fun byType(type: String?): SlideRect? = placeholders.firstOrNull { Pptx.kind(it.type) == Pptx.kind(type) }?.rect
}

object Pptx {
    const val EMU_PER_PT = 12700f
    private const val TABLE_TEXT_PT = 18f
    private val SCHEME = mapOf(
        "dk1" to 0, "tx1" to 0, "lt1" to 1, "bg1" to 1, "dk2" to 2, "tx2" to 2, "lt2" to 3, "bg2" to 3,
        "accent1" to 4, "accent2" to 5, "accent3" to 6, "accent4" to 7, "accent5" to 8, "accent6" to 9, "hlink" to 10, "folHlink" to 11,
    )

    fun presentation(p: XmlPullParser): PptxPresentation {
        val ids = ArrayList<String>()
        var width = 9_144_000f
        var height = 6_858_000f
        if (!p.toRoot()) return PptxPresentation(ids, width, height)
        p.forEachChild { name ->
            when (name) {
                "sldIdLst" -> forEachChild { if (it == "sldId") relId()?.let(ids::add) }
                "sldSz" -> {
                    attr("cx")?.toFloatOrNull()?.takeIf { it > 0 }?.let { width = it }
                    attr("cy")?.toFloatOrNull()?.takeIf { it > 0 }?.let { height = it }
                }
            }
        }
        return PptxPresentation(ids, width, height)
    }

    /** Reads the placeholder positions and background of a slide layout or master. */
    fun layout(p: XmlPullParser, theme: List<String>): PptxLayout {
        val placeholders = ArrayList<PptxPlaceholder>()
        var background: String? = null
        if (!p.toRoot()) return PptxLayout(placeholders, null)
        p.forEachDescendant { name ->
            when (name) {
                "bg" -> background = backgroundColor(this, theme)
                "sp" -> {
                    var isPlaceholder = false
                    var type: String? = null
                    var index: String? = null
                    var rect: SlideRect? = null
                    forEachDescendant {
                        when (it) {
                            "ph" -> {
                                isPlaceholder = true
                                type = attr("type")
                                index = attr("idx")
                            }
                            "xfrm" -> if (rect == null) rect = xfrm(this)
                        }
                    }
                    val position = rect
                    if (isPlaceholder && position != null) placeholders += PptxPlaceholder(type, index, position)
                }
            }
        }
        return PptxLayout(placeholders, background)
    }

    /** Placeholder types that share a position: titles, and the different kinds of body text. */
    fun kind(type: String?): String = when (type) {
        "title", "ctrTitle" -> "title"
        null, "body", "obj" -> "body"
        else -> type
    }

    /** The position in an `a:xfrm` or `p:xfrm`, in EMU. */
    fun xfrm(p: XmlPullParser): SlideRect? {
        val rotation = p.attr("rot")?.toFloatOrNull()?.div(60_000f) ?: 0f
        var x: Float? = null
        var y: Float? = null
        var cx: Float? = null
        var cy: Float? = null
        p.forEachChild { name ->
            when (name) {
                "off" -> {
                    x = attr("x")?.toFloatOrNull()
                    y = attr("y")?.toFloatOrNull()
                }
                "ext" -> {
                    cx = attr("cx")?.toFloatOrNull()
                    cy = attr("cy")?.toFloatOrNull()
                }
            }
        }
        return SlideRect(x ?: return null, y ?: return null, cx ?: return null, cy ?: return null, rotation)
    }

    /** A solid slide background from `p:bg`; pictures and gradients are left out. */
    fun backgroundColor(p: XmlPullParser, theme: List<String>): String? {
        var found: String? = null
        p.forEachChild { name ->
            when (name) {
                "bgPr" -> forEachChild { if (it == "solidFill") found = color(this, theme) }
                "bgRef" -> found = color(this, theme)
            }
        }
        return found
    }

    /** The colour inside the current element: RGB, or a theme colour, with its lightness changes applied. */
    fun color(p: XmlPullParser, theme: List<String>): String? {
        var result: String? = null
        p.forEachChild { name ->
            val base = when (name) {
                "srgbClr" -> Html.color(attr("val"))
                "schemeClr" -> SCHEME[attr("val")]?.let(theme::getOrNull)
                "sysClr" -> Html.color(attr("lastClr"))
                "prstClr" -> when (attr("val")) {
                    "black" -> "#000000"
                    "white" -> "#FFFFFF"
                    else -> null
                }
                else -> null
            } ?: return@forEachChild
            var mod = 1.0
            var off = 0.0
            forEachChild { change ->
                val value = attr("val")?.toDoubleOrNull()?.div(100_000) ?: return@forEachChild
                when (change) {
                    "lumMod" -> mod *= value
                    "lumOff" -> off += value
                    "shade" -> mod *= value
                    "tint" -> {
                        mod *= value
                        off += 1 - value
                    }
                }
            }
            result = if (mod == 1.0 && off == 0.0) base else XlsxStyles.lum(base, mod, off)
        }
        return result
    }

    fun alignment(value: String?): Align? = when (value) {
        "l" -> Align.Left
        "ctr" -> Align.Center
        "r" -> Align.Right
        "just", "dist" -> Align.Justify
        else -> null
    }

    /** The number of item [n] in an auto-numbered list, like `3.`, `c)` or `(C)`. */
    fun numberLabel(n: Int, type: String): String {
        val number = when {
            type.startsWith("alphaLc") -> ('a' + (n - 1) % 26).toString()
            type.startsWith("alphaUc") -> ('A' + (n - 1) % 26).toString()
            else -> n.toString()
        }
        return when {
            type.endsWith("ParenBoth") -> "($number)"
            type.endsWith("ParenR") -> "$number)"
            else -> "$number."
        }
    }

    /** The text size of a placeholder when the slide doesn't set one; masters aren't read for this. */
    fun defaultSize(isPlaceholder: Boolean, type: String?): Float = when {
        !isPlaceholder -> SlideHtml.DEFAULT_TEXT_PT
        type == "ctrTitle" -> 44f
        type == "title" -> 40f
        type == "dt" || type == "ftr" || type == "sldNum" -> 12f
        else -> 24f
    }

    /** Text sizes in `vw` for a slide [width] EMU wide that fills the screen. */
    fun vwPerPt(width: Float): Float = 100f / (width / EMU_PER_PT)

    /** Converts one slide. [placeholder] finds where the layout or master puts a placeholder without its own position. */
    class Slide(
        private val width: Float,
        private val height: Float,
        private val theme: List<String>,
        private val rels: Map<String, Relationship>,
        private val media: MediaList,
        private val placeholder: (type: String?, index: String?) -> SlideRect?,
    ) {
        var background: String? = null
            private set

        fun convert(p: XmlPullParser, out: HtmlOut) {
            if (!p.toRoot()) return
            p.forEachChild { name ->
                if (name == "cSld") {
                    forEachChild { child ->
                        when (child) {
                            "bg" -> background = backgroundColor(this, theme)
                            "spTree" -> shapes(this, out)
                        }
                    }
                }
            }
        }

        private fun position(rect: SlideRect) = rect.css(width, height)

        private fun shapes(p: XmlPullParser, out: HtmlOut) {
            p.forEachChild { name ->
                when (name) {
                    "sp" -> shape(this, out)
                    "pic" -> picture(this, out)
                    "graphicFrame" -> frame(this, out)
                    "grpSp" -> group(this, out)
                    "AlternateContent" -> {
                        var shown = false
                        forEachChild {
                            if (!shown && (it == "Choice" || it == "Fallback")) {
                                shown = true
                                shapes(this, out)
                            }
                        }
                    }
                }
            }
        }

        private fun shape(p: XmlPullParser, out: HtmlOut) {
            var isPlaceholder = false
            var type: String? = null
            var index: String? = null
            var rect: SlideRect? = null
            var fill: String? = null
            var geometry: String? = null
            val text = out.child()
            var hasText = false
            var anchor: String? = null
            p.forEachChild { name ->
                when (name) {
                    "nvSpPr" -> forEachDescendant {
                        if (it == "ph") {
                            isPlaceholder = true
                            type = attr("type")
                            index = attr("idx")
                        }
                    }
                    "spPr" -> forEachChild {
                        when (it) {
                            "xfrm" -> rect = xfrm(this)
                            "solidFill" -> fill = color(this, theme)
                            "prstGeom" -> geometry = attr("prst")
                        }
                    }
                    "txBody" -> {
                        val bullets = isPlaceholder && kind(type) == "body"
                        val body = textBody(this, text, defaultSize(isPlaceholder, type), bullets)
                        hasText = body.first
                        anchor = body.second
                    }
                }
            }
            val box = rect ?: (if (isPlaceholder) placeholder(type, index) else null) ?: return
            val boxFill = fill.takeIf { geometry == "rect" || geometry == "roundRect" }
            if (!hasText && boxFill == null) return
            out.addChild(SlideHtml.textBox(position(box), boxFill, anchor, if (hasText) text.toString() else ""))
        }

        /** Writes the paragraphs of a `txBody`; returns whether it has any text, and its vertical anchor. */
        private fun textBody(p: XmlPullParser, out: HtmlOut, defaultPt: Float, bullets: Boolean): Pair<Boolean, String?> {
            var anchor: String? = null
            var hasText = false
            val levels = HashMap<Int, Pair<RunStyle, Align?>>()
            val counters = IntArray(LEVELS)
            p.forEachChild { name ->
                when (name) {
                    "bodyPr" -> anchor = attr("anchor")
                    "lstStyle" -> forEachChild { levelName ->
                        val level = levelStyle.matchEntire(levelName)?.groupValues?.get(1)?.toIntOrNull() ?: return@forEachChild
                        val align = alignment(attr("algn"))
                        var run = RunStyle()
                        forEachChild { if (it == "defRPr") run = runProps(this) }
                        levels[level - 1] = run to align
                    }
                    "p" -> if (paragraph(this, out, RunStyle(sizePt = defaultPt), levels, counters, bullets)) hasText = true
                }
            }
            return hasText to anchor
        }

        private fun paragraph(
            p: XmlPullParser,
            out: HtmlOut,
            base: RunStyle,
            levels: Map<Int, Pair<RunStyle, Align?>>,
            counters: IntArray,
            bullets: Boolean,
        ): Boolean {
            var level = 0
            var align: Align? = null
            var hasMarker = false
            var noBullet = false
            var autoNumber: String? = null
            val content = out.child()
            var hasText = false
            p.forEachChild { name ->
                when (name) {
                    "pPr" -> {
                        level = (attr("lvl")?.toIntOrNull() ?: 0).coerceIn(0, LEVELS - 1)
                        align = alignment(attr("algn"))
                        forEachChild {
                            when (it) {
                                "buNone" -> noBullet = true
                                "buChar" -> hasMarker = true
                                "buAutoNum" -> autoNumber = attr("type") ?: "arabicPeriod"
                            }
                        }
                    }
                    "r", "fld" -> {
                        val levelBase = base + levels[level]?.first
                        var style = levelBase
                        forEachChild {
                            when (it) {
                                "rPr" -> style = levelBase + runProps(this)
                                "t" -> {
                                    val text = textContent()
                                    if (text.isNotEmpty()) hasText = true
                                    content.text(text, style)
                                }
                            }
                        }
                    }
                    "br" -> content.lineBreak()
                }
            }
            val numbering = autoNumber
            val marker = when {
                !hasText || noBullet -> null
                numbering != null -> {
                    counters[level]++
                    for (deeper in level + 1 until LEVELS) counters[deeper] = 0
                    numberLabel(counters[level], numbering)
                }
                hasMarker || bullets -> "•"
                else -> null
            }
            if (numbering == null && hasText) counters[level] = 0
            val css = StringBuilder()
            (align ?: levels[level]?.second)?.let { css.append("text-align:").append(it.css).append(';') }
            if (level > 0) css.append("margin-left:").append(level * 1.5f).append("em;")
            out.raw(if (css.isEmpty()) "<p>" else "<p style=\"$css\">")
            val levelBase = base + levels[level]?.first
            if (marker != null) out.text("$marker\u00A0", levelBase)
            if (hasText) out.addChild(content.toString()) else out.raw("<br>")
            out.raw("</p>")
            return hasText
        }

        private fun runProps(p: XmlPullParser): RunStyle {
            val baseline = p.attr("baseline")?.toIntOrNull()
            var style = RunStyle(
                bold = p.attr("b")?.let { it == "1" || it == "true" },
                italic = p.attr("i")?.let { it == "1" || it == "true" },
                underline = p.attr("u")?.let { it != "none" },
                strike = p.attr("strike")?.let { it != "noStrike" },
                sizePt = p.attr("sz")?.toFloatOrNull()?.div(100),
                superscript = baseline?.let { it > 0 },
                subscript = baseline?.let { it < 0 },
            )
            p.forEachChild { name ->
                when (name) {
                    "solidFill" -> color(this, theme)?.let { style = style.copy(color = it) }
                    "highlight" -> color(this, theme)?.let { style = style.copy(background = it) }
                    "latin" -> style = style.copy(monospace = RunStyle.isMonospace(attr("typeface")))
                }
            }
            return style
        }

        private fun picture(p: XmlPullParser, out: HtmlOut) {
            var isPlaceholder = false
            var type: String? = null
            var index: String? = null
            var rect: SlideRect? = null
            var embed: String? = null
            var alt: String? = null
            p.forEachChild { name ->
                when (name) {
                    "nvPicPr" -> forEachDescendant {
                        when (it) {
                            "cNvPr" -> alt = attr("descr")
                            "ph" -> {
                                isPlaceholder = true
                                type = attr("type")
                                index = attr("idx")
                            }
                        }
                    }
                    "blipFill" -> forEachDescendant { if (it == "blip" && embed == null) embed = attr("embed") }
                    "spPr" -> forEachChild { if (it == "xfrm") rect = xfrm(this) }
                }
            }
            val box = rect ?: (if (isPlaceholder) placeholder(type, index) else null) ?: return
            val number = media.add(embed?.let(rels::get)?.takeIf { !it.external }?.target)
            out.raw(if (number != null) SlideHtml.image(position(box), number, alt) else SlideHtml.placeholder(position(box), "Image"))
        }

        /** Tables are shown; charts, SmartArt and embedded objects get a placeholder. */
        private fun frame(p: XmlPullParser, out: HtmlOut) {
            var isPlaceholder = false
            var type: String? = null
            var index: String? = null
            var rect: SlideRect? = null
            var uri = ""
            val table = out.child()
            var hasTable = false
            p.forEachChild { name ->
                when (name) {
                    "nvGraphicFramePr" -> forEachDescendant {
                        if (it == "ph") {
                            isPlaceholder = true
                            type = attr("type")
                            index = attr("idx")
                        }
                    }
                    "xfrm" -> rect = xfrm(this)
                    "graphic" -> forEachChild { data ->
                        if (data != "graphicData") return@forEachChild
                        uri = attr("uri").orEmpty()
                        forEachChild {
                            if (it == "tbl") {
                                hasTable = true
                                writeTable(this, table)
                            }
                        }
                    }
                }
            }
            val box = rect ?: (if (isPlaceholder) placeholder(type, index) else null) ?: return
            val label = when {
                hasTable -> null
                uri.endsWith("/chart") -> "Chart"
                uri.endsWith("/diagram") -> "SmartArt"
                uri.endsWith("/ole") -> "Embedded object"
                else -> "Embedded content"
            }
            if (label == null) out.addChild(SlideHtml.table(position(box), table.toString())) else out.raw(SlideHtml.placeholder(position(box), label))
        }

        private fun writeTable(p: XmlPullParser, out: HtmlOut) {
            val table = TableBuilder()
            p.forEachChild { row ->
                if (row != "tr") return@forEachChild
                table.newRow()
                forEachChild { name ->
                    if (name != "tc") return@forEachChild
                    val colSpan = attr("gridSpan")?.toIntOrNull() ?: 1
                    val rowSpan = attr("rowSpan")?.toIntOrNull() ?: 1
                    // Cells covered by a merged cell are listed too, marked with hMerge or vMerge.
                    val covered = listOf(attr("hMerge"), attr("vMerge")).any { it == "1" || it == "true" }
                    val cell = out.child()
                    var background: String? = null
                    forEachChild {
                        when (it) {
                            "txBody" -> textBody(this, cell, TABLE_TEXT_PT, bullets = false)
                            "tcPr" -> forEachChild { fill -> if (fill == "solidFill") background = color(this, theme) }
                        }
                    }
                    if (!covered) table.cell(colSpan, cell.toString(), background, rowSpan = rowSpan)
                }
            }
            out.addChild(table.toHtml())
        }

        /** Groups are shown as one placeholder. */
        private fun group(p: XmlPullParser, out: HtmlOut) {
            var rect: SlideRect? = null
            p.forEachChild { name -> if (name == "grpSpPr") forEachChild { if (it == "xfrm") rect = xfrm(this) } }
            rect?.let { out.raw(SlideHtml.placeholder(position(it), "Group")) }
        }
    }

    private const val LEVELS = 9
    private val levelStyle = Regex("lvl([1-9])pPr")
}
