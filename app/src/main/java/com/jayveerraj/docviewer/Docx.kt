package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/** A link from one part of an Office Open XML file to another, from a `.rels` file. */
class Relationship(val type: String, val target: String?, val external: Boolean)

object Relationships {
    /** The `.rels` file that belongs to the part at [partPath], for example `word/_rels/document.xml.rels`. */
    fun pathFor(partPath: String): String {
        val dir = partPath.substringBeforeLast('/', "")
        val name = partPath.substringAfterLast('/')
        return if (dir.isEmpty()) "_rels/$name.rels" else "$dir/_rels/$name.rels"
    }

    /** Reads a `.rels` file; targets inside the zip are resolved against [partPath]. */
    fun parse(parser: XmlPullParser, partPath: String): Map<String, Relationship> {
        val rels = HashMap<String, Relationship>()
        if (!parser.toRoot()) return rels
        parser.forEachChild { name ->
            if (name != "Relationship") return@forEachChild
            val id = attr("Id") ?: return@forEachChild
            val external = attr("TargetMode") == "External"
            val target = if (external) null else attr("Target")?.let { DocPaths.resolve(partPath, it)?.path }
            rels[id] = Relationship(attr("Type").orEmpty(), target, external)
        }
        return rels
    }
}

/** Paragraph settings, from a style or set directly on a paragraph. */
data class DocxParagraphProps(
    val styleId: String? = null,
    val align: Align? = null,
    val outlineLevel: Int? = null,
    val numId: String? = null,
    val numLevel: Int? = null,
    val pageBreakBefore: Boolean? = null,
)

class DocxStyle(val name: String?, val basedOn: String?, val paragraph: DocxParagraphProps, val run: RunStyle)

/** The styles in `word/styles.xml`. */
class DocxStyles(private val styles: Map<String, DocxStyle>, val defaultParagraph: String?, val defaultRun: RunStyle) {
    /** The style [id] and the styles it is based on, nearest first. */
    private fun chain(id: String?): List<DocxStyle> {
        val result = ArrayList<DocxStyle>()
        var next = id
        while (next != null && result.size < MAX_CHAIN) {
            val style = styles[next] ?: break
            result += style
            next = style.basedOn
        }
        return result
    }

    /** The heading level 1 to 6 of the paragraph style [id], or 0. */
    fun heading(id: String?): Int {
        for (style in chain(id)) {
            style.paragraph.outlineLevel?.let { return if (it in 0..5) it + 1 else 0 }
            style.name?.let { name -> headingName.matchEntire(name.trim())?.let { return it.groupValues[1].toInt() } }
        }
        return id?.let { headingName.matchEntire(it)?.groupValues?.get(1)?.toInt() } ?: 0
    }

    /** A paragraph setting from the style [id] or the styles it is based on. */
    fun <T> paragraph(id: String?, get: (DocxParagraphProps) -> T?): T? = chain(id).firstNotNullOfOrNull { get(it.paragraph) }

    /** The character formatting of the style [id], including what it inherits. */
    fun run(id: String?): RunStyle = chain(id).foldRight(RunStyle()) { style, merged -> merged + style.run }

    companion object {
        val EMPTY = DocxStyles(emptyMap(), null, RunStyle())
        private const val MAX_CHAIN = 20
        private val headingName = Regex("(?i)heading ?([1-6])")

        fun parse(parser: XmlPullParser): DocxStyles {
            val styles = HashMap<String, DocxStyle>()
            var defaultParagraph: String? = null
            var defaultRun = RunStyle()
            if (!parser.toRoot()) return EMPTY
            parser.forEachChild { name ->
                when (name) {
                    "docDefaults" -> forEachDescendant { if (it == "rPr") defaultRun = DocxConverter.runProps(this).second }
                    "style" -> {
                        val id = attr("styleId") ?: return@forEachChild
                        val paragraphType = attr("type") == "paragraph"
                        if (paragraphType && attr("default").let { it == "1" || it == "true" }) defaultParagraph = id
                        var styleName: String? = null
                        var basedOn: String? = null
                        var paragraph = DocxParagraphProps()
                        var run = RunStyle()
                        forEachChild { child ->
                            when (child) {
                                "name" -> styleName = attr("val")
                                "basedOn" -> basedOn = attr("val")
                                "pPr" -> paragraph = DocxConverter.paragraphProps(this)
                                "rPr" -> run = DocxConverter.runProps(this).second
                            }
                        }
                        styles[id] = DocxStyle(styleName, basedOn, paragraph, run)
                    }
                }
            }
            return DocxStyles(styles, defaultParagraph, defaultRun)
        }
    }
}

