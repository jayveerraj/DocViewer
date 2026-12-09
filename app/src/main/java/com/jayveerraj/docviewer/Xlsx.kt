package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

class XlsxSheetRef(val name: String, val relId: String?, val hidden: Boolean)

class XlsxWorkbook(val sheets: List<XlsxSheetRef>, val date1904: Boolean)

/** The cell formats in `xl/styles.xml`. */
class XlsxStyles(private val cells: List<CellStyle>, private val numberFormats: Map<Int, String>, val fontSizePt: Float?) {
    class CellStyle(val numberFormat: Int, val css: String)

    fun css(index: Int): String = cells.getOrNull(index)?.css.orEmpty()

    fun formatCode(index: Int): String = NumberFormat.code(cells.getOrNull(index)?.numberFormat ?: 0, numberFormats)

    companion object {
        val EMPTY = XlsxStyles(emptyList(), emptyMap(), null)

        fun parse(p: XmlPullParser, theme: List<String> = emptyList()): XlsxStyles {
            val formats = HashMap<Int, String>()
            val fonts = ArrayList<RunStyle>()
            val fills = ArrayList<String?>()
            val xfs = ArrayList<Triple<Int, Int, Int>>()
            val alignments = ArrayList<Align?>()
            val wraps = ArrayList<Boolean>()
            if (!p.toRoot()) return EMPTY
            p.forEachChild { name ->
                when (name) {
                    "numFmts" -> forEachChild {
                        val id = attr("numFmtId")?.toIntOrNull()
                        val code = attr("formatCode")
                        if (it == "numFmt" && id != null && code != null) formats[id] = code
                    }
                    "fonts" -> forEachChild { if (it == "font") fonts += font(this, theme) }
                    "fills" -> forEachChild { if (it == "fill") fills += fill(this, theme) }
                    "cellXfs" -> forEachChild { child ->
                        if (child != "xf") return@forEachChild
                        xfs += Triple(attr("numFmtId")?.toIntOrNull() ?: 0, attr("fontId")?.toIntOrNull() ?: 0, attr("fillId")?.toIntOrNull() ?: 0)
                        var align: Align? = null
                        var wrap = false
                        forEachChild {
                            if (it == "alignment") {
                                align = align(attr("horizontal"))
                                wrap = attr("wrapText").let { value -> value == "1" || value == "true" }
                            }
                        }
                        alignments += align
                        wraps += wrap
                    }
                }
            }
            val defaultSize = fonts.firstOrNull()?.sizePt
            val cells = xfs.mapIndexed { i, (format, font, fill) ->
                val run = fonts.getOrNull(font)?.let { if (it.sizePt == defaultSize) it.copy(sizePt = null) else it } ?: RunStyle()
                CellStyle(format, SheetData.cellCss(run, fills.getOrNull(fill), alignments[i], wraps[i]))
            }
            return XlsxStyles(cells, formats, defaultSize)
        }

        private fun font(p: XmlPullParser, theme: List<String>): RunStyle {
            var style = RunStyle()
            p.forEachChild { name ->
                when (name) {
                    "b" -> style = style.copy(bold = onOff())
                    "i" -> style = style.copy(italic = onOff())
                    "u" -> style = style.copy(underline = onOff())
                    "strike" -> style = style.copy(strike = onOff())
                    "sz" -> style = style.copy(sizePt = attr("val")?.toFloatOrNull())
                    "color" -> style = style.copy(color = colorOf(this, theme))
                    "name" -> style = style.copy(monospace = RunStyle.isMonospace(attr("val")))
                    "vertAlign" -> {
                        val value = attr("val")
                        style = style.copy(superscript = value == "superscript", subscript = value == "subscript")
                    }
                }
            }
            return style
        }

        /** A solid fill colour; patterns and gradients are left out. */
        private fun fill(p: XmlPullParser, theme: List<String>): String? {
            var color: String? = null
            p.forEachChild { name ->
                if (name == "patternFill" && attr("patternType") == "solid") {
                    forEachChild { if (it == "fgColor") color = colorOf(this, theme) }
                }
            }
            return color
        }

        /** An `rgb` colour, or a `theme` colour lightened or darkened by its `tint`. Indexed colours aren't used. */
        private fun colorOf(p: XmlPullParser, theme: List<String>): String? {
            argb(p.attr("rgb"))?.let { return it }
            val index = p.attr("theme")?.toIntOrNull() ?: return null
            // Excel numbers the first two pairs of theme colours the other way round.
            val base = theme.getOrNull(if (index < 4) index xor 1 else index) ?: return null
            return tint(base, p.attr("tint")?.toDoubleOrNull() ?: 0.0)
        }

        /** Applies an Office tint (-1 darker to 1 lighter) to a `#RRGGBB` colour, through its HSL lightness. */
        fun tint(color: String, tint: Double): String = when {
            tint == 0.0 -> color
            tint < 0 -> lum(color, 1 + tint, 0.0)
            else -> lum(color, 1 - tint, tint)
        }

        /** Changes the HSL lightness of a `#RRGGBB` colour to `lightness * mod + off` (Office's lumMod and lumOff). */
        fun lum(color: String, mod: Double, off: Double): String {
            val rgb = color.removePrefix("#").toInt(16)
            val r = (rgb shr 16 and 0xFF) / 255.0
            val g = (rgb shr 8 and 0xFF) / 255.0
            val b = (rgb and 0xFF) / 255.0
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            var l = (max + min) / 2
            val d = max - min
            val s = if (d == 0.0) 0.0 else d / (1 - Math.abs(2 * l - 1))
            val h = when {
                d == 0.0 -> 0.0
                max == r -> ((g - b) / d).mod(6.0)
                max == g -> (b - r) / d + 2
                else -> (r - g) / d + 4
            } * 60
            l = (l * mod + off).coerceIn(0.0, 1.0)
            val c = (1 - Math.abs(2 * l - 1)) * s
            val x = c * (1 - Math.abs((h / 60).mod(2.0) - 1))
            val m = l - c / 2
            val (r1, g1, b1) = when {
                h < 60 -> Triple(c, x, 0.0)
                h < 120 -> Triple(x, c, 0.0)
                h < 180 -> Triple(0.0, c, x)
                h < 240 -> Triple(0.0, x, c)
                h < 300 -> Triple(x, 0.0, c)
                else -> Triple(c, 0.0, x)
            }
            fun channel(v: Double) = Math.round(((v + m) * 255).coerceIn(0.0, 255.0)).toInt()
            return String.format(java.util.Locale.ROOT, "#%02X%02X%02X", channel(r1), channel(g1), channel(b1))
        }

        /** The colour scheme in `xl/theme/theme1.xml`, in file order: dk1, lt1, dk2, lt2, accent1–6, hlink, folHlink. */
        fun theme(p: XmlPullParser): List<String> {
            val colors = ArrayList<String>()
            if (!p.toRoot()) return colors
            p.forEachDescendant { name ->
                if (name == "clrScheme") {
                    forEachChild {
                        var color: String? = null
                        forEachChild { kind ->
                            when (kind) {
                                "srgbClr" -> color = Html.color(attr("val"))
                                "sysClr" -> color = Html.color(attr("lastClr"))
                            }
                        }
                        colors += color ?: "#000000"
                    }
                }
            }
            return colors
        }

        /** Excel colours are ARGB, like `FF1F4E79`. Theme and indexed colours aren't used. */
        fun argb(value: String?): String? = Html.color(if (value?.length == 8) value.substring(2) else value)

        private fun align(value: String?): Align? = when (value) {
            "left" -> Align.Left
            "center", "centerContinuous" -> Align.Center
            "right" -> Align.Right
            "justify", "distributed" -> Align.Justify
            else -> null
        }
    }
}

