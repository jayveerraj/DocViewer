package com.jayveerraj.docviewer

import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun parser(xml: String): XmlPullParser = XmlParsing.configure(KXmlParser()).apply { setInput(StringReader(xml.trimIndent())) }

private const val W = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""

private fun docx(body: String, styles: DocxStyles = DocxStyles.EMPTY, numbering: DocxNumbering = DocxNumbering.EMPTY): String =
    DocxConverter(styles, numbering, emptyMap(), MediaList { true }).convert(parser("<w:document $W><w:body>$body</w:body></w:document>"))

class DocFormatTest {
    @Test
    fun formatComesFromTheZipContents() {
        assertEquals(DocFormat.Docx, DocFormat.detect(listOf("[Content_Types].xml", "word/document.xml"), null))
        assertEquals(DocFormat.Xlsx, DocFormat.detect(listOf("[Content_Types].xml", "xl/workbook.xml"), null))
        assertEquals(DocFormat.Pptx, DocFormat.detect(listOf("[Content_Types].xml", "ppt/presentation.xml"), null))
        assertEquals(DocFormat.Odt, DocFormat.detect(listOf("mimetype", "content.xml"), "application/vnd.oasis.opendocument.text"))
        assertEquals(DocFormat.Ods, DocFormat.detect(listOf("mimetype"), "application/vnd.oasis.opendocument.spreadsheet\n"))
        assertEquals(DocFormat.Odp, DocFormat.detect(listOf("mimetype"), "application/vnd.oasis.opendocument.presentation"))
        assertNull(DocFormat.detect(listOf("word/document.xml"), null))
        assertNull(DocFormat.detect(listOf("mimetype", "META-INF/container.xml"), "application/epub+zip"))
    }

    @Test
    fun oldOfficeFilesAreRecognisedByTheirMagicBytes() {
        val ole = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        assertTrue(DocFormat.isOle(ole))
        assertFalse(DocFormat.isZip(ole))
        assertTrue(DocFormat.isZip(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14)))
        assertFalse(DocFormat.isOle(byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        assertFalse(DocFormat.isOle(byteArrayOf(0xD0.toByte())))
    }
}

class DocxConverterTest {
    private val styles = DocxStyles.parse(
        parser(
            """
            <w:styles $W>
              <w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults>
              <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>
              <w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/></w:style>
              <w:style w:type="paragraph" w:styleId="Mine"><w:name w:val="My heading"/><w:basedOn w:val="Heading2"/></w:style>
              <w:style w:type="paragraph" w:styleId="Outline"><w:name w:val="Custom"/><w:pPr><w:outlineLvl w:val="0"/></w:pPr></w:style>
            </w:styles>
            """,
        ),
    )

    @Test
    fun runsParagraphsAndHeadings() {
        val body = """
            <w:p><w:pPr><w:pStyle w:val="Mine"/></w:pPr><w:r><w:t>Intro</w:t></w:r></w:p>
            <w:p><w:pPr><w:pStyle w:val="Outline"/></w:pPr><w:r><w:t>Top</w:t></w:r></w:p>
            <w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:b/><w:i/><w:color w:val="ff0000"/><w:sz w:val="28"/></w:rPr><w:t xml:space="preserve">Bold </w:t></w:r><w:r><w:rPr><w:u w:val="single"/><w:highlight w:val="yellow"/><w:sz w:val="22"/></w:rPr><w:t>a &lt;b&gt;</w:t></w:r><w:r><w:rPr><w:color w:val="red;background:url(x)"/><w:b w:val="0"/></w:rPr><w:t>x</w:t></w:r><w:r><w:rPr><w:vanish/></w:rPr><w:t>hidden</w:t></w:r></w:p>
            <w:p/>
            <w:p><w:r><w:t>line</w:t><w:br/><w:t>two</w:t><w:br w:type="page"/></w:r></w:p>
        """
        assertEquals(
            "<h2>Intro</h2><h1>Top</h1>" +
                "<p style=\"text-align:center;\"><span style=\"font-weight:bold;font-style:italic;font-size:14pt;color:#FF0000;\">Bold </span>" +
                "<span style=\"text-decoration:underline;background-color:#FFFF00;\">a &lt;b&gt;</span>" +
                "<span style=\"font-weight:normal;\">x</span></p>" +
                "<p><br></p>" +
                "<p>line<br>two<span class=\"pb\"></span></p>",
            docx(body, styles),
        )
    }

