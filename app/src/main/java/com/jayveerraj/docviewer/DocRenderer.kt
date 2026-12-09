package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/** Converts an open file into HTML pages. Runs on a background thread; may throw [OutOfMemoryError] for huge files. */
object DocRenderer {
    private const val TRUNCATED = "This document is too long to show in full. Showing the first part."
    private const val SHEET_DAMAGED = "This sheet can't be shown. It may be damaged."
    private const val SLIDE_DAMAGED = "This slide can't be shown"
    // 28 × 15.75 cm, LibreOffice's 16:9 slide.
    private const val DEFAULT_SLIDE_WIDTH_PX = 28f * 96f / 2.54f
    private const val DEFAULT_SLIDE_HEIGHT_PX = 15.75f * 96f / 2.54f

    fun render(file: DocFile): DocContent = when (file.format) {
        DocFormat.Docx -> docx(file)
        DocFormat.Odt -> odt(file)
        DocFormat.Xlsx -> xlsx(file)
        DocFormat.Ods -> ods(file)
        DocFormat.Pptx -> pptx(file)
        DocFormat.Odp -> odp(file)
        else -> throw DocOpenException(DocOpenException.Reason.Unsupported)
    }

    /** The main part of an Office Open XML file, found through `_rels/.rels`, and that part's relationships. */
    private fun mainPart(file: DocFile, fallback: String): Pair<String, Map<String, Relationship>> {
        val packageRels = optional { file.parse(Relationships.pathFor("")) { Relationships.parse(it, "") } }.orEmpty()
        val main = packageRels.values.firstOrNull { it.type.endsWith("/officeDocument") && it.target != null }?.target ?: fallback
        return main to optional { file.parse(Relationships.pathFor(main)) { Relationships.parse(it, main) } }.orEmpty()
    }

    private fun Map<String, Relationship>.part(type: String) = values.firstOrNull { it.type.endsWith(type) && it.target != null }?.target

    private fun docx(file: DocFile): DocContent {
        val (main, rels) = mainPart(file, "word/document.xml")
        fun part(type: String) = rels.part(type)
        val styles = part("/styles")?.let { path -> optional { file.parse(path) { DocxStyles.parse(it) } } } ?: DocxStyles.EMPTY
        val numbering = part("/numbering")?.let { path -> optional { file.parse(path) { DocxNumbering.parse(it) } } } ?: DocxNumbering.EMPTY
        val media = MediaList(file::exists)
        val body = file.parse(main) { DocxConverter(styles, numbering, rels, media).convert(it, TRUNCATED) }
            ?: throw DocOpenException(DocOpenException.Reason.Damaged)
        return DocContent(DocKind.Document, listOf(DocPage("") { DocContent.documentPage(body, styles.defaultRun.sizePt) }), media.all)
    }

    private fun odt(file: DocFile): DocContent {
        val styles = OdfStyles()
        optional { file.parse("styles.xml") { readCommonStyles(it, styles) } }
        val media = MediaList(file::exists)
        val body = file.parse("content.xml") { OdtConverter(styles, media).convert(it, TRUNCATED) }
            ?: throw DocOpenException(DocOpenException.Reason.Damaged)
        return DocContent(DocKind.Document, listOf(DocPage("") { DocContent.documentPage(body, styles.defaultSizePt) }), media.all)
    }

    private fun xlsx(file: DocFile): DocContent {
        val (main, rels) = mainPart(file, "xl/workbook.xml")
        val workbook = file.parse(main) { Xlsx.workbook(it) } ?: throw DocOpenException(DocOpenException.Reason.Damaged)
        val strings = rels.part("/sharedStrings")?.let { path -> optional { file.parse(path) { Xlsx.sharedStrings(it) } } }.orEmpty()
        val theme = rels.part("/theme")?.let { path -> optional { file.parse(path) { XlsxStyles.theme(it) } } }.orEmpty()
        val styles = rels.part("/styles")?.let { path -> optional { file.parse(path) { XlsxStyles.parse(it, theme) } } } ?: XlsxStyles.EMPTY
        val pages = workbook.sheets.filter { !it.hidden }.map { ref ->
            val rel = ref.relId?.let(rels::get)
            sheetPage(ref.name) {
                val path = rel?.target
                when {
                    rel == null || path == null -> SheetHtml.notePage(SHEET_DAMAGED)
                    rel.type.endsWith("/worksheet") -> {
                        val sheet = file.parse(path) { Xlsx.sheet(it, ref.name, strings, styles, workbook.date1904) }
                        if (sheet == null) SheetHtml.notePage(SHEET_DAMAGED) else SheetHtml.page(sheet)
                    }
                    rel.type.endsWith("/chartsheet") -> SheetHtml.placeholderPage("Chart")
                    else -> SheetHtml.placeholderPage("Unsupported sheet")
                }
            }
        }
        if (pages.isEmpty()) throw DocOpenException(DocOpenException.Reason.Damaged)
        return DocContent(DocKind.Spreadsheet, pages, emptyList())
    }

    private fun ods(file: DocFile): DocContent {
        val styles = OdfStyles()
        optional { file.parse("styles.xml") { readCommonStyles(it, styles) } }
        val sheets = file.parse("content.xml") { OdsConverter(styles).sheets(it) } ?: throw DocOpenException(DocOpenException.Reason.Damaged)
        if (sheets.isEmpty()) throw DocOpenException(DocOpenException.Reason.Damaged)
        return DocContent(DocKind.Spreadsheet, sheets.map { sheet -> sheetPage(sheet.name) { SheetHtml.page(sheet) } }, emptyList())
    }