/** The list formats in `word/numbering.xml`: for each list and level, the number format and first number. */
class DocxNumbering(private val lists: Map<String, Map<Int, Level>>) {
    class Level(val format: String?, val start: Int)

    fun level(numId: String, level: Int): Level? = lists[numId]?.get(level)

    fun has(numId: String) = numId in lists

    companion object {
        val EMPTY = DocxNumbering(emptyMap())

        fun parse(parser: XmlPullParser): DocxNumbering {
            val abstract = HashMap<String, Map<Int, Level>>()
            val nums = HashMap<String, String>()
            if (!parser.toRoot()) return EMPTY
            parser.forEachChild { name ->
                when (name) {
                    "abstractNum" -> {
                        val id = attr("abstractNumId") ?: return@forEachChild
                        val levels = HashMap<Int, Level>()
                        forEachChild { child ->
                            if (child != "lvl") return@forEachChild
                            val ilvl = attr("ilvl")?.toIntOrNull() ?: return@forEachChild
                            var format: String? = null
                            var start = 1
                            forEachChild {
                                when (it) {
                                    "numFmt" -> format = attr("val")
                                    "start" -> start = attr("val")?.toIntOrNull() ?: 1
                                }
                            }
                            levels[ilvl] = Level(format, start)
                        }
                        abstract[id] = levels
                    }
                    "num" -> {
                        val id = attr("numId") ?: return@forEachChild
                        forEachChild { if (it == "abstractNumId") attr("val")?.let { ref -> nums[id] = ref } }
                    }
                }
            }
            return DocxNumbering(nums.mapNotNull { (id, ref) -> abstract[ref]?.let { id to it } }.toMap())
        }
    }
}