    @Test
    fun tablesKeepMergedCells() {
        val body = """
            <w:tbl>
              <w:tr>
                <w:tc><w:tcPr><w:gridSpan w:val="2"/></w:tcPr><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc>
                <w:tc><w:tcPr><w:vMerge w:val="restart"/></w:tcPr><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc>
              </w:tr>
              <w:tr>
                <w:tc><w:p><w:r><w:t>C</w:t></w:r></w:p></w:tc>
                <w:tc><w:tcPr><w:shd w:fill="00FF00"/></w:tcPr><w:p><w:r><w:t>D</w:t></w:r></w:p></w:tc>
                <w:tc><w:tcPr><w:vMerge/></w:tcPr><w:p/></w:tc>
              </w:tr>
            </w:tbl>
        """
        assertEquals(
            "<div class=\"tw\"><table>" +
                "<tr><td colspan=\"2\"><p>A</p></td><td rowspan=\"2\"><p>B</p></td></tr>" +
                "<tr><td><p>C</p></td><td style=\"background-color:#00FF00\"><p>D</p></td></tr>" +
                "</table></div>",
            docx(body),
        )
    }

    @Test
    fun listsNestAndKeepNumbering() {
        val numbering = DocxNumbering.parse(
            parser(
                """
                <w:numbering $W>
                  <w:abstractNum w:abstractNumId="0">
                    <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/></w:lvl>
                    <w:lvl w:ilvl="1"><w:numFmt w:val="bullet"/></w:lvl>
                  </w:abstractNum>
                  <w:num w:numId="5"><w:abstractNumId w:val="0"/></w:num>
                </w:numbering>
                """,
            ),
        )
        fun item(level: Int, text: String) =
            "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"$level\"/><w:numId w:val=\"5\"/></w:numPr></w:pPr><w:r><w:t>$text</w:t></w:r></w:p>"
        val body = item(0, "One") + item(1, "Sub") + item(0, "Two") + "<w:p><w:r><w:t>Break</w:t></w:r></w:p>" + item(0, "Three")
        assertEquals(
            "<ol style=\"list-style-type:decimal\"><li><p>One</p></li>" +
                "<ul style=\"list-style-type:disc\"><li><p>Sub</p></li></ul>" +
                "<li><p>Two</p></li></ol><p>Break</p>" +
                "<ol style=\"list-style-type:decimal\" start=\"3\"><li><p>Three</p></li></ol>",
            docx(body, numbering = numbering),
        )
    }
}

class OdtConverterTest {
    @Test
    fun headingsSpansListsAndTables() {
        val xml = """
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0" xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
              <office:automatic-styles>
                <style:style style:name="T1" style:family="text"><style:text-properties fo:font-weight="bold" fo:color="#0000ff"/></style:style>
                <style:style style:name="P1" style:family="paragraph"><style:paragraph-properties fo:text-align="end"/></style:style>
                <text:list-style style:name="L1"><text:list-level-style-number text:level="1" style:num-format="i"/></text:list-style>
              </office:automatic-styles>
              <office:body><office:text>
                <text:h text:outline-level="2">Title</text:h>
                <text:p text:style-name="P1">Hi <text:span text:style-name="T1">there</text:span><text:s text:c="2"/>!</text:p>
                <text:list text:style-name="L1"><text:list-item><text:p>One</text:p></text:list-item></text:list>
                <table:table><table:table-row><table:table-cell table:number-columns-spanned="2"><text:p>A</text:p></table:table-cell><table:covered-table-cell/></table:table-row></table:table>
              </office:text></office:body>
            </office:document-content>
        """
        assertEquals(
            "<h2>Title</h2><p style=\"text-align:right;\">Hi <span style=\"font-weight:bold;color:#0000FF;\">there</span>\u00A0\u00A0!</p>" +
                "<ol style=\"list-style-type:lower-roman\"><li><p>One</p></li></ol>" +
                "<div class=\"tw\"><table><tr><td colspan=\"2\"><p>A</p></td></tr></table></div>",
            OdtConverter(OdfStyles(), MediaList { true }).convert(parser(xml)),
        )
    }
}

private const val SS = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\""

class XlsxTest {
    @Test
    fun sharedStringsJoinRichTextRuns() {
        val xml = """
            <sst $SS count="3" uniqueCount="3">
              <si><t>Plain</t></si>
              <si><r><rPr><b/></rPr><t>Bold</t></r><r><t xml:space="preserve"> and plain</t></r><rPh sb="0" eb="1"><t>ignored</t></rPh></si>
              <si><t>Line_x000D_</t></si>
            </sst>
        """
        assertEquals(listOf("Plain", "Bold and plain", "Line\r"), Xlsx.sharedStrings(parser(xml)))
    }

