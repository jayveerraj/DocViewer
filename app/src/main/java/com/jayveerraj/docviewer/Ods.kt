package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/**
 * Reads the sheets of an OpenDocument spreadsheet (`content.xml`). Cells already hold their
 * formatted text, so nothing is calculated or reformatted. Repeated rows and columns are
 * expanded only up to the sheet limits, and empty ones aren't expanded at all.
 */
class OdsConverter(private val styles: OdfStyles) {
    fun sheets(parser: XmlPullParser): List<SheetData> {
        val sheets = ArrayList<SheetData>()
        if (!parser.toRoot()) return sheets
        parser.forEachChild {
            when (odfTag) {
                "office:automatic-styles" -> styles.read(this)
                "office:body" -> forEachChild {
                    if (odfTag == "office:spreadsheet") forEachChild { if (odfTag == "table:table") sheets += table(this) }
                }
            }
        }
        return sheets
    }

    private fun table(p: XmlPullParser): SheetData {
        val reader = TableReader(SheetData(p.attr("name").orEmpty()))
        reader.sheet.defaultWidthPx = DEFAULT_WIDTH_PX
        (styles.run("table-cell", null).sizePt ?: styles.defaultSizePt)?.let { reader.sheet.fontSizePt = it }
        reader.readTable(p)
        return reader.sheet
    }

    private inner class TableReader(val sheet: SheetData) {
        private val columnStyles = ArrayList<String?>()
        private val classes = HashMap<String?, Int>()
        private var nextRow = 0

        fun readTable(p: XmlPullParser) {
            p.forEachChild {
                when (odfTag) {
                    "table:table-column" -> column(this)
                    "table:table-columns", "table:table-header-columns", "table:table-column-group" -> readTable(this)
                    "table:table-row" -> row(this)
                    "table:table-rows", "table:table-header-rows", "table:table-row-group" -> readTable(this)
                    "table:shapes" -> sheet.hasDrawings = true
                }
            }
        }

        private fun column(p: XmlPullParser) {
            val times = p.attr("number-columns-repeated")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val width = styles.get("table-column", p.attr("style-name")) { it.columnWidth }
            val cellStyle = p.attr("default-cell-style-name")
            repeat(minOf(times, SheetData.MAX_COLUMNS - columnStyles.size).coerceAtLeast(0)) {
                width?.let { sheet.columnWidths[columnStyles.size] = it }
                columnStyles += cellStyle
            }
        }

        private fun row(p: XmlPullParser) {
            val times = p.attr("number-rows-repeated")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val start = nextRow
            nextRow += times
            val cells = ArrayList<Pair<Int, SheetCell>>()
            var hasContent = false
            var column = 0
            p.forEachChild {
                val tag = odfTag
                if (tag != "table:table-cell" && tag != "table:covered-table-cell") return@forEachChild
                val repeat = attr("number-columns-repeated")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val first = column
                column += repeat
                if (tag == "table:covered-table-cell" || start >= SheetData.MAX_ROWS) {
                    if (start >= SheetData.MAX_ROWS && hasText(this)) hasContent = true
                    return@forEachChild
                }
                val styleName = attr("style-name") ?: columnStyles.getOrNull(first)
                val numeric = attr("value-type") in NUMERIC
                val value = attr("value") ?: attr("date-value") ?: attr("time-value") ?: attr("boolean-value")
                val colSpan = attr("number-columns-spanned")?.toIntOrNull() ?: 1
                val rowSpan = attr("number-rows-spanned")?.toIntOrNull() ?: 1
                val text = cellText(this).ifEmpty { value.orEmpty() }
                val style = classes.getOrPut(styleName) { sheet.styleClass(cellCss(styleName)) }
                val merged = colSpan > 1 || rowSpan > 1
                // Empty cells that only have a style aren't repeated across many rows.
                if (text.isEmpty() && !merged && (style < 0 || times > 1)) return@forEachChild
                if (text.isNotEmpty()) hasContent = true
                val cell = SheetCell(text, style, numeric && text.isNotEmpty(), colSpan, rowSpan)
                // One column past the limit is enough to note that the sheet is wider than shown.
                val end = if (text.isNotEmpty()) SheetData.MAX_COLUMNS + 1 else SheetData.MAX_COLUMNS
                for (c in first until minOf(first + repeat, end)) cells += c to cell
            }
            if (start >= SheetData.MAX_ROWS) {
                if (hasContent) sheet.put(start, 0, SheetCell("…", -1, false))
                return
            }
            val last = if (hasContent) minOf(start + times, SheetData.MAX_ROWS + 1) else start + 1
            for (r in start until last) for ((c, cell) in cells) sheet.put(r, c, cell)
        }

        private fun cellCss(name: String?): String {
            if (name == null) return ""
            var run = styles.run("table-cell", name)
            if (run.sizePt == sheet.fontSizePt) run = run.copy(sizePt = null)
            val background = styles.get("table-cell", name) { it.background }
            val align = styles.get("table-cell", name) { it.align }
            return SheetData.cellCss(run, background, align, wrap = false)
        }

        /** The text of a cell: its paragraphs, one per line. Comments aren't included. */
        private fun cellText(p: XmlPullParser): String {
            val text = StringBuilder()
            p.forEachChild {
                when (odfTag) {
                    "text:p", "text:h" -> {
                        if (text.isNotEmpty()) text.append('\n')
                        inlineText(this, text)
                    }
                    "draw:frame", "draw:custom-shape", "draw:g" -> sheet.hasDrawings = true
                }
            }
            return text.toString()
        }

        private fun hasText(p: XmlPullParser): Boolean {
            var found = false
            p.forEachDescendant { if (odfTag == "text:p") found = true }
            return found
        }

        private fun inlineText(p: XmlPullParser, text: StringBuilder) {
            p.forEachChild(onText = { text.append(it) }) {
                when (odfTag) {
                    "text:s" -> text.append(" ".repeat(attr("c")?.toIntOrNull()?.coerceIn(1, MAX_SPACES) ?: 1))
                    "text:tab" -> text.append('\t')
                    "text:line-break" -> text.append('\n')
                    "office:annotation", "text:note" -> {}
                    else -> inlineText(this, text)
                }
            }
        }
    }

    private companion object {
        const val DEFAULT_WIDTH_PX = 85f
        const val MAX_SPACES = 100
        val NUMERIC = setOf("float", "percentage", "currency", "date", "time")
    }
}
