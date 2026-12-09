package com.jayveerraj.docviewer

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OpenDoc(
    val uri: Uri,
    val file: DocFile,
    val content: DocContent,
    val name: String,
    val startPage: Int,
    val startFraction: Float,
    /** Opened from another app ("Open with" or share), so going back returns to that app. */
    val external: Boolean,
    /** The app may keep reading this file later, so it is listed under Recent. */
    val remembered: Boolean,
)

class ReaderViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<Application>()
    private val prefs = application.getSharedPreferences("reader", Context.MODE_PRIVATE)

    var recents by mutableStateOf(RecentFiles.decode(prefs.getString(KEY_RECENTS, null)))
        private set
    var document by mutableStateOf<OpenDoc?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<Int?>(null)
        private set
    var settings by mutableStateOf(loadSettings())
        private set

    /** Where the reader is, kept up to date by the viewer. */
    var currentPage = 0
    var currentFraction = 0f

    /** Removes copies left from last time; finished before a new copy can be made. */
    private val cleanup = viewModelScope.launch(Dispatchers.IO) { DocFile.deleteTempCopies(app) }

    fun open(uri: Uri, external: Boolean) {
        if (loading) return
        closeDocument()
        loading = true
        error = null
        viewModelScope.launch {
            val remembered = keepAccess(uri)
            try {
                cleanup.join()
                val file = DocFile.open(app, uri)
                val saved = recents.firstOrNull { it.uri == uri.toString() }
                val content = try {
                    render(file, saved?.sheet ?: 0)
                } catch (e: Exception) {
                    file.close()
                    if (e is CancellationException) throw e
                    throw e as? DocOpenException ?: DocOpenException(DocOpenException.Reason.Damaged, e)
                }
                currentPage = saved?.sheet?.takeIf { it in content.pages.indices } ?: 0
                currentFraction = saved?.fraction ?: 0f
                document = OpenDoc(uri, file, content, displayName(uri), currentPage, currentFraction, external, remembered)
                savePosition()
            } catch (e: DocOpenException) {
                error = when (e.reason) {
                    DocOpenException.Reason.NotFound -> R.string.error_not_found
                    DocOpenException.Reason.Damaged -> R.string.error_damaged
                    DocOpenException.Reason.Unsupported -> R.string.error_unsupported
                    DocOpenException.Reason.OldOrProtected -> R.string.error_old_or_protected
                    DocOpenException.Reason.TooLarge -> R.string.error_too_large
                }
                if (e.reason == DocOpenException.Reason.NotFound) {
                    recents.firstOrNull { it.uri == uri.toString() }?.let(::remove)
                }
                if (remembered && recents.none { it.uri == uri.toString() }) releaseAccess(uri)
            } finally {
                loading = false
            }
        }
    }

    /**
     * Builds the pages away from the main thread, including the page shown first, so a broken file is
     * reported here. A file too large for memory gets a clear message.
     */
    private suspend fun render(file: DocFile, page: Int): DocContent = withContext(Dispatchers.Default) {
        try {
            DocRenderer.render(file).also { content -> content.html(if (page in content.pages.indices) page else 0) }
        } catch (e: OutOfMemoryError) {
            throw DocOpenException(DocOpenException.Reason.TooLarge, e)
        }
    }

    /** Remembers where the reader is, so the file opens there next time. */
    fun savePosition() {
        val doc = document ?: return
        if (!doc.remembered) return
        val entry = RecentFile(
            uri = doc.uri.toString(),
            name = doc.name,
            kind = doc.content.kind,
            fraction = currentFraction,
            sheet = currentPage,
        )
        updateRecents(RecentFiles.add(recents, entry))
    }

    fun closeDocument() {
        val doc = document ?: return
        savePosition()
        document = null
        doc.file.close()
    }

    fun remove(file: RecentFile) {
        updateRecents(recents.filter { it.uri != file.uri })
    }

    fun clearRecents() {
        updateRecents(emptyList())
    }

    fun clearError() {
        error = null
    }

    fun updateSettings(new: ReaderSettings) {
        settings = new
        prefs.edit {
            putInt(KEY_TEXT_ZOOM, new.textZoom)
            putString(KEY_THEME, new.theme.name)
        }
    }

    override fun onCleared() {
        closeDocument()
    }

    private fun loadSettings() = ReaderSettings(
        textZoom = prefs.getInt(KEY_TEXT_ZOOM, 100).coerceIn(ReaderSettings.MIN_ZOOM, ReaderSettings.MAX_ZOOM),
        theme = ReaderTheme.entries.firstOrNull { it.name == prefs.getString(KEY_THEME, null) } ?: ReaderTheme.Light,
    )

    private fun updateRecents(files: List<RecentFile>) {
        val kept = files.map { it.uri }.toSet()
        // Files that drop off the list are no longer readable by the app.
        recents.filter { it.uri !in kept && it.uri != document?.uri?.toString() }.forEach { releaseAccess(Uri.parse(it.uri)) }
        recents = files
        prefs.edit { putString(KEY_RECENTS, RecentFiles.encode(files)) }
    }

    /** Asks to keep read access after the app closes; only possible for files picked in the system file picker (and some apps). */
    private fun keepAccess(uri: Uri): Boolean {
        val resolver = app.contentResolver
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // Not offered by the app that shared the file.
        }
        return resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }

    private fun releaseAccess(uri: Uri) {
        try {
            app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // Already gone.
        }
    }

    private suspend fun displayName(uri: Uri): String = withContext(Dispatchers.IO) {
        val fromProvider = try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
        fromProvider?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
    }

    private companion object {
        const val KEY_RECENTS = "recent_files"
        const val KEY_TEXT_ZOOM = "text_zoom"
        const val KEY_THEME = "theme"
    }
}
