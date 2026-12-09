package com.jayveerraj.docviewer

enum class DocKind { Document, Spreadsheet, Presentation }

enum class DocFormat(val kind: DocKind, val mimeType: String) {
    Docx(DocKind.Document, "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    Xlsx(DocKind.Spreadsheet, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    Pptx(DocKind.Presentation, "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    Odt(DocKind.Document, "application/vnd.oasis.opendocument.text"),
    Ods(DocKind.Spreadsheet, "application/vnd.oasis.opendocument.spreadsheet"),
    Odp(DocKind.Presentation, "application/vnd.oasis.opendocument.presentation");

    companion object {
        /** The formats the app can show. */
        val SUPPORTED = listOf(Docx, Xlsx, Pptx, Odt, Ods, Odp)

        /** The MIME types offered in the file picker; the same list is in the manifest's intent filters. */
        val MIME_TYPES = SUPPORTED.map { it.mimeType }.toTypedArray()

        private val OLE_MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())
        private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

        /**
         * Works out the format from what is inside the zip, never from the file name:
         * `[Content_Types].xml` with a `word/`, `xl/` or `ppt/` folder for Office Open XML,
         * or the `mimetype` file for OpenDocument.
         */
        fun detect(names: Collection<String>, odfMimetype: String?): DocFormat? {
            if ("[Content_Types].xml" in names) {
                fun has(folder: String) = names.any { it.startsWith(folder) }
                when {
                    has("word/") -> return Docx
                    has("xl/") -> return Xlsx
                    has("ppt/") -> return Pptx
                }
            }
            return entries.firstOrNull { it.mimeType == odfMimetype?.trim() && it.name.startsWith("Od") }
        }

        /** Old binary .doc/.xls/.ppt files, and password-protected Office files, are OLE compound files. */
        fun isOle(header: ByteArray): Boolean = header.startsWith(OLE_MAGIC)

        fun isZip(header: ByteArray): Boolean = header.startsWith(ZIP_MAGIC)

        private fun ByteArray.startsWith(magic: ByteArray) = size >= magic.size && magic.indices.all { this[it] == magic[it] }
    }
}
