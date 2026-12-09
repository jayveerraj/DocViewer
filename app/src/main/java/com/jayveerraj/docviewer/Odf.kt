package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/** One OpenDocument style. Null values aren't set by this style and come from its parent. */
class OdfStyle(
    val parent: String?,
    val run: RunStyle,
    val align: Align?,
    val outlineLevel: Int?,
    val breakBefore: Boolean?,
    val breakAfter: Boolean?,
    val background: String?,
    val listStyle: String?,
    val columnWidth: Float? = null,
)

/** The styles of an OpenDocument file: the common ones from `styles.xml` and the automatic ones from `content.xml`. */
class OdfStyles {
    private val styles = HashMap<String, OdfStyle>()
    /** For each list style, the number format of each level (1-based), or null for bullets. */
    private val listStyles = HashMap<String, Map<Int, String?>>()

    /** The page size in CSS pixels, from the first page layout: the slide size of a presentation. */
    var pageSize: Pair<Float, Float>? = null
        private set

    /** Reads `office:styles` or `office:automatic-styles`. */
    fun read(p: XmlPullParser) {
        p.forEachChild { name ->
            when (name) {
                "style", "default-style" -> {
                    val family = attr("family") ?: return@forEachChild
                    val styleName = if (name == "default-style") "" else attr("name") ?: return@forEachChild
                    styles["$family/$styleName"] = style(this)
                }
                "page-layout" -> forEachChild {
                    if (it != "page-layout-properties" || pageSize != null) return@forEachChild
                    val width = lengthPx(attr("page-width"))
                    val height = lengthPx(attr("page-height"))
                    if (width != null && height != null && width > 0 && height > 0) pageSize = width to height
                }
                "list-style" -> {
                    val styleName = attr("name") ?: return@forEachChild
                    val levels = HashMap<Int, String?>()
                    forEachChild { child ->
                        val level = attr("level")?.toIntOrNull() ?: return@forEachChild
                        levels[level] = if (child == "list-level-style-number") attr("num-format")?.ifEmpty { null } else null
                    }
                    listStyles[styleName] = levels
                }
            }
        }
    }

    /** The style [name] of [family] and its parents, nearest first, ending with the family's default style. */
    private fun chain(family: String, name: String?): List<OdfStyle> {
        val result = ArrayList<OdfStyle>()
        var next = name
        while (next != null && result.size < MAX_CHAIN) {
            val style = styles["$family/$next"] ?: break
            result += style
            next = style.parent
        }
        styles["$family/"]?.let { result += it }
        return result
    }

    fun <T> get(family: String, name: String?, value: (OdfStyle) -> T?): T? = chain(family, name).firstNotNullOfOrNull(value)

    fun run(family: String, name: String?): RunStyle = chain(family, name).foldRight(RunStyle()) { style, merged -> merged + style.run }

    /** The number format of [level] (1-based) in the list style [name]; null for bullets. */
    fun listFormat(name: String?, level: Int): String? = listStyles[name]?.get(level)

    val defaultSizePt: Float? get() = styles["paragraph/"]?.run?.sizePt ?: styles["paragraph/Standard"]?.run?.sizePt

