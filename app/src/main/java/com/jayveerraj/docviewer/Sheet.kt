package com.jayveerraj.docviewer

import java.util.Locale

/** Spreadsheet cell references like `AB12`. Rows and columns are zero-based. */
object CellRef {
    private const val MAX_COLUMN = 16_384

    /** `AB12` to (row 11, column 27), or null if it isn't a cell reference. */
    fun parse(ref: String): Pair<Int, Int>? {
        var i = 0
        var column = 0
        while (i < ref.length && ref[i].uppercaseChar() in 'A'..'Z') {
            column = column * 26 + (ref[i].uppercaseChar() - 'A' + 1)
            if (column > MAX_COLUMN) return null
            i++
        }
        val digits = ref.substring(i)
        if (i == 0 || digits.isEmpty() || !digits.all { it in '0'..'9' } || digits.length > 7) return null
        val row = digits.toInt()
        return if (row < 1) null else (row - 1) to (column - 1)
    }

    /** The letters of zero-based [column]: 0 is `A`, 27 is `AB`. */
    fun column(column: Int): String {
        val letters = StringBuilder()
        var n = column + 1
        while (n > 0) {
            val rem = (n - 1) % 26
            letters.insert(0, 'A' + rem)
            n = (n - 1) / 26
        }
        return letters.toString()
    }
}

/** One cell as shown: its text, its style class from [SheetData.styleClass], and whether it holds a number. */
class SheetCell(val text: String, val style: Int, val numeric: Boolean, val colSpan: Int = 1, val rowSpan: Int = 1)

/** One sheet, with only the first [MAX_ROWS] rows and [MAX_COLUMNS] columns kept. */
class SheetData(val name: String) {
    private val cells = HashMap<Long, SheetCell>()
    private val styles = LinkedHashMap<String, Int>()
    val columnWidths = HashMap<Int, Float>()
    var defaultWidthPx = 64f
    /** The document's normal text size, used for cells without their own. */
    var fontSizePt = 11f
    /** The part of the sheet that has content. */
    var rows = 0
        private set
    var columns = 0
        private set
    var moreRows = false
        private set
    var moreColumns = false
        private set
    /** The sheet has charts or pictures, which aren't shown. */
    var hasDrawings = false

    /** The class number of a cell style; the same CSS always gets the same number. */
    fun styleClass(css: String): Int = if (css.isEmpty()) -1 else styles.getOrPut(css) { styles.size }

    val styleCss: Map<String, Int> get() = styles

    fun put(row: Int, column: Int, cell: SheetCell) {
        if (row >= MAX_ROWS) {
            moreRows = true
            return
        }
        if (column >= MAX_COLUMNS) {
            moreColumns = true
            return
        }
        cells[key(row, column)] = cell
        if (cell.text.isNotEmpty() || cell.colSpan > 1 || cell.rowSpan > 1) {
            rows = maxOf(rows, minOf(row + cell.rowSpan, MAX_ROWS))
            columns = maxOf(columns, minOf(column + cell.colSpan, MAX_COLUMNS))
        }
    }

    operator fun get(row: Int, column: Int): SheetCell? = cells[key(row, column)]

    /** Merges the cells from ([row], [column]) for [rowSpan] rows and [colSpan] columns. */
    fun merge(row: Int, column: Int, rowSpan: Int, colSpan: Int) {
        if (row >= MAX_ROWS || column >= MAX_COLUMNS || (rowSpan <= 1 && colSpan <= 1)) return
        val cell = get(row, column) ?: SheetCell("", -1, false)
        put(row, column, SheetCell(cell.text, cell.style, cell.numeric, colSpan, rowSpan))
    }

    private fun key(row: Int, column: Int) = (row.toLong() shl 32) or column.toLong()

    companion object {
        const val MAX_ROWS = 5_000
        const val MAX_COLUMNS = 100
        const val MAX_TEXT = 5_000

        /** The CSS of a cell style, from checked values only. */
        fun cellCss(run: RunStyle, background: String?, align: Align?, wrap: Boolean): String {
            val css = StringBuilder(run.css())
            Html.color(background)?.let { css.append("background-color:").append(it).append(';') }
            align?.let { css.append("text-align:").append(it.css).append(';') }
            if (wrap) css.append("white-space:pre-wrap;overflow-wrap:break-word;")
            return css.toString()
        }
    }
}

/** Writes a sheet as an HTML table with a sticky header row of column letters and a sticky column of row numbers. */
object SheetHtml {
    private const val ROW_HEADER_PX = 44
    private const val MAX_CHARS = 12_000_000