    @Test
    fun cellReferencesBecomeRowAndColumn() {
        assertEquals(11 to 27, CellRef.parse("AB12"))
        assertEquals(0 to 0, CellRef.parse("A1"))
        assertNull(CellRef.parse("12"))
        assertNull(CellRef.parse("A0"))
        assertNull(CellRef.parse("A1B"))
        assertEquals("A", CellRef.column(0))
        assertEquals("AB", CellRef.column(27))
        assertEquals("ZZ", CellRef.column(701))
    }

    @Test
    fun worksheetCellsStylesAndMerges() {
        val styles = XlsxStyles.parse(
            parser(
                """
                <styleSheet $SS>
                  <numFmts count="1"><numFmt numFmtId="164" formatCode="yyyy-mm-dd"/></numFmts>
                  <fonts count="2"><font><sz val="11"/></font><font><b/><sz val="11"/><color rgb="FFFF0000"/></font></fonts>
                  <fills count="3">
                    <fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>
                    <fill><patternFill patternType="solid"><fgColor rgb="FFFFFF00"/></patternFill></fill>
                  </fills>
                  <cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0"/><xf numFmtId="164" fontId="1" fillId="2"><alignment horizontal="center"/></xf></cellXfs>
                </styleSheet>
                """,
            ),
        )
        val xml = """
            <worksheet $SS>
              <cols><col min="2" max="3" width="20" customWidth="1"/></cols>
              <sheetData>
                <row r="1"><c r="A1" t="s"><v>1</v></c><c r="C1" s="1"><v>45000</v></c></row>
                <row r="3"><c r="A3" t="b"><v>1</v></c><c r="B3" t="inlineStr"><is><t>inline</t></is></c><c r="D3" t="str"><f>A1</f><v>cached</v></c></row>
              </sheetData>
              <mergeCells count="1"><mergeCell ref="A3:B4"/></mergeCells>
            </worksheet>
        """
        val sheet = Xlsx.sheet(parser(xml), "S", listOf("Plain", "Bold and plain"), styles, date1904 = false)
        assertEquals("Bold and plain", sheet[0, 0]?.text)
        assertEquals(-1, sheet[0, 0]?.style)
        val date = sheet[0, 2]!!
        assertEquals("2023-03-15", date.text)
        assertTrue(date.numeric)
        assertEquals(mapOf("font-weight:bold;color:#FF0000;background-color:#FFFF00;text-align:center;" to 0), sheet.styleCss)
        assertEquals(0, date.style)
        val merged = sheet[2, 0]!!
        assertEquals("TRUE", merged.text)
        assertEquals(2, merged.rowSpan)
        assertEquals(2, merged.colSpan)
        assertEquals("inline", sheet[2, 1]?.text)
        assertEquals("cached", sheet[2, 3]?.text)
        assertEquals(4, sheet.rows)
        assertEquals(4, sheet.columns)
        assertEquals(145f, sheet.columnWidths[1])
        assertNull(sheet.columnWidths[0])
    }

