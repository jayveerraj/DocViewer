package com.jayveerraj.docviewer

import java.util.Locale

/** Escaping and checks for everything written into the generated page. Text from a document never becomes markup. */
object Html {
    private val hexColor = Regex("^#?[0-9A-Fa-f]{6}$")

    fun escape(text: String): String {
        val out = StringBuilder(text.length + 16)
        for (c in text) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                else -> if (c >= ' ' || c == '\t' || c == '\n') out.append(c)
            }
        }
        return out.toString()
    }

    /** `#RRGGBB` for a six-digit hex colour, or null for anything else, so no other text can reach the CSS. */
    fun color(value: String?): String? {
        val v = value?.trim() ?: return null
        return if (hexColor.matches(v)) "#" + v.removePrefix("#").uppercase(Locale.ROOT) else null
    }

    /** A number for CSS, clamped to [min]..[max] and rounded to 2 decimals, or null if it isn't a number. */
    fun number(value: Float?, min: Float, max: Float): String? {
        if (value == null || value.isNaN()) return null
        val rounded = Math.round(value.coerceIn(min, max) * 100.0) / 100.0
        return if (rounded == Math.floor(rounded)) rounded.toLong().toString() else String.format(Locale.ROOT, "%.2f", rounded).trimEnd('0')
    }
}

enum class Align(val css: String) { Left("left"), Center("center"), Right("right"), Justify("justify") }

/** Character formatting. Null means "not set here", so styles can be layered: style, then direct formatting. */
data class RunStyle(
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strike: Boolean? = null,
    val sizePt: Float? = null,
    /** Already checked with [Html.color]. */
    val color: String? = null,
    val background: String? = null,
    val superscript: Boolean? = null,
    val subscript: Boolean? = null,
    val monospace: Boolean? = null,
    val hidden: Boolean? = null,
) {
    /** These settings with [over] on top. */
    operator fun plus(over: RunStyle?): RunStyle = if (over == null) this else RunStyle(
        bold = over.bold ?: bold,
        italic = over.italic ?: italic,
        underline = over.underline ?: underline,
        strike = over.strike ?: strike,
        sizePt = over.sizePt ?: sizePt,
        color = over.color ?: color,
        background = over.background ?: background,
        superscript = over.superscript ?: superscript,
        subscript = over.subscript ?: subscript,
        monospace = over.monospace ?: monospace,
        hidden = over.hidden ?: hidden,
    )

    /** The CSS for this style. With [vwPerPt], text sizes scale with the screen width (for slides). */
    fun css(vwPerPt: Float? = null): String {
        val css = StringBuilder()
        bold?.let { css.append(if (it) "font-weight:bold;" else "font-weight:normal;") }
        italic?.let { css.append(if (it) "font-style:italic;" else "font-style:normal;") }
        val lines = listOfNotNull("underline".takeIf { underline == true }, "line-through".takeIf { strike == true })
        if (lines.isNotEmpty()) css.append("text-decoration:").append(lines.joinToString(" ")).append(';')
        if (vwPerPt != null) {
            Html.number(sizePt?.let { it * vwPerPt }, 0.1f, 50f)?.let { css.append("font-size:").append(it).append("vw;") }
        } else {
            Html.number(sizePt, MIN_PT, MAX_PT)?.let { css.append("font-size:").append(it).append("pt;") }
        }
        Html.color(color)?.let { css.append("color:").append(it).append(';') }
        Html.color(background)?.let { css.append("background-color:").append(it).append(';') }
        if (superscript == true) css.append("vertical-align:super;font-size:smaller;")
        else if (subscript == true) css.append("vertical-align:sub;font-size:smaller;")
        if (monospace == true) css.append("font-family:monospace;")
        return css.toString()
    }

    companion object {
        const val MIN_PT = 4f
        const val MAX_PT = 96f
        private val monospaceFonts = Regex("courier|consolas|mono|menlo|lucida console", RegexOption.IGNORE_CASE)

        /** Font names are never written to the page; only fixed-width fonts are kept, as the generic `monospace`. */
        fun isMonospace(font: String?): Boolean? = font?.let { monospaceFonts.containsMatchIn(it) }

        /** Word's highlight colour names. */
        val HIGHLIGHTS = mapOf(
            "yellow" to "#FFFF00", "green" to "#00FF00", "cyan" to "#00FFFF", "magenta" to "#FF00FF", "blue" to "#0000FF",
            "red" to "#FF0000", "darkBlue" to "#000080", "darkCyan" to "#008080", "darkGreen" to "#008000",
            "darkMagenta" to "#800080", "darkRed" to "#800000", "darkYellow" to "#808000", "darkGray" to "#808080",
            "lightGray" to "#C0C0C0", "black" to "#000000", "white" to "#FFFFFF",
        )
    }
}

