package com.jayveerraj.docviewer

import android.content.Context
import android.net.Uri
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

class DocOpenException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason { NotFound, Damaged, Unsupported, OldOrProtected, TooLarge }
}

/** An open document. Its parts are read straight from the zip when needed; nothing is unpacked to storage. */
class DocFile private constructor(
    private val zip: ZipFile,
    private val tempCopy: File?,
    private val entries: Map<String, ZipEntry>,
    val format: DocFormat,
) {
    // Office Open XML part names are case-insensitive.
    private val lowerCase = entries.keys.associateBy { it.lowercase() }

    private fun entry(path: String): ZipEntry? = entries[path] ?: lowerCase[path.lowercase()]?.let(entries::get)

    fun exists(path: String): Boolean = entry(path) != null

    /** The file at [path], never unpacking more than the size limit, or null if there is no such file. */
    fun open(path: String): InputStream? {
        val entry = entry(path) ?: return null
        return LimitedInputStream(zip.getInputStream(entry), ZipGuard.MAX_ENTRY_BYTES)
    }

    /** Reads the XML file at [path] with a pull parser, or returns null if there is no such file. */
    fun <T> parse(path: String, read: (XmlPullParser) -> T): T? {
        val entry = entry(path) ?: return null
        return parse(zip, entry, read)
    }

    fun close() {
        try {
            zip.close()
        } catch (e: Exception) {
            // Already closed.
        }
        tempCopy?.delete()
    }

    companion object {
        private const val TEMP_PREFIX = "opened-"

        /** Removes copies left behind if the app was stopped while a document was open. */
        fun deleteTempCopies(context: Context) {
            context.cacheDir.listFiles { file -> file.name.startsWith(TEMP_PREFIX) }?.forEach { it.delete() }
        }

        suspend fun open(context: Context, uri: Uri): DocFile = withContext(Dispatchers.IO) {
            val (zip, copy) = openZip(context, uri)
            try {
                read(zip, copy)
            } catch (e: Exception) {
                zip.close()
                copy?.delete()
                throw e as? DocOpenException ?: DocOpenException(DocOpenException.Reason.Damaged, e)
            }
        }

        private fun openZip(context: Context, uri: Uri): Pair<ZipFile, File?> {
            val descriptor = try {
                context.contentResolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException(uri.toString())
            } catch (e: FileNotFoundException) {
                throw DocOpenException(DocOpenException.Reason.NotFound, e)
            } catch (e: SecurityException) {
                // Access to a recent file was taken back, for example after the file was moved.
                throw DocOpenException(DocOpenException.Reason.NotFound, e)
            }
            descriptor.use {
                if (it.statSize >= 0) {
                    try {
                        // Reads the shared file directly, without a copy, when it can be opened again by path.
                        return ZipFile(File("/proc/self/fd/${it.fd}")) to null
                    } catch (e: Exception) {
                        // Not allowed, not seekable or not a zip: fall back to a private copy.
                    }
                }
            }
            // Some apps share a stream that can only be read from start to end, but a zip needs
            // to be read in any order, so the file is read from a private copy instead.
            val copy = copyToCache(context, uri)
            try {
                return ZipFile(copy) to copy
            } catch (e: Exception) {
                val header = header(copy)
                val reason = when {
                    DocFormat.isOle(header) -> DocOpenException.Reason.OldOrProtected
                    e is ZipException && !DocFormat.isZip(header) -> DocOpenException.Reason.Unsupported
                    else -> DocOpenException.Reason.Damaged
                }
                copy.delete()
                throw DocOpenException(reason, e)
            }
        }

        private fun read(zip: ZipFile, copy: File?): DocFile {
            if (!ZipGuard.isSafe(zip.entries().asSequence().map { it.name to it.size })) {
                throw DocOpenException(DocOpenException.Reason.Damaged)
            }
            val entries = zip.entries().asSequence()
                .filter { !it.isDirectory }
                .mapNotNull { entry -> DocPaths.normalize(entry.name)?.let { it to entry } }
                .toMap()
            val mimetype = entries["mimetype"]?.let { entry ->
                LimitedInputStream(zip.getInputStream(entry), MAX_MIMETYPE_BYTES).use { String(it.readBytes(), Charsets.US_ASCII) }
            }
            val format = DocFormat.detect(entries.keys, mimetype) ?: throw DocOpenException(DocOpenException.Reason.Unsupported)
            val manifest = entries["META-INF/manifest.xml"]
            // A password-protected OpenDocument file is a zip whose parts are encrypted.
            if (manifest != null && parse(zip, manifest, ::isEncrypted)) throw DocOpenException(DocOpenException.Reason.OldOrProtected)
            if (format !in DocFormat.SUPPORTED) throw DocOpenException(DocOpenException.Reason.Unsupported)
            return DocFile(zip, copy, entries, format)
        }

        private fun isEncrypted(parser: XmlPullParser): Boolean {
            if (!parser.toRoot()) return false
            var encrypted = false
            parser.forEachDescendant { if (it == "encryption-data") encrypted = true }
            return encrypted
        }

        private fun <T> parse(zip: ZipFile, entry: ZipEntry, read: (XmlPullParser) -> T): T =
            LimitedInputStream(zip.getInputStream(entry), ZipGuard.MAX_ENTRY_BYTES).use { input ->
                read(XmlParsing.configure(Xml.newPullParser()).apply { setInput(input, null) })
            }

        private fun copyToCache(context: Context, uri: Uri): File {
            val copy = File(context.cacheDir, TEMP_PREFIX + UUID.randomUUID())
            try {
                val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
                LimitedInputStream(input, ZipGuard.MAX_TOTAL_BYTES).use { from -> copy.outputStream().use { to -> from.copyTo(to) } }
            } catch (e: Exception) {
                copy.delete()
                throw DocOpenException(DocOpenException.Reason.Damaged, e)
            }
            return copy
        }

        private fun header(file: File): ByteArray = try {
            val bytes = ByteArray(8)
            val read = file.inputStream().use { it.read(bytes) }
            bytes.copyOf(read.coerceAtLeast(0))
        } catch (e: Exception) {
            ByteArray(0)
        }

        private const val MAX_MIMETYPE_BYTES = 200L
    }
}
