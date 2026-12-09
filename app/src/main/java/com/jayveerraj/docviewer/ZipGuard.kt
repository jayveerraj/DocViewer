package com.jayveerraj.docviewer

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** Limits that stop damaged or malicious files (zip bombs, zip-slip) from harming the app. */
object ZipGuard {
    const val MAX_ENTRIES = 10_000
    const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 1024L * 1024 * 1024

    /** Checks the file names and unpacked sizes listed in a file. */
    fun isSafe(entries: Sequence<Pair<String, Long>>): Boolean {
        var count = 0
        var total = 0L
        for ((name, size) in entries) {
            if (++count > MAX_ENTRIES) return false
            if (DocPaths.normalize(name) == null) return false
            if (size > MAX_ENTRY_BYTES) return false
            total += size.coerceAtLeast(0)
            if (total > MAX_TOTAL_BYTES) return false
        }
        return true
    }
}

/** Fails once more than [limit] bytes are read, in case a file unpacks to more than its listed size. */
class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it.toLong()) }

    override fun skip(n: Long): Long = super.skip(n).also { count(it) }

    private fun count(bytes: Long) {
        count += bytes
        if (count > limit) throw IOException("File in document is too large")
    }
}