/**
 * The pictures a page shows, served by the viewer as `https://doc.local/media/<n>`.
 * Only picture types the WebView can show safely get a number; everything else becomes a placeholder.
 */
class MediaList(private val exists: (String) -> Boolean) {
    private val paths = ArrayList<String>()
    private val numbers = HashMap<String, Int>()

    val all: List<String> get() = paths

    /** The number of the picture at [path] inside the zip, or null if it can't be shown. */
    fun add(path: String?): Int? {
        if (path == null || mimeType(path) == null || !exists(path)) return null
        return numbers.getOrPut(path) { paths.add(path); paths.lastIndex }
    }

    companion object {
        private val TYPES = mapOf(
            "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "jpe" to "image/jpeg", "gif" to "image/gif",
            "webp" to "image/webp", "bmp" to "image/bmp", "svg" to "image/svg+xml",
        )

        fun mimeType(path: String): String? = TYPES[path.substringAfterLast('.', "").lowercase(Locale.ROOT)]

        fun url(number: Int) = "https://${DocContent.HOST}/media/$number"
    }
}

/** Stops conversion once a page gets too large to show; what was made so far is still shown. */
class OutputFull : RuntimeException()

/**
 * Writes the body of a page: paragraphs, simple lists, tables, pictures and placeholders.
 * All text goes through [Html.escape], and all styles through [RunStyle.css].
 */
class HtmlOut private constructor(private val budget: IntArray) {
    constructor(maxChars: Int = MAX_CHARS) : this(intArrayOf(maxChars))

    val out = StringBuilder()
    private val lists = ArrayList<ListLevel>()
    private val openParagraphs = ArrayList<OpenParagraph>()

    /** One level of a list that is open in the page. */
    private class ListLevel(val key: String, val tag: String)

    private class OpenParagraph(val tag: String, val start: Int)

    /** Text sizes in `vw` instead of points, for slides that scale with the screen. */
    var vwPerPt: Float? = null

    /** A separate output, for example for a table cell, sharing this one's size limit. */
    fun child() = HtmlOut(budget).also { it.vwPerPt = vwPerPt }

    fun raw(html: String) {
        out.append(html)
        budget[0] -= html.length
        if (budget[0] < 0) throw OutputFull()
    }

    /** Adds HTML made by a [child], which was already counted. */
    fun addChild(html: String) {
        out.append(html)
    }

    override fun toString() = out.toString()

    fun text(text: String, style: RunStyle) {
        if (text.isEmpty() || style.hidden == true) return
        val css = style.css(vwPerPt)
        if (css.isEmpty()) raw(Html.escape(text)) else raw("<span style=\"$css\">${Html.escape(text)}</span>")
    }

    fun lineBreak() = raw("<br>")

    fun pageBreak() = raw("<span class=\"pb\"></span>")

    fun anchor(name: String) = raw("<a id=\"${Html.escape(name)}\"></a>")

    fun startLink(anchor: String) = raw("<a href=\"#${Html.escape(anchor)}\">")

    fun endLink() = raw("</a>")

    fun image(number: Int, widthPx: Float?, alt: String?) {
        val width = Html.number(widthPx, 1f, 4000f)?.let { " style=\"width:${it}px\"" }.orEmpty()
        raw("<img src=\"${MediaList.url(number)}\" alt=\"${Html.escape(alt.orEmpty())}\"$width>")
    }

    /** A grey box with a short label for content that can't be shown. */
    fun placeholder(label: String) = raw("<span class=\"ph\">${Html.escape(label)}</span>")

    /**
     * Starts a paragraph, or a heading for [heading] 1 to 6. A [boxed] paragraph is inside a text box,
     * which is itself inside a paragraph, so it is written as a block `span`.
     */
    fun startParagraph(heading: Int, align: Align?, pageBreakBefore: Boolean, boxed: Boolean = false) {
        if (pageBreakBefore) {
            if (!boxed) closeLists()
            pageBreak()
        }
        val tag = when {
            boxed -> "span"
            heading in 1..6 -> "h$heading"
            else -> "p"
        }
        val attrs = StringBuilder()
        if (boxed) attrs.append(" class=\"bp\"")
        val css = StringBuilder()
        if (boxed && heading in 1..6) css.append("font-weight:bold;")
        if (align != null) css.append("text-align:").append(align.css).append(';')
        if (css.isNotEmpty()) attrs.append(" style=\"").append(css).append('"')
        raw("<$tag$attrs>")
        openParagraphs += OpenParagraph(tag, out.length)
    }