    companion object {
        private const val MAX_CHAIN = 20
        /** An explicit "no fill", so a parent style's fill isn't used; it is never a valid colour. */
        const val NO_FILL = "none"

        private fun style(p: XmlPullParser): OdfStyle {
            val parent = p.attr("parent-style-name")
            val outline = p.attr("default-outline-level")?.toIntOrNull()
            val listStyle = p.attr("list-style-name")
            var run = RunStyle()
            var align: Align? = null
            var breakBefore: Boolean? = null
            var breakAfter: Boolean? = null
            var background: String? = null
            var columnWidth: Float? = null
            p.forEachChild { name ->
                when (name) {
                    "text-properties" -> run = textProps(this)
                    "paragraph-properties" -> {
                        align = align(attr("text-align"))
                        breakBefore = attr("break-before")?.let { it == "page" }
                        breakAfter = attr("break-after")?.let { it == "page" }
                        Html.color(attr("background-color"))?.let { background = it }
                    }
                    "table-cell-properties" -> attr("background-color")?.let { background = Html.color(it) ?: NO_FILL }
                    "graphic-properties", "drawing-page-properties" -> when (attr("fill")) {
                        null -> {}
                        "solid" -> background = Html.color(attr("fill-color")) ?: NO_FILL
                        else -> background = NO_FILL
                    }
                    "table-column-properties" -> columnWidth = lengthPx(attr("column-width"))
                }
            }
            return OdfStyle(parent, run, align, outline, breakBefore, breakAfter, background, listStyle, columnWidth)
        }

        fun textProps(p: XmlPullParser): RunStyle {
            val position = p.attr("text-position")?.trim()
            val shift = position?.substringBefore(' ')?.removeSuffix("%")?.toFloatOrNull()
            return RunStyle(
                bold = p.attr("font-weight")?.let { it == "bold" || (it.toIntOrNull() ?: 0) >= 600 },
                italic = p.attr("font-style")?.let { it == "italic" || it == "oblique" },
                underline = p.attr("text-underline-style")?.let { it != "none" },
                strike = p.attr("text-line-through-style")?.let { it != "none" },
                sizePt = p.attr("font-size")?.let(::lengthPx)?.let { it / PX_PER_PT },
                color = Html.color(p.attr("color")),
                background = Html.color(p.attr("background-color")),
                superscript = position?.let { it.startsWith("super") || (shift != null && shift > 0) },
                subscript = position?.let { it.startsWith("sub") || (shift != null && shift < 0) },
                monospace = RunStyle.isMonospace(p.attr("font-name") ?: p.attr("font-family")),
                hidden = p.attr("display")?.let { it == "none" },
            )
        }

        fun align(value: String?): Align? = when (value) {
            "start", "left" -> Align.Left
            "center" -> Align.Center
            "end", "right" -> Align.Right
            "justify" -> Align.Justify
            else -> null
        }

        private val length = Regex("^(-?[0-9]*\\.?[0-9]+)(cm|mm|in|pt|pc|px)?$")
        const val PX_PER_PT = 96f / 72f

        /** An OpenDocument length such as `2.5cm` in CSS pixels, or null (also for percentages). */
        fun lengthPx(value: String?): Float? {
            val match = value?.trim()?.let(length::matchEntire) ?: return null
            val number = match.groupValues[1].toFloatOrNull() ?: return null
            return number * when (match.groupValues[2]) {
                "cm" -> 96f / 2.54f
                "mm" -> 96f / 25.4f
                "in" -> 96f
                "pt" -> PX_PER_PT
                "pc" -> 16f
                else -> 1f
            }
        }
    }
}

/** Element names with a short prefix for their OpenDocument namespace, like `text:p` or `draw:frame`. */
val XmlPullParser.odfTag: String
    get() = when (namespace) {
        "urn:oasis:names:tc:opendocument:xmlns:office:1.0" -> "office:"
        "urn:oasis:names:tc:opendocument:xmlns:style:1.0" -> "style:"
        "urn:oasis:names:tc:opendocument:xmlns:text:1.0" -> "text:"
        "urn:oasis:names:tc:opendocument:xmlns:table:1.0" -> "table:"
        "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0" -> "draw:"
        "urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0" -> "svg:"
        "urn:oasis:names:tc:opendocument:xmlns:presentation:1.0" -> "presentation:"
        else -> "?:"
    } + name

/**
 * Turns an OpenDocument text file (`content.xml`) into the body of a page. With [slides], it writes
 * the text of presentation frames instead, keeping every text size because slides have no normal size.
 */
class OdtConverter(private val styles: OdfStyles, private val media: MediaList, private val slides: Boolean = false) {
    /** The text style of the frame being written, under the paragraph styles. */
    private var frameBase = RunStyle()

    /** Writes the paragraphs, lists and tables inside the current element, such as a text box, with [base] as text style. */
    fun textBlocks(p: XmlPullParser, out: HtmlOut, base: RunStyle) {
        frameBase = base
        p.forEachChild { block(this, out, boxed = false) }
        out.closeLists()
        frameBase = RunStyle()
    }

    /** Writes one paragraph, list or table, with [base] as text style; other elements are skipped. */
    fun textBlock(p: XmlPullParser, out: HtmlOut, base: RunStyle) {
        frameBase = base
        block(p, out, boxed = false)
        frameBase = RunStyle()
    }
    private class ListPosition(val key: String, val level: Int, val format: String?)

