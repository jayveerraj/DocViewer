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
        assertEquals("12.50", Html.number(12.5f, 4f, 96f))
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
