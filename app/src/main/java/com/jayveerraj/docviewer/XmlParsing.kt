package com.jayveerraj.docviewer

import org.xmlpull.v1.XmlPullParser

/** Small helpers for reading XML with a pull parser. No DOM parser is used anywhere, so there is no XXE risk. */
object XmlParsing {
    private const val FEATURE_RELAXED = "http://xmlpull.org/v1/doc/features.html#relaxed"

    fun configure(parser: XmlPullParser): XmlPullParser = parser.apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        // Skips the DOCTYPE instead of reading entity definitions from it.
        for (feature in listOf(XmlPullParser.FEATURE_PROCESS_DOCDECL to false, FEATURE_RELAXED to true)) {
            try {
                setFeature(feature.first, feature.second)
            } catch (e: Exception) {
                // Not supported by this parser, which then already behaves this way or is strict.
            }
        }
    }
}

/** Moves to the root element. Returns false for an empty file. */
fun XmlPullParser.toRoot(): Boolean {
    while (true) {
        when (next()) {
            XmlPullParser.START_TAG -> return true
            XmlPullParser.END_DOCUMENT -> return false
        }
    }
}

/** The attribute with the local name [name], whatever its namespace. */
fun XmlPullParser.attr(name: String): String? {
    for (i in 0 until attributeCount) if (getAttributeName(i) == name) return getAttributeValue(i)
    return null
}

/** The `r:id` relationship id; unlike [attr], it skips a plain `id` attribute without a namespace. */
fun XmlPullParser.relId(): String? {
    for (i in 0 until attributeCount) {
        if (getAttributeName(i) == "id" && !getAttributeNamespace(i).isNullOrEmpty()) return getAttributeValue(i)
    }
    return null
}

/** Word's on/off values: a missing `val` means on. */
fun XmlPullParser.onOff(): Boolean = when (attr("val")) {
    "0", "false", "off", "none" -> false
    else -> true
}

/**
 * Calls [block] for each child element of the current element, and [onText] for text between them.
 * Whatever [block] leaves unread is skipped. Ends on the current element's end tag.
 */
inline fun XmlPullParser.forEachChild(onText: (String) -> Unit = {}, block: XmlPullParser.(name: String) -> Unit) {
    val parentDepth = depth
    while (true) {
        when (next()) {
            XmlPullParser.END_DOCUMENT -> return
            XmlPullParser.END_TAG -> if (depth == parentDepth) return
            XmlPullParser.TEXT -> onText(text)
            XmlPullParser.START_TAG -> {
                val childDepth = depth
                block(name)
                if (eventType == XmlPullParser.START_TAG && depth == childDepth) skipElement()
            }
        }
    }
}

/** Calls [block] for every element inside the current one, at any depth. [block] may read a whole element. */
inline fun XmlPullParser.forEachDescendant(block: XmlPullParser.(name: String) -> Unit) {
    val parentDepth = depth
    while (true) {
        when (next()) {
            XmlPullParser.END_DOCUMENT -> return
            XmlPullParser.END_TAG -> if (depth == parentDepth) return
            XmlPullParser.START_TAG -> block(name)
        }
    }
}

fun XmlPullParser.skipElement() {
    var level = 1
    while (level > 0) {
        when (next()) {
            XmlPullParser.START_TAG -> level++
            XmlPullParser.END_TAG -> level--
            XmlPullParser.END_DOCUMENT -> return
        }
    }
}

/** All text inside the current element. */
fun XmlPullParser.textContent(): String {
    val text = StringBuilder()
    forEachChild(onText = { text.append(it) }) { text.append(textContent()) }
    return text.toString()
}