    @Test
    fun themeColoursAreTinted() {
        assertEquals("#808080", XlsxStyles.tint("#FFFFFF", -0.5))
        assertEquals("#808080", XlsxStyles.tint("#000000", 0.5))
        assertEquals("#4472C4", XlsxStyles.tint("#4472C4", 0.0))
    }
}

class NumberFormatTest {
    private fun format(value: Double, code: String, date1904: Boolean = false) = NumberFormat.format(value, code, date1904)

    @Test
    fun datesAndTimes() {
        assertEquals("2023-03-15", format(45000.0, "yyyy-mm-dd"))
        assertEquals("3/15/2023", format(45000.0, NumberFormat.code(14, emptyMap())))
        assertEquals("15-Mar-23", format(45000.0, "d-mmm-yy"))
        assertEquals("Wednesday", format(45000.0, "dddd"))
        assertEquals("12:00 PM", format(45000.5, "h:mm AM/PM"))
        assertEquals("36:00", format(1.5, "[h]:mm"))
        assertEquals("1900-01-01", format(1.0, "yyyy-mm-dd"))
        assertEquals("1900-02-29", format(60.0, "yyyy-mm-dd"))
        assertEquals("1900-03-01", format(61.0, "yyyy-mm-dd"))
        assertEquals("1904-01-01", format(0.0, "yyyy-mm-dd", date1904 = true))
        assertEquals("-1", format(-1.0, "yyyy-mm-dd"))
    }

    @Test
    fun numbers() {
        assertEquals("1,234,567.89", format(1234567.891, "#,##0.00"))
        assertEquals("2.68", format(2.675, "0.00"))
        assertEquals("26%", format(0.256, "0%"))
        assertEquals("25.6%", format(0.256, "0.0%"))
        assertEquals("($1,234)", format(-1234.0, "\$#,##0;(\$#,##0)"))
        assertEquals("-1.50", format(-1.5, "[Red]0.00"))
        assertEquals("2.00 kg", format(2.0, "0.00 \"kg\""))
        assertEquals("1.23E+04", format(12345.0, "0.00E+00"))
        assertEquals("0.3", format(0.1 + 0.2, "General"))
        assertEquals("1234", format(1234.0, "General"))
        assertEquals("12", format(12.0, "@"))
    }
}

class OdsConverterTest {
    @Test
    fun repeatsAreExpandedOnlyUpToTheLimits() {
        val xml = """
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0" xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
              <office:automatic-styles>
                <style:style style:name="ce1" style:family="table-cell"><style:table-cell-properties fo:background-color="#00ff00"/></style:style>
                <style:style style:name="co1" style:family="table-column"><style:table-column-properties style:column-width="2.54cm"/></style:style>
              </office:automatic-styles>
              <office:body><office:spreadsheet>
                <table:table table:name="First">
                  <table:table-column table:style-name="co1" table:number-columns-repeated="2"/><table:table-column table:number-columns-repeated="1022"/>
                  <table:table-row table:number-rows-repeated="2">
                    <table:table-cell office:value-type="float" office:value="1"><text:p>1.0</text:p></table:table-cell>
                    <table:table-cell table:number-columns-repeated="2"><text:p>x</text:p></table:table-cell>
                    <table:table-cell table:number-columns-repeated="1020"/>
                  </table:table-row>
                  <table:table-row>
                    <table:table-cell table:style-name="ce1" table:number-columns-spanned="2"><text:p>Merged</text:p><text:p>two</text:p></table:table-cell>
                    <table:covered-table-cell/>
                  </table:table-row>
                  <table:table-row table:number-rows-repeated="1048573"><table:table-cell table:number-columns-repeated="1024"/></table:table-row>
                </table:table>
                <table:table table:name="Big">
                  <table:table-row table:number-rows-repeated="6000"><table:table-cell><text:p>y</text:p></table:table-cell></table:table-row>
                </table:table>
              </office:spreadsheet></office:body>
            </office:document-content>
        """
        val (first, big) = OdsConverter(OdfStyles()).sheets(parser(xml))
        assertEquals("First", first.name)
        assertEquals(3, first.rows)
        assertEquals(3, first.columns)
        assertFalse(first.moreRows)
        assertFalse(first.moreColumns)
        assertEquals("1.0", first[1, 0]?.text)
        assertTrue(first[1, 0]!!.numeric)
        assertEquals("x", first[1, 2]?.text)
        val merged = first[2, 0]!!
        assertEquals("Merged\ntwo", merged.text)
        assertEquals(2, merged.colSpan)
        assertEquals(mapOf("background-color:#00FF00;" to 0), first.styleCss)
        assertEquals(96f, first.columnWidths[0]!!, 0.01f)
        assertEquals("Big", big.name)
        assertEquals(SheetData.MAX_ROWS, big.rows)
        assertTrue(big.moreRows)
    }
}

class SlidesTest {
    @Test
    fun emuPositionsBecomePercentOfTheSlide() {
        val slide = 12_192_000f to 6_858_000f
        assertEquals(
            "left:10%;top:10%;width:50%;height:50%;",
            SlideRect(1_219_200f, 685_800f, 6_096_000f, 3_429_000f).css(slide.first, slide.second),
        )
        assertEquals(
            "left:-5%;top:33.33%;width:100%;height:12.5%;transform:rotate(90deg);",
            SlideRect(-609_600f, 2_286_000f, 12_192_000f, 857_250f, rotation = 90f).css(slide.first, slide.second),
        )
        val xfrm = parser("""<a:xfrm xmlns:a="a" rot="5400000"><a:off x="1" y="2"/><a:ext cx="3" cy="4"/></a:xfrm>""").apply { toRoot() }
        assertEquals(90f, Pptx.xfrm(xfrm)!!.rotation)
    }