    /** Sheets are built when first shown; one that fails shows a message instead of closing the file. */
    private fun sheetPage(name: String, build: () -> String) = DocPage(name) {
        try {
            build()
        } catch (e: OutOfMemoryError) {
            SheetHtml.notePage("This sheet is too large to show on this phone.")
        } catch (e: Exception) {
            SheetHtml.notePage(SHEET_DAMAGED)
        }
    }

    private fun pptx(file: DocFile): DocContent {
        val (main, rels) = mainPart(file, "ppt/presentation.xml")
        val presentation = file.parse(main) { Pptx.presentation(it) } ?: throw DocOpenException(DocOpenException.Reason.Damaged)
        val theme = rels.part("/theme")?.let { path -> optional { file.parse(path) { XlsxStyles.theme(it) } } }.orEmpty()
        val slidePaths = presentation.slideIds.mapNotNull { rels[it]?.target }
        if (slidePaths.isEmpty()) throw DocOpenException(DocOpenException.Reason.Damaged)
        val media = MediaList(file::exists)
        val layouts = HashMap<String, PptxLayout?>()
        val masters = HashMap<String, String?>()
        fun relsOf(path: String) = optional { file.parse(Relationships.pathFor(path)) { Relationships.parse(it, path) } }.orEmpty()
        fun layout(path: String?): PptxLayout? = path?.let {
            if (it !in layouts) layouts[it] = optional { file.parse(it) { parser -> Pptx.layout(parser, theme) } }
            layouts[it]
        }

        val out = HtmlOut()
        out.vwPerPt = Pptx.vwPerPt(presentation.width)
        var shown = 0
        try {
            for (path in slidePaths) {
                val slideRels = relsOf(path)
                val layoutPath = slideRels.part("/slideLayout")
                val masterPath = layoutPath?.let { lp -> masters.getOrPut(lp) { relsOf(lp).part("/slideMaster") } }
                val layout = layout(layoutPath)
                val master = layout(masterPath)
                val slide = Pptx.Slide(presentation.width, presentation.height, theme, slideRels, media) { type, index ->
                    layout?.byIndex(index) ?: layout?.byType(type) ?: master?.byType(type)
                }
                val boxes = out.child()
                val error = try {
                    file.parse(path) { slide.convert(it, boxes) }
                    null
                } catch (e: OutputFull) {
                    throw e
                } catch (e: Exception) {
                    e
                }
                val content = if (error == null) boxes.toString() else SlideHtml.placeholder("left:0;top:0;width:100%;height:100%;", SLIDE_DAMAGED)
                val background = slide.background ?: layout?.background ?: master?.background
                shown++
                out.addChild(SlideHtml.slide(shown, presentation.width / presentation.height, background, content))
            }
        } catch (e: OutputFull) {
            out.addChild(SlideHtml.truncatedNote(shown))
        }
        val body = out.toString()
        val vwPerPt = Pptx.vwPerPt(presentation.width)
        return DocContent(DocKind.Presentation, listOf(DocPage("") { SlideHtml.page(body, vwPerPt) }), media.all, shown)
    }

    private fun odp(file: DocFile): DocContent {
        val styles = OdfStyles()
        val masters = HashMap<String, String?>()
        optional { file.parse("styles.xml") { readPresentationStyles(it, styles, masters) } }
        val (width, height) = styles.pageSize ?: (DEFAULT_SLIDE_WIDTH_PX to DEFAULT_SLIDE_HEIGHT_PX)
        val media = MediaList(file::exists)
        val out = HtmlOut()
        out.vwPerPt = OdpConverter.vwPerPt(width)
        val converter = OdpConverter(styles, media, width, height, masters)
        try {
            file.parse("content.xml") { converter.convert(it, out) } ?: throw DocOpenException(DocOpenException.Reason.Damaged)
        } catch (e: OutputFull) {
            out.addChild(SlideHtml.truncatedNote(converter.slides))
        }
        if (converter.slides == 0) throw DocOpenException(DocOpenException.Reason.Damaged)
        val body = out.toString()
        val vwPerPt = OdpConverter.vwPerPt(width)
        return DocContent(DocKind.Presentation, listOf(DocPage("") { SlideHtml.page(body, vwPerPt) }), media.all, converter.slides)
    }

    /** Reads the common styles, the automatic ones (page layout and master backgrounds) and each master page's style. */
    private fun readPresentationStyles(parser: XmlPullParser, styles: OdfStyles, masters: MutableMap<String, String?>) {
        if (!parser.toRoot()) return
        parser.forEachChild {
            when (odfTag) {
                "office:styles", "office:automatic-styles" -> styles.read(this)
                "office:master-styles" -> forEachChild {
                    if (odfTag == "style:master-page") {
                        getAttributeValue(OdpConverter.STYLE, "name")?.let { name -> masters[name] = getAttributeValue(OdpConverter.DRAW, "style-name") }
                    }
                }
            }
        }
    }

    /** Reads `office:styles` from `styles.xml`; its automatic styles are only for headers and footers. */
    private fun readCommonStyles(parser: XmlPullParser, styles: OdfStyles) {
        if (!parser.toRoot()) return
        parser.forEachChild { if (odfTag == "office:styles") styles.read(this) }
    }

    /** Styles and lists are optional: if they are broken, the document is still shown without them. */
    private inline fun <T> optional(read: () -> T?): T? = try {
        read()
    } catch (e: Exception) {
        null
    }
}
