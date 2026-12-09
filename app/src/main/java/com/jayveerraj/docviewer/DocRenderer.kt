package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/** Converts an open file into HTML pages. Runs on a background thread; may throw [OutOfMemoryError] for huge files. */
object DocRenderer {
    private const val TRUNCATED = "This document is too long to show in full. Showing the first part."
    private const val SHEET_DAMAGED = "This sheet can't be shown. It may be damaged."

    fun render(file: DocFile): DocContent = when (file.format) {
        DocFormat.Docx -> docx(file)
        DocFormat.Odt -> odt(file)
        DocFormat.Xlsx -> xlsx(file)
        DocFormat.Ods -> ods(file)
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