    @Test
    fun pptxSlideShapes() {
        val xml = """
            <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:cSld>
                <p:bg><p:bgPr><a:solidFill><a:srgbClr val="112233"/></a:solidFill></p:bgPr></p:bg>
                <p:spTree>
                  <p:sp><p:nvSpPr><p:cNvPr id="2" name="Title"/><p:cNvSpPr/><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr><p:spPr/>
                    <p:txBody><a:bodyPr anchor="ctr"/><a:p><a:r><a:rPr lang="en" b="1"/><a:t>Hello</a:t></a:r></a:p></p:txBody></p:sp>
                  <p:sp><p:nvSpPr><p:cNvPr id="3" name="Box"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
                    <p:spPr><a:xfrm><a:off x="0" y="3429000"/><a:ext cx="6096000" cy="1714500"/></a:xfrm></p:spPr>
                    <p:txBody><a:bodyPr/><a:p><a:pPr algn="r"><a:buChar char="x"/></a:pPr><a:r><a:rPr sz="2400"><a:solidFill><a:schemeClr val="accent1"/></a:solidFill></a:rPr><a:t>A &lt;b&gt;</a:t></a:r></a:p></p:txBody></p:sp>
                  <p:sp><p:nvSpPr><p:cNvPr id="6" name="Empty"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="1" cy="1"/></a:xfrm></p:spPr></p:sp>
                  <p:pic><p:nvPicPr><p:cNvPr id="4" name="Pic" descr="Logo"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="rId2"/></p:blipFill>
                    <p:spPr><a:xfrm><a:off x="6096000" y="0"/><a:ext cx="6096000" cy="3429000"/></a:xfrm></p:spPr></p:pic>
                  <p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="5" name="Chart"/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr>
                    <p:xfrm><a:off x="0" y="0"/><a:ext cx="1219200" cy="685800"/></p:xfrm>
                    <a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/chart"><c:chart xmlns:c="c" r:id="rId3"/></a:graphicData></a:graphic></p:graphicFrame>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """
        val theme = listOf("#000000", "#FFFFFF", "#44546A", "#E7E6E6", "#4472C4")
        val rels = mapOf("rId2" to Relationship("image", "ppt/media/image1.png", external = false))
        val slide = Pptx.Slide(12_192_000f, 6_858_000f, theme, rels, MediaList { true }) { type, _ ->
            if (type == "title") SlideRect(0f, 0f, 12_192_000f, 1_371_600f) else null
        }
        val out = HtmlOut().apply { vwPerPt = Pptx.vwPerPt(12_192_000f) }
        slide.convert(parser(xml), out)
        val html = out.toString()
        assertEquals("#112233", slide.background)
        assertTrue(
            "<div class=\"box\" style=\"left:0%;top:0%;width:100%;height:20%;\"><div class=\"tx\" style=\"justify-content:center\">" +
                "<p><span style=\"font-weight:bold;font-size:4.17vw;\">Hello</span></p></div></div>" in html,
        )
        assertTrue(
            "<div class=\"box\" style=\"left:0%;top:50%;width:50%;height:25%;\"><div class=\"tx\" style=\"justify-content:flex-start\">" +
                "<p style=\"text-align:right;\"><span style=\"font-size:1.88vw;\">•\u00A0</span>" +
                "<span style=\"font-size:2.5vw;color:#4472C4;\">A &lt;b&gt;</span></p></div></div>" in html,
        )
        assertTrue("<img class=\"box\" style=\"left:50%;top:0%;width:50%;height:50%;\" src=\"https://doc.local/media/0\" alt=\"Logo\">" in html)
        assertTrue("<div class=\"box\" style=\"left:0%;top:0%;width:10%;height:10%;\"><div class=\"ph\">Chart</div></div>" in html)
        assertEquals(4, Regex("class=\"box\"").findAll(html).count())
    }

