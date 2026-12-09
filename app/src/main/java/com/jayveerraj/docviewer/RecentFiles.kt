package com.jayveerraj.docviewer

/**
 * A file the user opened before. [fraction] is how far down the page (0 to 1);
 * [sheet] is the zero-based sheet of a spreadsheet.
 */
data class RecentFile(
    val uri: String,
    val name: String,
    val kind: DocKind,
    val fraction: Float,
    val sheet: Int,
)

object RecentFiles {
    const val MAX = 20

    /** One file per line: `kind<TAB>sheet<TAB>fraction<TAB>uri<TAB>name`. */
    fun encode(files: List<RecentFile>): String =
        files.joinToString("\n") { listOf(it.kind.name, it.sheet, it.fraction, it.uri, clean(it.name)).joinToString("\t") }

    fun decode(text: String?): List<RecentFile> =
        text.orEmpty().lineSequence().mapNotNull { line ->
            val parts = line.split('\t', limit = 5)
            if (parts.size != 5 || parts[3].isBlank()) return@mapNotNull null
            RecentFile(
                uri = parts[3],
                name = parts[4],
                kind = DocKind.entries.firstOrNull { it.name == parts[0] } ?: DocKind.Document,
                fraction = parts[2].toFloatOrNull()?.takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 0f,
                sheet = parts[1].toIntOrNull()?.coerceAtLeast(0) ?: 0,
            )
        }.toList()

    /** Puts [file] at the top, replacing an older entry for the same file, and keeps at most [MAX]. */
    fun add(files: List<RecentFile>, file: RecentFile): List<RecentFile> =
        (listOf(file) + files.filter { it.uri != file.uri }).take(MAX)

    private fun clean(text: String) = text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
}
