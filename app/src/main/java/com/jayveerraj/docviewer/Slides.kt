package com.jayveerraj.docviewer

/** A box on a slide, in any one unit (EMU for PowerPoint, pixels for OpenDocument). [rotation] is in degrees. */
class SlideRect(val x: Float, val y: Float, val width: Float, val height: Float, val rotation: Float = 0f) {
    /** The CSS position of this box in percent of a slide [slideWidth] × [slideHeight] in the same unit. */
    fun css(slideWidth: Float, slideHeight: Float): String {
        fun percent(value: Float, of: Float) = Html.number(value / of * 100, -1000f, 1000f) ?: "0"
        val css = StringBuilder()
        css.append("left:").append(percent(x, slideWidth)).append("%;")
        css.append("top:").append(percent(y, slideHeight)).append("%;")
        css.append("width:").append(percent(width, slideWidth)).append("%;")
        css.append("height:").append(percent(height, slideHeight)).append("%;")
        Html.number(rotation, -360f, 360f)?.takeIf { it != "0" }?.let { css.append("transform:rotate(").append(it).append("deg);") }
        return css.toString()
    }
}

/**
 * Writes all slides into one scrolling page. Each slide is a box with the slide's aspect ratio, as wide
 * as the screen, with its text boxes and pictures placed in percent. Text sizes are in `vw`, so they
 * scale with the slide.
 */
object SlideHtml {
    const val DEFAULT_TEXT_PT = 18f

    private const val CSS = """
body{font-family:sans-serif}
.slide{position:relative;overflow:hidden;background:#FFFFFF;color:#000000;box-shadow:0 1px 4px rgba(0,0,0,.4)}
.box{position:absolute;box-sizing:border-box}
.tx{display:flex;flex-direction:column;width:100%;height:100%;box-sizing:border-box;padding:.4vw .8vw;line-height:1.15;overflow-wrap:break-word}
.tx p,.tx ul,.tx ol{margin:0}
.tx ul,.tx ol{padding-left:1.4em}
.box table{border-collapse:collapse;width:100%}
.box td{border:1px solid #999999;padding:.3vw .5vw;vertical-align:top}
.box td p{margin:0}
.ph{display:flex;align-items:center;justify-content:center;width:100%;height:100%;box-sizing:border-box;background:#E0E0E0;color:#555555;border:1px solid #BDBDBD;font:12px sans-serif}
.sn{text-align:center;color:#888888;font:12px sans-serif;margin:14px 0 6px}
.note{text-align:center;color:#888888;font:italic 13px sans-serif;margin:16px}
"""

    /** The whole page. [vwPerPt] sets the normal text size of the slides. */
    fun page(body: String, vwPerPt: Float): String {
        val size = Html.number(DEFAULT_TEXT_PT * vwPerPt, 0.1f, 50f) ?: "2"
        return DocContent.sheetPage("$CSS.slide{font-size:${size}vw}", body)
    }

    /** One slide with its number above it. [boxes] is the HTML of its contents. */
    fun slide(number: Int, widthToHeight: Float, background: String?, boxes: String): String {
        val height = Html.number(100f / widthToHeight, 1f, 1000f) ?: "56.25"
        val color = Html.color(background)?.let { ";background-color:$it" }.orEmpty()
        return "<p class=\"sn\" id=\"s$number\">$number</p><div class=\"slide\" style=\"padding-top:$height%$color\">$boxes</div>"
    }

    /** A text box. [anchor] is Office's vertical anchor: `t`, `ctr` or `b`. */
    fun textBox(position: String, background: String?, anchor: String?, text: String): String {
        val color = Html.color(background)?.let { "background-color:$it;" }.orEmpty()
        val justify = when (anchor) {
            "ctr", "middle" -> "justify-content:center"
            "b", "bottom" -> "justify-content:flex-end"
            else -> "justify-content:flex-start"
        }
        return "<div class=\"box\" style=\"$position$color\"><div class=\"tx\" style=\"$justify\">$text</div></div>"
    }

    fun image(position: String, number: Int, alt: String?): String =
        "<img class=\"box\" style=\"$position\" src=\"${MediaList.url(number)}\" alt=\"${Html.escape(alt.orEmpty())}\">"

    fun placeholder(position: String, label: String): String =
        "<div class=\"box\" style=\"$position\"><div class=\"ph\">${Html.escape(label)}</div></div>"

    fun table(position: String, table: String): String = "<div class=\"box\" style=\"$position\">$table</div>"

    fun truncatedNote(shown: Int): String = "<p class=\"note\">Showing the first $shown slides.</p>"
}