    @Test
    fun odpFramesShapesAndBackgrounds() {
        val xml = """
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0" xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
                xmlns:presentation="urn:oasis:names:tc:opendocument:xmlns:presentation:1.0" xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"
                xmlns:xlink="http://www.w3.org/1999/xlink">
              <office:automatic-styles>
                <style:style style:name="dp1" style:family="drawing-page"><style:drawing-page-properties draw:fill="solid" draw:fill-color="#ffeedd"/></style:style>
                <style:style style:name="base" style:family="graphic"><style:graphic-properties draw:fill="solid" draw:fill-color="#729fcf"/></style:style>
                <style:style style:name="gr1" style:family="graphic" style:parent-style-name="base"><style:graphic-properties draw:fill="none"/></style:style>
                <style:style style:name="gr2" style:family="graphic"><style:graphic-properties draw:fill="solid" draw:fill-color="#00ff00"/></style:style>
                <style:style style:name="pr1" style:family="presentation"><style:text-properties fo:font-size="44pt"/></style:style>
              </office:automatic-styles>
              <office:body><office:presentation>
                <draw:page draw:name="page1" draw:style-name="dp1">
                  <draw:frame presentation:style-name="pr1" draw:style-name="gr1" svg:x="2.8cm" svg:y="1.575cm" svg:width="14cm" svg:height="3.15cm" presentation:class="title">
                    <draw:text-box><text:p>Title</text:p></draw:text-box>
                  </draw:frame>
                  <draw:frame presentation:class="outline" presentation:placeholder="true" svg:x="0cm" svg:y="0cm" svg:width="1cm" svg:height="1cm"><draw:text-box/></draw:frame>
                  <draw:frame svg:x="14cm" svg:y="7.875cm" svg:width="14cm" svg:height="7.875cm"><draw:image xlink:href="Pictures/a.png"/></draw:frame>
                  <draw:custom-shape draw:style-name="gr2" svg:x="0cm" svg:y="7.875cm" svg:width="7cm" svg:height="3.9375cm">
                    <text:p>Box</text:p><draw:enhanced-geometry draw:type="rectangle"/>
                  </draw:custom-shape>
                </draw:page>
                <draw:page draw:name="page2"/>
              </office:presentation></office:body>
            </office:document-content>
        """
        val width = 28f * 96f / 2.54f
        val converter = OdpConverter(OdfStyles(), MediaList { true }, width, 15.75f * 96f / 2.54f, emptyMap())
        val out = HtmlOut().apply { vwPerPt = OdpConverter.vwPerPt(width) }
        converter.convert(parser(xml), out)
        val html = out.toString()
        assertEquals(2, converter.slides)
        assertTrue("<p class=\"sn\" id=\"s1\">1</p><div class=\"slide\" style=\"padding-top:56.25%;background-color:#FFEEDD\">" in html)
        assertTrue("<p class=\"sn\" id=\"s2\">2</p><div class=\"slide\" style=\"padding-top:56.25%\"></div>" in html)
        assertTrue(
            "<div class=\"box\" style=\"left:10%;top:10%;width:50%;height:20%;\"><div class=\"tx\" style=\"justify-content:flex-start\">" +
                "<p><span style=\"font-size:5.54vw;\">Title</span></p></div></div>" in html,
        )
        assertTrue("<img class=\"box\" style=\"left:50%;top:50%;width:50%;height:50%;\" src=\"https://doc.local/media/0\" alt=\"\">" in html)
        assertTrue("style=\"left:0%;top:50%;width:25%;height:25%;background-color:#00FF00;\"><div class=\"tx\" style=\"justify-content:center\">" in html)
        assertEquals(3, Regex("class=\"box\"").findAll(html).count())
    }
}

class HtmlTest {
    @Test
    fun textIsEscaped() {
        assertEquals("&lt;a href=&#39;x&#39;&gt;&amp;&quot;", Html.escape("<a href='x'>&\""))
        assertEquals("ab", Html.escape("a\u0000b"))
    }