    /** The body HTML. A very large document is cut short with [truncatedNote] at the end. */
    fun convert(parser: XmlPullParser, truncatedNote: String = ""): String {
        val out = HtmlOut()
        try {
            if (parser.toRoot()) {
                parser.forEachChild {
                    when (odfTag) {
                        "office:automatic-styles" -> styles.read(this)
                        "office:body" -> forEachChild { if (odfTag == "office:text") blocks(this, out, boxed = false) }
                    }
                }
            }
            out.closeLists()
        } catch (e: OutputFull) {
            out.addChild(DocContent.truncatedNote(truncatedNote))
        }
        return out.toString()
    }

    private fun blocks(p: XmlPullParser, out: HtmlOut, boxed: Boolean) {
        p.forEachChild { block(this, out, boxed) }
    }

    private fun block(p: XmlPullParser, out: HtmlOut, boxed: Boolean) {
        when (val tag = p.odfTag) {
            "text:p" -> paragraph(p, out, 0, boxed, null)
            "text:h" -> paragraph(p, out, p.attr("outline-level")?.toIntOrNull()?.coerceIn(1, 6) ?: 1, boxed, null)
            "text:list" -> {
                list(p, out, 0, null, boxed)
                if (!boxed) out.closeLists()
            }
            "table:table" -> table(p, out)
            "text:section", "text:table-of-content", "text:index-body", "text:index-title", "text:alphabetical-index",
            "text:illustration-index", "text:table-index", "text:object-index", "text:user-index", "text:bibliography" ->
                blocks(p, out, boxed)
            else -> if (tag.startsWith("draw:")) {
                out.startParagraph(0, null, false, boxed)
                inlineElement(p, out, RunStyle())
                out.endParagraph()
            }
        }
    }

    private fun list(p: XmlPullParser, out: HtmlOut, level: Int, inheritedStyle: String?, boxed: Boolean) {
        val styleName = p.attr("style-name") ?: inheritedStyle
        p.forEachChild {
            if (odfTag != "text:list-item" && odfTag != "text:list-header") return@forEachChild
            forEachChild {
                when (odfTag) {
                    "text:p", "text:h" -> {
                        val heading = if (odfTag == "text:h") attr("outline-level")?.toIntOrNull()?.coerceIn(1, 6) ?: 1 else 0
                        val position = ListPosition(styleName.orEmpty(), level, styles.listFormat(styleName, level + 1))
                        paragraph(this, out, heading, boxed, position)
                    }
                    "text:list" -> list(this, out, level + 1, styleName, boxed)
                    else -> block(this, out, boxed)
                }
            }
        }
    }

    private fun paragraph(p: XmlPullParser, out: HtmlOut, heading: Int, boxed: Boolean, list: ListPosition?) {
        val styleName = p.attr("style-name")
        val level = if (heading > 0) heading else styles.get("paragraph", styleName) { it.outlineLevel }?.takeIf { it in 1..6 } ?: 0
        val align = styles.get("paragraph", styleName) { it.align }
        val breakBefore = styles.get("paragraph", styleName) { it.breakBefore } ?: false
        val breakAfter = styles.get("paragraph", styleName) { it.breakAfter } ?: false
        val base = normalize(frameBase + styles.run("paragraph", styleName))
        val listItem = list != null && level == 0 && !boxed
        if (listItem) {
            if (breakBefore) out.pageBreak()
            val type = HtmlOut.listType(list!!.format)
            out.startListItem(list.key, list.level, type != null, type ?: "disc", 1)
            out.startParagraph(0, align, pageBreakBefore = false)
        } else {
            if (!boxed) out.closeLists()
            out.startParagraph(level, align, breakBefore, boxed)
        }
        inline(p, out, base)
        out.endParagraph()
        if (listItem) out.endListItem()
        if (breakAfter) out.pageBreak()
    }

    private fun inline(p: XmlPullParser, out: HtmlOut, style: RunStyle) {
        p.forEachChild(onText = { out.text(it, style) }) { inlineElement(this, out, style) }
    }