/** Reads Excel workbooks: the sheet list, shared strings and worksheets. Formulas are never calculated; their saved results are shown. */
object Xlsx {
    private val escapedChar = Regex("_x([0-9A-Fa-f]{4})_")

    fun workbook(p: XmlPullParser): XlsxWorkbook {
        val sheets = ArrayList<XlsxSheetRef>()
        var date1904 = false
        if (!p.toRoot()) return XlsxWorkbook(sheets, false)
        p.forEachChild { name ->
            when (name) {
                "workbookPr" -> date1904 = attr("date1904").let { it == "1" || it == "true" }
                "sheets" -> forEachChild {
                    if (it == "sheet") {
                        val state = attr("state")
                        sheets += XlsxSheetRef(attr("name").orEmpty(), attr("id"), state == "hidden" || state == "veryHidden")
                    }
                }
            }
        }
        return XlsxWorkbook(sheets, date1904)
    }

    fun sharedStrings(p: XmlPullParser): List<String> {
        val strings = ArrayList<String>()
        if (!p.toRoot()) return strings
        p.forEachChild { if (it == "si") strings += richText(this) }
        return strings
    }

    /** The text of a shared or inline string, without its formatting or phonetic guides. */
    private fun richText(p: XmlPullParser): String {
        val text = StringBuilder()
        p.forEachChild { name ->
            when (name) {
                "t" -> text.append(textContent())
                "r" -> forEachChild { if (it == "t") text.append(textContent()) }
            }
        }
        return unescape(text.toString())
    }