    @Test
    fun onlySixDigitHexColoursReachTheCss() {
        assertEquals("#FF00AA", Html.color("ff00AA"))
        assertEquals("#123456", Html.color("#123456"))
        assertNull(Html.color("red"))
        assertNull(Html.color("#12345"))
        assertNull(Html.color("123456;background:url(x)"))
        assertNull(Html.color("auto"))
        assertEquals("color:#00FF00;", RunStyle(color = "00ff00", background = "x;y").css())
    }

    @Test
    fun sizesAreClamped() {
        assertEquals("font-size:96pt;", RunStyle(sizePt = 5000f).css())
        assertEquals("4", Html.number(-3f, 4f, 96f))
        assertEquals("12.5", Html.number(12.5f, 4f, 96f))
        assertEquals("20", Html.number(20.0000003f, 0f, 100f))
        assertNull(Html.number(Float.NaN, 4f, 96f))
    }
}

class DocPathsTest {
    @Test
    fun relativeLinksResolveAgainstTheirFile() {
        assertEquals(DocLink("word/media/a b.png", null), DocPaths.resolve("word/document.xml", "media/a%20b.png"))
        assertEquals(DocLink("OEBPS/Text/c2.xhtml", "note"), DocPaths.resolve("OEBPS/Text/c1.xhtml", "./c2.xhtml#note"))
        assertEquals(DocLink("OEBPS/Text/c1.xhtml", "top"), DocPaths.resolve("OEBPS/Text/c1.xhtml", "#top"))
        assertEquals(DocLink("word/media/x.png", null), DocPaths.resolve("word/document.xml", "/word/media/x.png"))
        assertEquals(DocLink("word/document.xml", null), DocPaths.resolve("", "word/document.xml"))
    }

    @Test
    fun linksOutOfTheZipAreRejected() {
        assertNull(DocPaths.resolve("word/document.xml", "../../etc/passwd"))
        assertNull(DocPaths.resolve("word/document.xml", "https://example.com/x.png"))
        assertNull(DocPaths.resolve("word/document.xml", "mailto:a@b.c"))
        assertNull(DocPaths.resolve("word/document.xml", "bad%zzname.png"))
        assertNull(DocPaths.normalize("..\\evil.xml"))
        assertNull(DocPaths.normalize("/abs.xml"))
    }
}

class ZipGuardTest {
    @Test
    fun normalFileIsAllowed() {
        assertTrue(ZipGuard.isSafe(sequenceOf("[Content_Types].xml" to 20L, "word/" to 0L, "word/document.xml" to 5_000L)))
    }

