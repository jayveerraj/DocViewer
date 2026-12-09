package com.jayveerraj.docviewer

/** One page of generated HTML: the whole text document, one sheet, or all slides. [build] makes the HTML. */
class DocPage(val name: String, val build: () -> String)

/**
 * A document converted to HTML, with the zip paths of the pictures it shows (`https://doc.local/media/<n>`).
 * [slides] is the number of slides of a presentation, which are all on one page.
 */
class DocContent(val kind: DocKind, val pages: List<DocPage>, val media: List<String>, val slides: Int = 0) {
    private var cachedPage = -1
    private var cachedHtml: String? = null

    /** The HTML of page [index]. Pages are built when first shown, and only the last one is kept, to save memory. */
    @Synchronized
    fun html(index: Int): String {
        cachedHtml?.let { if (index == cachedPage) return it }
        cachedHtml = null
        val html = pages[index].build()
        cachedPage = index
        cachedHtml = html
        return html
    }

    companion object {
        const val HOST = "doc.local"
        const val VIEWER_CSS_PATH = "~viewer.css"

        private const val DOCUMENT_CSS = """
body{font-family:sans-serif;line-height:1.4;overflow-wrap:break-word}
p{margin:0 0 .6em}
li p{margin:0}
img{max-width:100%;height:auto;vertical-align:middle}
.tw{overflow-x:auto;margin:0 0 .8em}
table{border-collapse:collapse}
td{border:1px solid #999;padding:4px 6px;vertical-align:top}
td p{margin:0}
.pb{display:block;border-top:1px dashed #999;margin:1.2em 0}
.ph{display:inline-block;background:#E0E0E0;color:#555;border:1px solid #BDBDBD;border-radius:4px;padding:.5em 1em;margin:2px;font:13px sans-serif;font-style:normal;font-weight:normal}
.bp{display:block}
.tb{display:block;border:1px solid #BDBDBD;padding:4px 8px;margin:4px 0}
.note{color:#777;font-style:italic;text-align:center}
"""

        /** Wraps the body of a text document in a page. [fontSizePt] is the document's normal text size. */
        fun documentPage(body: String, fontSizePt: Float?): String {
            val size = Html.number(fontSizePt, 6f, 30f) ?: "11"
            return page(DOCUMENT_CSS + "body{font-size:${size}pt}", "width=device-width, initial-scale=1", body)
        }

        /** Wraps one sheet in a page. Sheets keep their own colours; only the space around them follows the theme. */
        fun sheetPage(css: String, body: String): String = page(css, "width=device-width, initial-scale=1", body)

        private fun page(css: String, viewport: String, body: String): String =
            "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"$viewport\">" +
                "<style>$css</style><link rel=\"stylesheet\" href=\"https://$HOST/$VIEWER_CSS_PATH\"></head><body>$body</body></html>"

        /** Shown at the end of a page when a very large document was cut short. */
        fun truncatedNote(text: String) = "<p class=\"note\">${Html.escape(text)}</p>"
    }
}