/** Turns `word/document.xml` into the body of a page. */
class DocxConverter(
    private val styles: DocxStyles,
    private val numbering: DocxNumbering,
    private val rels: Map<String, Relationship>,
    private val media: MediaList,
) {
    /** Running numbers of each numbered list, per level. */
    private val counters = HashMap<String, IntArray>()

    /** The body HTML. A very large document is cut short with [truncatedNote] at the end. */
    fun convert(parser: XmlPullParser, truncatedNote: String = ""): String {
        val out = HtmlOut()
        try {
            if (parser.toRoot()) parser.forEachChild { if (it == "body") blocks(this, out, boxed = false) }
            out.closeLists()
        } catch (e: OutputFull) {
            out.addChild(DocContent.truncatedNote(truncatedNote))
        }
        return out.toString()
    }

    /** Paragraphs and tables inside the current element (the body, a table cell or a text box). */
    private fun blocks(p: XmlPullParser, out: HtmlOut, boxed: Boolean) {
        p.forEachChild { name -> block(this, name, out, boxed) }
    }

    private fun block(p: XmlPullParser, name: String, out: HtmlOut, boxed: Boolean) {
        when (name) {
            "p" -> paragraph(p, out, boxed)
            "tbl" -> table(p, out)
            "sdt" -> p.forEachChild { if (it == "sdtContent") blocks(this, out, boxed) }
            "customXml", "ins", "moveTo" -> blocks(p, out, boxed)
            "oMathPara", "oMath" -> placeholder(out, EQUATION)
            "AlternateContent" -> alternateContent(p) { blocks(it, out, boxed) }
        }
    }

    private fun paragraph(p: XmlPullParser, out: HtmlOut, boxed: Boolean) {
        var props = DocxParagraphProps()
        var started = false
        var listItem = false
        var base = RunStyle()

        fun start() {
            if (started) return
            started = true
            val styleId = props.styleId ?: styles.defaultParagraph
            val heading = props.outlineLevel?.let { if (it in 0..5) it + 1 else 0 } ?: styles.heading(styleId)
            val align = props.align ?: styles.paragraph(styleId) { it.align }
            val pageBreak = props.pageBreakBefore ?: styles.paragraph(styleId) { it.pageBreakBefore } ?: false
            val numId = (props.numId ?: styles.paragraph(styleId) { it.numId })?.takeIf { it != "0" && numbering.has(it) }
            base = normalize(styles.run(styleId))
            if (!boxed && heading == 0 && numId != null) {
                val level = (props.numLevel ?: styles.paragraph(styleId) { it.numLevel } ?: 0).coerceIn(0, HtmlOut.MAX_LIST_DEPTH - 1)
                val format = numbering.level(numId, level)
                val type = HtmlOut.listType(format?.format)
                val count = counters.getOrPut(numId) { IntArray(HtmlOut.MAX_LIST_DEPTH) { Int.MIN_VALUE } }
                for (deeper in level + 1 until count.size) count[deeper] = Int.MIN_VALUE
                count[level] = if (count[level] == Int.MIN_VALUE) format?.start ?: 1 else count[level] + 1
                if (pageBreak) out.pageBreak()
                out.startListItem(numId, level, type != null, type ?: "disc", count[level])
                listItem = true
                out.startParagraph(0, align, pageBreakBefore = false)
            } else {
                if (!boxed) out.closeLists()
                out.startParagraph(heading, align, pageBreak, boxed)
            }
        }

        p.forEachChild { name ->
            if (name == "pPr") {
                props = paragraphProps(this)
                return@forEachChild
            }
            start()
            inline(this, name, out, base)
        }
        start()
        out.endParagraph()
        if (listItem) out.endListItem()
    }

    /** Runs and the elements that contain them. */
    private fun inline(p: XmlPullParser, name: String, out: HtmlOut, base: RunStyle) {
        when (name) {
            "r" -> run(p, out, base)
            "hyperlink" -> {
                // Only links to a place in the document work; links to websites are plain text.
                val anchor = p.attr("anchor")
                if (anchor != null) out.startLink(anchor)
                p.forEachChild { inline(this, it, out, base) }
                if (anchor != null) out.endLink()
            }
            "bookmarkStart" -> p.attr("name")?.takeIf { it != "_GoBack" }?.let(out::anchor)
            "ins", "smartTag", "customXml", "fldSimple", "moveTo", "dir", "bdo", "sdtContent" ->
                p.forEachChild { inline(this, it, out, base) }
            "sdt" -> p.forEachChild { if (it == "sdtContent") forEachChild { child -> inline(this, child, out, base) } }
            "oMath", "oMathPara" -> placeholder(out, EQUATION)
            "AlternateContent" -> alternateContent(p) { it.forEachChild { child -> inline(this, child, out, base) } }
        }
    }

    private fun run(p: XmlPullParser, out: HtmlOut, base: RunStyle) {
        var style = base
        p.forEachChild { name ->
            when (name) {
                "rPr" -> {
                    val (styleId, direct) = runProps(this)
                    style = normalize(base + styles.run(styleId) + direct)
                }
                "t" -> out.text(textContent(), style)
                "tab", "ptab" -> out.text("\u2003", style)
                "noBreakHyphen" -> out.text("\u2011", style)
                "br" -> if (attr("type") == "page") out.pageBreak() else out.lineBreak()
                "cr" -> out.lineBreak()
                "drawing" -> drawing(this, out)
                "pict", "object" -> vml(this, out, isObject = name == "object")
                "AlternateContent" -> alternateContent(this) { run(it, out, style) }
            }
        }
    }

    /** Office files offer a newer and an older version of some content; the first (newer) one is shown. */
    private inline fun alternateContent(p: XmlPullParser, show: (XmlPullParser) -> Unit) {
        var shown = false
        p.forEachChild { name ->
            if (!shown && (name == "Choice" || name == "Fallback")) {
                shown = true
                show(this)
            }
        }
    }

    /** A DrawingML picture, chart, SmartArt, shape or text box. */
    private fun drawing(p: XmlPullParser, out: HtmlOut) {
        var widthEmu: Long? = null
        var alt: String? = null
        var kind: String? = null
        var picture: String? = null
        var pictureExternal = false
        val box = out.child()
        var hasBox = false
        p.forEachDescendant { name ->
            when (name) {
                "extent" -> if (widthEmu == null) widthEmu = attr("cx")?.toLongOrNull()
                "docPr" -> if (alt == null) alt = attr("descr")?.ifBlank { null } ?: attr("title")?.ifBlank { null }
                "graphicData" -> if (kind == null) kind = attr("uri").orEmpty()
                "blip" -> if (picture == null && !pictureExternal) {
                    val rel = attr("embed")?.let(rels::get)
                    picture = rel?.target
                    pictureExternal = rel == null || rel.external
                }
                "txbxContent" -> {
                    hasBox = true
                    blocks(this, box, boxed = true)
                }
            }
        }
        val uri = kind.orEmpty()
        when {
            uri.endsWith("/picture") -> image(out, picture, widthEmu?.let { it / EMU_PER_PX }, alt)
            uri.endsWith("/chart") || uri.contains("chart", ignoreCase = true) -> placeholder(out, "Chart")
            uri.endsWith("/diagram") -> placeholder(out, "SmartArt")
            hasBox -> textBox(out, box)
            uri.contains("Group", ignoreCase = true) || uri.contains("Canvas", ignoreCase = true) -> placeholder(out, "Drawing")
            uri.contains("Shape", ignoreCase = true) -> placeholder(out, "Shape")
            else -> placeholder(out, "Embedded content")
        }
    }

    /** Older VML pictures, shapes and embedded objects. */
    private fun vml(p: XmlPullParser, out: HtmlOut, isObject: Boolean) {
        var picture: String? = null
        var widthPt: Float? = null
        val box = out.child()
        var hasBox = false
        p.forEachDescendant { name ->
            when (name) {
                "shape", "rect", "roundrect", "oval" -> if (widthPt == null) {
                    widthPt = attr("style")?.let { vmlWidth.find(it)?.groupValues?.get(1)?.toFloatOrNull() }
                }
                "imagedata" -> if (picture == null) picture = attr("id")?.let(rels::get)?.takeIf { !it.external }?.target ?: ""
                "txbxContent" -> {
                    hasBox = true
                    blocks(this, box, boxed = true)
                }
            }
        }
        when {
            isObject -> placeholder(out, "Embedded object")
            picture != null -> image(out, picture, widthPt?.let { it * PX_PER_PT }, null)
            hasBox -> textBox(out, box)
            else -> placeholder(out, "Shape")
        }
    }

    private fun image(out: HtmlOut, path: String?, widthPx: Float?, alt: String?) {
        val number = media.add(path?.ifEmpty { null })
        if (number == null) placeholder(out, "Image") else out.image(number, widthPx, alt)
    }

    private fun textBox(out: HtmlOut, box: HtmlOut) {
        out.raw("<span class=\"tb\">")
        out.addChild(box.toString())
        out.raw("</span>")
    }

    private fun placeholder(out: HtmlOut, label: String) = out.placeholder(label)

    private fun table(p: XmlPullParser, out: HtmlOut) {
        val table = TableBuilder()
        p.forEachChild { name -> if (name == "tr") row(this, table, out, newRow = true) }
        table.writeTo(out)
    }

    private fun row(p: XmlPullParser, table: TableBuilder, out: HtmlOut, newRow: Boolean) {
        if (newRow) table.newRow()
        p.forEachChild { name ->
            when (name) {
                "tc" -> cell(this, table, out)
                "sdt", "sdtContent", "customXml" -> row(this, table, out, newRow = false)
            }
        }
    }

    private fun cell(p: XmlPullParser, table: TableBuilder, out: HtmlOut) {
        var span = 1
        var continues = false
        var fill: String? = null
        val content = out.child()
        p.forEachChild { name ->
            if (name == "tcPr") {
                forEachChild { prop ->
                    when (prop) {
                        "gridSpan" -> span = attr("val")?.toIntOrNull() ?: 1
                        // vMerge without "restart" continues the merged cell above.
                        "vMerge" -> continues = attr("val").let { it == null || it == "continue" }
                        "shd" -> fill = Html.color(attr("fill"))
                    }
                }
            } else {
                block(this, name, content, boxed = false)
            }
        }
        content.closeLists()
        table.cell(span, content.toString(), fill, continues)
    }

    /** Leaves out the text size where it is the document's normal size, which the page already uses. */
    private fun normalize(style: RunStyle): RunStyle =
        if (style.sizePt != null && style.sizePt == styles.defaultRun.sizePt) style.copy(sizePt = null) else style

    companion object {
        private const val EQUATION = "Equation"
        private const val EMU_PER_PX = 9525f
        private const val PX_PER_PT = 96f / 72f
        private val vmlWidth = Regex("(?:^|;)\\s*width:\\s*([0-9.]+)pt")

        fun paragraphProps(p: XmlPullParser): DocxParagraphProps {
            var props = DocxParagraphProps()
            p.forEachChild { name ->
                when (name) {
                    "pStyle" -> props = props.copy(styleId = attr("val"))
                    "jc" -> props = props.copy(align = align(attr("val")))
                    "outlineLvl" -> props = props.copy(outlineLevel = attr("val")?.toIntOrNull())
                    "pageBreakBefore" -> props = props.copy(pageBreakBefore = onOff())
                    "numPr" -> forEachChild { child ->
                        when (child) {
                            "numId" -> props = props.copy(numId = attr("val"))
                            "ilvl" -> props = props.copy(numLevel = attr("val")?.toIntOrNull())
                        }
                    }
                }
            }
            return props
        }

        /** The character style id and the direct formatting in a `w:rPr`. */
        fun runProps(p: XmlPullParser): Pair<String?, RunStyle> {
            var styleId: String? = null
            var style = RunStyle()
            p.forEachChild { name ->
                when (name) {
                    "rStyle" -> styleId = attr("val")
                    "b" -> style = style.copy(bold = onOff())
                    "i" -> style = style.copy(italic = onOff())
                    "u" -> style = style.copy(underline = onOff())
                    "strike", "dstrike" -> style = style.copy(strike = onOff())
                    "sz" -> attr("val")?.toFloatOrNull()?.let { style = style.copy(sizePt = it / 2) }
                    "color" -> Html.color(attr("val"))?.let { style = style.copy(color = it) }
                    "highlight" -> RunStyle.HIGHLIGHTS[attr("val")]?.let { style = style.copy(background = it) }
                    "shd" -> if (style.background == null) Html.color(attr("fill"))?.let { style = style.copy(background = it) }
                    "vertAlign" -> {
                        val value = attr("val")
                        style = style.copy(superscript = value == "superscript", subscript = value == "subscript")
                    }
                    "rFonts" -> RunStyle.isMonospace(attr("ascii") ?: attr("hAnsi"))?.let { style = style.copy(monospace = it) }
                    "vanish" -> style = style.copy(hidden = onOff())
                }
            }
            return styleId to style
        }

        fun align(value: String?): Align? = when (value) {
            "left", "start" -> Align.Left
            "center" -> Align.Center
            "right", "end" -> Align.Right
            "both", "distribute", "justify" -> Align.Justify
            else -> null
        }
    }
}