    @Test
    fun zipSlipNamesAreRejected() {
        assertFalse(ZipGuard.isSafe(sequenceOf("word/../../evil.so" to 10L)))
    }

    @Test
    fun tooManyOrTooLargeFilesAreRejected() {
        assertFalse(ZipGuard.isSafe(generateSequence(0) { it + 1 }.map { "f$it" to 1L }.take(ZipGuard.MAX_ENTRIES + 1)))
        assertFalse(ZipGuard.isSafe(sequenceOf("big.png" to ZipGuard.MAX_ENTRY_BYTES + 1)))
        val manyLarge = (0..ZipGuard.MAX_TOTAL_BYTES / ZipGuard.MAX_ENTRY_BYTES).asSequence().map { "f$it" to ZipGuard.MAX_ENTRY_BYTES }
        assertFalse(ZipGuard.isSafe(manyLarge))
    }

    @Test
    fun fileThatUnpacksLargerThanTheLimitFails() {
        val input = LimitedInputStream(ByteArrayInputStream(ByteArray(100)), 99)
        assertFailsWith<IOException> { input.readBytes() }
        assertEquals(100, LimitedInputStream(ByteArrayInputStream(ByteArray(100)), 100).readBytes().size)
    }
}

class RecentFilesTest {
    @Test
    fun filesSurviveSaving() {
        val files = listOf(
            RecentFile("content://a/1", "Report\tfinal\n.docx", DocKind.Document, 0.25f, 0),
            RecentFile("content://a/2", "Budget.xlsx", DocKind.Spreadsheet, 0f, 3),
        )
        assertEquals(
            listOf(
                RecentFile("content://a/1", "Report final .docx", DocKind.Document, 0.25f, 0),
                RecentFile("content://a/2", "Budget.xlsx", DocKind.Spreadsheet, 0f, 3),
            ),
            RecentFiles.decode(RecentFiles.encode(files)),
        )
    }

    @Test
    fun brokenLinesAreSkippedAndValuesClamped() {
        assertEquals(
            listOf(RecentFile("content://a/1", "A", DocKind.Document, 1f, 0)),
            RecentFiles.decode("Unknown\tx\t7.5\tcontent://a/1\tA\nonly-one-part\nDocument\t0\t0.1\t \tB"),
        )
    }

    @Test
    fun reopenedFileMovesToTopAndListIsCapped() {
        val files = (1..RecentFiles.MAX).map { RecentFile("content://a/$it", "$it", DocKind.Document, 0f, 0) }
        val updated = RecentFiles.add(files, RecentFile("content://a/5", "5", DocKind.Document, 0.5f, 0))
        assertEquals(RecentFile("content://a/5", "5", DocKind.Document, 0.5f, 0), updated.first())
        assertEquals(RecentFiles.MAX, updated.size)
        assertEquals(1, updated.count { it.uri == "content://a/5" })

        val withNew = RecentFiles.add(files, RecentFile("content://b/1", "new", DocKind.Presentation, 0f, 0))
        assertEquals(RecentFiles.MAX, withNew.size)
        assertTrue(withNew.none { it.uri == "content://a/${RecentFiles.MAX}" })
    }
}

class ViewerCssTest {
    @Test
    fun paperTintsDocumentsButNotSheetsOrSlides() {
        val paper = ReaderSettings(theme = ReaderTheme.Paper)
        val document = viewerCss(paper, DocKind.Document, 56, 48)
        assertTrue("#F6F1E7" in document)
        assertTrue("#2E2A24" in document)
        assertTrue("filter:" in document)
        assertFalse("filter:" in viewerCss(ReaderSettings(), DocKind.Document, 56, 48))

        for (kind in listOf(DocKind.Spreadsheet, DocKind.Presentation)) {
            val css = viewerCss(paper, kind, 56, 48)
            assertTrue("#F6F1E7" in css)
            assertFalse("color: inherit" in css)
            assertFalse("#2E2A24" in css)
            assertFalse("filter:" in css)
        }
    }
}
