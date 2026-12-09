package com.jayveerraj.docviewer

enum class ReaderTheme(val background: Long, val text: String, val link: String) {
    Light(0xFFFFFFFF, "#1C1C1C", "#1A5FB4"),
    Paper(0xFFF6F1E7, "#2E2A24", "#2F5D8A"),
    Sepia(0xFFF4ECD8, "#5B4636", "#8A4B12"),
    Dark(0xFF121212, "#DDDDDD", "#8AB4F8"),
}

/** How documents are shown. [textZoom] is in percent of the document's own text size. */
data class ReaderSettings(
    val textZoom: Int = 100,
    val theme: ReaderTheme = ReaderTheme.Light,
) {
    fun smaller() = copy(textZoom = (textZoom - ZOOM_STEP).coerceAtLeast(MIN_ZOOM))
    fun larger() = copy(textZoom = (textZoom + ZOOM_STEP).coerceAtMost(MAX_ZOOM))

    companion object {
        const val MIN_ZOOM = 60
        const val MAX_ZOOM = 250
        const val ZOOM_STEP = 10
    }
}

/**
 * The viewer's style sheet, added after the page's own styles. The padding (in CSS pixels, which are dp)
 * keeps the content clear of the app's top and bottom bars. Text documents get the theme's colours;
 * spreadsheets and slides keep their own colours, and only the background around them follows the theme.
 */
fun viewerCss(settings: ReaderSettings, kind: DocKind, topPadding: Int, bottomPadding: Int): String {
    val theme = settings.theme
    val background = "#%06X".format(theme.background and 0xFFFFFF)
    if (kind != DocKind.Document) {
        return """
            html, body { background-color: $background !important; }
            body { margin: 0 !important; padding: ${topPadding}px 0 ${bottomPadding}px 0 !important; }
            .sn { scroll-margin-top: ${topPadding}px; }
        """.trimIndent()
    }
    val colors = if (theme == ReaderTheme.Light) "" else """
        body * { color: inherit !important; background-color: transparent !important; border-color: ${theme.text} !important; }
        a, a * { color: ${theme.link} !important; }
    """
    // Paper softens pictures a little so they don't glare against the warm page.
    val images = if (theme == ReaderTheme.Paper) "img, svg { filter: sepia(0.08) brightness(0.96); }" else ""
    return """
        html, body { background-color: $background !important; color: ${theme.text} !important; }
        body { margin: 0 !important; padding: ${topPadding}px 20px ${bottomPadding}px 20px !important; }
        $colors
        $images
    """.trimIndent()
}