    private const val CSS = """
body{font-family:sans-serif}
table{border-collapse:separate;border-spacing:0;table-layout:fixed;background:#FFFFFF;color:#000000}
td,th{border-right:1px solid #D4D4D4;border-bottom:1px solid #D4D4D4;padding:2px 4px;white-space:nowrap;overflow:hidden;height:1.3em;vertical-align:bottom}
th{background:#F1F1F1;color:#555555;font-weight:normal;position:sticky;z-index:1;font-size:12px}
thead th{top:0;text-align:center}
tbody th{left:0;text-align:right}
thead th.c{left:0;z-index:2}
.n{text-align:right}
.w{white-space:pre-wrap;overflow-wrap:break-word}
.note{color:#777777;font-style:italic;margin:12px}
.ph{display:inline-block;background:#E0E0E0;color:#555555;border:1px solid #BDBDBD;border-radius:4px;padding:.5em 1em;margin:12px;font:13px sans-serif}
"""

    fun page(sheet: SheetData): String = DocContent.sheetPage(css(sheet), body(sheet))

    fun placeholderPage(label: String): String = DocContent.sheetPage(CSS, "<span class=\"ph\">${Html.escape(label)}</span>")

    fun notePage(text: String): String = DocContent.sheetPage(CSS, "<p class=\"note\">${Html.escape(text)}</p>")

    private fun css(sheet: SheetData): String {
        val css = StringBuilder(CSS)
        Html.number(sheet.fontSizePt, 6f, 30f)?.let { css.append("table{font-size:").append(it).append("pt}") }
        // After .n, so a cell's own alignment wins.
        for ((style, number) in sheet.styleCss) css.append(".s").append(number).append('{').append(style).append('}')
        return css.toString()
    }

    private fun body(sheet: SheetData): String {
        val out = StringBuilder()
        if (sheet.hasDrawings) out.append("<span class=\"ph\">Charts and pictures in this sheet aren't shown</span>")
        if (sheet.rows == 0) return out.append("<p class=\"note\">This sheet is empty.</p>").toString()
        val widths = (0 until sheet.columns).map { Html.number(sheet.columnWidths[it] ?: sheet.defaultWidthPx, 8f, 2000f)!!.toFloat() }
        out.append("<table style=\"width:").append((ROW_HEADER_PX + widths.sum()).toInt()).append("px\"><colgroup>")
        out.append("<col style=\"width:").append(ROW_HEADER_PX).append("px\">")
        for (width in widths) out.append("<col style=\"width:").append(width.toInt()).append("px\">")
        out.append("</colgroup><thead><tr><th class=\"c\"></th>")
        for (column in 0 until sheet.columns) out.append("<th>").append(CellRef.column(column)).append("</th>")
        out.append("</tr></thead><tbody>")
        val covered = HashSet<Long>()
        var shownRows = sheet.rows
        for (row in 0 until sheet.rows) {
            if (out.length > MAX_CHARS) {
                shownRows = row
                break
            }
            out.append("<tr><th>").append(row + 1).append("</th>")
            for (column in 0 until sheet.columns) {
                if ((row.toLong() shl 32 or column.toLong()) in covered) continue
                val cell = sheet[row, column]
                if (cell == null) {
                    out.append("<td></td>")
                    continue
                }
                val rowSpan = cell.rowSpan.coerceAtMost(sheet.rows - row)
                val colSpan = cell.colSpan.coerceAtMost(sheet.columns - column)
                for (r in row until row + rowSpan) {
                    for (c in column until column + colSpan) if (r != row || c != column) covered += (r.toLong() shl 32 or c.toLong())
                }
                out.append("<td")
                val classes = listOfNotNull("n".takeIf { cell.numeric }, "w".takeIf { '\n' in cell.text }, cell.style.takeIf { it >= 0 }?.let { "s$it" })
                if (classes.isNotEmpty()) out.append(" class=\"").append(classes.joinToString(" ")).append('"')
                if (colSpan > 1) out.append(" colspan=\"").append(colSpan).append('"')
                if (rowSpan > 1) out.append(" rowspan=\"").append(rowSpan).append('"')
                out.append('>').append(Html.escape(cell.text.take(SheetData.MAX_TEXT))).append("</td>")
            }
            out.append("</tr>")
        }
        out.append("</tbody></table>")
        val note = note(shownRows, sheet.columns, sheet.moreRows || shownRows < sheet.rows, sheet.moreColumns)
        if (note != null) out.append("<p class=\"note\">").append(Html.escape(note)).append("</p>")
        return out.toString()
    }

    /** "Showing the first … rows", when a sheet was too large to show in full. */
    fun note(rows: Int, columns: Int, moreRows: Boolean, moreColumns: Boolean): String? = when {
        moreRows && moreColumns -> "Showing the first ${count(rows)} rows and ${count(columns)} columns."
        moreRows -> "Showing the first ${count(rows)} rows."
        moreColumns -> "Showing the first ${count(columns)} columns."
        else -> null
    }

    private fun count(n: Int) = String.format(Locale.ROOT, "%,d", n)
}
