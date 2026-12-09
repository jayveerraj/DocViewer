package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/** Converts an open file into HTML pages. Runs on a background thread; may throw [OutOfMemoryError] for huge files. */
object DocRenderer {
    private const val TRUNCATED = "This document is too long to show in full. Showing the first part."

    fun render(file: DocFile): DocContent = when (file.format) {
        DocFormat.Docx -> docx(file)
        DocFormat.Odt -> odt(file)
        else -> throw DocOpenException(DocOpenException.Reason.Unsupported)
    }

    private fun docx(file: DocFile): DocContent {
        val packageRels = optional { file.parse(Relationships.pathFor(""), { Relationships.parse(it, "") }) }.orEmpty()
        val main = packageRels.values.firstOrNull { it.type.endsWith("/officeDocument") && it.target != null }?.target
            ?: "word/document.xml"
        val rels = optional { file.parse(Relationships.pathFor(main)) { Relationships.parse(it, main) } }.orEmpty()
        fun part(type: String) = rels.values.firstOrNull { it.type.endsWith(type) && it.target != null }?.target
        val styles = part("/styles")?.let { path -> optional { file.parse(path) { DocxStyles.parse(it) } } } ?: DocxStyles.EMPTY
        val numbering = part("/numbering")?.let { path -> optional { file.parse(path) { DocxNumbering.parse(it) } } } ?: DocxNumbering.EMPTY
        val media = MediaList(file::exists)
        val body = file.parse(main) { DocxConverter(styles, numbering, rels, media).convert(it, TRUNCATED) }
            ?: throw DocOpenException(DocOpenException.Reason.Damaged)
        return DocContent(DocKind.Document, listOf(DocPage("", DocContent.documentPage(body, styles.defaultRun.sizePt))), media.all)
    }

    private fun odt(file: DocFile): DocContent {
        val styles = OdfStyles()
        optional { file.parse("styles.xml") { readCommonStyles(it, styles) } }
        val media = MediaList(file::exists)
        val body = file.parse("content.xml") { OdtConverter(styles, media).convert(it, TRUNCATED) }
            ?: throw DocOpenException(DocOpenException.Reason.Damaged)
        return DocContent(DocKind.Document, listOf(DocPage("", DocContent.documentPage(body, styles.defaultSizePt))), media.all)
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
