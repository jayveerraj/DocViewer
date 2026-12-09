package com.jayveerraj.docviewer

import java.io.ByteArrayOutputStream

/** A file inside the document zip, and optionally a place in it (the part after `#`). */
data class DocLink(val path: String, val fragment: String?)

object DocPaths {
    private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")

    /**
     * Cleans up a path inside the zip, or returns null if it could point outside it
     * (zip-slip: `../`, absolute paths, backslashes).
     */
    fun normalize(path: String): String? {
        if (path.isEmpty() || path.startsWith('/') || '\\' in path || '\u0000' in path) return null
        val parts = ArrayList<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> {}
                ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
                else -> parts += part
            }
        }
        return parts.joinToString("/").ifEmpty { null }
    }

    /**
     * Resolves [href], found in the zip file at [base], to a file in the zip.
     * Returns null for links to other websites or apps and for links that leave the zip.
     */
    fun resolve(base: String, href: String): DocLink? {
        val trimmed = href.trim()
        if (trimmed.isEmpty() || scheme.containsMatchIn(trimmed)) return null
        val hash = trimmed.indexOf('#')
        val fragment = if (hash >= 0) percentDecode(trimmed.substring(hash + 1))?.ifEmpty { null } else null
        val path = percentDecode((if (hash >= 0) trimmed.substring(0, hash) else trimmed).substringBefore('?')) ?: return null
        val joined = when {
            path.isEmpty() -> base
            path.startsWith('/') -> path.trimStart('/')
            else -> base.substringBeforeLast('/', "").let { dir -> if (dir.isEmpty()) path else "$dir/$path" }
        }
        return normalize(joined)?.let { DocLink(it, fragment) }
    }

    /** Decodes `%20`-style escapes as UTF-8, or returns null if an escape is broken. */
    fun percentDecode(text: String): String? {
        if ('%' !in text) return text
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < text.length) {
            if (text[i] == '%') {
                val hex = text.substring(i + 1, minOf(i + 3, text.length))
                if (hex.length != 2 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
                bytes.write(hex.toInt(16))
                i += 3
            } else {
                val end = text.indexOf('%', i).let { if (it < 0) text.length else it }
                bytes.write(text.substring(i, end).toByteArray(Charsets.UTF_8))
                i = end
            }
        }
        return bytes.toString("UTF-8")
    }
}