    /** Office escapes some characters as `_xHHHH_`. */
    fun unescape(text: String): String =
        if ("_x" !in text) text else escapedChar.replace(text) { it.groupValues[1].toInt(16).toChar().toString() }

    /** Width in Excel's character units to CSS pixels. */
    fun widthPx(width: Float): Float = width * 7f + 5f

    fun sheet(p: XmlPullParser, name: String, strings: List<String>, styles: XlsxStyles, date1904: Boolean): SheetData {
        val sheet = SheetData(name)
        styles.fontSizePt?.let { sheet.fontSizePt = it }
        if (!p.toRoot()) return sheet
        val classes = HashMap<Int, Int>()
        val merges = ArrayList<String>()
        var row = -1
        p.forEachChild { element ->
            when (element) {
                "sheetFormatPr" -> attr("defaultColWidth")?.toFloatOrNull()?.let { sheet.defaultWidthPx = widthPx(it) }
                "cols" -> forEachChild {
                    val min = attr("min")?.toIntOrNull() ?: return@forEachChild
                    val max = attr("max")?.toIntOrNull() ?: min
                    val width = attr("width")?.toFloatOrNull() ?: return@forEachChild
                    for (column in (min - 1).coerceAtLeast(0) until max.coerceAtMost(SheetData.MAX_COLUMNS)) {
                        sheet.columnWidths[column] = widthPx(width)
                    }
                }
                "sheetData" -> forEachChild {
                    if (it != "row") return@forEachChild
                    row = attr("r")?.toIntOrNull()?.minus(1) ?: (row + 1)
                    readRow(this, row, sheet, strings, styles, date1904, classes)
                }
                "mergeCells" -> forEachChild { if (it == "mergeCell") attr("ref")?.let(merges::add) }
                "drawing", "picture" -> sheet.hasDrawings = true
            }
        }
        for (ref in merges) {
            val from = CellRef.parse(ref.substringBefore(':')) ?: continue
            val to = CellRef.parse(ref.substringAfter(':')) ?: continue
            sheet.merge(from.first, from.second, to.first - from.first + 1, to.second - from.second + 1)
        }
        return sheet
    }

    private fun readRow(
        p: XmlPullParser,
        row: Int,
        sheet: SheetData,
        strings: List<String>,
        styles: XlsxStyles,
        date1904: Boolean,
        classes: HashMap<Int, Int>,
    ) {
        var column = -1
        p.forEachChild { name ->
            if (name != "c") return@forEachChild
            column = attr("r")?.let(CellRef::parse)?.second ?: (column + 1)
            val type = attr("t")
            val xf = attr("s")?.toIntOrNull() ?: 0
            var raw: String? = null
            var inline: String? = null
            forEachChild {
                when (it) {
                    "v" -> raw = textContent()
                    "is" -> inline = richText(this)
                }
            }
            if (row >= SheetData.MAX_ROWS || column >= SheetData.MAX_COLUMNS) {
                // Only notes that the sheet is larger than what is shown.
                if (!raw.isNullOrEmpty() || !inline.isNullOrEmpty()) sheet.put(row, column, SheetCell("…", -1, false))
                return@forEachChild
            }
            val number = if (type == null || type == "n") raw?.trim()?.toDoubleOrNull() else null
            val text = when (type) {
                "s" -> raw?.trim()?.toIntOrNull()?.let(strings::getOrNull)
                "inlineStr" -> inline
                "b" -> raw?.let { if (it.trim() == "1") "TRUE" else "FALSE" }
                "str", "e", "d" -> raw?.let(::unescape)
                else -> number?.let { NumberFormat.format(it, styles.formatCode(xf), date1904) } ?: raw
            }.orEmpty()
            val style = classes.getOrPut(xf) { sheet.styleClass(styles.css(xf)) }
            if (text.isEmpty() && style < 0) return@forEachChild
            sheet.put(row, column, SheetCell(text, style, number != null))
        }
    }
}