    private fun inlineElement(p: XmlPullParser, out: HtmlOut, style: RunStyle) {
        when (val tag = p.odfTag) {
            "text:span" -> inline(p, out, normalize(style + styles.run("text", p.attr("style-name"))))
            "text:s" -> out.text("\u00A0".repeat(p.attr("c")?.toIntOrNull()?.coerceIn(1, MAX_SPACES) ?: 1), style)
            "text:tab" -> out.text("\u2003", style)
            "text:line-break" -> out.lineBreak()
            "text:a" -> {
                // Only links to a place in the document work; links to websites are plain text.
                val anchor = p.attr("href")?.takeIf { it.startsWith("#") }?.substring(1)?.let(DocPaths::percentDecode)
                if (anchor != null) out.startLink(anchor)
                inline(p, out, style)
                if (anchor != null) out.endLink()
            }
            "text:bookmark", "text:bookmark-start" -> p.attr("name")?.let(out::anchor)
            // Footnotes, comments and tracked changes aren't shown.
            "text:note", "office:annotation", "office:annotation-end", "text:change", "text:change-start", "text:change-end",
            "text:bookmark-end", "text:soft-page-break", "text:tracked-changes" -> {}
            "draw:frame" -> frame(p, out)
            "draw:a" -> inline(p, out, style)
            "draw:g" -> out.placeholder("Drawing")
            else -> if (tag.startsWith("draw:")) out.placeholder("Shape") else inline(p, out, style)
        }
    }

    private fun frame(p: XmlPullParser, out: HtmlOut) {
        val width = OdfStyles.lengthPx(p.attr("width"))
        var picture: Int? = null
        var hasImage = false
        var isObject = false
        var alt: String? = null
        val box = out.child()
        var hasBox = false
        p.forEachChild {
            when (odfTag) {
                "draw:image" -> {
                    hasImage = true
                    if (picture == null) picture = media.add(attr("href")?.let { DocPaths.resolve(CONTENT, it)?.path })
                }
                "draw:object", "draw:object-ole" -> isObject = true
                "draw:text-box" -> {
                    hasBox = true
                    blocks(this, box, boxed = true)
                }
                "svg:title", "svg:desc" -> if (alt == null) alt = textContent()
            }
        }
        when {
            isObject -> out.placeholder("Embedded object")
            picture != null -> out.image(picture!!, width, alt)
            hasBox -> {
                out.raw("<span class=\"tb\">")
                out.addChild(box.toString())
                out.raw("</span>")
            }
            hasImage -> out.placeholder("Image")
            else -> out.placeholder("Embedded content")
        }
    }

    private fun table(p: XmlPullParser, out: HtmlOut) {
        val table = TableBuilder()
        rows(p, table, out)
        table.writeTo(out)
    }

    private fun rows(p: XmlPullParser, table: TableBuilder, out: HtmlOut) {
        p.forEachChild {
            when (odfTag) {
                "table:table-header-rows", "table:table-rows", "table:table-row-group" -> rows(this, table, out)
                "table:table-row" -> {
                    val times = attr("number-rows-repeated")?.toIntOrNull()?.coerceIn(1, MAX_REPEAT) ?: 1
                    table.newRow()
                    forEachChild { if (odfTag == "table:table-cell") cell(this, table, out) }
                    val row = table.rows.last()
                    repeat(times - 1) { table.rows.add(ArrayList(row)) }
                }
            }
        }
    }

    private fun cell(p: XmlPullParser, table: TableBuilder, out: HtmlOut) {
        val colSpan = p.attr("number-columns-spanned")?.toIntOrNull() ?: 1
        val rowSpan = p.attr("number-rows-spanned")?.toIntOrNull() ?: 1
        val times = p.attr("number-columns-repeated")?.toIntOrNull()?.coerceIn(1, MAX_REPEAT) ?: 1
        val background = styles.get("table-cell", p.attr("style-name")) { it.background }
        val content = out.child()
        blocks(p, content, boxed = false)
        content.closeLists()
        val html = content.toString()
        repeat(times) { table.cell(colSpan, html, background, rowSpan = rowSpan) }
    }

    /** Leaves out the text size where it is the document's normal size, which the page already uses. */
    private fun normalize(style: RunStyle): RunStyle =
        if (!slides && style.sizePt != null && style.sizePt == styles.defaultSizePt) style.copy(sizePt = null) else style

    private companion object {
        const val CONTENT = "content.xml"
        const val MAX_SPACES = 100
        const val MAX_REPEAT = 100
    }
}