    /** Ends the paragraph; an empty one keeps its line, as in the document. */
    fun endParagraph() {
        val paragraph = openParagraphs.removeAt(openParagraphs.lastIndex)
        if (out.length == paragraph.start) raw("<br>")
        raw("</${paragraph.tag}>")
    }

    /**
     * Starts an item at [level] (0-based) of the list [key], opening or closing nested lists as needed.
     * [type] is a CSS list-style-type; [start] the number of the first item when a numbered list opens.
     */
    fun startListItem(key: String, level: Int, ordered: Boolean, type: String, start: Int) {
        val depth = level.coerceIn(0, MAX_LIST_DEPTH - 1) + 1
        while (lists.size > depth) closeList()
        if (lists.size == depth && lists.last().key != "$key/${depth - 1}") closeList()
        while (lists.size < depth) {
            val tag = if (ordered) "ol" else "ul"
            val startAttr = if (ordered && start != 1) " start=\"$start\"" else ""
            raw("<$tag style=\"list-style-type:$type\"$startAttr>")
            lists += ListLevel("$key/${lists.size}", tag)
        }
        raw("<li>")
    }

    fun endListItem() = raw("</li>")

    fun closeLists() {
        while (lists.isNotEmpty()) closeList()
    }

    private fun closeList() {
        raw("</${lists.removeAt(lists.lastIndex).tag}>")
    }

    companion object {
        const val MAX_CHARS = 12_000_000
        const val MAX_LIST_DEPTH = 9

        /** CSS list-style-type for a numbering format; null for bullets. */
        fun listType(format: String?): String? = when (format) {
            null, "bullet", "none", "" -> null
            "lowerLetter", "a" -> "lower-alpha"
            "upperLetter", "A" -> "upper-alpha"
            "lowerRoman", "i" -> "lower-roman"
            "upperRoman", "I" -> "upper-roman"
            else -> "decimal"
        }
    }
}

/** A table built cell by cell, so merged cells can be worked out before it is written. */
class TableBuilder {
    class Cell(val column: Int, val colSpan: Int, var rowSpan: Int, val html: String, val background: String?, val continues: Boolean)

    val rows = ArrayList<MutableList<Cell>>()

    fun newRow() {
        rows.add(ArrayList())
    }

    /** Adds a cell to the current row. [continues] marks a cell covered by the merged cell above it (Word's vMerge). */
    fun cell(colSpan: Int, html: String, background: String?, continues: Boolean = false, rowSpan: Int = 1) {
        val row = rows.last()
        val column = row.lastOrNull()?.let { it.column + it.colSpan } ?: 0
        row += Cell(column, colSpan.coerceIn(1, MAX_SPAN), rowSpan.coerceIn(1, MAX_SPAN), html, background, continues)
    }

    /** Writes the table into [out]. Cell contents were already counted against its size limit. */
    fun writeTo(out: HtmlOut) {
        out.closeLists()
        out.addChild(toHtml())
    }

    fun toHtml(): String {
        // Word marks merged cells going down with a "continue" cell in each following row.
        for ((r, row) in rows.withIndex()) {
            for (cell in row) {
                if (cell.continues) continue
                var next = r + 1
                while (next < rows.size && rows[next].any { it.continues && it.column == cell.column }) next++
                if (next > r + 1) cell.rowSpan = next - r
            }
        }
        val out = StringBuilder("<div class=\"tw\"><table>")
        for (row in rows) {
            out.append("<tr>")
            for (cell in row) {
                if (cell.continues) continue
                out.append("<td")
                if (cell.colSpan > 1) out.append(" colspan=\"").append(cell.colSpan).append('"')
                if (cell.rowSpan > 1) out.append(" rowspan=\"").append(cell.rowSpan).append('"')
                Html.color(cell.background)?.let { out.append(" style=\"background-color:").append(it).append('"') }
                out.append('>').append(cell.html).append("</td>")
            }
            out.append("</tr>")
        }
        return out.append("</table></div>").toString()
    }

    private companion object {
        const val MAX_SPAN = 1000
    }
}
